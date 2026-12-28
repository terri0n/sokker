package com.formulamanager.sokker.dao;

import java.io.File;
import java.sql.Connection;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.List;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/**
 * Exercises former-club history through the real user and team SQLite DAOs
 * and the public player-reading entry point.
 */
public final class FormerClubHistoryPersistenceHarness {
    private static final int PID = 40426869;
    private static final int INVALID_PID = 40426870;
    private static final int DESTINATION_TID = 5588;
    private static final int SELLER_TID = 5661;
    private static final int OLDER_SELLER_TID = 5000;
    private static final int RETURN_PID = 40426871;
    private static final int NO_TRAINING_PID = 40426872;
    private static final int THIRD_CLUB_TID = 7000;

    public static void main(String[] args) throws Exception {
        File assistantRoot = Files.createTempDirectory("sa-former-history-").toFile();
        File factorxRoot = Files.createTempDirectory("sa-former-factorx-").toFile();
        try {
            SqlitePersistence.initialize(assistantRoot, factorxRoot);
            File databaseFile = SqlitePersistence.getAsistenteDatabaseFile();
            SqliteDatabase database = new SqliteDatabase(databaseFile, true);
            TeamPlayerDAO dao = new TeamPlayerDAO(database);

            Usuario destinationUser = user(DESTINATION_TID, "destination", "Destination");
            Usuario sellerUser = user(SELLER_TID, "seller", "Seller");
            Usuario olderSellerUser = user(OLDER_SELLER_TID, "older-seller", "Older Seller");
            UsuarioBO.grabar_usuario(destinationUser);
            UsuarioBO.grabar_usuario(sellerUser);
            UsuarioBO.grabar_usuario(olderSellerUser);

            Jugador sellerRoot = player(sellerUser, 1220);
            Jugador sellerPreviousWeek = player(sellerUser, 1215);
            sellerRoot.setOriginal(sellerPreviousWeek);
            sellerRoot.setUsuario2(olderSellerUser);
            sellerRoot.setJornada_traspaso(Integer.valueOf(1210));
            Map<Integer, TeamPlayerRecord> sellerHistory =
                    Collections.singletonMap(Integer.valueOf(PID), TeamPlayerRecord.fromEntity(sellerRoot, SELLER_TID));
            dao.saveRelational(SELLER_TID, "PLAYER_HISTORY", sellerHistory);

            Jugador olderSellerRoot = player(olderSellerUser, 1209);
            Jugador olderSellerPreviousWeek = player(olderSellerUser, 1208);
            olderSellerRoot.setOriginal(olderSellerPreviousWeek);
            Map<Integer, TeamPlayerRecord> olderSellerHistory =
                    Collections.singletonMap(Integer.valueOf(PID), TeamPlayerRecord.fromEntity(olderSellerRoot, OLDER_SELLER_TID));
            dao.saveRelational(OLDER_SELLER_TID, "PLAYER_HISTORY", olderSellerHistory);
            Map<Integer, Integer> sellerEntryRounds =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(1210));
            Map<Integer, Integer> olderSellerTids =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(OLDER_SELLER_TID));
            try (Connection connection = database.openConnection()) {
                connection.setAutoCommit(false);
                dao.saveTransferProvenanceWithinTransaction(connection, SELLER_TID,
                        sellerEntryRounds, olderSellerTids, true);
                connection.commit();
            }

