import com.formulamanager.sokker.persistence.TrainerHistoryRepair;
import com.formulamanager.sokker.persistence.UserTrainingRoundCodec;

/** Regression harness for the one-time historical trainer level correction. */
public final class TrainerHistoryRepairHarness {
    private TrainerHistoryRepairHarness() {}

    public static void main(String[] args) {
        UserTrainingRoundCodec.RoundData source = UserTrainingRoundCodec.parse(
                "GK-DEF-MID-ATT,,014;015;016;0;14;15;16;16,14.5,15.5,opaque,,*");
        UserTrainingRoundCodec.RoundData repaired = TrainerHistoryRepair.increment(source);
        require(repaired != source, "A round with old trainer levels must be copied and corrected");
        require("015;016;016;1;15;16;16;16".equals(repaired.getCoachPayloadFallback()),
                "The eight-slot fallback must be incremented while retaining lexical formatting");
        require("15.5".equals(repaired.getAssistantLevel()), "Assistant average must increase by one");
        require("16.5".equals(repaired.getJuniorLevel()), "Junior coach level must increase by one");
        require(repaired.getExtensions().size() == 2
                        && "opaque".equals(repaired.getExtensions().get(0))
                        && "".equals(repaired.getExtensions().get(1)),
                "Unknown and empty extension tokens must remain in their original order");
        require(repaired.isSentinelPresent(), "The legacy sentinel must be preserved");
        require(repaired.getFormatVersion() == 1, "Training format must be preserved");

        UserTrainingRoundCodec.RoundData capped = TrainerHistoryRepair.increment(
                UserTrainingRoundCodec.parse("GK-DEF-MID-ATT,,16;16;16;16;16;16;16;16,16.25,16.5,*"));
        require("16;16;16;16;16;16;16;16".equals(join(capped.getCoachSkills())),
                "Main coach skills must not exceed level 16");
        require("16.25".equals(capped.getAssistantLevel()), "Assistant level must respect its 16.25 cap");
        require("16.5".equals(capped.getJuniorLevel()), "Junior level must respect its 16.5 cap");

        UserTrainingRoundCodec.RoundData zeroAssistant = TrainerHistoryRepair.increment(
                UserTrainingRoundCodec.parse("GK-DEF-MID-ATT,,;;;;;;;;0,0,*"));
        require("0".equals(zeroAssistant.getAssistantLevel())
                        && "0".equals(zeroAssistant.getJuniorLevel()),
                "Zero means no assistant/junior trainer and must not be converted to level one");

        UserTrainingRoundCodec.RoundData malformed = UserTrainingRoundCodec.parse(
                "GK-DEF-MID-ATT,,1;2;bad;4;5;6;7;8,12,13,*");
        UserTrainingRoundCodec.RoundData malformedRepaired = TrainerHistoryRepair.increment(malformed);
        require("1;2;bad;4;5;6;7;8".equals(malformedRepaired.getCoachPayloadFallback()),
                "An opaque malformed coach vector must be preserved unchanged");
        require("13".equals(malformedRepaired.getAssistantLevel())
                        && "14".equals(malformedRepaired.getJuniorLevel()),
                "Other recognized fields may still be repaired when the coach vector is opaque");
    }

    private static String join(Integer[] values) {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            if (i > 0) result.append(';');
            result.append(values[i] == null ? "" : values[i].toString());
        }
        return result.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
