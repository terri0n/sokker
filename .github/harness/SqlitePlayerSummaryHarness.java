import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

public final class SqlitePlayerSummaryHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sokker-player-summary-");
        Path factorxRoot = Files.createTempDirectory("sokker-player-summary-factorx-");
        try {
            SqlitePersistence.initialize(root.toFile(), factorxRoot.toFile());
            SqliteDatabase database = new SqliteDatabase(root.resolve("asistente.db").toFile());
            database.initialize();
            TeamPlayerDAO dao = new TeamPlayerDAO(database);
            StringBuilder serialized = new StringBuilder();
            for (int i = 0; i < 140; i++) {
                if (i > 0) serialized.append(',');
                serialized.append("field").append(i);
            }
            Map<Integer, String> records = new LinkedHashMap<Integer, String>();
            records.put(123, serialized.toString());
            Map<Integer, Integer> transferRounds = new LinkedHashMap<Integer, Integer>();
            transferRounds.put(Integer.valueOf(123), Integer.valueOf(87));
            dao.save(456, "PLAYER", 0, records, transferRounds);
            require(Integer.valueOf(87).equals(dao.loadTransferRound(456, 123)),
                    "Transfer boundary was not persisted with the player snapshot");
            require(Integer.valueOf(87).equals(dao.loadTransferRounds(456).get(Integer.valueOf(123))),
                    "Team transfer boundary lookup returned incomplete metadata");

            Map<Integer, String> summary = dao.loadSummary(456, "PLAYER", 0);
            require(summary.size() == 1, "Summary did not return the player");
            String[] fields = summary.get(123).split(",", -1);
            require(fields.length == 78, "Summary should be capped at 78 fields, got " + fields.length);
            require("field0".equals(fields[0]) && "field77".equals(fields[77]),
                    "Summary did not preserve the serialized field prefix");

            Map<Integer, String> complete = dao.load(456, "PLAYER", 0);
            require(serialized.toString().equals(complete.get(123)),
                    "Summary read modified or truncated the stored player record");

            // Routine UI edits do not pass transfer metadata; they must not erase it.
            dao.save(456, "PLAYER", 0, records);
            require(Integer.valueOf(87).equals(dao.loadTransferRound(456, 123)),
                    "A normal player save erased the separately persisted transfer boundary");

            transferRounds.put(Integer.valueOf(123), Integer.valueOf(88));
            dao.save(456, "PLAYER", 0, records, transferRounds);
            require(Integer.valueOf(88).equals(dao.loadTransferRound(456, 123)),
                    "A corrected transfer boundary did not replace the previous value");
            require(dao.loadTransferRound(456, 0) == null,
                    "Synthetic PID zero must not have transfer provenance");

            // Current roster refreshes retain known provenance for players still
            // present, but must remove it when a player leaves the destination club.
            Map<Integer, String> secondPlayer = new LinkedHashMap<Integer, String>();
            secondPlayer.put(Integer.valueOf(123), serialized.toString());
            secondPlayer.put(Integer.valueOf(124), "second-player");
            Map<Integer, Integer> bothTransferRounds = new LinkedHashMap<Integer, Integer>();
            bothTransferRounds.put(Integer.valueOf(123), Integer.valueOf(88));
            bothTransferRounds.put(Integer.valueOf(124), Integer.valueOf(89));
            dao.save(456, "PLAYER", 0, secondPlayer, bothTransferRounds);
            dao.save(456, "PLAYER", 0, secondPlayer);
            require(Integer.valueOf(88).equals(dao.loadTransferRound(456, 123))
                            && Integer.valueOf(89).equals(dao.loadTransferRound(456, 124)),
                    "Refreshing a roster erased provenance for a current player with unresolved lookup");

            Map<Integer, String> afterDeparture = new LinkedHashMap<Integer, String>();
            afterDeparture.put(Integer.valueOf(124), "second-player");
            dao.save(456, "PLAYER", 0, afterDeparture);
            require(dao.loadTransferRound(456, 123) == null,
                    "A departed player left stale transfer provenance in the destination team");
            require(Integer.valueOf(89).equals(dao.loadTransferRound(456, 124)),
                    "Removing a departed player erased provenance for a remaining player");

            // Exercise the application read/write path, not just the DAO.
            Usuario owner = new Usuario(Integer.valueOf(456), "Transfer Club");
            owner.setLogin("transfer-test");
            owner.setDef_tid(Integer.valueOf(456));
            owner.setEquipo("Transfer Club");
            Jugador player = new Jugador(Integer.valueOf(124), "Transfer Test", Integer.valueOf(20),
                    Integer.valueOf(100), Integer.valueOf(456), owner);
            player.setJornada(Integer.valueOf(88));
            player.setPais(Integer.valueOf(1));
            player.setFecha(new java.util.Date());
            player.setJornada_traspaso(Integer.valueOf(87));
            AsistenteBO.grabar_jugadores(java.util.Collections.singletonList(player), 456, 88, false);
            Jugador restored = AsistenteBO.leer_jugador(Integer.valueOf(456), null, false, owner, Integer.valueOf(124));
            require(restored != null && Integer.valueOf(87).equals(restored.getJornada_traspaso()),
                    "AsistenteBO did not restore the separately persisted transfer boundary");

            // Definitive team deletion must also remove its ownership provenance.
            dao.deleteTeam(456);
            require(dao.loadTransferRound(456, 123) == null
                            && dao.loadTransferRound(456, 124) == null,
                    "Deleting team data left orphaned transfer provenance");
            System.out.println("SqlitePlayerSummaryHarness: OK");
        } finally {
            SqlitePersistence.shutdown();
            // The temporary database is isolated and removed with the runner workspace.
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
