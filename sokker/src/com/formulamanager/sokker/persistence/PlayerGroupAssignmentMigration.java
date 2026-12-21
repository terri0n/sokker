package com.formulamanager.sokker.persistence;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Moves the effective assistant group from the side assignment table into
 * each typed player record. Historical skill snapshots are not modified.
 */
public final class PlayerGroupAssignmentMigration {
    private static final int OLD_VERSION = 5;
    private static final int NEW_VERSION = 6;
    private static final String OLD_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups";
    private static final String NEW_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player";

    private PlayerGroupAssignmentMigration() {}

    public static int migrateIfRequired(SqliteDatabase database) throws SQLException {
        if (database == null) throw new IllegalArgumentException("database is required");
        File file = database.getDatabaseFile();
        if (!file.isFile()) return -1;

        try (Connection c = database.openConnection()) {
            if (!tableExists(c, "schema_version")) return -1;
            int version;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!r.next()) throw new SQLException("SQLite schema_version is empty");
                version = r.getInt(1);
            }
            String identity;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                identity = r.next() ? r.getString(1) : null;
            }
            if (version == NEW_VERSION) {
                if (!NEW_ID.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                validateV6(c);
                return -1;
            }
            if (version == 7 || version == 8) {
                String expectedIdentity = version == 7
                        ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source"
                        : "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
                if (!expectedIdentity.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                validateV6(c);
                return -1;
            }
            if (version != OLD_VERSION || !OLD_ID.equals(identity))
                throw new SQLException("Cannot migrate player groups from unsupported SQLite schema "
                        + version + " (" + identity + ")");
            validateV5(c);
            validateAssignments(c);
        }

        return migrateV5(database);
    }

    private static int migrateV5(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=OFF");
                s.execute("PRAGMA temp_store=MEMORY");
            }
            c.setAutoCommit(false);
            try {
                // Recheck under the migration transaction so the preflight
                // cannot become stale before the source table is retired.
                validateV5(c);
                validateAssignments(c);
                int assignmentCount;
                try (Statement q = c.createStatement();
                     ResultSet r = q.executeQuery("SELECT COUNT(*) FROM player_group_assignment a " +
                             "WHERE EXISTS (SELECT 1 FROM team_player_relational p " +
                             "WHERE p.tid=a.tid AND p.pid=a.pid)")) {
                    if (!r.next()) throw new SQLException("Cannot count player group assignments");
                    assignmentCount = r.getInt(1);
                }

                try (Statement s = c.createStatement()) {
                    s.execute("ALTER TABLE team_player_relational ADD COLUMN assistant_group_id " +
                            "INTEGER REFERENCES player_group(group_id) ON DELETE SET NULL");
                    s.execute("CREATE INDEX idx_team_player_relational_group " +
                            "ON team_player_relational(tid,assistant_group_id,pid)");
                }

                // Explicit assignments win. Otherwise retain the default group
                // encoded by the current Sokker training position; OTRA is the safe
                // fallback for legacy null or unknown demarcations.
                try (Statement s = c.createStatement()) {
                    s.executeUpdate("UPDATE team_player_relational AS p SET assistant_group_id=COALESCE(" +
                            "(SELECT a.group_id FROM player_group_assignment a " +
                            "WHERE a.tid=p.tid AND a.pid=p.pid)," +
                            "(SELECT g.group_id FROM team_player_relational src " +
                            "JOIN team_player_snapshot snap ON snap.tid=src.tid AND snap.pid=src.pid " +
                            "AND snap.record_type=src.record_type AND snap.snapshot_round=src.snapshot_round " +
                            "JOIN player_group g ON g.tid IS NULL AND g.code=snap.training_position " +
                            "WHERE src.tid=p.tid AND src.pid=p.pid " +
                            "ORDER BY CASE WHEN src.snapshot_round=0 AND src.record_type IN ('PLAYER','JUVENILE') THEN 0 " +
                            "WHEN src.snapshot_round=0 THEN 1 ELSE 2 END,snap.round_no DESC,snap.snapshot_index DESC LIMIT 1)," +
                            "(SELECT g.group_id FROM player_group g WHERE g.tid IS NULL AND g.code='OTRA'))");
                }

                createPlayerGroupTriggers(c);
                validateMigratedAssignments(c);

                try (Statement s = c.createStatement()) {
                    s.execute("DROP TABLE player_group_assignment");
                }
                updateSchemaVersion(c);
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after player-group migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                validateV6(c);
                c.commit();
                return assignmentCount;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Player-group assignment migration failed", e);
            } finally {
                c.setAutoCommit(true);
                try (Statement s = c.createStatement()) {
                    s.execute("PRAGMA foreign_keys=ON");
                }
            }
        }
    }

    private static void validateAssignments(Connection c) throws SQLException {
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT a.tid,a.pid FROM player_group_assignment a " +
                     "JOIN player_group g ON g.group_id=a.group_id " +
                     "WHERE g.tid IS NOT NULL AND g.tid<>a.tid " +
                     "AND EXISTS (SELECT 1 FROM team_player_relational p " +
                     "WHERE p.tid=a.tid AND p.pid=a.pid) LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot migrate player-group assignment with a team mismatch for team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT 1 FROM player_group WHERE tid IS NULL AND code='OTRA' LIMIT 1")) {
            if (!r.next()) throw new SQLException("Cannot migrate player groups: default OTRA group is missing");
        }
    }

    private static void validateMigratedAssignments(Connection c) throws SQLException {
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT p.tid,p.pid FROM team_player_relational p " +
                     "LEFT JOIN player_group g ON g.group_id=p.assistant_group_id " +
                     "WHERE p.assistant_group_id IS NULL OR g.group_id IS NULL " +
                     "OR (g.tid IS NOT NULL AND g.tid<>p.tid) LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot preserve assistant group for team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT tid,pid FROM team_player_relational GROUP BY tid,pid " +
                     "HAVING COUNT(DISTINCT assistant_group_id)<>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Player has inconsistent assistant groups across records: team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
    }

    private static void createPlayerGroupTriggers(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TRIGGER trg_team_player_group_insert " +
                    "BEFORE INSERT ON team_player_relational " +
                    "WHEN NEW.assistant_group_id IS NOT NULL AND NOT EXISTS " +
                    "(SELECT 1 FROM player_group g WHERE g.group_id=NEW.assistant_group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT,'player group team mismatch'); END");
            s.execute("CREATE TRIGGER trg_team_player_group_update " +
                    "BEFORE UPDATE OF assistant_group_id,tid ON team_player_relational " +
                    "WHEN NEW.assistant_group_id IS NOT NULL AND NOT EXISTS " +
                    "(SELECT 1 FROM player_group g WHERE g.group_id=NEW.assistant_group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT,'player group team mismatch'); END");
        }
    }

    private static void updateSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v6 (version INTEGER NOT NULL CHECK(version=6))");
            s.execute("INSERT INTO schema_version_v6(version) VALUES(6)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v6 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            if (p.executeUpdate() != 1)
                throw new SQLException("SQLite schema_identity must contain exactly one row");
        }
    }

    private static void validateV5(Connection c) throws SQLException {
        requireTable(c, "team_player_relational");
        requireTable(c, "player_group");
        requireTable(c, "player_group_assignment");
        requireColumn(c, "player_group_assignment", "tid");
        requireColumn(c, "player_group_assignment", "pid");
        requireColumn(c, "player_group_assignment", "group_id");
        if (columnExists(c, "team_player_relational", "assistant_group_id"))
            throw new SQLException("SQLite v5 player records already contain assistant_group_id");
    }

    private static void validateV6(Connection c) throws SQLException {
        requireTable(c, "team_player_relational");
        requireTable(c, "player_group");
        requireColumn(c, "team_player_relational", "assistant_group_id");
        if (tableExists(c, "player_group_assignment"))
            throw new SQLException("SQLite v6 still contains player_group_assignment");
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT p.tid,p.pid FROM team_player_relational p " +
                     "LEFT JOIN player_group g ON g.group_id=p.assistant_group_id " +
                     "WHERE p.assistant_group_id IS NULL OR g.group_id IS NULL " +
                     "OR (g.tid IS NOT NULL AND g.tid<>p.tid) LIMIT 1")) {
            if (r.next()) throw new SQLException("Invalid assistant group on team " + r.getInt(1)
                    + ", player " + r.getInt(2));
        }
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT tid,pid FROM team_player_relational GROUP BY tid,pid " +
                     "HAVING COUNT(DISTINCT assistant_group_id)<>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Inconsistent assistant groups in schema v6 for team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
    }

    private static void requireTable(Connection c, String name) throws SQLException {
        if (!tableExists(c, name)) throw new SQLException("SQLite player-group migration is missing " + name);
    }

    private static void requireColumn(Connection c, String table, String column) throws SQLException {
        if (!columnExists(c, table, column))
            throw new SQLException("SQLite player-group migration is missing " + table + "." + column);
    }

    private static boolean columnExists(Connection c, String table, String column) throws SQLException {
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (r.next()) if (column.equalsIgnoreCase(r.getString("name"))) return true;
        }
        return false;
    }

    private static boolean tableExists(Connection c, String name) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, name);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }
}
