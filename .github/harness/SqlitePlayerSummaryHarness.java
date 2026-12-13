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
            Map<Integer, Usuario> sellerAccountsByTid =
                    UsuarioBO.leer_usuarios_por_tid(java.util.Collections.singleton(Integer.valueOf(303)));
            require(sellerAccountsByTid.get(Integer.valueOf(303)) != null
                            && "former-club-test".equals(sellerAccountsByTid.get(Integer.valueOf(303)).getLogin()),
                    "Targeted seller-account lookup did not resolve the requested club TID");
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
            List<Jugador> transferredSummary =
                    AsistenteBO.leer_jugadores_resumen(456, null, false, owner);
            require(transferredSummary.size() == 1
                            && transferredSummary.get(0).getUsuario2() == null
                            && transferredSummary.get(0).getJornada_traspaso() == null,
                    "Main roster summary unexpectedly hydrated former-club transfer data");
            require(restored.getUsuario2() != null
                            && "former-club-test".equals(restored.getUsuario2().getLogin()),
                    "Expanding the player no longer resolves the former-club account");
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

            // Typed relational records are the only runtime source for full,
            // summary and individual-player reads. No lazy serialized backfill exists.
            Usuario relationalOwner = new Usuario(Integer.valueOf(457), "Relational Club");
            relationalOwner.setLogin("relational-club");
            relationalOwner.setDef_tid(Integer.valueOf(457));
            relationalOwner.setEquipo("Relational Club");
            relationalOwner.setJornada(Integer.valueOf(1200));
            relationalOwner.setIntentos_fallidos(Integer.valueOf(0));
            UsuarioBO.grabar_usuario(relationalOwner);
            Jugador relationalPlayer = new Jugador(Integer.valueOf(130), "Relational Player",
                    Integer.valueOf(19), Integer.valueOf(900), Integer.valueOf(457), relationalOwner);
            relationalPlayer.setJornada(Integer.valueOf(1200));
            relationalPlayer.setPais(Integer.valueOf(1));
            relationalPlayer.setFecha(new java.util.Date(1700000000000L));
            relationalPlayer.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            relationalPlayer.setDemarcacion_entrenamiento(Jugador.DEMARCACION.MID);
            relationalPlayer.setCondicion(Integer.valueOf(12));
            relationalPlayer.setRapidez(Integer.valueOf(13));
            relationalPlayer.setTecnica(Integer.valueOf(14));
            relationalPlayer.setPases(Integer.valueOf(15));
            relationalPlayer.setPorteria(Integer.valueOf(2));
            relationalPlayer.setDefensa(Integer.valueOf(11));
            relationalPlayer.setCreacion(Integer.valueOf(10));
            relationalPlayer.setAnotacion(Integer.valueOf(9));
            Jugador relationalPrevious = new Jugador(Integer.valueOf(130), "Relational Player",
                    Integer.valueOf(18), Integer.valueOf(800), Integer.valueOf(457), relationalOwner);
            relationalPrevious.setJornada(Integer.valueOf(1187));
            relationalPrevious.setPais(Integer.valueOf(1));
            relationalPrevious.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            relationalPrevious.setCondicion(Integer.valueOf(11));
            Jugador relationalOlder = new Jugador(Integer.valueOf(130), "Relational Player",
                    Integer.valueOf(17), Integer.valueOf(700), Integer.valueOf(457), relationalOwner);
            relationalOlder.setJornada(Integer.valueOf(1174));
            relationalOlder.setPais(Integer.valueOf(1));
            relationalOlder.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            relationalOlder.setCondicion(Integer.valueOf(10));
            relationalPrevious.setOriginal(relationalOlder);
            relationalPlayer.setOriginal(relationalPrevious);
            Map<Integer, TeamPlayerRecord> relationalRecords = new LinkedHashMap<Integer, TeamPlayerRecord>();
            relationalRecords.put(Integer.valueOf(130), TeamPlayerRecord.fromEntity(relationalPlayer));
            dao.saveRelational(457, "PLAYER", relationalRecords);

            TeamPlayerRecord summaryRecord = dao.loadRelationalSummary(457, "PLAYER").get(Integer.valueOf(130));
            TeamPlayerRecord fullRecord = dao.loadRelational(457, "PLAYER").get(Integer.valueOf(130));
            require(summaryRecord != null && summaryRecord.snapshots.size() == 2,
                    "Summary DAO read more than the current and previous snapshots");
            require(fullRecord != null && fullRecord.snapshots.size() == 3,
                    "Full DAO read lost older player snapshots");

            List<Jugador> fullRelationalRoster =
                    AsistenteBO.leer_jugadores(457, "Relational Club", false, relationalOwner);
            require(fullRelationalRoster.size() == 1
                            && Integer.valueOf(1187).equals(fullRelationalRoster.get(0).getOriginal().getJornada())
                            && Integer.valueOf(1174).equals(fullRelationalRoster.get(0).getOriginal().getOriginal().getJornada()),
                    "Full roster read did not hydrate the relational snapshot chain");
            List<Jugador> relationalSummary =
                    AsistenteBO.leer_jugadores_resumen(457, "Relational Club", false, relationalOwner);
            require(relationalSummary.size() == 1
                            && Integer.valueOf(1200).equals(relationalSummary.get(0).getJornada())
                            && Integer.valueOf(1187).equals(relationalSummary.get(0).getOriginal().getJornada()),
                    "Main roster summary did not hydrate from normalized player rows");
            Jugador relationalSingle = AsistenteBO.leer_jugador(
                    Integer.valueOf(457), "Relational Club", false, relationalOwner, Integer.valueOf(130));
            require(relationalSingle != null
                            && Integer.valueOf(1187).equals(relationalSingle.getOriginal().getJornada())
                            && Integer.valueOf(1174).equals(relationalSingle.getOriginal().getOriginal().getJornada()),
                    "Single-player endpoint did not hydrate the typed snapshot chain");
            require(dao.loadRelational(457, "PLAYER").equals(relationalRecords),
                    "Player reads modified the normalized source records");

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
