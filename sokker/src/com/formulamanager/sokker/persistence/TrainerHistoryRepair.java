package com.formulamanager.sokker.persistence;

import java.math.BigDecimal;

/**
 * One-time correction for trainer levels stored by older API mappings.
 * Operates on a detached training round so failed team updates cannot mutate
 * the in-memory Usuario or persist a partial repair.
 */
public final class TrainerHistoryRepair {
    private static final BigDecimal ONE = BigDecimal.ONE;
    private static final BigDecimal MAX_ASSISTANT_LEVEL = new BigDecimal("16.25");
    private static final BigDecimal MAX_JUNIOR_LEVEL = new BigDecimal("16.5");

    private TrainerHistoryRepair() {}

    public static UserTrainingRoundCodec.RoundData increment(UserTrainingRoundCodec.RoundData source) {
        if (source == null) return null;

        UserTrainingRoundCodec.RoundData result = copy(source);
        boolean changed = false;

        for (int i = 0; i < result.coachSkills.length; i++) {
            Integer value = result.coachSkills[i];
            if (value != null && value.intValue() >= 0 && value.intValue() < 16) {
                result.coachSkills[i] = Integer.valueOf(value.intValue() + 1);
                changed = true;
            }
        }

        String fallback = incrementCoachFallback(result.coachPayloadFallback);
        if (fallback != null && !fallback.equals(result.coachPayloadFallback)) {
            result.coachPayloadFallback = fallback;
            changed = true;
        }

        String assistant = incrementDecimalLevel(result.assistantLevel, MAX_ASSISTANT_LEVEL);
        if (assistant != null && !assistant.equals(result.assistantLevel)) {
            result.assistantLevel = assistant;
            changed = true;
        }

        String junior = incrementDecimalLevel(result.juniorLevel, MAX_JUNIOR_LEVEL);
        if (junior != null && !junior.equals(result.juniorLevel)) {
            result.juniorLevel = junior;
            changed = true;
        }

        return changed ? result : source;
    }

    private static UserTrainingRoundCodec.RoundData copy(UserTrainingRoundCodec.RoundData source) {
        UserTrainingRoundCodec.RoundData copy = new UserTrainingRoundCodec.RoundData();
        copy.formatVersion = source.formatVersion;
        copy.baseFieldCount = source.baseFieldCount;
        copy.sentinelPresent = source.sentinelPresent;
        System.arraycopy(source.training, 0, copy.training, 0, source.training.length);
        copy.trainingTypeOverflow = source.trainingTypeOverflow;
        copy.demarcation = source.demarcation;
        System.arraycopy(source.coachSkills, 0, copy.coachSkills, 0, source.coachSkills.length);
        copy.coachPayloadFallback = source.coachPayloadFallback;
        copy.assistantLevel = source.assistantLevel;
        copy.juniorLevel = source.juniorLevel;
        copy.extensions.addAll(source.extensions);
        return copy;
    }

    private static String incrementDecimalLevel(String raw, BigDecimal maximum) {
        if (raw == null || raw.trim().isEmpty()) return raw;
        try {
            BigDecimal value = new BigDecimal(raw.trim());
            // Zero represents the absence of assistants/junior trainer.
            if (value.signum() <= 0 || value.compareTo(maximum) >= 0) return raw;
            BigDecimal corrected = value.add(ONE).min(maximum);
            return corrected.toString();
        } catch (NumberFormatException e) {
            // Preserve an opaque legacy value rather than destroying it.
            return raw;
        }
    }

    /**
     * Updates only a recognized eight-slot numeric vector. Whitespace and
     * leading zeroes are retained; malformed/unknown payloads remain opaque.
     */
    private static String incrementCoachFallback(String raw) {
        if (raw == null) return null;
        String[] values = raw.split(";", -1);
        if (values.length != 8) return raw;
        StringBuilder result = new StringBuilder(raw.length() + 8);
        for (int i = 0; i < values.length; i++) {
            if (i > 0) result.append(';');
            String token = values[i];
            if (token.trim().isEmpty()) {
                result.append(token);
                continue;
            }
            int start = 0;
            while (start < token.length() && Character.isWhitespace(token.charAt(start))) start++;
            int end = token.length();
            while (end > start && Character.isWhitespace(token.charAt(end - 1))) end--;
            String number = token.substring(start, end);
            try {
                int value = Integer.parseInt(number);
                if (value < 0 || value >= 16) {
                    result.append(token);
                    continue;
                }
                int corrected = value + 1;
                String replacement = Integer.toString(corrected);
                int signOffset = number.startsWith("+") ? 1 : 0;
                int originalDigits = number.length() - signOffset;
                while (replacement.length() < originalDigits) replacement = "0" + replacement;
                if (signOffset == 1 && corrected >= 0) replacement = "+" + replacement;
                result.append(token.substring(0, start)).append(replacement).append(token.substring(end));
            } catch (NumberFormatException e) {
                return raw;
            }
        }
        return result.toString();
    }
}
