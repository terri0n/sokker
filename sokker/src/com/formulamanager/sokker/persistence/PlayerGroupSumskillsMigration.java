package com.formulamanager.sokker.persistence;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Adds editable sumskill weights to team-owned player groups (schema v7 -> v8). */
public final class PlayerGroupSumskillsMigration {
    private static final int OLD_VERSION = 7;
    private static final int NEW_VERSION = 8;
    private static final String OLD_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source";
    private static final String NEW_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
    private static final String[] COLUMNS = {
        "sumskill_rapidez", "sumskill_tecnica", "sumskill_pases",
        "sumskill_porteria", "sumskill_defensa", "sumskill_creacion", "sumskill_anotacion"
    };

    private PlayerGroupSumskillsMigration() {}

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
                validateV8(c);
                return -1;
            }
            if (version != OLD_VERSION || !OLD_ID.equals(identity))
                throw new SQLException("Cannot migrate player-group sumskills from unsupported SQLite schema "
                        + version + " (" + identity + ")");
            validateV7(c);
        }
        return migrateV7(database);
    }

    private static int migrateV7(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA temp_store=MEMORY");
            }
            c.setAutoCommit(false);
            try {
                validateV7(c);
                int groupCount;
                try (Statement q = c.createStatement();
                     ResultSet r = q.executeQuery("SELECT COUNT(*) FROM player_group")) {
                    if (!r.next()) throw new SQLException("Cannot count player groups");
                    groupCount = r.getInt(1);
                }
                // ALTER TABLE appends columns; large player and snapshot tables are untouched.
                try (Statement s = c.createStatement()) {
                    for (String column : COLUMNS) {
                        s.execute("ALTER TABLE player_group ADD COLUMN " + column
                                + " INTEGER NOT NULL DEFAULT 100");
                    }
                }
                updateSchemaVersion(c);
                try (Statement q = c.createStatement();
                     ResultSet r = q.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after v8 migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                validateV8(c);
                c.commit();
                return groupCount;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Player-group sumskill migration failed", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    private static void updateSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v8 (version INTEGER NOT NULL CHECK(version=8))");
            s.execute("INSERT INTO schema_version_v8(version) VALUES(8)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v8 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            if (p.executeUpdate() != 1)
                throw new SQLException("SQLite schema_identity must contain exactly one row");
        }
    }

    private static void validateV7(Connection c) throws SQLException {
        validateSchemaMarker(c, OLD_VERSION, OLD_ID);
        requireTable(c, "player_group");
        requireTable(c, "team_player_relational");
        requireColumn(c, "team_player_relational", "assistant_group_id");
        if (tableExists(c, "player_group_assignment"))
            throw new SQLException("SQLite v7 still contains player_group_assignment");
        for (String column : COLUMNS) {
            if (columnExists(c, "player_group", column))
                throw new SQLException("SQLite v7 already contains player_group." + column);
        }
    }

    private static void validateV8(Connection c) throws SQLException {
        validateSchemaMarker(c, NEW_VERSION, NEW_ID);
        requireTable(c, "player_group");
        requireTable(c, "team_player_relational");
        requireColumn(c, "team_player_relational", "assistant_group_id");
        if (tableExists(c, "player_group_assignment"))
            throw new SQLException("SQLite v8 still contains player_group_assignment");
        for (String column : COLUMNS) {
            requireColumn(c, "player_group", column);
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT group_id FROM player_group WHERE "
                         + column + " IS NULL OR " + column + "<0 OR " + column + ">1000 LIMIT 1")) {
                if (r.next()) throw new SQLException("Invalid " + column + " value for player group "
                        + r.getInt(1));
            }
        }
    }

    private static void validateSchemaMarker(Connection c, int expectedVersion, String expectedIdentity)
            throws SQLException {
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("SELECT version FROM schema_version")) {
            if (!r.next() || r.getInt(1) != expectedVersion || r.next())
                throw new SQLException("SQLite schema_version must contain exactly one v" + expectedVersion + " row");
        }
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity")) {
            if (!r.next() || !expectedIdentity.equals(r.getString(1)) || r.next())
                throw new SQLException("SQLite schema_identity must contain exactly one v" + expectedVersion + " row");
        }
    }

    private static void requireTable(Connection c, String name) throws SQLException {
        if (!tableExists(c, name)) throw new SQLException("SQLite v8 migration is missing " + name);
    }

    private static void requireColumn(Connection c, String table, String column) throws SQLException {
        if (!columnExists(c, table, column))
            throw new SQLException("SQLite v8 migration is missing " + table + "." + column);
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
