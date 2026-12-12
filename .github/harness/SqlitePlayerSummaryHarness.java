import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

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
            restored.setJornada(Integer.valueOf(89));
            require(restored.getUsuario_jornada() == restored.getUsuario2(),
                    "A pre-transfer snapshot did not resolve to the rehydrated former-club account");
            restored.setJornada(Integer.valueOf(90));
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
            afterFormerClubRevocation.setJornada(Integer.valueOf(89));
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

            // Legacy-only installations are backfilled on the first full player read.
            Usuario legacyOwner = new Usuario(Integer.valueOf(457), "Legacy Club");
            legacyOwner.setLogin("legacy-club");
            legacyOwner.setDef_tid(Integer.valueOf(457));
            Jugador legacyPlayer = new Jugador(Integer.valueOf(130), "Legacy Backfill",
                    Integer.valueOf(19), Integer.valueOf(900), Integer.valueOf(457), legacyOwner);
            legacyPlayer.setJornada(Integer.valueOf(1200));
            legacyPlayer.setPais(Integer.valueOf(1));
            legacyPlayer.setFecha(new java.util.Date(1700000000000L));
            legacyPlayer.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            legacyPlayer.setDemarcacion_entrenamiento(Jugador.DEMARCACION.MID);
            legacyPlayer.setCondicion(Integer.valueOf(12));
            legacyPlayer.setRapidez(Integer.valueOf(13));
            legacyPlayer.setTecnica(Integer.valueOf(14));
            legacyPlayer.setPases(Integer.valueOf(15));
            legacyPlayer.setPorteria(Integer.valueOf(2));
            legacyPlayer.setDefensa(Integer.valueOf(11));
            legacyPlayer.setCreacion(Integer.valueOf(10));
            legacyPlayer.setAnotacion(Integer.valueOf(9));
            Jugador legacyPrevious = new Jugador(Integer.valueOf(130), "Legacy Backfill",
                    Integer.valueOf(18), Integer.valueOf(800), Integer.valueOf(457), legacyOwner);
            legacyPrevious.setJornada(Integer.valueOf(1187));
            legacyPrevious.setPais(Integer.valueOf(1));
            legacyPrevious.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            legacyPrevious.setCondicion(Integer.valueOf(11));
            legacyPlayer.setOriginal(legacyPrevious);
            Map<Integer, String> legacyOnly = new LinkedHashMap<Integer, String>();
            legacyOnly.put(Integer.valueOf(130), legacyPlayer.serializar(true));
            dao.save(457, "PLAYER", 0, legacyOnly);
            require(dao.loadRelational(457, "PLAYER").isEmpty(),
                    "Legacy-only test data unexpectedly had typed rows before backfill");
            List<Jugador> backfilled = AsistenteBO.leer_jugadores(457, "Legacy Club", false, legacyOwner);
            require(backfilled.size() == 1
                            && Integer.valueOf(1187).equals(backfilled.get(0).getOriginal().getJornada()),
                    "Legacy player read did not preserve its original snapshot chain");
            require(dao.loadRelational(457, "PLAYER").containsKey(Integer.valueOf(130)),
                    "Full player read did not backfill normalized rows");
            List<Jugador> typedSummary = AsistenteBO.leer_jugadores_resumen(
                    457, "Legacy Club", false, legacyOwner);
            require(typedSummary.size() == 1
                            && Integer.valueOf(1200).equals(typedSummary.get(0).getJornada())
                            && Integer.valueOf(1187).equals(typedSummary.get(0).getOriginal().getJornada()),
                    "Main roster summary did not hydrate from normalized player rows");

            Jugador singleTyped = AsistenteBO.leer_jugador(
                    Integer.valueOf(457), "Legacy Club", false, legacyOwner, Integer.valueOf(130));
            require(singleTyped != null && Integer.valueOf(1187).equals(singleTyped.getOriginal().getJornada()),
                    "Single-player endpoint did not hydrate the typed snapshot chain");

            Jugador singleLegacy = new Jugador(Integer.valueOf(131),
                    java.util.Arrays.asList(legacyPlayer.serializar(true).split(",", -1)),
                    true, null, null, legacyOwner, null, null);
            singleLegacy.setTid(Integer.valueOf(457));
            singleLegacy.setJornada(Integer.valueOf(1201));
            Map<Integer, String> oneLegacyRow = new LinkedHashMap<Integer, String>();
            oneLegacyRow.put(Integer.valueOf(131), singleLegacy.serializar(true));
            dao.save(457, "PLAYER", 0, oneLegacyRow);
            Jugador backfilledSingle = AsistenteBO.leer_jugador(
                    Integer.valueOf(457), "Legacy Club", false, legacyOwner, Integer.valueOf(131));
            Map<Integer, TeamPlayerRecord> typedAfterSingleBackfill = dao.loadRelational(457, "PLAYER");
            require(backfilledSingle != null && Integer.valueOf(1201).equals(backfilledSingle.getJornada())
                            && typedAfterSingleBackfill.containsKey(Integer.valueOf(130))
                            && typedAfterSingleBackfill.containsKey(Integer.valueOf(131)),
                    "Single-player legacy fallback did not backfill without deleting other typed players");

            // Definitive team deletion must also remove its ownership provenance.
            dao.deleteTeam(456);
            dao.deleteTeam(457);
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
