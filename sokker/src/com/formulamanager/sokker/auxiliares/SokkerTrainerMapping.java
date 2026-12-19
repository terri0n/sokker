package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Traduce el contrato JSON moderno de entrenadores al XML mínimo consumido
 * por la lógica histórica.
 */
public final class SokkerTrainerMapping {
    private static final String[] SKILLS = {
        "stamina", "pace", "technique", "passing",
        "keeper", "defending", "playmaking", "striker"
    };
    private static final String[] XML_SKILLS = {
        "skillStamina", "skillPace", "skillTechnique", "skillPassing",
        "skillKeeper", "skillDefending", "skillPlaymaking", "skillScoring"
    };
    private static final double PERCENT_PER_LEVEL = 6.25d;

    private SokkerTrainerMapping() {}

    public static String buildXml(Object response) throws IOException {
        Object trainersValue = value(response, "trainers");
        if (!(trainersValue instanceof List<?>)) {
            throw new IOException("Invalid /api/trainer response: 'trainers' must be an array");
        }

        List<?> trainers = (List<?>) trainersValue;
        StringBuilder xml = new StringBuilder("<trainers>");
        for (int trainerIndex = 0; trainerIndex < trainers.size(); trainerIndex++) {
            Object trainer = trainers.get(trainerIndex);
            Integer job = job(string(trainer, "info.assignment.name"), trainerIndex);
            int[] values = new int[SKILLS.length];
            int percentSum = 0;

            for (int i = 0; i < SKILLS.length; i++) {
                String skillPath = "info.skills." + SKILLS[i];
                Object rawSkillValue = value(trainer, skillPath + ".value");
                Object rawPercent = value(trainer, skillPath + ".percent");
                Integer skillValue = integer(trainer, skillPath + ".value");
                Integer percent = integer(trainer, skillPath + ".percent");
                if (skillValue == null || skillValue < 1 || skillValue > 17
                        || percent == null || percent < 0 || percent > 100) {
                    throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                            + " has invalid skill '" + SKILLS[i] + "' (value='" + rawSkillValue
                            + "', percent='" + rawPercent + "')");
                }

                // API skill values are 1..17, while the old XML and Jugador
                // model use 0..16. Convert every individual skill, not only coach.
                values[i] = skillValue.intValue() - 1;
                percentSum += percent.intValue();
            }

            Integer averagePercent = integer(trainer, "info.skills.averagePercent");
            if (averagePercent == null || averagePercent < 0 || averagePercent > 100) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has invalid skills.averagePercent '"
                        + value(trainer, "info.skills.averagePercent") + "'");
            }

            double calculatedAveragePercent = percentSum / 8.0d;
            // averagePercent is the rounded arithmetic mean of the eight
            // absolute skill percentages. Half a percentage point is the
            // maximum rounding difference; a larger one means bad API data.
            if (Math.abs(averagePercent.doubleValue() - calculatedAveragePercent) > 0.500000001d) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has inconsistent averagePercent (reported " + averagePercent
                        + ", calculated " + calculatedAveragePercent + ")");
            }

            Object rawCoachValue = value(trainer, "info.skills.coach.value");
            Integer coachValue = integer(trainer, "info.skills.coach.value");
            if (coachValue == null || coachValue < 1 || coachValue > 17) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has invalid skills.coach.value '" + rawCoachValue + "'");
            }

            /*
             * A skill percentage is an absolute position on the 0..100 scale:
             * 100 / 16 = 6.25 percentage points per historical skill level.
             * Therefore the mean trainer level is meanPercent / 6.25. Do not
             * interpret percent as progress added on top of skill.value.
             *
             * Sokker rounds the displayed general coach level and the mean
             * skill level independently. Each rounded observation allows the
             * underlying real level to differ by at most 0.5. Both observations
             * describe the same value, so the valid range is the intersection:
             *
             *   coach: [coach.value - 1 - 0.5, coach.value - 1 + 0.5]
             *   mean:  [meanPercent / 6.25 - 0.5, meanPercent / 6.25 + 0.5]
             *
             * Comparing floor() results instead is wrong at boundaries: the
             * two rounded observations can fall in adjacent integer buckets
             * while their permitted ranges still overlap. We keep the explicit
             * coach.value for the legacy integer field and use the intersection
             * only to establish that it is compatible with the skill mean.
             */
            double meanSkillLevel = calculatedAveragePercent / PERCENT_PER_LEVEL;
            int displayedCoachLevel = coachValue.intValue() - 1;
            double coachMin = displayedCoachLevel - 0.5d;
            double coachMax = displayedCoachLevel + 0.5d;
            double meanMin = meanSkillLevel - 0.5d;
            double meanMax = meanSkillLevel + 0.5d;
            double validMin = Math.max(coachMin, meanMin);
            double validMax = Math.min(coachMax, meanMax);
            if (validMin > validMax + 1e-9d) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has incompatible coach level " + displayedCoachLevel
                        + " and skills mean " + meanSkillLevel
                        + " (no overlap between their rounding ranges)");
            }

            xml.append("<trainer><job>").append(job.intValue()).append("</job>");
            for (int i = 0; i < SKILLS.length; i++) {
                xml.append('<').append(XML_SKILLS[i]).append('>')
                   .append(values[i])
                   .append("</").append(XML_SKILLS[i]).append('>');
            }
            xml.append("<skillCoach>").append(displayedCoachLevel)
               .append("</skillCoach></trainer>");
        }
        return xml.append("</trainers>").toString();
    }

    private static Integer job(String assignment, int trainerIndex) throws IOException {
        if ("first".equals(assignment)) return Integer.valueOf(1);
        if ("assistant".equals(assignment)) return Integer.valueOf(2);
        if ("junior".equals(assignment)) return Integer.valueOf(3);
        if (assignment == null || "jobless".equals(assignment)) return Integer.valueOf(4);
        throw new IOException("Invalid /api/trainer response: unknown assignment '"
                + assignment + "' for trainer " + trainerIndex);
    }

    private static Object value(Object root, String path) {
        Object current = root;
        for (String part : path.split("\\.")) {
            if (!(current instanceof Map<?, ?>)) return null;
            current = ((Map<?, ?>) current).get(part);
            if (current == null) return null;
        }
        return current;
    }

    private static Integer integer(Object root, String path) {
        Object value = value(root, path);
        if (value instanceof Number) return Integer.valueOf(((Number) value).intValue());
        if (value instanceof String) {
            try {
                return Integer.valueOf((String) value);
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static String string(Object root, String path) {
        Object value = value(root, path);
        return value == null ? null : String.valueOf(value);
    }
}
