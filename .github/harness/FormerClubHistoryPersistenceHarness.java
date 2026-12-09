package com.formulamanager.sokker.dao;

import java.io.File;
import java.sql.Connection;
import java.nio.file.Files;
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
    private static final int DESTINATION_TID = 5588;
    private static final int SELLER_TID = 5661;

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
            UsuarioBO.grabar_usuario(destinationUser);
            UsuarioBO.grabar_usuario(sellerUser);

            Jugador sellerRoot = player(sellerUser, 1220);
            Jugador sellerPreviousWeek = player(sellerUser, 1219);
            sellerRoot.setOriginal(sellerPreviousWeek);
            String sellerSerialized = sellerRoot.serializar(true);
            dao.save(SELLER_TID, "PLAYER_HISTORY", 0,
                    Collections.singletonMap(Integer.valueOf(PID), sellerSerialized));

            Jugador destinationRoot = player(destinationUser, 1222);
            destinationRoot.setUsuario2(sellerUser);
            destinationRoot.setJornada_traspaso(Integer.valueOf(1221));
            destinationRoot.setOriginal(player(destinationUser, 1220));
            String destinationSerialized = destinationRoot.serializar(true);
            Map<Integer, String> destinationRecord =
                    Collections.singletonMap(Integer.valueOf(PID), destinationSerialized);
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

            Usuario destinationSession = UsuarioBO.leer_usuario("destination", false);
            Jugador loaded = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSession, PID);
            require(loaded != null, "Destination player was not loaded");
            require(loaded.getOriginal() != null
                    && Integer.valueOf(1220).equals(loaded.getOriginal().getJornada()),
                    "The former club's historical week was not linked");
            require(loaded.getOriginal().getUsuario_jornada() == loaded.getUsuario2(),
                    "Former-club training must use the seller account's training configuration");
            require(destinationSerialized.equals(dao.load(DESTINATION_TID, PID, "PLAYER")),
                    "Reading shared history must not rewrite the destination player record");
            require(dao.load(DESTINATION_TID, PID, "PLAYER_HISTORY") == null,
                    "Former-club snapshots must never be copied into destination history");
            require(sellerSerialized.equals(dao.load(SELLER_TID, PID, "PLAYER_HISTORY")),
                    "Reading shared history must not mutate the seller's persisted record");

            // Revocation must be observed on the next read, even when the
            // destination session object still has its previous consent value.
            sellerUser.setCompartir_entrenamiento_traspasados(false);
            UsuarioBO.grabar_usuario(sellerUser);
            Usuario destinationSessionAfterRevocation = UsuarioBO.leer_usuario("destination", false);
            Jugador afterRevocation = AsistenteBO.leer_jugador(DESTINATION_TID, "Destination",
                    false, destinationSessionAfterRevocation, PID);
            require(afterRevocation.getOriginal() == null,
                    "Revoked seller consent must remove the shared history from the next read");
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
