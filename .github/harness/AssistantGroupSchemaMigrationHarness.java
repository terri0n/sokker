package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/** Verifies v6->v7 cleanup, group preservation and rollback on unique legacy data. */
public final class AssistantGroupSchemaMigrationHarness {
    private static final String V6_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player";
    private static final String V7_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source";

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("assistant-group-v6-v7-").toFile();
        File file = new File(root, "asistente.db");
        createV6(file, false);
        SqliteDatabase database = new SqliteDatabase(file, true);
        int removed = AssistantGroupSchemaMigration.migrateIfRequired(database);
        require(removed == 5, "Expected four retired tables and one legacy column removal, got " + removed);
        require(AssistantGroupSchemaMigration.migrateIfRequired(database) == -1,
                "A completed v7 migration must not run again");
        TeamPlayerIdentityMigration.migrateIfRequired(database);
        require(TeamPlayerAgeRepairMigration.migrateIfRequired(database) == -1,
                "The age migration must accept schema v7 without rerunning");
        require(PlayerGroupTeamMigration.migrateIfRequired(database) == -1,
                "The team-group migration must accept schema v7 without rerunning");
        require(PlayerGroupAssignmentMigration.migrateIfRequired(database) == -1,
                "The player-group migration must accept schema v7 without rerunning");
        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 7, "Schema version was not advanced");
            require(V7_ID.equals(string(c, "SELECT schema_id FROM schema_identity")), "Wrong v7 identity");
            require(!columnExists(c, "team_player_relational", "legacy_demarcation"),
                    "Legacy player demarcation column remains");
            require(!tableExists(c, "team_junior_snapshot"), "Legacy junior snapshot table remains");
            require(!tableExists(c, "team_player_record_visibility"), "Legacy visibility table remains");
            require(!tableExists(c, "legacy_import_manifest"), "Legacy import manifest remains");
            require(!tableExists(c, "migration_marker"), "Legacy migration marker remains");
            require(scalar(c, "SELECT assistant_group_id FROM team_player_relational WHERE tid=500 AND pid=10") == 7,
                    "The explicit custom group was not preserved");
            require(scalar(c, "SELECT COUNT(*) FROM team_player_snapshot WHERE tid=500 AND pid=10") == 1,
                    "Player snapshots were modified during v7 migration");
            require(scalar(c, "SELECT COUNT(*) FROM team_player_snapshot_extension") == 1,
                    "Snapshot extension data was modified during v7 migration");
            try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("PRAGMA foreign_key_check")) {
                require(!r.next(), "Foreign-key violations remain after v7 migration");
            }
            try (Statement q = c.createStatement(); ResultSet r = q.executeQuery("PRAGMA integrity_check")) {
                require(r.next() && "ok".equalsIgnoreCase(r.getString(1)), "Migrated database failed integrity_check");
            }
        }

        File unsafe = new File(root, "unsafe.db");
        createV6(unsafe, true);
        boolean rejected = false;
        try {
            AssistantGroupSchemaMigration.migrateIfRequired(new SqliteDatabase(unsafe, true));
        } catch (java.sql.SQLException expected) {
            rejected = expected.getMessage().contains("unique junior snapshot data");
        }
        require(rejected, "Unique legacy junior data must block the migration");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + unsafe.getAbsolutePath())) {
            require(scalar(c, "SELECT version FROM schema_version") == 6, "Failed migration changed the schema version");
            require(columnExists(c, "team_player_relational", "assistant_demarcation"),
                    "Failed migration removed the legacy column");
            require(tableExists(c, "team_junior_snapshot"), "Failed migration dropped unique junior data");
        }
        delete(root);
        System.out.println("AssistantGroupSchemaMigrationHarness: OK");
    }

    private static void createV6(File file, boolean uniqueJunior) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("CREATE TABLE schema_version(version INTEGER NOT NULL CHECK(version=6))");
            s.execute("INSERT INTO schema_version VALUES(6)");
            s.execute("CREATE TABLE schema_identity(schema_id TEXT NOT NULL)");
            try (PreparedStatement p = c.prepareStatement("INSERT INTO schema_identity VALUES(?)")) {
                p.setString(1, V6_ID); p.executeUpdate();
            }
            s.execute("CREATE TABLE player_group(group_id INTEGER PRIMARY KEY,tid INTEGER,code TEXT,name TEXT NOT NULL,sort_order INTEGER NOT NULL)");
            s.execute("INSERT INTO player_group VALUES(6,NULL,'OTRA','Other',6)");
            s.execute("INSERT INTO player_group VALUES(7,500,NULL,'Custom',7)");
            s.execute("CREATE TABLE team_player_relational(tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0,name TEXT,legacy_demarcation TEXT," +
                    "assistant_group_id INTEGER NOT NULL REFERENCES player_group(group_id),PRIMARY KEY(tid,pid,snapshot_round))");
            s.execute("CREATE INDEX idx_team_player_relational_group ON team_player_relational(tid,assistant_group_id,pid)");
            s.execute("CREATE TABLE team_player_snapshot(tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL,snapshot_round INTEGER NOT NULL," +
                    "snapshot_index INTEGER NOT NULL,round_no INTEGER,age INTEGER,junior_level INTEGER,junior_weeks INTEGER," +
                    "PRIMARY KEY(tid,pid,snapshot_round,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,snapshot_round) REFERENCES team_player_relational(tid,pid,snapshot_round) ON DELETE CASCADE)");
            s.execute("CREATE TABLE team_player_snapshot_extension(tid INTEGER,pid INTEGER,snapshot_round INTEGER,snapshot_index INTEGER,ordinal INTEGER,value TEXT," +
                    "PRIMARY KEY(tid,pid,snapshot_round,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,snapshot_round,snapshot_index) REFERENCES team_player_snapshot(tid,pid,snapshot_round,snapshot_index))");
            s.execute("CREATE TABLE team_junior_snapshot(tid INTEGER,pid INTEGER,record_type TEXT,snapshot_round INTEGER,round_no INTEGER,age INTEGER,junior_level INTEGER,junior_weeks INTEGER)");
            s.execute("CREATE TABLE team_player_record_visibility(tid INTEGER,pid INTEGER)");
            s.execute("CREATE TABLE legacy_import_manifest(id INTEGER PRIMARY KEY,source TEXT)");
            s.execute("INSERT INTO legacy_import_manifest VALUES(1,'old import')");
            s.execute("CREATE TABLE migration_marker(marker TEXT PRIMARY KEY)");
            s.execute("INSERT INTO migration_marker VALUES('old-import')");
            s.execute("INSERT INTO team_player_relational VALUES(500,10,'JUVENILE',0,'Player','ATT',7)");
            s.execute("INSERT INTO team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index,round_no,age,junior_level,junior_weeks) " +
                    "VALUES(500,10,'JUVENILE',0,0,1200,20,4,2)");
            s.execute("INSERT INTO team_player_snapshot_extension VALUES(500,10,0,0,0,'preserve-me')");
            s.execute("INSERT INTO team_junior_snapshot VALUES(500,10,'JUVENILE',0,1200,20,4,2)");
            if (uniqueJunior)
                s.execute("INSERT INTO team_junior_snapshot VALUES(500,10,'JUVENILE',0,1201,21,5,3)");
        }
    }

    private static int scalar(Connection c, String sql) throws Exception {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new Exception("No result for " + sql);
            return r.getInt(1);
        }
    }

    private static String string(Connection c, String sql) throws Exception {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new Exception("No result for " + sql);
            return r.getString(1);
        }
    }

    private static boolean tableExists(Connection c, String table) throws Exception {
        try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, table);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }

    private static boolean columnExists(Connection c, String table, String column) throws Exception {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (r.next()) if (column.equalsIgnoreCase(r.getString("name"))) return true;
        }
        return false;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
