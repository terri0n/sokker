import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Regression for team dataset ownership versus a player's current Sokker club. */
public final class TeamPlayerRecordDatasetHarness {
    private TeamPlayerRecordDatasetHarness() {}

    public static void main(String[] args) {
        Usuario owner = new Usuario(Integer.valueOf(144017), null);

        Jugador transferred = new Jugador(Integer.valueOf(123456), "Player", Integer.valueOf(20),
                Integer.valueOf(100000), Integer.valueOf(200001), owner);
        TeamPlayerRecord record = TeamPlayerRecord.fromEntity(transferred, 144017, false);
        require(record.datasetTid == 144017, "The record must remain owned by the destination dataset");
        require(record.tid == 200001, "The player's current Sokker club TID must be preserved");

        Jugador clubless = new Jugador(Integer.valueOf(123457), "Clubless", Integer.valueOf(20),
                Integer.valueOf(100000), Integer.valueOf(0), owner);
        record = TeamPlayerRecord.fromEntity(clunless, 144017, true);
        require(record.datasetTid == 144017, "A clubless historical player must remain in its former dataset");
        require(record.tid == 0, "An explicitly unknown current club TID must be preserved");

        boolean rejected = false;
        try {
            TeamPlayerRecord.fromEntity(clunless, 144017, false);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        require(rejected, "Unknown club TID must not be accepted for an ordinary current roster");

        Jugador missingTid = new Jugador(Integer.valueOf(123458), "Missing TID", Integer.valueOf(20),
                Integer.valueOf(100000), null, owner);
        rejected = false;
        try {
            TeamPlayerRecord.fromEntity(missingTid, 144017, true);
        } catch (IllegalArgumentException expected) {
            rejected = true;
        }
        require(rejected, "A missing TID must not be silently converted to zero");

        Jugador ownerlessSelectionPlayer = new Jugador(Integer.valueOf(123459), "NTDB Player",
                Integer.valueOf(20), Integer.valueOf(100000), Integer.valueOf(0), null);
        record = TeamPlayerRecord.fromEntity(ownerlessSelectionPlayer, 10, true);
        require(record.datasetTid == 10, "An ownerless player must remain in its national selection dataset");
        require(record.tid == 0, "An ownerless NTDB player must preserve an unknown club TID");

        record = TeamPlayerRecord.fromEntity(ownerlessSelectionPlayer, 144017, true);
        require(record.datasetTid == 144017, "A player without an Asistente account must also be valid in a club dataset");
        require(record.tid == 0, "The player's Sokker club TID must be preserved independently of account context");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
