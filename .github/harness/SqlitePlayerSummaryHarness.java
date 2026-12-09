import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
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
            player.setForma(Integer.valueOf(10));
            for (com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO skill
                    : com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.values()) {
                player.setValor_habilidad(10, skill);
            }
            // This is a later arrival episode for the same PID, not a
            // correction of the previous episode's transfer boundary.
            player.setJornada_traspaso(Integer.valueOf(90));

            // Persist the former club as a real account, including its own
            // training configuration and sharing preference. The player header
            // stores only its login; reading the player must rehydrate that account.
            Usuario formerOwner = new Usuario(Integer.valueOf(303), "Former Club");
            formerOwner.setLogin("former-club-test");
            formerOwner.setTid(Integer.valueOf(303));
            formerOwner.setDef_tid(Integer.valueOf(303));
            formerOwner.setJornada(Integer.valueOf(86));
            formerOwner.setIntentos_fallidos(Integer.valueOf(0));
            formerOwner.setCompartir_entrenamiento_traspasados(true);
            formerOwner.getTipo_entrenamiento(0).put(Integer.valueOf(86),
                    com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Pases);
            UsuarioBO.grabar_usuario(formerOwner);
            owner.setJornada(Integer.valueOf(88));
            owner.setIntentos_fallidos(Integer.valueOf(0));
            owner.setCompartir_entrenamiento_traspasados(true);
            UsuarioBO.grabar_usuario(owner);
            player.setUsuario2(formerOwner);

            AsistenteBO.grabar_jugadores(java.util.Collections.singletonList(player), 456, 88, false);
            Jugador restored = AsistenteBO.leer_jugador(Integer.valueOf(456), null, false, owner, Integer.valueOf(124));
            require(restored != null && Integer.valueOf(90).equals(restored.getJornada_traspaso()),
                    "AsistenteBO did not restore the separately persisted transfer boundary");
            require(restored.getUsuario2() != null
                            && "former-club-test".equals(restored.getUsuario2().getLogin())
                            && Integer.valueOf(303).equals(restored.getUsuario2().getTid()),
                    "Reading a transferred player did not rehydrate the former-club account");
            require(restored.getUsuario2().isCompartir_entrenamiento_traspasados(),
                    "Reading a transferred player did not restore the former club's sharing preference");
            require(com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Pases
                            == restored.getUsuario2().getTipo_entrenamiento(0).get(Integer.valueOf(86)),
                    "Reading a transferred player did not restore the former club's own training setup");
            restored.setJornada(Integer.valueOf(86));
            require(restored.getUsuario_jornada() == restored.getUsuario2(),
                    "A pre-transfer snapshot did not resolve to the rehydrated former-club account");
            restored.setJornada(Integer.valueOf(87));
            require(restored.getUsuario_jornada() == owner,
                    "The transfer boundary snapshot did not resolve to the destination account");

            // Revoking the former club's consent must be visible on the next
            // player read, without requiring a restart or a roster rewrite.
            formerOwner.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(formerOwner);
            Jugador afterFormerClubRevocation = AsistenteBO.leer_jugador(
                    Integer.valueOf(456), null, false, owner, Integer.valueOf(124));
            require(afterFormerClubRevocation != null
                            && afterFormerClubRevocation.getUsuario2() != null
                            && !afterFormerClubRevocation.getUsuario2().isCompartir_entrenamiento_traspasados(),
                    "A former-club consent revocation was not reloaded from SQLite");
            afterFormerClubRevocation.setJornada(Integer.valueOf(86));
            require(afterFormerClubRevocation.getUsuario_jornada() == owner,
                    "A revoked former-club consent still exposed its training");

            // Restoring consent should also take effect on the next read.
            formerOwner.setCompartir_entrenamiento_traspasados(true);
            UsuarioBO.grabar_usuario(formerOwner);
            Jugador afterFormerClubReenable = AsistenteBO.leer_jugador(
                    Integer.valueOf(456), null, false, owner, Integer.valueOf(124));
            afterFormerClubReenable.setJornada(Integer.valueOf(86));
            require(afterFormerClubReenable.getUsuario_jornada() == afterFormerClubReenable.getUsuario2(),
                    "Re-enabled former-club consent was not applied on the next player read");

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
