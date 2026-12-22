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

    public void saveTyped(int tid,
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
            int lastUpdatedRound, UserDAO.SaveData user, long expectedUserUpdatedAt) throws SQLException {
        saveTyped(tid, expectedTransferRounds, expectedTransferSellerTids, transferRounds, transferSellerTids,
                expectedTypedCurrentPlayers, expectedTypedHistoricalPlayers, expectedTypedCurrentJuniors,
                expectedTypedHistoricalJuniors, typedCurrentPlayers, typedHistoricalPlayers, typedCurrentJuniors,
                typedHistoricalJuniors, lastUpdatedRound, user, expectedUserUpdatedAt, false);
    }

    public void saveTyped(int tid,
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
            int lastUpdatedRound, UserDAO.SaveData user, long expectedUserUpdatedAt,
            boolean skipAccountVersionCheck) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        if (user == null) throw new IllegalArgumentException("user save data is required");
        if (expectedTransferRounds == null || expectedTransferSellerTids == null
                || expectedTypedCurrentPlayers == null || expectedTypedHistoricalPlayers == null
                || expectedTypedCurrentJuniors == null || expectedTypedHistoricalJuniors == null
                || typedCurrentPlayers == null || typedHistoricalPlayers == null
                || typedCurrentJuniors == null || typedHistoricalJuniors == null) {
            throw new IllegalArgumentException("All expected and updated team datasets are required");
        }

        String phase = "opening transaction";
        try (Connection connection = database.openConnection()) {
            try {
                connection.setAutoCommit(false);

                phase = "checking current player records";
                assertRelationalUnchanged(connection, tid, "PLAYER", expectedTypedCurrentPlayers);
                phase = "checking historical player records";
                assertRelationalUnchanged(connection, tid, "PLAYER_HISTORY", expectedTypedHistoricalPlayers);
                phase = "checking current junior records";
                assertRelationalUnchanged(connection, tid, "JUVENILE", expectedTypedCurrentJuniors);
                phase = "checking historical junior records";
                assertRelationalUnchanged(connection, tid, "JUVENILE_HISTORY", expectedTypedHistoricalJuniors);
                phase = "checking transfer rounds";
                assertTransferRoundsUnchanged(connection, tid, expectedTransferRounds);
                phase = "checking transfer seller TIDs";
                assertTransferSellerTidsUnchanged(connection, tid, expectedTransferSellerTids);
                if (!skipAccountVersionCheck) {
                    phase = "checking account version";
                    assertUserUnchanged(connection, user.getLogin(), expectedUserUpdatedAt);
                }

                Map<Integer, TeamPlayerRecord> safeCurrentPlayers =
                        preserveClosedPlayerSnapshots(typedCurrentPlayers, expectedTypedCurrentPlayers,
                                expectedTypedHistoricalPlayers, lastUpdatedRound);
                Map<Integer, TeamPlayerRecord> safeHistoricalPlayers =
                        preserveClosedPlayerSnapshots(typedHistoricalPlayers, expectedTypedCurrentPlayers,
                                expectedTypedHistoricalPlayers, lastUpdatedRound);

                phase = "saving transfer provenance";
                players.saveTransferProvenanceWithinTransaction(connection, tid,
                        transferRounds, transferSellerTids, true);
                phase = "reconciling current players";
                players.reconcileRecordTypeWithinTransaction(connection, tid, "PLAYER", "PLAYER_HISTORY",
                        expectedTypedCurrentPlayers, expectedTypedHistoricalPlayers,
                        safeCurrentPlayers, safeHistoricalPlayers);
                phase = "reconciling historical players";
                players.reconcileRecordTypeWithinTransaction(connection, tid, "PLAYER_HISTORY", "PLAYER",
                        expectedTypedHistoricalPlayers, expectedTypedCurrentPlayers,
                        safeHistoricalPlayers, safeCurrentPlayers);
                phase = "reconciling current juniors";
                players.reconcileRecordTypeWithinTransaction(connection, tid, "JUVENILE", "JUVENILE_HISTORY",
                        expectedTypedCurrentJuniors, expectedTypedHistoricalJuniors,
                        typedCurrentJuniors, typedHistoricalJuniors);
                phase = "reconciling historical juniors";
                players.reconcileRecordTypeWithinTransaction(connection, tid, "JUVENILE_HISTORY", "JUVENILE",
                        expectedTypedHistoricalJuniors, expectedTypedCurrentJuniors,
                        typedHistoricalJuniors, typedCurrentJuniors);
                phase = "saving current player snapshots";
                players.saveTrainingSnapshotsWithinTransaction(connection, tid, "PLAYER",
                        safeCurrentPlayers, lastUpdatedRound);
                phase = "saving historical player snapshots";
                players.saveTrainingSnapshotsWithinTransaction(connection, tid, "PLAYER_HISTORY",
                        safeHistoricalPlayers, lastUpdatedRound);
                phase = "saving current junior snapshots";
                players.saveTrainingSnapshotsWithinTransaction(connection, tid, "JUVENILE",
                        typedCurrentJuniors, lastUpdatedRound);
                phase = "saving historical junior snapshots";
                players.saveTrainingSnapshotsWithinTransaction(connection, tid, "JUVENILE_HISTORY",
                        typedHistoricalJuniors, lastUpdatedRound);
                phase = "cleaning transfer provenance";
                players.cleanupTransferProvenanceWithinTransaction(connection, tid);
                phase = "saving account data";
                users.saveWithinTransaction(connection, user);

                phase = "committing transaction";
                connection.commit();
            } catch (Exception e) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackError) {
                    // Preserve the operation that failed; rollback failure is
                    // secondary diagnostic information and must not mask it.
                    e.addSuppressed(rollbackError);
                }
                String detail = "Cannot commit typed Asistente update for tid " + tid
                        + " during " + phase + ": " + e.getMessage();
                if (e instanceof IllegalArgumentException) {
                    throw new IllegalArgumentException(detail, e);
                }
                throw new SQLException(detail, e);
            }
        }
    }

    private static Map<Integer, TeamPlayerRecord> preserveClosedPlayerSnapshots(
            Map<Integer, TeamPlayerRecord> updated,
            Map<Integer, TeamPlayerRecord> expectedCurrent,
            Map<Integer, TeamPlayerRecord> expectedHistorical,
            int lastUpdatedRound) {
        Map<Integer, TeamPlayerRecord> result = new java.util.LinkedHashMap<Integer, TeamPlayerRecord>();
        for (Map.Entry<Integer, TeamPlayerRecord> entry : updated.entrySet()) {
            Integer pid = entry.getKey();
            result.put(pid, TeamPlayerRecord.preserveClosedSnapshots(entry.getValue(),
                    expectedCurrent.get(pid), expectedHistorical.get(pid), lastUpdatedRound));
        }
        return result;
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
