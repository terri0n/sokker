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
                transferRounds, transferSellerTids, currentPlayers, historicalPlayers, currentJuniors,
                historicalJuniors, user, expectedUserUpdatedAt, null, null, null, null);
    }

    /** Backward-compatible typed dual-write entry point. */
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
            long expectedUserUpdatedAt,
            Map<Integer, TeamPlayerRecord> typedCurrentPlayers,
            Map<Integer, TeamPlayerRecord> typedHistoricalPlayers,
            Map<Integer, TeamPlayerRecord> typedCurrentJuniors,
            Map<Integer, TeamPlayerRecord> typedHistoricalJuniors) throws SQLException {
        save(tid, expectedCurrentPlayers, expectedHistoricalPlayers, expectedCurrentJuniors,
                expectedHistoricalJuniors, expectedTransferRounds, expectedTransferSellerTids,
                transferRounds, transferSellerTids, currentPlayers, historicalPlayers,
                currentJuniors, historicalJuniors, user, expectedUserUpdatedAt,
                null, null, null, null, typedCurrentPlayers, typedHistoricalPlayers,
                typedCurrentJuniors, typedHistoricalJuniors);
    }

    /** Checks both legacy and typed snapshots, then dual-writes them atomically. */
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
            long expectedUserUpdatedAt,
            Map<Integer, TeamPlayerRecord> expectedTypedCurrentPlayers,
            Map<Integer, TeamPlayerRecord> expectedTypedHistoricalPlayers,
            Map<Integer, TeamPlayerRecord> expectedTypedCurrentJuniors,
            Map<Integer, TeamPlayerRecord> expectedTypedHistoricalJuniors,
            Map<Integer, TeamPlayerRecord> typedCurrentPlayers,
            Map<Integer, TeamPlayerRecord> typedHistoricalPlayers,
            Map<Integer, TeamPlayerRecord> typedCurrentJuniors,
            Map<Integer, TeamPlayerRecord> typedHistoricalJuniors) throws SQLException {
        boolean typedProvided = typedCurrentPlayers != null || typedHistoricalPlayers != null
                || typedCurrentJuniors != null || typedHistoricalJuniors != null;
        if (typedProvided && (typedCurrentPlayers == null || typedHistoricalPlayers == null
                || typedCurrentJuniors == null || typedHistoricalJuniors == null)) {
            throw new IllegalArgumentException("All four typed player datasets are required together");
        }
        boolean expectedTypedProvided = expectedTypedCurrentPlayers != null
                || expectedTypedHistoricalPlayers != null || expectedTypedCurrentJuniors != null
                || expectedTypedHistoricalJuniors != null;
        if (expectedTypedProvided && (!typedProvided || expectedTypedCurrentPlayers == null
                || expectedTypedHistoricalPlayers == null || expectedTypedCurrentJuniors == null
                || expectedTypedHistoricalJuniors == null)) {
            throw new IllegalArgumentException("All four expected typed player datasets are required with typed writes");
        }
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        if (user == null) throw new IllegalArgumentException("user save data is required");
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                assertUnchanged(connection, tid, "PLAYER", expectedCurrentPlayers);
                assertUnchanged(connection, tid, "PLAYER_HISTORY", expectedHistoricalPlayers);
                assertUnchanged(connection, tid, "JUVENILE", expectedCurrentJuniors);
                assertUnchanged(connection, tid, "JUVENILE_HISTORY", expectedHistoricalJuniors);
                if (expectedTypedProvided) {
                    assertRelationalUnchanged(connection, tid, "PLAYER", expectedTypedCurrentPlayers);
                    assertRelationalUnchanged(connection, tid, "PLAYER_HISTORY", expectedTypedHistoricalPlayers);
                    assertRelationalUnchanged(connection, tid, "JUVENILE", expectedTypedCurrentJuniors);
                    assertRelationalUnchanged(connection, tid, "JUVENILE_HISTORY", expectedTypedHistoricalJuniors);
                }
                assertTransferRoundsUnchanged(connection, tid, expectedTransferRounds);
                assertTransferSellerTidsUnchanged(connection, tid, expectedTransferSellerTids);
                assertUserUnchanged(connection, user.getLogin(), expectedUserUpdatedAt);

                players.saveWithinTransaction(connection, tid, "PLAYER", 0, currentPlayers,
                        transferRounds, transferSellerTids, true);
                players.saveWithinTransaction(connection, tid, "PLAYER_HISTORY", 0, historicalPlayers);
                players.saveWithinTransaction(connection, tid, "JUVENILE", 0, currentJuniors);
                players.saveWithinTransaction(connection, tid, "JUVENILE_HISTORY", 0, historicalJuniors);
                if (typedProvided) {
                    players.saveRelationalWithinTransaction(connection, tid, "PLAYER", typedCurrentPlayers);
                    players.saveRelationalWithinTransaction(connection, tid, "PLAYER_HISTORY", typedHistoricalPlayers);
                    players.saveRelationalWithinTransaction(connection, tid, "JUVENILE", typedCurrentJuniors);
                    players.saveRelationalWithinTransaction(connection, tid, "JUVENILE_HISTORY", typedHistoricalJuniors);
                }
                // Cleanup only after both legacy and typed datasets have been
                // replaced; otherwise a soon-to-be-deleted old typed row can
                // keep an orphaned transfer marker alive.
                players.cleanupTransferProvenanceWithinTransaction(connection, tid);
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


    /**
     * Commits the live team using typed records only. Legacy maps are read
     * solely as optimistic-concurrency snapshots; their payload rows are
     * deleted atomically after all four typed datasets have been replaced.
     */
    public void saveTyped(int tid,
            Map<Integer, String> expectedCurrentPlayers,
            Map<Integer, String> expectedHistoricalPlayers,
            Map<Integer, String> expectedCurrentJuniors,
            Map<Integer, String> expectedHistoricalJuniors,
            Map<Integer, Integer> expectedTransferRounds,
            Map<Integer, Integer> expectedTransferSellerTids,
            Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> transferSellerTids,
            Map<Integer, TeamPlayerRecord> expectedTypedCurrentPlayers,
            Map<Integer, TeamPlayerRecord> expectedTypedHistoricalPlayers,
            Map<Integer, TeamPlayerRecord> expectedTypedCurrentJuniors,
            Map<Integer, TeamPlayerRecord> expectedTypedHistoricalJuniors,
            Map<Integer, TeamPlayerRecord> typedCurrentPlayers,
            Map<Integer, TeamPlayerRecord> typedHistoricalPlayers,
            Map<Integer, TeamPlayerRecord> typedCurrentJuniors,
            Map<Integer, TeamPlayerRecord> typedHistoricalJuniors,
            UserDAO.SaveData user, long expectedUserUpdatedAt) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        if (user == null) throw new IllegalArgumentException("user save data is required");
        if (expectedCurrentPlayers == null || expectedHistoricalPlayers == null
                || expectedCurrentJuniors == null || expectedHistoricalJuniors == null
                || expectedTransferRounds == null || expectedTransferSellerTids == null
                || expectedTypedCurrentPlayers == null || expectedTypedHistoricalPlayers == null
                || expectedTypedCurrentJuniors == null || expectedTypedHistoricalJuniors == null
                || typedCurrentPlayers == null || typedHistoricalPlayers == null
                || typedCurrentJuniors == null || typedHistoricalJuniors == null) {
            throw new IllegalArgumentException("All expected and updated team datasets are required");
        }
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                assertUnchanged(connection, tid, "PLAYER", expectedCurrentPlayers);
                assertUnchanged(connection, tid, "PLAYER_HISTORY", expectedHistoricalPlayers);
                assertUnchanged(connection, tid, "JUVENILE", expectedCurrentJuniors);
                assertUnchanged(connection, tid, "JUVENILE_HISTORY", expectedHistoricalJuniors);
                assertRelationalUnchanged(connection, tid, "PLAYER", expectedTypedCurrentPlayers);
                assertRelationalUnchanged(connection, tid, "PLAYER_HISTORY", expectedTypedHistoricalPlayers);
                assertRelationalUnchanged(connection, tid, "JUVENILE", expectedTypedCurrentJuniors);
                assertRelationalUnchanged(connection, tid, "JUVENILE_HISTORY", expectedTypedHistoricalJuniors);
                assertTransferRoundsUnchanged(connection, tid, expectedTransferRounds);
                assertTransferSellerTidsUnchanged(connection, tid, expectedTransferSellerTids);
                assertUserUnchanged(connection, user.getLogin(), expectedUserUpdatedAt);

                players.saveRelationalAndClearLegacyWithinTransaction(connection, tid, "PLAYER",
                        typedCurrentPlayers, transferRounds, transferSellerTids, true);
                players.saveRelationalAndClearLegacyWithinTransaction(connection, tid, "PLAYER_HISTORY",
                        typedHistoricalPlayers, null, null, true);
                players.saveRelationalAndClearLegacyWithinTransaction(connection, tid, "JUVENILE",
                        typedCurrentJuniors, null, null, true);
                players.saveRelationalAndClearLegacyWithinTransaction(connection, tid, "JUVENILE_HISTORY",
                        typedHistoricalJuniors, null, null, true);
                players.cleanupTransferProvenanceWithinTransaction(connection, tid);
                users.saveWithinTransaction(connection, user);
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot commit typed Asistente update for tid " + tid, e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private void assertRelationalUnchanged(Connection connection, int tid, String recordType,
            Map<Integer, TeamPlayerRecord> expected) throws SQLException {
        if (expected == null) throw new IllegalArgumentException("Expected typed player state is required");
        Map<Integer, TeamPlayerRecord> current =
                players.loadRelationalWithinTransaction(connection, tid, recordType);
        if (!current.equals(expected)) {
            throw new SQLException("Typed team data changed during update: tid=" + tid + ", recordType=" + recordType);
        }
    }

    private static void assertTransferRoundsUnchanged(Connection connection, int tid,
            Map<Integer, Integer> expected) throws SQLException {
        if (expected == null) throw new IllegalArgumentException("Expected transfer provenance is required");
        Map<Integer, Integer> current = new java.util.LinkedHashMap<Integer, Integer>();
        try (java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT p.pid,MAX(p.transfer_round) FROM player_transfer_provenance p WHERE p.destination_tid=? " +
                "AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) " +
                "AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid) GROUP BY p.pid")) {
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
                "WHERE p.destination_tid=? AND p.seller_tid IS NOT NULL " +
                "AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) " +
                "AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid)")) {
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
