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
    private static final int API_MIN_SKILL_VALUE = 0; // Explicit zero is returned for an absolute-zero skill.
    private static final int API_MAX_SKILL_VALUE = 17;
    private static final int LEGACY_MAX_SKILL_VALUE = 16;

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

                // The JSON Skill schema numbers ordinary values 1..17. The historical
                // Asistente model/XML uses 0..16, so convert that representation
                // explicitly; Sokker also emits (0, 0) for an absolute-zero skill.
                values[i] = toLegacySkillLevel(skillValue.intValue());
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
        if (value == null || percent == null || value < API_MIN_SKILL_VALUE
                || value > API_MAX_SKILL_VALUE || percent < 0 || percent > 100) {
            return false;
        }

        // The API Skill schema describes ordinary values as 1..17. The
        // (0, 0) pair is an observed explicit representation of absolute zero.
        if (value.intValue() == 0) return percent.intValue() == 0;

        double minPercent = (value.intValue() - 1) * PERCENT_PER_LEVEL;
        double maxPercent = value.intValue() * PERCENT_PER_LEVEL;
        // The top API value (17 -> legacy 16) represents the absolute
        // maximum, so 100% is valid only for that final bucket.
        if (value.intValue() == API_MAX_SKILL_VALUE) {
            return percent.intValue() == 100;
        }
        return percent.doubleValue() + 1e-9d >= minPercent
                && percent.doubleValue() < maxPercent;
    }

    private static int toLegacySkillLevel(int apiValue) throws IOException {
        int legacyValue = apiValue == 0 ? 0 : apiValue - 1;
        if (legacyValue < 0 || legacyValue > LEGACY_MAX_SKILL_VALUE) {
            throw new IOException("Invalid /api/trainer response: skill value " + apiValue
                    + " cannot be represented in the legacy 0-16 scale");
        }
        return legacyValue;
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
