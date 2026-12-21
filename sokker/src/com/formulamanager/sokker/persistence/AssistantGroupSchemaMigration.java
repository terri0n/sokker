package com.formulamanager.sokker.persistence;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Retires the old player-demarcation column and import-only schema objects.
 * The effective assistant assignment is already stored in assistant_group_id.
 */
public final class AssistantGroupSchemaMigration {
    private static final int OLD_VERSION = 6;
    private static final int NEW_VERSION = 7;
    private static final String OLD_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player";
    private static final String NEW_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source";

    private AssistantGroupSchemaMigration() {}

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
            if (version == NEW_VERSION || version == 8) {
                String expectedIdentity = version == NEW_VERSION ? NEW_ID
                        : "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
                if (!expectedIdentity.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                validateV7(c);
                return -1;
            }
            if (version != OLD_VERSION || !OLD_ID.equals(identity))
                throw new SQLException("Cannot clean assistant groups from unsupported SQLite schema "
                        + version + " (" + identity + ")");
            validateV6(c);
        }
        return migrateV6(database);
    }

    private static int migrateV6(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=OFF");
                s.execute("PRAGMA temp_store=MEMORY");
            }
            c.setAutoCommit(false);
            try {
                validateV6(c);
                validateJuniorSnapshots(c);
                validateEmptyLegacyVisibility(c);

                int removed = 0;
                try (Statement s = c.createStatement()) {
                    if (tableExists(c, "team_junior_snapshot")) {
                        s.execute("DROP TABLE team_junior_snapshot");
                        removed++;
                    }
                    if (tableExists(c, "team_player_record_visibility")) {
                        s.execute("DROP TABLE team_player_record_visibility");
                        removed++;
                    }
                    if (tableExists(c, "legacy_import_manifest")) {
                        s.execute("DROP TABLE legacy_import_manifest");
                        removed++;
                    }
                    if (tableExists(c, "migration_marker")) {
                        s.execute("DROP TABLE migration_marker");
                        removed++;
                    }
                    if (columnExists(c, "team_player_relational", "assistant_demarcation")) {
                        s.execute("ALTER TABLE team_player_relational DROP COLUMN assistant_demarcation");
                        removed++;
                    }
                    if (columnExists(c, "team_player_relational", "legacy_demarcation")) {
                        s.execute("ALTER TABLE team_player_relational DROP COLUMN legacy_demarcation");
                        removed++;
                    }
                }
                updateSchemaVersion(c);
                try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after v7 migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                validateV7(c);
                c.commit();
                return removed;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Assistant group schema migration failed", e);
            } finally {
                c.setAutoCommit(true);
                try (Statement s = c.createStatement()) {
                    s.execute("PRAGMA foreign_keys=ON");
                }
            }
        }
    }

    private static void validateV6(Connection c) throws SQLException {
        requireTable(c, "team_player_relational");
        requireTable(c, "player_group");
        requireColumn(c, "team_player_relational", "assistant_group_id");
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(
                "SELECT p.tid,p.pid FROM team_player_relational p " +
                "LEFT JOIN player_group g ON g.group_id=p.assistant_group_id " +
                "WHERE p.assistant_group_id IS NULL OR g.group_id IS NULL " +
                "OR (g.tid IS NOT NULL AND g.tid<>p.tid) LIMIT 1")) {
            if (r.next()) throw new SQLException("Invalid assistant group before v7 migration on team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(
                "SELECT tid,pid FROM team_player_relational GROUP BY tid,pid " +
                "HAVING COUNT(DISTINCT assistant_group_id)<>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Inconsistent assistant groups before v7 migration on team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
    }

    private static void validateJuniorSnapshots(Connection c) throws SQLException {
        if (!tableExists(c, "team_junior_snapshot")) return;
        if (!tableExists(c, "team_player_snapshot"))
            throw new SQLException("Cannot retire team_junior_snapshot without team_player_snapshot");
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(
                "SELECT j.tid,j.pid,j.round_no FROM team_junior_snapshot j " +
                "WHERE NOT EXISTS (SELECT 1 FROM team_player_snapshot s " +
                "WHERE s.tid=j.tid AND s.pid=j.pid AND s.record_type=j.record_type AND s.snapshot_round=j.snapshot_round " +
                "AND s.round_no=j.round_no AND s.age IS j.age " +
                "AND s.junior_level IS j.junior_level AND s.junior_weeks IS j.junior_weeks) LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot retire unique junior snapshot data for team "
                    + r.getInt(1) + ", player " + r.getInt(2) + ", round " + r.getInt(3));
        }
    }

    private static void validateEmptyLegacyVisibility(Connection c) throws SQLException {
        if (!tableExists(c, "team_player_record_visibility")) return;
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("SELECT COUNT(*) FROM team_player_record_visibility")) {
            if (!r.next() || r.getLong(1) != 0L)
                throw new SQLException("Cannot retire non-empty team_player_record_visibility");
        }
    }

    private static void updateSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v7 (version INTEGER NOT NULL CHECK(version=7))");
            s.execute("INSERT INTO schema_version_v7(version) VALUES(7)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v7 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            if (p.executeUpdate() != 1)
                throw new SQLException("SQLite schema_identity must contain exactly one row");
        }
    }

    private static void validateV7(Connection c) throws SQLException {
        requireTable(c, "team_player_relational");
        requireTable(c, "player_group");
        requireColumn(c, "team_player_relational", "assistant_group_id");
        if (columnExists(c, "team_player_relational", "assistant_demarcation")
                || columnExists(c, "team_player_relational", "legacy_demarcation"))
            throw new SQLException("SQLite v7 still contains a legacy player demarcation column");
        String[] retired = {"team_junior_snapshot", "team_player_record_visibility",
                "legacy_import_manifest", "migration_marker"};
        for (String table : retired) {
            if (tableExists(c, table)) throw new SQLException("SQLite v7 still contains retired table " + table);
        }
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(
                "SELECT p.tid,p.pid FROM team_player_relational p " +
                "LEFT JOIN player_group g ON g.group_id=p.assistant_group_id " +
                "WHERE p.assistant_group_id IS NULL OR g.group_id IS NULL " +
                "OR (g.tid IS NOT NULL AND g.tid<>p.tid) LIMIT 1")) {
            if (r.next()) throw new SQLException("Invalid assistant group in schema v7 on team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
        if (tableExists(c, "player_group_assignment"))
            throw new SQLException("SQLite v7 still contains player_group_assignment");
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(
                "SELECT tid,pid FROM team_player_relational GROUP BY tid,pid " +
                "HAVING COUNT(DISTINCT assistant_group_id)<>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Inconsistent assistant groups in schema v7 on team "
                    + r.getInt(1) + ", player " + r.getInt(2));
        }
    }

    private static void requireTable(Connection c, String name) throws SQLException {
        if (!tableExists(c, name)) throw new SQLException("SQLite v7 migration is missing " + name);
    }

    private static void requireColumn(Connection c, String table, String column) throws SQLException {
        if (!columnExists(c, table, column))
            throw new SQLException("SQLite v7 migration is missing " + table + "." + column);
    }

    private static boolean columnExists(Connection c, String table, String column) throws SQLException {
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("PRAGMA table_info(" + table + ")")) {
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
