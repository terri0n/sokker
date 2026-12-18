package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Explicit administrative repair for the last persisted round of one selected
 * team/NT dataset. The dataset key is the active Usuario.def_tid.
 *
 * The operation deliberately removes only current (snapshot_round=0) rows
 * for the newest Sokker round. Older snapshot generations remain untouched.
 */
public final class TeamRoundRepairDAO {
    public static final class Result {
        private final int tid;
        private final int removedRound;
        private final int affectedAccounts;
        private final int removedSnapshots;

        private Result(int tid, int removedRound, int affectedAccounts, int removedSnapshots) {
            this.tid = tid;
            this.removedRound = removedRound;
            this.affectedAccounts = affectedAccounts;
            this.removedSnapshots = removedSnapshots;
        }
        public int getTid() { return tid; }
        public int getRemovedRound() { return removedRound; }
        public int getNewRound() { return removedRound - 1; }
        public int getAffectedAccounts() { return affectedAccounts; }
        public int getRemovedSnapshots() { return removedSnapshots; }
    }

    private static final class Account {
        final long userId;
        final boolean nationalTeam;
        final int round;
        Account(long userId, boolean nationalTeam, int round) {
            this.userId = userId;
            this.nationalTeam = nationalTeam;
            this.round = round;
        }
    }

    private final SqliteDatabase database;