            Jugador destinationRoot = player(destinationUser, 1222);
            destinationRoot.setUsuario2(sellerUser);
            destinationRoot.setJornada_traspaso(Integer.valueOf(1221));
            destinationRoot.setOriginal(player(destinationUser, 1221));
            Jugador malformedTransfer = player(destinationUser, 1222, INVALID_PID);
            malformedTransfer.setUsuario2(sellerUser);
            Usuario testTrainingUser = new Usuario("prueba/destination", destinationUser);
            testTrainingUser.getTipo_entrenamiento(0).put(Integer.valueOf(1221), TIPO_ENTRENAMIENTO.Condicion);
            destinationUser.getTipo_entrenamiento(0).put(Integer.valueOf(1221), TIPO_ENTRENAMIENTO.Rapidez);
            UsuarioBO.grabar_usuario(destinationUser);
            UsuarioBO.grabar_usuario(testTrainingUser);
            // Older synthetic-player rows may not carry usuario2_login. The
            // reader must still bind PID 0 to prueba/<dataset TID>, never the
            // main account and never a former-club transfer.
            Jugador testPlayer = player(destinationUser, 1222, 0);

            Map<Integer, TeamPlayerRecord> destinationRecord = new HashMap<Integer, TeamPlayerRecord>();
            destinationRecord.put(Integer.valueOf(PID), TeamPlayerRecord.fromEntity(destinationRoot, DESTINATION_TID));
            destinationRecord.put(Integer.valueOf(INVALID_PID), TeamPlayerRecord.fromEntity(malformedTransfer, DESTINATION_TID));
            destinationRecord.put(Integer.valueOf(0), TeamPlayerRecord.fromEntity(testPlayer, DESTINATION_TID));
            Map<Integer, Integer> transferRounds =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(1221));
            Map<Integer, Integer> sellerTids =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(SELLER_TID));
            dao.saveRelationalSnapshot(DESTINATION_TID, "PLAYER", destinationRecord,
                    transferRounds, sellerTids);

            TeamPlayerRecord destinationTransferRecord =
                    dao.loadRelational(DESTINATION_TID, "PLAYER").get(Integer.valueOf(PID));
            require(destinationTransferRecord != null
                    && Integer.valueOf(1221).equals(dao.loadTransferRound(DESTINATION_TID, PID))
                    && Integer.valueOf(SELLER_TID).equals(dao.loadTransferSellerTid(DESTINATION_TID, PID)),
                    "Destination relational player and transfer provenance must be loaded together");
            TeamPlayerDAO.FormerClubPlayerRecord sellerTransferRecord =
                    dao.loadFormerClubPlayerRecord(SELLER_TID, PID);
            require(sellerTransferRecord != null && sellerTransferRecord.getCurrentRecord() == null
                    && sellerTransferRecord.getHistoricalRecord() != null
                    && sellerTransferRecord.getHistoricalRecord().snapshots.size() == 2
                    && Integer.valueOf(1210).equals(sellerTransferRecord.getTransferRound())
                    && Integer.valueOf(OLDER_SELLER_TID).equals(sellerTransferRecord.getSellerTid()),
                    "Seller read must return the typed history chain and its independent incoming provenance");
            TeamPlayerDAO.FormerClubPlayerRecord legacySellerRecord =
                    dao.loadFormerClubPlayerRecord(DESTINATION_TID, INVALID_PID);
            require(legacySellerRecord != null && legacySellerRecord.getCurrentRecord() != null
                    && legacySellerRecord.getTransferRound() == null && legacySellerRecord.getSellerTid() == null,
                    "Legacy snapshots without a provenance row must remain readable with null metadata");

            // PID 0 is synthetic. Its auxiliary training account is resolved
            // from the owning dataset even when older player rows lack usuario2_login.
            Usuario destinationSession = UsuarioBO.leer_usuario("destination", false);
            Jugador loadedTestPlayer = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSession, 0);
            require(loadedTestPlayer != null && loadedTestPlayer.getUsuario2() != null
                            && "prueba/destination".equals(loadedTestPlayer.getUsuario2().getLogin())
                            && loadedTestPlayer.getUsuario_jornada() == loadedTestPlayer.getUsuario2(),
                    "PID 0 must resolve its isolated training account even without persisted usuario2_login");
            require(TIPO_ENTRENAMIENTO.Condicion.equals(
                            loadedTestPlayer.getUsuario_jornada().getTipo_entrenamiento(0).get(Integer.valueOf(1221)))
                            && TIPO_ENTRENAMIENTO.Rapidez.equals(destinationSession.getTipo_entrenamiento(0)
                                    .get(Integer.valueOf(1221))),
                    "PID 0 training settings must round-trip in the isolated account without changing the principal account");
            Jugador summaryTestPlayer = AsistenteBO.leer_jugador_resumen(DESTINATION_TID, "Destination",
                    false, destinationSession, 0);
            require(summaryTestPlayer != null && summaryTestPlayer.getUsuario_jornada() != destinationSession
                            && "prueba/destination".equals(summaryTestPlayer.getUsuario_jornada().getLogin()),
                    "Summary player reads must also retain the isolated test training context");

            Jugador loaded = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSession, PID);
            require(loaded != null, "Destination player was not loaded");
            require(loaded.getOriginal() != null
                    && Integer.valueOf(1221).equals(loaded.getOriginal().getJornada()),
                    "The first destination training week must remain the first snapshot");
            Jugador sellerSnapshot = loaded.getOriginal().getOriginal();
            require(sellerSnapshot != null && Integer.valueOf(1220).equals(sellerSnapshot.getJornada()),
                    "The immediate seller's historical week was not linked");
            require(Integer.valueOf(SELLER_TID).equals(sellerSnapshot.getUsuario_jornada().getTid()),
                    "Immediate former-club training must use the seller's training configuration");
            Jugador sellerPreviousSnapshot = sellerSnapshot.getOriginal();
            require(sellerPreviousSnapshot != null && Integer.valueOf(1215).equals(sellerPreviousSnapshot.getJornada()),
                    "The seller's own historical weeks were not preserved");
            require(Integer.valueOf(SELLER_TID).equals(sellerPreviousSnapshot.getUsuario_jornada().getTid()),
                    "Weeks during the seller's tenure must use the seller's training configuration");
            Jugador olderSellerSnapshot = sellerPreviousSnapshot.getOriginal();
            require(olderSellerSnapshot != null && Integer.valueOf(1209).equals(olderSellerSnapshot.getJornada()),
                    "The previous club's authorized history was not linked recursively");
            require(Integer.valueOf(OLDER_SELLER_TID).equals(olderSellerSnapshot.getUsuario_jornada().getTid()),
                    "Earlier weeks must use the previous seller's training configuration");
            require(olderSellerSnapshot.getOriginal() != null
                    && Integer.valueOf(1208).equals(olderSellerSnapshot.getOriginal().getJornada()),
                    "The previous club's own history chain was truncated");

            // The full roster reader must expose the same authorized history,
            // not only the individual-player expansion endpoint.
            List<Jugador> fullRoster = AsistenteBO.leer_jugadores(DESTINATION_TID,
                    "Destination", false, destinationSession);
            Jugador fullRosterTestPlayer = null;
            for (Jugador candidate : fullRoster)
                if (Integer.valueOf(0).equals(candidate.getPid())) fullRosterTestPlayer = candidate;
            require(fullRosterTestPlayer != null && fullRosterTestPlayer.getUsuario2() != null
                            && "prueba/destination".equals(fullRosterTestPlayer.getUsuario2().getLogin())
                            && fullRosterTestPlayer.getUsuario_jornada() == fullRosterTestPlayer.getUsuario2()
                            && TIPO_ENTRENAMIENTO.Condicion.equals(fullRosterTestPlayer.getUsuario_jornada()
                                    .getTipo_entrenamiento(0).get(Integer.valueOf(1221))),
                    "Full roster loading must restore PID 0's independent training context and settings");
            Jugador fullRosterPlayer = null;
            for (Jugador candidate : fullRoster)
                if (Integer.valueOf(PID).equals(candidate.getPid())) fullRosterPlayer = candidate;
            require(fullRosterPlayer != null && fullRosterPlayer.getOriginal() != null
                            && Integer.valueOf(1221).equals(fullRosterPlayer.getOriginal().getJornada())
                            && fullRosterPlayer.getOriginal().getOriginal() != null
                            && Integer.valueOf(1220).equals(fullRosterPlayer.getOriginal().getOriginal().getJornada()),
                    "Full roster read did not attach consent-authorized former-club history");

            // NONE/PENDING deliberately hide old transfer metadata. The
            // serialized former-owner login must not resurrect that episode
            // or be misreported as a missing transfer boundary.
            dao.markTransferLookupNone(DESTINATION_TID, PID);
            Jugador afterNoneLookup = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSession, PID);
            require(afterNoneLookup.getOriginal() != null
                            && afterNoneLookup.getOriginal().getOriginal() == null,
                    "NONE lookup state exposed stale former-club snapshots");
            dao.clearTransferLookupNone(DESTINATION_TID, PID);
            dao.markTransferLookupPending(DESTINATION_TID, PID, "temporary lookup failure");
            Jugador afterPendingLookup = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSession, PID);
            require(afterPendingLookup.getOriginal() != null
                            && afterPendingLookup.getOriginal().getOriginal() == null,
                    "PENDING lookup state exposed stale former-club snapshots");
            dao.clearTransferLookupPending(DESTINATION_TID, PID);
            require(destinationTransferRecord.equals(
                            dao.loadRelational(DESTINATION_TID, "PLAYER").get(Integer.valueOf(PID))),
                    "Reading shared history must not rewrite the destination player record");
            require(dao.loadRelational(DESTINATION_TID, "PLAYER_HISTORY").isEmpty(),
                    "Former-club snapshots must never be copied into destination history");
            require(sellerHistory.equals(dao.loadRelational(SELLER_TID, "PLAYER_HISTORY")),
                    "Reading shared history must not mutate the seller's persisted record");
            require(olderSellerHistory.equals(dao.loadRelational(OLDER_SELLER_TID, "PLAYER_HISTORY")),
                    "Reading recursive history must not mutate the older seller's persisted record");
            require(Integer.valueOf(1210).equals(dao.loadTransferRound(SELLER_TID, PID))
                    && Integer.valueOf(OLDER_SELLER_TID).equals(dao.loadTransferSellerTid(SELLER_TID, PID)),
                    "The seller's own transfer provenance must remain intact during recursive reads");

            boolean missingTransferBoundaryRejected = false;
            try {
                AsistenteBO.leer_jugador(DESTINATION_TID, "Destination", false,
                        UsuarioBO.leer_usuario("destination", false), INVALID_PID);
            } catch (java.io.IOException expected) {
                missingTransferBoundaryRejected = expected.getMessage().contains("carece de jornada de traspaso");
            }
            require(missingTransferBoundaryRejected,
                    "A former-owner link without its transfer boundary must be rejected");

            // Consent is checked independently at each edge in the ownership chain.
            olderSellerUser.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(olderSellerUser);
            Usuario destinationSessionAfterOlderRevocation = UsuarioBO.leer_usuario("destination", false);
            Jugador afterOlderRevocation = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSessionAfterOlderRevocation, PID);
            Jugador remainingSellerSnapshot = afterOlderRevocation.getOriginal().getOriginal();
            require(remainingSellerSnapshot != null
                    && Integer.valueOf(1220).equals(remainingSellerSnapshot.getJornada()),
                    "Revoking the older club must not hide the immediate seller's authorized weeks");
            require(remainingSellerSnapshot.getOriginal() != null
                    && Integer.valueOf(1215).equals(remainingSellerSnapshot.getOriginal().getJornada())
                    && remainingSellerSnapshot.getOriginal().getOriginal() == null,
                    "Revoking the older club must cut the chain at that club's boundary");

            // Revocation at the destination edge must also take effect for an
            // already-open session; do not trust its cached consent flag.
            Usuario staleDestinationSession = UsuarioBO.leer_usuario("destination", false);
            destinationUser.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(destinationUser);
            Jugador afterDestinationRevocation = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, staleDestinationSession, PID);
            require(afterDestinationRevocation.getOriginal().getOriginal() == null,
                    "Revoked destination consent must hide seller history from an already-open session");
            destinationUser.setCompartir_entrenamiento_traspasados(true);
            UsuarioBO.grabar_usuario(destinationUser);

            // Revocation at the immediate seller edge must hide all former-club
            // history on the next read, even if the buyer session was already open.
            sellerUser.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(sellerUser);
            Usuario destinationSessionAfterRevocation = UsuarioBO.leer_usuario("destination", false);
            Jugador afterRevocation = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSessionAfterRevocation, PID);
            require(afterRevocation.getOriginal().getOriginal() == null,
                    "Revoked seller consent must remove all shared seller history from the next read");

            // A -> B -> A -> C. A's first tenure has no incoming provenance;
            // A's second tenure has round 150. Looking up A before round 120
            // must select only its old snapshot, not the later round-200 root.
            destinationUser.setCompartir_entrenamiento_traspasados(true);
            sellerUser.setCompartir_entrenamiento_traspasados(true);
            Usuario thirdClubUser = user(THIRD_CLUB_TID, "third-club", "Third Club");
            UsuarioBO.grabar_usuario(destinationUser);
            UsuarioBO.grabar_usuario(sellerUser);
            UsuarioBO.grabar_usuario(thirdClubUser);

            Jugador firstATenure = player(destinationUser, 200, RETURN_PID);
            firstATenure.setOriginal(player(destinationUser, 100, RETURN_PID));
            firstATenure.setUsuario2(sellerUser);
            firstATenure.setJornada_traspaso(Integer.valueOf(150));
            dao.saveRelational(DESTINATION_TID, "PLAYER_HISTORY",
                    Collections.singletonMap(Integer.valueOf(RETURN_PID), TeamPlayerRecord.fromEntity(firstATenure, DESTINATION_TID)));

            Jugador bTenure = player(sellerUser, 130, RETURN_PID);
            bTenure.setUsuario2(destinationUser);
            bTenure.setJornada_traspaso(Integer.valueOf(120));
            dao.saveRelational(SELLER_TID, "PLAYER_HISTORY",
                    Collections.singletonMap(Integer.valueOf(RETURN_PID), TeamPlayerRecord.fromEntity(bTenure, SELLER_TID)));

            Jugador cTenure = player(thirdClubUser, 260, RETURN_PID);
            cTenure.setUsuario2(destinationUser);
            cTenure.setJornada_traspaso(Integer.valueOf(250));
            cTenure.setOriginal(player(thirdClubUser, 250, RETURN_PID));

            saveProvenance(dao, database, DESTINATION_TID, RETURN_PID, 150, SELLER_TID);
            saveProvenance(dao, database, SELLER_TID, RETURN_PID, 120, DESTINATION_TID);
            Map<Integer, Integer> cTransferRounds =
                    Collections.singletonMap(Integer.valueOf(RETURN_PID), Integer.valueOf(250));
            Map<Integer, Integer> cSellerTids =
                    Collections.singletonMap(Integer.valueOf(RETURN_PID), Integer.valueOf(DESTINATION_TID));
            dao.saveRelationalSnapshot(THIRD_CLUB_TID, "PLAYER",
                    Collections.singletonMap(Integer.valueOf(RETURN_PID), TeamPlayerRecord.fromEntity(cTenure, THIRD_CLUB_TID)),
                    cTransferRounds, cSellerTids);

            TeamPlayerDAO.FormerClubPlayerRecord firstATenureRecord =
                    dao.loadFormerClubPlayerRecord(DESTINATION_TID, RETURN_PID, Integer.valueOf(120));
            require(firstATenureRecord != null && firstATenureRecord.getTransferRound() == null
                    && Integer.valueOf(150).equals(firstATenureRecord.getNextTransferRound()),
                    "The first tenure must be readable before a later return boundary");

            Jugador returnedChain = AsistenteBO.leer_jugador(THIRD_CLUB_TID, "Third Club", false,
                    UsuarioBO.leer_usuario("third-club", false), RETURN_PID);
            Jugador cFirstWeek = returnedChain.getOriginal();
            Jugador aSecondTenure = cFirstWeek == null ? null : cFirstWeek.getOriginal();
            Jugador bFirstTenure = aSecondTenure == null ? null : aSecondTenure.getOriginal();
            Jugador aFirstTenure = bFirstTenure == null ? null : bFirstTenure.getOriginal();
            require(cFirstWeek != null && Integer.valueOf(250).equals(cFirstWeek.getJornada()),
                    "The destination's first training week was not retained in A -> B -> A -> C");
            require(aSecondTenure != null && Integer.valueOf(200).equals(aSecondTenure.getJornada())
                    && Integer.valueOf(DESTINATION_TID).equals(aSecondTenure.getUsuario_jornada().getTid()),
                    "The second A tenure was not reconstructed with A's training context");
            require(bFirstTenure != null && Integer.valueOf(130).equals(bFirstTenure.getJornada())
                    && Integer.valueOf(SELLER_TID).equals(bFirstTenure.getUsuario_jornada().getTid()),
                    "The B tenure was not reconstructed with B's training context");
            require(aFirstTenure != null && Integer.valueOf(100).equals(aFirstTenure.getJornada())
                    && Integer.valueOf(DESTINATION_TID).equals(aFirstTenure.getUsuario_jornada().getTid()),
                    "The first A tenure was not isolated from the later return to A");
            require(aFirstTenure.getOriginal() == null,
                    "Snapshots from A's second tenure leaked into the first A tenure");
            returnedChain.getEntrenamientoExtraNivel(TIPO_ENTRENAMIENTO.Condicion, null);
            require(aSecondTenure.getUsuario() != null
                            && Integer.valueOf(DESTINATION_TID).equals(aSecondTenure.getUsuario().getTid())
                            && Integer.valueOf(DESTINATION_TID).equals(aSecondTenure.getUsuario_jornada().getTid()),
                    "Training calculation overwrote the owner of a shared former-club snapshot");
            require(dao.loadRelational(DESTINATION_TID, "PLAYER_HISTORY")
                            .get(Integer.valueOf(RETURN_PID)).equals(TeamPlayerRecord.fromEntity(firstATenure, DESTINATION_TID))
                    && dao.loadRelational(SELLER_TID, "PLAYER_HISTORY")
                            .get(Integer.valueOf(RETURN_PID)).equals(TeamPlayerRecord.fromEntity(bTenure, SELLER_TID)),
                    "Reconstructing repeated club tenures must not rewrite either account's source history");

            // A -> B (no training record) -> A -> C. B is deliberately absent
            // from both player tables: it must not become a synthetic stage, and
            // A's earlier training must not be discarded when the A2 seller link
            // cannot find any B snapshot to insert.
            Jugador aReturnedWithoutBTraining = player(destinationUser, 300, NO_TRAINING_PID);
            aReturnedWithoutBTraining.setOriginal(player(destinationUser, 100, NO_TRAINING_PID));
            aReturnedWithoutBTraining.setUsuario2(sellerUser);
            aReturnedWithoutBTraining.setJornada_traspaso(Integer.valueOf(250));
            dao.saveRelational(DESTINATION_TID, "PLAYER_HISTORY",
                    Collections.singletonMap(Integer.valueOf(NO_TRAINING_PID),
                            TeamPlayerRecord.fromEntity(aReturnedWithoutBTraining, DESTINATION_TID)));
            saveProvenance(dao, database, DESTINATION_TID, NO_TRAINING_PID, 250, SELLER_TID);

            Jugador cWithoutBTraining = player(thirdClubUser, 400, NO_TRAINING_PID);
            cWithoutBTraining.setUsuario2(destinationUser);
            cWithoutBTraining.setJornada_traspaso(Integer.valueOf(350));
            cWithoutBTraining.setOriginal(player(thirdClubUser, 350, NO_TRAINING_PID));
            Map<Integer, Integer> noTrainingRounds =
                    Collections.singletonMap(Integer.valueOf(NO_TRAINING_PID), Integer.valueOf(350));
            Map<Integer, Integer> noTrainingSellers =
                    Collections.singletonMap(Integer.valueOf(NO_TRAINING_PID), Integer.valueOf(DESTINATION_TID));
            dao.saveRelationalSnapshot(THIRD_CLUB_TID, "PLAYER",
                    Collections.singletonMap(Integer.valueOf(NO_TRAINING_PID), TeamPlayerRecord.fromEntity(cWithoutBTraining, THIRD_CLUB_TID)),
                    noTrainingRounds, noTrainingSellers);

            Jugador noTrainingChain = AsistenteBO.leer_jugador(THIRD_CLUB_TID, "Third Club", false,
                    UsuarioBO.leer_usuario("third-club", false), NO_TRAINING_PID);
            Jugador cWithoutBWeek = noTrainingChain.getOriginal();
            Jugador aSecondStayWithoutB = cWithoutBWeek == null ? null : cWithoutBWeek.getOriginal();
            Jugador aFirstStayWithoutB = aSecondStayWithoutB == null ? null : aSecondStayWithoutB.getOriginal();
            require(cWithoutBWeek != null && Integer.valueOf(350).equals(cWithoutBWeek.getJornada())
                            && aSecondStayWithoutB != null && Integer.valueOf(300).equals(aSecondStayWithoutB.getJornada())
                            && aFirstStayWithoutB != null && Integer.valueOf(100).equals(aFirstStayWithoutB.getJornada())
                            && aFirstStayWithoutB.getOriginal() == null,
                    "A -> B without training -> A -> C must retain both A stays without inventing a B snapshot");
            require(Integer.valueOf(DESTINATION_TID).equals(aSecondStayWithoutB.getUsuario_jornada().getTid())
                            && Integer.valueOf(DESTINATION_TID).equals(aFirstStayWithoutB.getUsuario_jornada().getTid()),
                    "Both A stays must keep A's training configuration when the intermediate club has no training record");
        } finally {
            SqlitePersistence.shutdown();
            delete(assistantRoot);
            delete(factorxRoot);
        }
        System.out.println("FormerClubHistoryPersistenceHarness: OK");
    }

    private static Usuario user(int tid, String login, String team) {
        Usuario user = new Usuario(Integer.valueOf(tid), team);
        user.setLogin(login);
        user.setPassword("test");
        user.setCountryID(Integer.valueOf(34));
        user.setJornada(Integer.valueOf(1222));
        user.setIntentos_fallidos(Integer.valueOf(0));
        user.setCompartir_entrenamiento_traspasados(true);
        return user;
    }

    private static Jugador player(Usuario owner, int round) throws Exception {
        return player(owner, round, PID);
    }

    private static Jugador player(Usuario owner, int round, int pid) throws Exception {
        Jugador player = new Jugador(Integer.valueOf(pid), "Player " + pid, Integer.valueOf(16),
                Integer.valueOf(1000), owner.getTid(), owner);
        player.setJornada(Integer.valueOf(round));
        player.setGrupoId(Integer.valueOf(GrupoJugadorDAO.obtenerGrupoPredeterminado("OTRA").getId()));
        player.setPais(Integer.valueOf(34));
        player.setFecha(new Date(0L));
        return player;
    }

    private static void saveProvenance(TeamPlayerDAO dao, SqliteDatabase database,
            int destinationTid, int pid, int transferRound, int sellerTid) throws Exception {
        Map<Integer, Integer> rounds = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(transferRound));
        Map<Integer, Integer> sellers = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(sellerTid));
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveTransferProvenanceWithinTransaction(connection, destinationTid, rounds, sellers, true);
            connection.commit();
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
