package com.formulamanager.sokker.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * One-off data correction for the premature age increment in Sokker round 1221.
 *
 * Only active snapshots are considered. A row is corrected when the same team,
 * player and record type has an unambiguous age in round 1220 and the 1221 age
 * is exactly one year greater. Backup snapshot generations are never touched.
 */
final class TeamPlayerAgeRepair {
    private static final int PREVIOUS_ROUND = 1220;
    private static final int AFFECTED_ROUND = 1221;

    private TeamPlayerAgeRepair() {}

    static int repairPrematureAgeIncrease(SqliteDatabase database) throws SQLException {
        String sql =
                "UPDATE team_player_snapshot " +
                "SET age=(" +
                " SELECT MIN(previous.age) FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.record_type=team_player_snapshot.record_type " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age IS NOT NULL" +
                ") " +
                "WHERE snapshot_round=0 AND round_no=? AND age IS NOT NULL " +
                "AND (SELECT COUNT(DISTINCT previous.age) FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.record_type=team_player_snapshot.record_type " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age IS NOT NULL)=1 " +
                "AND EXISTS (SELECT 1 FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.record_type=team_player_snapshot.record_type " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age=team_player_snapshot.age-1)";
        try (Connection connection = database.openConnection()) {
            try (PreparedStatement exists = connection.prepareStatement(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name='team_player_snapshot'");
                 ResultSet result = exists.executeQuery()) {
                if (!result.next()) return 0;
            }
            connection.setAutoCommit(false);
            try (PreparedStatement update = connection.prepareStatement(sql)) {
                update.setInt(1, PREVIOUS_ROUND);
                update.setInt(2, AFFECTED_ROUND);
                update.setInt(3, PREVIOUS_ROUND);
                update.setInt(4, PREVIOUS_ROUND);
                int corrected = update.executeUpdate();
                connection.commit();
                return corrected;
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }
}
