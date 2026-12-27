import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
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
            player.setGrupoId(Integer.valueOf(6)); // OTRA is the default for players without a demarcation.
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
            owner.setCompact_tables(true);
            UsuarioBO.grabar_usuario(owner);
            Usuario reloadedOwner = UsuarioBO.leer_usuario("transfer-test", false);
            require(reloadedOwner != null && reloadedOwner.isCompact_tables(),
                    "The compact roster preference was lost during UsuarioBO persistence round-trip");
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
            relationalPlayer.setGrupoId(Integer.valueOf(2));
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
            relationalRecords.put(Integer.valueOf(130), TeamPlayerRecord.fromEntity(relationalPlayer, 457));
            dao.saveRelational(457, "PLAYER", relationalRecords);

            TeamPlayerRecord summaryRecord = dao.loadRelationalSummary(457, "PLAYER").get(Integer.valueOf(130));
            TeamPlayerRecord fullRecord = dao.loadRelational(457, "PLAYER").get(Integer.valueOf(130));
            require(summaryRecord != null && summaryRecord.snapshots.size() == 2,
                    "Roster summary must load only the current and previous weekly snapshots");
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
                            && relationalSummary.get(0).getOriginal() != null
                            && Integer.valueOf(1187).equals(relationalSummary.get(0).getOriginal().getJornada())
                            && relationalSummary.get(0).getOriginal().getOriginal() == null,
                    "Main roster summary must hydrate only the current and previous weekly snapshots");
            Jugador relationalSingle = AsistenteBO.leer_jugador(
                    Integer.valueOf(457), "Relational Club", false, relationalOwner, Integer.valueOf(130));
            require(relationalSingle != null
                            && Integer.valueOf(1187).equals(relationalSingle.getOriginal().getJornada())
                            && Integer.valueOf(1174).equals(relationalSingle.getOriginal().getOriginal().getJornada()),
                    "Single-player endpoint did not hydrate the typed snapshot chain");
            require(dao.loadRelational(457, "PLAYER").equals(relationalRecords),
                    "Player reads modified the normalized source records");

            // The player-table projection joins only the linked junior's
            // regression summary. The graph endpoint then loads that one full
            // junior history on demand.
            Usuario juniorOwner = new Usuario(Integer.valueOf(900), "Junior Talent Club");
            juniorOwner.setLogin("junior-talent-club");
            juniorOwner.setDef_tid(Integer.valueOf(900));
            juniorOwner.setEquipo("Junior Talent Club");
            juniorOwner.setJornada(Integer.valueOf(1200));
            juniorOwner.setIntentos_fallidos(Integer.valueOf(0));
            UsuarioBO.grabar_usuario(juniorOwner);
            Jugador promoted = new Jugador(Integer.valueOf(131), "Junior Talent Test",
                    Integer.valueOf(20), Integer.valueOf(1000), Integer.valueOf(900), juniorOwner);
            promoted.setJornada(Integer.valueOf(1200));
            promoted.setPais(Integer.valueOf(1));
            promoted.setFecha(new java.util.Date(1700000000000L));
            promoted.setGrupoId(Integer.valueOf(6)); // OTRA is the default for an unclassified player.
            AsistenteBO.grabar_jugadores(java.util.Collections.singletonList(promoted), 900, 1200, false);

            Juvenil junior = new Juvenil(501);
            junior.setTid(Integer.valueOf(900));
            junior.setUsuario(juniorOwner);
            junior.setNombre("Junior Talent Test");
            junior.setJornada(Integer.valueOf(1200));
            junior.setEdad(Integer.valueOf(16));
            junior.setNivel(6);
            junior.setSemanas(0);
            junior.setJugador_campo(true);
            Juvenil junior1199 = new Juvenil(501);
            junior1199.setTid(Integer.valueOf(900));
            junior1199.setUsuario(juniorOwner);
            junior1199.setNombre("Junior Talent Test");
            junior1199.setJornada(Integer.valueOf(1199));
            junior1199.setEdad(Integer.valueOf(16));
            junior1199.setNivel(5);
            junior1199.setSemanas(0);
            junior1199.setJugador_campo(true);
            Juvenil junior1198 = new Juvenil(501);
            junior1198.setTid(Integer.valueOf(900));
            junior1198.setUsuario(juniorOwner);
            junior1198.setNombre("Junior Talent Test");
            junior1198.setJornada(Integer.valueOf(1198));
            junior1198.setEdad(Integer.valueOf(16));
            junior1198.setNivel(4);
            junior1198.setSemanas(0);
            junior1198.setJugador_campo(true);
            Juvenil junior1197 = new Juvenil(501);
            junior1197.setTid(Integer.valueOf(900));
            junior1197.setUsuario(juniorOwner);
            junior1197.setNombre("Junior Talent Test");
            junior1197.setJornada(Integer.valueOf(1197));
            junior1197.setEdad(Integer.valueOf(16));
            junior1197.setNivel(4);
            junior1197.setSemanas(0);
            junior1197.setJugador_campo(true);
            Juvenil junior1196 = new Juvenil(501);
            junior1196.setTid(Integer.valueOf(900));
            junior1196.setUsuario(juniorOwner);
            junior1196.setNombre("Junior Talent Test");
            junior1196.setJornada(Integer.valueOf(1196));
            junior1196.setEdad(Integer.valueOf(16));
            junior1196.setNivel(3);
            junior1196.setSemanas(0);
            junior1196.setJugador_campo(true);
            junior.setOriginal(junior1199);
            junior1199.setOriginal(junior1198);
            junior1198.setOriginal(junior1197);
            junior1197.setOriginal(junior1196);
            AsistenteBO.grabar_juveniles(java.util.Collections.singletonList(junior), 900, 1200, true);
            TeamPlayerRecord persistedJunior = dao.loadRelational(900, "JUVENILE_HISTORY").get(Integer.valueOf(501));
            require(persistedJunior != null && persistedJunior.assistantGroupId == null,
                    "Juvenile persistence should preserve a null assistant group");

            TeamPlayerRecord joinedJunior = dao.loadRelationalSummary(900, "PLAYER", true)
                    .get(Integer.valueOf(131));
            require(joinedJunior != null && Integer.valueOf(501).equals(joinedJunior.linkedJuniorPid)
                            && Integer.valueOf(1196).equals(joinedJunior.linkedJuniorFirstRound)
                            && Integer.valueOf(1200).equals(joinedJunior.linkedJuniorLastRound)
                            && joinedJunior.linkedJuniorTalentSlope != null,
                    "Player summary JOIN did not return the linked junior's aggregate talent data");
            List<Jugador> juniorRosterSummary =
                    AsistenteBO.leer_jugadores_resumen(900, "Junior Talent Club", false, juniorOwner);
            Juvenil juniorSummary = juniorRosterSummary.get(0).getJuvenil();
            require(juniorSummary != null && Integer.valueOf(501).equals(juniorSummary.getPid())
                            && juniorSummary.getTalento() != null && juniorSummary.getNum_jornadas() == 5
                            && juniorSummary.getOriginal() != null
                            && juniorSummary.getOriginal().getOriginal() == null,
                    "Player table hydrated the full junior history instead of a lightweight talent summary");
            Juvenil juniorGraph = AsistenteBO.leer_juvenil(900, true, juniorOwner, 501);
            require(juniorGraph != null && juniorGraph.getNum_jornadas() == 5
                            && juniorGraph.getOriginal() != null
                            && juniorGraph.getOriginal().getOriginal() != null
                            && juniorGraph.getOriginal().getOriginal().getOriginal() != null,
                    "On-demand junior graph read did not load the selected junior's full history");
            juniorGraph.calcular_niveles();
            require(juniorGraph.getTalento() != null
                            && Math.abs(juniorGraph.getTalento().doubleValue()
                                    - juniorSummary.getTalento().doubleValue()) < 0.01D,
                    "Joined junior talent differs from the full-history regression calculation");

            // Definitive team deletion must also remove its ownership provenance.
            dao.deleteTeam(456);
            dao.deleteTeam(457);
            dao.deleteTeam(900);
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
