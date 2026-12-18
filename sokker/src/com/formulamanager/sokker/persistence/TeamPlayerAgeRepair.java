package com.formulamanager.sokker.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Data correction applied exactly once by the v3-to-v4 schema migration.
 *
 * Only active snapshots are considered. A row is corrected when the same team and
 * player has one unambiguous age in round 1220, regardless of current/historical
 * classification, and the 1221 age is exactly one year greater. Backup snapshot
 * generations are never touched. The caller owns the transaction.
 */
final class TeamPlayerAgeRepair {
    private static final int PREVIOUS_ROUND = 1220;
    private static final int AFFECTED_ROUND = 1221;

    private TeamPlayerAgeRepair() {}

    static int repairPrematureAgeIncrease(Connection connection) throws SQLException {
        String sql =
                "UPDATE team_player_snapshot " +
                "SET age=(" +
                " SELECT MIN(previous.age) FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age IS NOT NULL" +
                ") " +
                "WHERE snapshot_round=0 AND round_no=? AND age IS NOT NULL " +
                "AND (SELECT COUNT(DISTINCT previous.age) FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age IS NOT NULL)=1 " +
                "AND EXISTS (SELECT 1 FROM team_player_snapshot previous " +
                " WHERE previous.tid=team_player_snapshot.tid " +
                " AND previous.pid=team_player_snapshot.pid " +
                " AND previous.snapshot_round=0 AND previous.round_no=? " +
                " AND previous.age=team_player_snapshot.age-1)";
        try (PreparedStatement update = connection.prepareStatement(sql)) {
            update.setInt(1, PREVIOUS_ROUND);
            update.setInt(2, AFFECTED_ROUND);
            update.setInt(3, PREVIOUS_ROUND);
            update.setInt(4, PREVIOUS_ROUND);
            return update.executeUpdate();
        }
    }
}
