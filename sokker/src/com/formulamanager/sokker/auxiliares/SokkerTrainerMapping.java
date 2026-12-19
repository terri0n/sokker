package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Traduce el contrato JSON moderno de entrenadores al XML mínimo consumido
 * por la lógica histórica. Los valores de habilidad se validan según el
 * contrato de Sokker; el nivel general se toma del campo explícito "coach".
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

            for (int i = 0; i < SKILLS.length; i++) {
                String skillPath = "info.skills." + SKILLS[i] + ".value";
                Object rawSkillValue = value(trainer, skillPath);
                Integer skillValue = integer(trainer, skillPath);
                if (skillValue == null || skillValue < 1 || skillValue > 17) {
                    throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                            + " has invalid skill '" + SKILLS[i] + "' value '" + rawSkillValue + "'");
                }
                values[i] = skillValue.intValue();
            }

            // Sokker exposes the coach's general skill explicitly. Its API
            // scale is 1..17; the legacy XML skillCoach scale is 0..16.
            Object rawCoachValue = value(trainer, "info.skills.coach.value");
            Integer coachValue = integer(trainer, "info.skills.coach.value");
            if (coachValue == null || coachValue < 1 || coachValue > 17) {
                throw new IOException("Invalid /api/trainer response: trainer " + trainerIndex
                        + " has invalid skills.coach.value '" + rawCoachValue + "'");
            }

            xml.append("<trainer><job>").append(job.intValue()).append("</job>");
            for (int i = 0; i < SKILLS.length; i++) {
                xml.append('<').append(XML_SKILLS[i]).append('>')
                   .append(values[i])
                   .append("</").append(XML_SKILLS[i]).append('>');
            }
            xml.append("<skillCoach>").append(coachValue.intValue() - 1)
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
