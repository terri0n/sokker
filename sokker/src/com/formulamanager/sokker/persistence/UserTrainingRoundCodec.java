package com.formulamanager.sokker.persistence;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Import/runtime adapter for the old per-round training payload.
 *
 * The database stores the individual training types, demarcation, coach
 * skills, levels and ordered unknown tokens separately. This codec exists
 * only at the boundary with the current Usuario model.
 */
public final class UserTrainingRoundCodec {
    public static final class RoundData {
        int formatVersion;
        int baseFieldCount;
        boolean sentinelPresent;
        final String[] training = new String[4];
        String trainingTypeOverflow;
        String demarcation;
        final Integer[] coachSkills = new Integer[8];
        String coachPayloadFallback;
        String assistantLevel;
        String juniorLevel;
        final List<String> extensions = new ArrayList<String>();

        public int getFormatVersion() { return formatVersion; }
        public int getBaseFieldCount() { return baseFieldCount; }
        public boolean isSentinelPresent() { return sentinelPresent; }
        public String getTraining(int formation) {
            if (formation < 0 || formation >= training.length) throw new IndexOutOfBoundsException("formation");
            return training[formation];
        }
        public String getDemarcation() { return demarcation; }
        public Integer[] getCoachSkills() { return coachSkills.clone(); }
        public String getCoachPayloadFallback() { return coachPayloadFallback; }
        public String getAssistantLevel() { return assistantLevel; }
        public String getJuniorLevel() { return juniorLevel; }
        public List<String> getExtensions() {
            return java.util.Collections.unmodifiableList(new ArrayList<String>(extensions));
        }
        public String toLegacyPayload() {
            List<String> fields = new ArrayList<String>();
            String types;
            if (formatVersion == 0) {
                types = empty(training[0]);
            } else {
                types = empty(training[0]) + "-" + empty(training[1]) + "-"
                        + empty(training[2]) + "-" + empty(training[3]);
                if (trainingTypeOverflow != null)
                    types += "-" + trainingTypeOverflow;
            }
            fields.add(types);
            if (baseFieldCount >= 2) fields.add(empty(demarcation));
            if (baseFieldCount >= 3) fields.add(coachPayloadFallback != null
                    ? coachPayloadFallback : serializeCoach(coachSkills));
            if (baseFieldCount >= 4) fields.add(empty(assistantLevel));
            if (baseFieldCount >= 5) fields.add(empty(juniorLevel));
            fields.addAll(extensions);
            if (sentinelPresent) fields.add("*");
            return String.join(",", fields);
        }
    }

    private UserTrainingRoundCodec() {}

    public static RoundData parse(String serialized) throws IllegalArgumentException {
        if (serialized == null) throw new IllegalArgumentException("Training payload is null");
        String[] fields = serialized.split(",", -1);
        int sentinel = -1;
        for (int i = 0; i < fields.length; i++) {
            if ("*".equals(fields[i])) { sentinel = i; break; }
        }
        int end = sentinel >= 0 ? sentinel : fields.length;
        if (end < 2) throw new IllegalArgumentException("Training payload must contain type and demarcation fields");

        RoundData data = new RoundData();
        data.sentinelPresent = sentinel >= 0;
        data.baseFieldCount = Math.min(5, end);
        String typeField = fields[0];
        data.formatVersion = typeField.indexOf('-') >= 0 ? 1 : 0;
        if (data.formatVersion == 0) {
            data.training[0] = typeField;
            data.demarcation = fields[1];
        } else {
            String[] types = typeField.split("-", -1);
            for (int i = 0; i < 4 && i < types.length; i++) data.training[i] = types[i];
            if (types.length > 4) {
                data.trainingTypeOverflow = String.join("-", Arrays.asList(types).subList(4, types.length));
            }
            // The current writer leaves this slot empty. Preserve unexpected
            // content so loading and saving does not erase a future field.
            data.demarcation = fields[1];
        }
        if (end > 2 && !fields[2].isEmpty()) parseCoach(fields[2], data);
        if (end > 3) data.assistantLevel = fields[3];
        if (end > 4) data.juniorLevel = fields[4];
        for (int i = 5; i < end; i++) data.extensions.add(fields[i]);
        return data;
    }

    private static void parseCoach(String serialized, RoundData data) {
        String[] values = serialized.split(";", -1);
        if (values.length != 8) {
            data.coachPayloadFallback = serialized;
            return;
        }
        try {
            for (int i = 0; i < values.length; i++) {
                data.coachSkills[i] = values[i].isEmpty() ? null : Integer.valueOf(values[i]);
            }
            // Preserve lexical details such as leading zeroes and an explicitly
            // empty eight-slot vector while still exposing typed skill columns.
            if (!serializeCoach(data.coachSkills).equals(serialized))
                data.coachPayloadFallback = serialized;
        } catch (NumberFormatException e) {
            Arrays.fill(data.coachSkills, null);
            data.coachPayloadFallback = serialized;
        }
    }

    private static String serializeCoach(Integer[] skills) {
        List<String> values = new ArrayList<String>(8);
        for (Integer skill : skills) values.add(skill == null ? "" : skill.toString());
        boolean empty = true;
        for (String value : values) if (!value.isEmpty()) { empty = false; break; }
        return empty ? "" : String.join(";", values);
    }

    private static String empty(String value) { return value == null ? "" : value; }
}
