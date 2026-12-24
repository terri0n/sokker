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
    private static final int API_MIN_SKILL_VALUE = 0;
    private static final double PERCENT_PER_LEVEL = 6.25d;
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

                // The API's value is already the actual training-skill level. Preserve
                // values 1..16; the legacy model cannot represent API level 17,
                // so cap that exceptional value at its maximum. Sokker also emits
                // (0, 0) for an absolute-zero skill.
                values[i] = toLegacyTrainingSkillLevel(skillValue.intValue());
                percentSum += percent.intValue();
            }

            Integer averagePercent = integer(trainer, "info.skills.averagePercent");
            if (averagePercent == null || averagePercent < 0 || averagePercent > 100) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has invalid skills.averagePercent '"
                        + value(trainer, "info.skills.averagePercent") + "'");
            }

            double calculatedAveragePercent = percentSum / 8.0d;

            /*
             * The API also supplies a coach.value. Its rounding can differ
             * from the mean of the eight skill percentages, so combine both
             * estimates instead of treating either as an exact authority.
             * Convert coach.value to the legacy 0-16 scale first, then round
             * the midpoint to the nearest integer.
             */
            Integer apiCoachValue = integer(trainer, "info.skills.coach.value");
            double skillAverageLevel = calculatedAveragePercent / PERCENT_PER_LEVEL;
            double estimatedCoachLevel = skillAverageLevel;
            if (apiCoachValue != null) {
                if (apiCoachValue < API_MIN_SKILL_VALUE || apiCoachValue > API_MAX_SKILL_VALUE) {
                    throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                            + " has invalid skills.coach.value '" + apiCoachValue + "'");
                }
                int legacyCoachValue = toLegacySkillLevel(apiCoachValue.intValue());
                estimatedCoachLevel = (legacyCoachValue + skillAverageLevel) / 2.0d;
            }
            int generalLevel = (int) Math.round(estimatedCoachLevel);
            if (generalLevel < 0 || generalLevel > LEGACY_MAX_SKILL_VALUE) {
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

        // Sokker does not document a reliable correspondence between
        // value and percent. Validate each field's range independently.
        return true;
    }

    private static int toLegacyTrainingSkillLevel(int apiValue) throws IOException {
        // /api/trainer already reports the actual training-skill level (1..17).
        // The legacy model is capped at 16, so preserve levels 1..16 and
        // saturate the exceptional API value 17 at the legacy maximum.
        int legacyValue = Math.min(apiValue, LEGACY_MAX_SKILL_VALUE);
        if (legacyValue < 0) {
            throw new IOException("Invalid /api/trainer response: skill value " + apiValue
                    + " cannot be represented in the legacy 0-16 scale");
        }
        return legacyValue;
    }

    private static int toLegacySkillLevel(int apiValue) throws IOException {
        // The separate coach skill follows the same API 1..17 value contract
        // as the eight individual skills. Keep zero for absolute-zero trainers
        // and cap API level 17 at the legacy model's maximum of 16.
        int legacyValue = Math.min(apiValue, LEGACY_MAX_SKILL_VALUE);
        if (legacyValue < 0) {
            throw new IOException("Invalid /api/trainer response: coach skill value " + apiValue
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
