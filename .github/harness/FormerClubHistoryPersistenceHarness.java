package com.formulamanager.sokker.dao;

import java.io.File;
import java.sql.Connection;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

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
            String sellerSerialized = sellerRoot.serializar(true);
            dao.save(SELLER_TID, "PLAYER_HISTORY", 0,
                    Collections.singletonMap(Integer.valueOf(PID), sellerSerialized));

            Jugador olderSellerRoot = player(olderSellerUser, 1209);
            Jugador olderSellerPreviousWeek = player(olderSellerUser, 1208);
            olderSellerRoot.setOriginal(olderSellerPreviousWeek);
            String olderSellerSerialized = olderSellerRoot.serializar(true);
            dao.save(OLDER_SELLER_TID, "PLAYER_HISTORY", 0,
                    Collections.singletonMap(Integer.valueOf(PID), olderSellerSerialized));
            Map<Integer, Integer> sellerEntryRounds =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(1210));
            Map<Integer, Integer> olderSellerTids =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(OLDER_SELLER_TID));
            try (Connection connection = database.openConnection()) {
                connection.setAutoCommit(false);
                dao.saveWithinTransaction(connection, SELLER_TID, "PLAYER", 0,
                        Collections.<Integer, String>emptyMap(), sellerEntryRounds, olderSellerTids, false);
                connection.commit();
            }

            Jugador destinationRoot = player(destinationUser, 1222);
            destinationRoot.setUsuario2(sellerUser);
            destinationRoot.setJornada_traspaso(Integer.valueOf(1221));
            destinationRoot.setOriginal(player(destinationUser, 1221));
            String destinationSerialized = destinationRoot.serializar(true);
            Map<Integer, String> destinationRecord = new HashMap<Integer, String>();
            destinationRecord.put(Integer.valueOf(PID), destinationSerialized);
            Jugador malformedTransfer = player(destinationUser, 1222);
            malformedTransfer.setUsuario2(sellerUser);
            destinationRecord.put(Integer.valueOf(INVALID_PID), malformedTransfer.serializar(true));
            Map<Integer, Integer> transferRounds =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(1221));
            Map<Integer, Integer> sellerTids =
                    Collections.singletonMap(Integer.valueOf(PID), Integer.valueOf(SELLER_TID));
            try (Connection connection = database.openConnection()) {
                connection.setAutoCommit(false);
                dao.saveWithinTransaction(connection, DESTINATION_TID, "PLAYER", 0,
                        destinationRecord, transferRounds, sellerTids, false);
                connection.commit();
            }

            TeamPlayerDAO.PlayerTransferRecord destinationTransferRecord =
                    dao.loadPlayerTransferRecord(DESTINATION_TID, PID, "PLAYER");
            require(destinationTransferRecord != null
                    && Integer.valueOf(1221).equals(destinationTransferRecord.getTransferRound())
                    && Integer.valueOf(SELLER_TID).equals(destinationTransferRecord.getSellerTid()),
                    "A single-query destination read must return the snapshot and its complete transfer provenance");
            TeamPlayerDAO.FormerClubPlayerRecord sellerTransferRecord =
                    dao.loadFormerClubPlayerRecord(SELLER_TID, PID);
            require(sellerTransferRecord != null && sellerTransferRecord.getCurrent() == null
                    && sellerSerialized.equals(sellerTransferRecord.getHistorical())
                    && Integer.valueOf(1210).equals(sellerTransferRecord.getTransferRound())
                    && Integer.valueOf(OLDER_SELLER_TID).equals(sellerTransferRecord.getSellerTid()),
                    "A single-query seller read must return its unique snapshot and its independent incoming provenance");
            TeamPlayerDAO.FormerClubPlayerRecord legacySellerRecord =
                    dao.loadFormerClubPlayerRecord(DESTINATION_TID, INVALID_PID);
            require(legacySellerRecord != null && legacySellerRecord.getCurrent() != null
                    && legacySellerRecord.getTransferRound() == null && legacySellerRecord.getSellerTid() == null,
                    "Legacy snapshots without a provenance row must remain readable with null metadata");

            Usuario destinationSession = UsuarioBO.leer_usuario("destination", false);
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
            require(destinationSerialized.equals(dao.load(DESTINATION_TID, PID, "PLAYER")),
                    "Reading shared history must not rewrite the destination player record");
            Jugador serializedView = new Jugador(Integer.valueOf(PID),
                    Arrays.asList(loaded.serializar(true).split(",", -1)), true, null, null,
                    UsuarioBO.leer_usuario("destination", false), null, null);
            require(serializedView.getOriginal() != null
                    && Integer.valueOf(1221).equals(serializedView.getOriginal().getJornada())
                    && serializedView.getOriginal().getOriginal() == null,
                    "Serializing the read-only view must not leak any former-club snapshots into the buyer record");
            require(dao.load(DESTINATION_TID, PID, "PLAYER_HISTORY") == null,
                    "Former-club snapshots must never be copied into destination history");
            require(sellerSerialized.equals(dao.load(SELLER_TID, PID, "PLAYER_HISTORY")),
                    "Reading shared history must not mutate the seller's persisted record");
            require(olderSellerSerialized.equals(dao.load(OLDER_SELLER_TID, PID, "PLAYER_HISTORY")),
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
                    "A serialized former-club account without its transfer boundary must be rejected");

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

            // Revocation at the immediate seller edge must hide all former-club
            // history on the next read, even if the buyer session was already open.
            sellerUser.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(sellerUser);
            Usuario destinationSessionAfterRevocation = UsuarioBO.leer_usuario("destination", false);
            Jugador afterRevocation = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSessionAfterRevocation, PID);
            require(afterRevocation.getOriginal().getOriginal() == null,
                    "Revoked seller consent must remove all shared seller history from the next read");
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

    private static Jugador player(Usuario owner, int round) {
        Jugador player = new Jugador(Integer.valueOf(PID), "Player", Integer.valueOf(16),
                Integer.valueOf(1000), owner.getTid(), owner);
        player.setJornada(Integer.valueOf(round));
        player.setPais(Integer.valueOf(34));
        player.setFecha(new Date(0L));
        return player;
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
