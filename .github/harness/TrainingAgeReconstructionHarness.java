import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Regression for effective historical training ages without changing stored snapshot ages. */
public final class TrainingAgeReconstructionHarness {
    private TrainingAgeReconstructionHarness() {}

    public static void main(String[] args) {
        Jugador current = player(1222, 19);
        Jugador parent = current;
        for (int week = 1221; week >= 1218; week--) {
            Jugador previous = player(week, 19);
            parent.setOriginal(previous);
            parent = previous;
        }

        TeamPlayerRecord stored = TeamPlayerRecord.fromEntity(current, 39478, false);
        require(stored.snapshots.size() == 5, "All five source snapshots must be retained");

        Jugador loaded = stored.toEntity(null, null);
        require(loaded.getEdad() == 19, "The current player age must remain unchanged");
        require(loaded.getEdadEntrenamiento() == 18,
                "The last completed training week must use the pre-birthday age");
        require(loaded.getMin_edad() == 18,
                "Historical snapshots must use their effective training age when grouping rows");

        for (Jugador snapshot = loaded.getOriginal(); snapshot != null; snapshot = snapshot.getOriginal()) {
            require(snapshot.getEdad() == 18,
                    "Historical training age must be reconstructed from the current snapshot");
            require(snapshot.getEdadPersistida() == 19,
                    "The original SQLite age must remain available for persistence");
        }

        TeamPlayerRecord roundTrip = TeamPlayerRecord.fromEntity(loaded, 39478, false);
        require(roundTrip.snapshots.size() == 5, "Round-trip must retain every snapshot");
        for (TeamPlayerRecord.Snapshot snapshot : roundTrip.snapshots) {
            require(snapshot.age.intValue() == 19,
                    "Read/modify/write must preserve every original stored age");
        }

        Jugador legacy = player(975, 19);
        Jugador legacyPrevious = player(974, 19);
        legacy.setOriginal(legacyPrevious);
        Jugador legacyLoaded = TeamPlayerRecord.fromEntity(legacy, 39478, false).toEntity(null, null);
        require(legacyLoaded.getOriginal().getEdad() == 19,
                "Legacy-calendar snapshots must not be normalized by the modern age rule");
    }

    private static Jugador player(int week, int age) {
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(40158757));
        player.setTid(Integer.valueOf(39478));
        player.setNombre("Age boundary regression");
        player.setJornada(Integer.valueOf(week));
        player.setEdad(Integer.valueOf(age));
        return player;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
