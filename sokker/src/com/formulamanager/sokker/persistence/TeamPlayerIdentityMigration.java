package com.formulamanager.sokker.persistence;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Upgrades team-player identity semantics from (tid,pid,type,round) to
 * (tid,pid,round). The record type remains a mutable classification attribute.
 *
 * No database copy or large-table rebuild is created. Duplicate cleanup, identity
 * triggers and the small schema-version update run in one SQLite transaction.
 * Duplicate historical rows are discarded only when the corresponding current
 * row exists; unrelated or cross-dataset collisions stop the migration.
 */
final class TeamPlayerIdentityMigration {
    private static final int OLD_VERSION = 2;
    private static final int NEW_VERSION = 3;
    private static final String OLD_ID = "sokker-native-relational-import-ntdb-aware";
    private static final String NEW_ID = "sokker-native-relational-import-ntdb-aware-player-identity";

    private TeamPlayerIdentityMigration() {}

    static void migrateIfRequired(SqliteDatabase database) throws SQLException {
        File file = database.getDatabaseFile();
        if (!file.isFile()) return;

        int version;
        String identity;
        try (Connection c = database.openConnection()) {
            if (!tableExists(c, "schema_version")) return;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!r.next()) throw new SQLException("SQLite schema_version is empty");
                version = r.getInt(1);
            }
            if (version == NEW_VERSION || version == 4 || version == 5 || version == 6 || version == 7 || version == 8) {
                try (Statement q = c.createStatement();
                     ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                    identity = r.next() ? r.getString(1) : null;
                }
                String expectedIdentity = version == NEW_VERSION ? NEW_ID
                        : version == 4
                            ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair"
                            : version == 5
                            ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups"
                            : version == 6
                            ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player"
                            : version == 7
                                ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source"
                                : "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
                if (!expectedIdentity.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                if (!hasIdentityProtection(c)) {
                    throw new SQLException("SQLite v" + version + " schema is missing the team-player identity constraint");
                }
                return;
            }
            if (version != OLD_VERSION)
                throw new SQLException("Cannot migrate unsupported Asistente schema version " + version);
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                identity = r.next() ? r.getString(1) : null;
            }
        }
        if (!OLD_ID.equals(identity))
            throw new SQLException("Refusing to migrate an unknown SQLite schema identity: " + identity);

        migrateVersionTwo(database);
    }

    private static void migrateVersionTwo(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=OFF");
                s.execute("PRAGMA temp_store=MEMORY");
            }
            c.setAutoCommit(false);
            try {
                if (tableExists(c, "team_player_record_visibility")) {
                    throw new SQLException("Legacy team_player_record_visibility table requires a separately reviewed migration");
                }
                createDuplicateHistorySet(c);
                removeDuplicateHistoryDependents(c);
                removeDuplicateHistoryParents(c);
                assertNoRemainingIdentityCollisions(c);
                createIdentityTriggers(c);
                updateSchemaVersion(c);
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after player identity migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Player identity migration failed", e);
            } finally {
                c.setAutoCommit(true);
                try (Statement s = c.createStatement()) {
                    s.execute("PRAGMA foreign_keys=ON");
                }
            }
        }
    }

    private static void createDuplicateHistorySet(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TEMP TABLE duplicate_player_history AS " +
                    "SELECT h.tid,h.pid,h.record_type,h.snapshot_round FROM team_player_relational h " +
                    "JOIN team_player_relational current ON current.tid=h.tid AND current.pid=h.pid " +
                    "AND current.snapshot_round=h.snapshot_round " +
                    "AND current.record_type=CASE h.record_type " +
                    "WHEN 'PLAYER_HISTORY' THEN 'PLAYER' WHEN 'JUVENILE_HISTORY' THEN 'JUVENILE' END " +
                    "WHERE h.record_type IN ('PLAYER_HISTORY','JUVENILE_HISTORY')");
        }
    }

    private static void removeDuplicateHistoryDependents(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DELETE FROM team_player_snapshot_extension WHERE EXISTS (" +
                    "SELECT 1 FROM team_player_snapshot snap JOIN duplicate_player_history d " +
                    "ON d.tid=snap.tid AND d.pid=snap.pid AND d.record_type=snap.record_type " +
                    "AND d.snapshot_round=snap.snapshot_round " +
                    "WHERE team_player_snapshot_extension.tid=snap.tid " +
                    "AND team_player_snapshot_extension.pid=snap.pid " +
                    "AND team_player_snapshot_extension.record_type=snap.record_type " +
                    "AND team_player_snapshot_extension.snapshot_round=snap.snapshot_round " +
                    "AND team_player_snapshot_extension.snapshot_index=snap.snapshot_index)");
            s.execute("DELETE FROM team_player_snapshot WHERE EXISTS (" +
                    "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_player_snapshot.tid " +
                    "AND d.pid=team_player_snapshot.pid AND d.record_type=team_player_snapshot.record_type " +
                    "AND d.snapshot_round=team_player_snapshot.snapshot_round)");
            if (tableExists(c, "team_junior_snapshot")) {
                s.execute("DELETE FROM team_junior_snapshot WHERE EXISTS (" +
                        "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_junior_snapshot.tid " +
                        "AND d.pid=team_junior_snapshot.pid AND d.record_type=team_junior_snapshot.record_type " +
                        "AND d.snapshot_round=team_junior_snapshot.snapshot_round)");
            }
        }
    }

    private static void removeDuplicateHistoryParents(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DELETE FROM team_player_relational WHERE EXISTS (" +
                    "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_player_relational.tid " +
                    "AND d.pid=team_player_relational.pid AND d.record_type=team_player_relational.record_type " +
                    "AND d.snapshot_round=team_player_relational.snapshot_round)");
        }
    }

    private static void assertNoRemainingIdentityCollisions(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT tid,pid,snapshot_round,COUNT(*) FROM team_player_relational " +
                     "GROUP BY tid,pid,snapshot_round HAVING COUNT(*)>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot migrate: PID " + r.getInt(2) + " in team " + r.getInt(1)
                    + " remains in multiple datasets after current-over-history cleanup");
        }
    }

    /**
     * Enforces the v3 identity rule without rebuilding or copying the large
     * snapshot tables. The existing primary keys remain intact for FK
     * compatibility; these triggers prevent a PID from occupying two record
     * types in the same team/snapshot generation.
     */
    private static void createIdentityTriggers(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DROP TRIGGER IF EXISTS trg_team_player_identity_insert");
            s.execute("DROP TRIGGER IF EXISTS trg_team_player_identity_update");
            s.execute("CREATE TRIGGER trg_team_player_identity_insert " +
                    "BEFORE INSERT ON team_player_relational " +
                    "WHEN EXISTS (SELECT 1 FROM team_player_relational existing " +
                    "WHERE existing.tid=NEW.tid AND existing.pid=NEW.pid " +
                    "AND existing.snapshot_round=NEW.snapshot_round " +
                    "AND existing.record_type<>NEW.record_type) " +
                    "BEGIN SELECT RAISE(ABORT,'duplicate team player identity across record types'); END");
            s.execute("CREATE TRIGGER trg_team_player_identity_update " +
                    "BEFORE UPDATE OF tid,pid,record_type,snapshot_round ON team_player_relational " +
                    "WHEN EXISTS (SELECT 1 FROM team_player_relational existing " +
                    "WHERE existing.tid=NEW.tid AND existing.pid=NEW.pid " +
                    "AND existing.snapshot_round=NEW.snapshot_round " +
                    "AND existing.rowid<>OLD.rowid) " +
                    "BEGIN SELECT RAISE(ABORT,'duplicate team player identity across record types'); END");
        }
    }

    private static void updateSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v3 (version INTEGER NOT NULL CHECK(version=3))");
            s.execute("INSERT INTO schema_version_v3(version) VALUES(3)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v3 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            p.executeUpdate();
        }
    }

    static boolean hasIdentityProtection(Connection c) throws SQLException {
        boolean tidInPrimaryKey = false;
        boolean pidInPrimaryKey = false;
        boolean roundInPrimaryKey = false;
        boolean recordTypeInPrimaryKey = false;
        int primaryKeyColumns = 0;
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("PRAGMA table_info(team_player_relational)")) {
            while (r.next()) {
                if (r.getInt("pk") <= 0) continue;
                primaryKeyColumns++;
                String name = r.getString("name");
                if ("tid".equalsIgnoreCase(name)) tidInPrimaryKey = true;
                if ("pid".equalsIgnoreCase(name)) pidInPrimaryKey = true;
                if ("snapshot_round".equalsIgnoreCase(name)) roundInPrimaryKey = true;
                if ("record_type".equalsIgnoreCase(name)) recordTypeInPrimaryKey = true;
            }
        }
        if (!tidInPrimaryKey || !pidInPrimaryKey || !roundInPrimaryKey) return false;
        if (!recordTypeInPrimaryKey) return primaryKeyColumns == 3;
        if (primaryKeyColumns != 4) return false;
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT COUNT(*) FROM sqlite_master WHERE type='trigger' " +
                     "AND name IN ('trg_team_player_identity_insert','trg_team_player_identity_update')")) {
            return r.next() && r.getInt(1) == 2;
        }
    }

    private static boolean tableExists(Connection c, String name) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, name);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }
}