    public TeamRoundRepairDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled())
            throw new IllegalArgumentException("Asistente database required");
        this.database = database;
    }

    /**
     * Backs up the database, then atomically removes the newest round from the
     * selected dataset and rewinds every real account currently selecting it.
     */
    public Result revertLatestRound(int tid, int expectedRound) throws IOException, SQLException {
        if (tid <= 0) throw new IllegalArgumentException("Invalid selected team id");
        if (expectedRound <= 0) throw new IllegalArgumentException("Invalid expected round");

        File databaseFile = database.getDatabaseFile();
        File backupDirectory = databaseFile == null ? null : databaseFile.getParentFile();
        if (databaseFile == null || backupDirectory == null || !backupDirectory.isDirectory())
            throw new IOException("Cannot locate the Asistente database backup directory");

        // Reject stale/double submissions before creating another backup. The
        // same value is checked again inside the write transaction.
        try (Connection check = database.openConnection()) {
            int currentRound = latestRound(check, tid);
            if (currentRound != expectedRound) {
                throw new SQLException("The selected dataset has changed: expected round " + expectedRound
                        + ", current latest round is " + currentRound + ". Reload the page before retrying.");
            }
        }

        // A verified, consistent backup is a precondition for this destructive repair.
        SqliteBackupService.createParts(databaseFile, backupDirectory, "asistente-round-repair-" + tid);

        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                int latestRound = latestRound(c, tid);
                if (latestRound <= 0)
                    throw new SQLException("No current player/junior snapshots exist for selected tid " + tid);
                if (latestRound != expectedRound)
                    throw new SQLException("The selected dataset changed while the backup was being created. "
                            + "No data was changed; reload the page.");

                List<Account> accounts = loadAccounts(c, tid);
                if (accounts.isEmpty())
                    throw new SQLException("No real accounts currently select tid " + tid);

                for (Account account : accounts) {
                    if (account.round > latestRound) {
                        throw new SQLException("An account selecting tid " + tid + " points beyond the latest "
                                + "stored team round: " + account.round + " > " + latestRound
                                + ". No data was changed.");
                    }
                }

                int removed = deleteRoundSnapshots(c, tid, latestRound);
                if (removed == 0)
                    throw new SQLException("No snapshots found for latest round " + latestRound
                            + "; refusing to rewind accounts without removing team data.");

                rewindAccounts(c, tid, latestRound, accounts);
                c.commit();
                return new Result(tid, latestRound, accounts.size(), removed);
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof RuntimeException) throw (RuntimeException)e;
                throw new SQLException("Cannot revert latest team round for tid " + tid, e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    private static int latestRound(Connection c, int tid) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT MAX(round_no) FROM team_player_snapshot " +
                "WHERE tid=? AND snapshot_round=0 AND round_no IS NOT NULL")) {
            q.setInt(1, tid);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? r.getInt(1) : 0;
            }
        }
    }

    private static List<Account> loadAccounts(Connection c, int tid) throws SQLException {
        List<Account> accounts = new ArrayList<Account>();
        try (PreparedStatement q = c.prepareStatement(
                "SELECT u.user_id,CAST(a.club_tid AS INTEGER),CAST(a.national_team_tid AS INTEGER)," +
                "CAST(a.club_round AS INTEGER),CAST(a.national_team_round AS INTEGER) " +
                "FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' AND CAST(a.default_tid AS INTEGER)=? ORDER BY u.user_id")) {
            q.setInt(1, tid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    int clubTid = r.getInt(2);
                    boolean hasClubTid = !r.wasNull();
                    int ntTid = r.getInt(3);
                    boolean hasNtTid = !r.wasNull();
                    boolean isClub = hasClubTid && clubTid == tid;
                    boolean isNt = hasNtTid && ntTid == tid;
                    if (isClub == isNt) {
                        throw new SQLException("Account " + r.getLong(1)
                                + " has an ambiguous default_tid mapping for tid " + tid);
                    }
                    int round = isClub ? r.getInt(4) : r.getInt(5);
                    if (r.wasNull())
                        throw new SQLException("Account " + r.getLong(1) + " has no update round for tid " + tid);
                    accounts.add(new Account(r.getLong(1), isNt, round));
                }
            }
        }
        return accounts;
    }

    private static int deleteRoundSnapshots(Connection c, int tid, int round) throws SQLException {
        // Delete dependent extension rows explicitly; this also works with older
        // installations whose foreign-key enforcement was not enabled.
        try (PreparedStatement extensions = c.prepareStatement(
                "DELETE FROM team_player_snapshot_extension WHERE tid=? AND snapshot_round=0 " +
                "AND EXISTS (SELECT 1 FROM team_player_snapshot s WHERE s.tid=team_player_snapshot_extension.tid " +
                "AND s.pid=team_player_snapshot_extension.pid " +
                "AND s.record_type=team_player_snapshot_extension.record_type " +
                "AND s.snapshot_round=team_player_snapshot_extension.snapshot_round " +
                "AND s.snapshot_index=team_player_snapshot_extension.snapshot_index " +
                "AND s.round_no=?)")) {
            extensions.setInt(1, tid);
            extensions.setInt(2, round);
            extensions.executeUpdate();
        }

        int removed;
        try (PreparedStatement snapshots = c.prepareStatement(
                "DELETE FROM team_player_snapshot WHERE tid=? AND snapshot_round=0 AND round_no=?")) {
            snapshots.setInt(1, tid);
            snapshots.setInt(2, round);
            removed = snapshots.executeUpdate();
        }

        if (tableExists(c, "team_junior_snapshot")) {
            try (PreparedStatement juniors = c.prepareStatement(
                    "DELETE FROM team_junior_snapshot WHERE tid=? AND snapshot_round=0 AND round_no=?")) {
                juniors.setInt(1, tid);
                juniors.setInt(2, round);
                juniors.executeUpdate();
            }
        }
        return removed;
    }

    private static void rewindAccounts(Connection c, int tid, int round, List<Account> accounts)
            throws SQLException {
        long now = System.currentTimeMillis();
        for (Account account : accounts) {
            String column = account.nationalTeam ? "national_team_round" : "club_round";
            String sql = "UPDATE app_user_account SET " + column + "=? WHERE user_id=? " +
                    "AND CAST(default_tid AS INTEGER)=?";
            try (PreparedStatement update = c.prepareStatement(sql)) {
                update.setString(1, String.valueOf(Math.min(account.round, round - 1)));
                update.setLong(2, account.userId);
                update.setInt(3, tid);
                if (update.executeUpdate() != 1)
                    throw new SQLException("Account changed while reverting tid " + tid + "; aborting.");
            }
            try (PreparedStatement updateUser = c.prepareStatement(
                    "UPDATE app_user SET updated_at=CASE WHEN updated_at>=? THEN updated_at+1 ELSE ? END WHERE user_id=?")) {
                updateUser.setLong(1, now);
                updateUser.setLong(2, now);
                updateUser.setLong(3, account.userId);
                if (updateUser.executeUpdate() != 1)
                    throw new SQLException("Cannot update account revision for user_id " + account.userId);
            }
            // Training configuration belongs to the personal club, not to an
            // NT dataset. Never discard a user's club training when repairing NT data.
            if (!account.nationalTeam) {
                try (PreparedStatement trainingExtensions = c.prepareStatement(
                        "DELETE FROM user_training_extension WHERE user_id=? AND round_no=?")) {
                    trainingExtensions.setLong(1, account.userId);
                    trainingExtensions.setInt(2, round);
                    trainingExtensions.executeUpdate();
                }
                try (PreparedStatement training = c.prepareStatement(
                        "DELETE FROM user_training_round WHERE user_id=? AND round_no=?")) {
                    training.setLong(1, account.userId);
                    training.setInt(2, round);
                    training.executeUpdate();
                }
            }
        }
    }

    private static boolean tableExists(Connection c, String table) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, table);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }
}
