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
                if (!validSkill(skillValue, percent)) {
                    throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                            + " has invalid skill '" + SKILLS[i] + "' (value='" + rawSkillValue
                            + "', percent='" + rawPercent + "')");
                }

                // Sokker normally numbers skills 1..17. A skill at absolute
                // zero is also returned as (value=0, percent=0); preserve it
                // as legacy level 0 instead of converting it to -1.
                values[i] = skillValue.intValue() == 0 ? 0 : skillValue.intValue() - 1;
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

            /*
             * The legacy XML skillCoach field is reconstructed from the mean
             * of the eight absolute skill percentages. The API's separate
             * skills.coach object is not interchangeable with that aggregate:
             * real responses can legitimately report a different value.
             */
            int generalLevel = (int) Math.floor(
                    (calculatedAveragePercent + 1e-9d) / PERCENT_PER_LEVEL);
            if (generalLevel < 0 || generalLevel > 16) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has invalid calculated coach level " + generalLevel);
            }

            xml.append("<trainer><job>").append(job.intValue()).append("</job>");
            for (int i = 0; i < SKILLS.length; i++) {
                xml.append('<').append(XML_SKILLS[i]).append('>')
                   .append(values[i])
                   .append("</").append(XML_SKILLS[i]).append('>');
            }
            xml.append("<skillCoach>").append(generalLevel)
               .append("</skillCoach></trainer>");
        }
        return xml.append("</trainers>").toString();
    }

    private static boolean validSkill(Integer value, Integer percent) {
        if (value == null || percent == null || value < 0 || value > 17
                || percent < 0 || percent > 100) {
            return false;
        }

        // Sokker's documented 1..17 scale is one-based over absolute percent.
        // It also emits the explicit zero pair for a skill at the minimum.
        if (value.intValue() == 0) return percent.intValue() == 0;

        double minPercent = (value.intValue() - 1) * PERCENT_PER_LEVEL;
        double maxPercent = value.intValue() * PERCENT_PER_LEVEL;
        return percent.doubleValue() + 1e-9d >= minPercent
                && percent.doubleValue() < maxPercent + 1e-9d;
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
