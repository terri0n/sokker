package com.formulamanager.sokker.persistence;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Map;

/**
 * Commits the four team datasets and the account's jornada marker together.
 * An update can therefore never advance a user while only part of the
 * corresponding player/junior state has been persisted.
 */
public final class AsistenteUpdateDAO {
    private final SqliteDatabase database;
    private final TeamPlayerDAO players;
    private final UserDAO users;

    public AsistenteUpdateDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled())
            throw new IllegalArgumentException("Asistente database required");
        this.database = database;
        this.players = new TeamPlayerDAO(database);
        this.users = new UserDAO(database);
    }

    public void save(int tid,
            Map<Integer, String> expectedCurrentPlayers,
            Map<Integer, String> expectedHistoricalPlayers,
            Map<Integer, String> expectedCurrentJuniors,
            Map<Integer, String> expectedHistoricalJuniors,
            Map<Integer, Integer> expectedTransferRounds,
            Map<Integer, Integer> expectedTransferSellerTids,
            Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> transferSellerTids,
            Map<Integer, String> currentPlayers,
            Map<Integer, String> historicalPlayers,
            Map<Integer, String> currentJuniors,
            Map<Integer, String> historicalJuniors,
            UserDAO.SaveData user,
            long expectedUserUpdatedAt) throws SQLException {
        save(tid, expectedCurrentPlayers, expectedHistoricalPlayers, expectedCurrentJuniors,
                expectedHistoricalJuniors, expectedTransferRounds, expectedTransferSellerTids,
                null, transferRounds, transferSellerTids, null, currentPlayers, historicalPlayers,
                currentJuniors, historicalJuniors, user, expectedUserUpdatedAt);
    }

    public void save(int tid,
            Map<Integer, String> expectedCurrentPlayers,
            Map<Integer, String> expectedHistoricalPlayers,
            Map<Integer, String> expectedCurrentJuniors,
            Map<Integer, String> expectedHistoricalJuniors,
            Map<Integer, Integer> expectedTransferRounds,
            Map<Integer, Integer> expectedTransferSellerTids,
            Map<Integer, String> expectedTransferSellerLogins,
            Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> transferSellerTids,
            Map<Integer, String> transferSellerLogins,
            Map<Integer, String> currentPlayers,
            Map<Integer, String> historicalPlayers,
            Map<Integer, String> currentJuniors,
            Map<Integer, String> historicalJuniors,
            UserDAO.SaveData user,
            long expectedUserUpdatedAt) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        if (user == null) throw new IllegalArgumentException("user save data is required");
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                assertUnchanged(connection, tid, "PLAYER", expectedCurrentPlayers);
                assertUnchanged(connection, tid, "PLAYER_HISTORY", expectedHistoricalPlayers);
                assertUnchanged(connection, tid, "JUVENILE", expectedCurrentJuniors);
                assertUnchanged(connection, tid, "JUVENILE_HISTORY", expectedHistoricalJuniors);
                assertTransferRoundsUnchanged(connection, tid, expectedTransferRounds);
                assertTransferSellerTidsUnchanged(connection, tid, expectedTransferSellerTids);
                if (expectedTransferSellerLogins != null) {
                    assertTransferSellerLoginsUnchanged(connection, tid, expectedTransferSellerLogins);
                }
                assertUserUnchanged(connection, user.getLogin(), expectedUserUpdatedAt);

                players.saveWithinTransaction(connection, tid, "PLAYER", 0, currentPlayers,
                        transferRounds, transferSellerTids, transferSellerLogins, true);
                players.saveWithinTransaction(connection, tid, "PLAYER_HISTORY", 0, historicalPlayers);
                players.cleanupTransferProvenanceWithinTransaction(connection, tid);
                players.saveWithinTransaction(connection, tid, "JUVENILE", 0, currentJuniors);
                players.saveWithinTransaction(connection, tid, "JUVENILE_HISTORY", 0, historicalJuniors);
                users.saveWithinTransaction(connection, user);
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot commit Asistente update for tid " + tid, e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private static void assertTransferRoundsUnchanged(Connection connection, int tid,
            Map<Integer, Integer> expected) throws SQLException {
        if (expected == null) throw new IllegalArgumentException("Expected transfer provenance is required");
        Map<Integer, Integer> current = new java.util.LinkedHashMap<Integer, Integer>();
        try (java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT pid,MAX(transfer_round) FROM player_transfer_provenance WHERE destination_tid=? GROUP BY pid")) {
            query.setInt(1, tid);
            try (java.sql.ResultSet result = query.executeQuery()) {
                while (result.next()) current.put(Integer.valueOf(result.getInt(1)), Integer.valueOf(result.getInt(2)));
            }
        }
        if (!current.equals(expected)) {
            throw new SQLException("Player transfer provenance changed during update: tid=" + tid);
        }
    }

    private static void assertTransferSellerTidsUnchanged(Connection connection, int tid,
            Map<Integer, Integer> expected) throws SQLException {
        if (expected == null) throw new IllegalArgumentException("Expected seller team provenance is required");
        Map<Integer, Integer> current = new java.util.LinkedHashMap<Integer, Integer>();
        try (java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT p.pid,p.seller_tid FROM player_transfer_provenance p " +
                "JOIN (SELECT pid,MAX(transfer_round) transfer_round FROM player_transfer_provenance " +
                "WHERE destination_tid=? GROUP BY pid) latest " +
                "ON latest.pid=p.pid AND latest.transfer_round=p.transfer_round " +
                "WHERE p.destination_tid=? AND p.seller_tid IS NOT NULL")) {
            query.setInt(1, tid);
            query.setInt(2, tid);
            try (java.sql.ResultSet result = query.executeQuery()) {
                while (result.next()) current.put(Integer.valueOf(result.getInt(1)), Integer.valueOf(result.getInt(2)));
            }
        }
        if (!current.equals(expected)) {
            throw new SQLException("Player seller provenance changed during update: tid=" + tid);
        }
    }

    private static void assertTransferSellerLoginsUnchanged(Connection connection, int tid,
            Map<Integer, String> expected) throws SQLException {
        Map<Integer, String> current = new java.util.LinkedHashMap<Integer, String>();
        try (java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT p.pid,p.seller_login FROM player_transfer_provenance p " +
                "JOIN (SELECT pid,MAX(transfer_round) transfer_round FROM player_transfer_provenance " +
                "WHERE destination_tid=? GROUP BY pid) latest " +
                "ON latest.pid=p.pid AND latest.transfer_round=p.transfer_round " +
                "WHERE p.destination_tid=? AND p.seller_login IS NOT NULL")) {
            query.setInt(1, tid);
            query.setInt(2, tid);
            try (java.sql.ResultSet result = query.executeQuery()) {
                while (result.next()) current.put(Integer.valueOf(result.getInt(1)), result.getString(2));
            }
        }
        if (!current.equals(expected)) {
            throw new SQLException("Player seller account provenance changed during update: tid=" + tid);
        }
    }

    private void assertUnchanged(Connection connection, int tid, String recordType,
            Map<Integer, String> expected) throws SQLException {
        if (expected == null) throw new IllegalArgumentException("Expected player state is required");
        Map<Integer, String> current = players.loadWithinTransaction(connection, tid, recordType, 0);
        if (!current.equals(expected)) {
            throw new SQLException("Team data changed during update: tid=" + tid + ", recordType=" + recordType);
        }
    }

    private static void assertUserUnchanged(Connection connection, String login, long expectedUpdatedAt)
            throws SQLException {
        try (java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT updated_at FROM app_user WHERE login=?")) {
            query.setString(1, login);
            try (java.sql.ResultSet result = query.executeQuery()) {
                if (!result.next() || result.getLong(1) != expectedUpdatedAt) {
                    throw new SQLException("Account data changed during update: " + login);
                }
            }
        }
    }
}
