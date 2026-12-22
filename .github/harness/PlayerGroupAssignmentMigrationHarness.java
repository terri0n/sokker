package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Verifies the complete v5->v8 group migration, historical rows, fallback and safe aborts. */
public final class PlayerGroupAssignmentMigrationHarness {
    private static final String V5_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups";
    private static final String V6_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player";

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("player-group-v5-v6-").toFile();
        File file = new File(root, "asistente.db");
        createV5Database(file, false);
        SqliteDatabase database = new SqliteDatabase(file, true);

        int migrated = PlayerGroupAssignmentMigration.migrateIfRequired(database);
        require(migrated == 1, "Expected one explicit assignment to be migrated, got " + migrated);
        require(PlayerGroupAssignmentMigration.migrateIfRequired(database) == -1,
                "A completed v6 migration must not run again");

        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 6,
                    "Migration did not advance schema version");
            require(V6_ID.equals(string(c, "SELECT schema_id FROM schema_identity")),
                    "Migration wrote the wrong schema identity");
            require(!tableExists(c, "player_group_assignment"),
                    "The legacy assignment table remains in schema v6");
            require(groupId(c, 500, 10, 0) == 7,
                    "The explicit custom group was not migrated to the current player");
            require(groupId(c, 500, 10, 1) == 7,
                    "The explicit current group was not applied to the player's historical row");
            require(groupId(c, 500, 11, 0) == 6,
                    "A player without an explicit assistant assignment did not receive OTRA");
            require(groupId(c, 10, 10, 0) == 6,
                    "A player in another dataset inherited an assignment with the same PID");
            require(groupId(c, 500, 11, 1) == 3,
                    "A backup row did not inherit the player's single current assistant group");
            require(groupId(c, 500, 12, 0) == 6,
                    "A missing demarcation did not fall back to OTRA");
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                require(!r.next(), "Foreign-key violations remain after v6 migration");
            }
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA integrity_check")) {
                require(r.next() && "ok".equalsIgnoreCase(r.getString(1)),
                        "Migrated database failed integrity_check");
            }
        }

        int removedLegacy = AssistantGroupSchemaMigration.migrateIfRequired(database);
        require(removedLegacy >= 1, "The v6->v7 cleanup migration did not run after v5->v6");
        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 7,
                    "A v5 database did not advance through v6 to v7");
            require(!columnExists(c, "team_player_relational", "legacy_demarcation"),
                    "The legacy demarcation column remains after v5->v7 migration");
            require(groupId(c, 500, 10, 0) == 7,
                    "The explicit custom group changed during v6->v7 cleanup");
        }

        int preparedGroups = PlayerGroupSumskillsMigration.migrateIfRequired(database);
        require(preparedGroups == 7, "Expected all seven existing groups to receive sumskill defaults");
        require(PlayerGroupSumskillsMigration.migrateIfRequired(database) == -1,
                "A completed v8 migration must not run again");
        TeamPlayerIdentityMigration.migrateIfRequired(database);
        require(TeamPlayerAgeRepairMigration.migrateIfRequired(database) == -1,
                "The age migration must accept schema v8 without rerunning");
        require(PlayerGroupTeamMigration.migrateIfRequired(database) == -1,
                "The team-group migration must accept schema v8 without rerunning");
        require(PlayerGroupAssignmentMigration.migrateIfRequired(database) == -1,
                "The player-group migration must accept schema v8 without rerunning");
        require(AssistantGroupSchemaMigration.migrateIfRequired(database) == -1,
                "The group cleanup migration must accept schema v8 without rerunning");
        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 8,
                    "The production v5 fixture did not reach schema v8");
            require("sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills".equals(
                    string(c, "SELECT schema_id FROM schema_identity")), "Wrong v8 schema identity");
            String[] weights = {"sumskill_rapidez", "sumskill_tecnica", "sumskill_pases", "sumskill_porteria",
                    "sumskill_defensa", "sumskill_creacion", "sumskill_anotacion"};
            for (String weight : weights) {
                require(columnExists(c, "player_group", weight), "Missing v8 group weight " + weight);
                require(scalar(c, "SELECT COUNT(*) FROM player_group WHERE " + weight + "<>100") == 0,
                        "Existing group weights were not initialized to 100: " + weight);
            }
            require(groupId(c, 500, 10, 0) == 7,
                    "The custom group assignment changed during v7->v8 migration");
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("PRAGMA integrity_check")) {
                require(r.next() && "ok".equalsIgnoreCase(r.getString(1)),
                        "Migrated v8 database failed integrity_check");
            }
        }

        File orphanFile = new File(root, "orphan.db");
        createV5Database(orphanFile, true);
        SqliteDatabase orphanDatabase = new SqliteDatabase(orphanFile, true);
        int migratedWithoutOrphan = PlayerGroupAssignmentMigration.migrateIfRequired(orphanDatabase);
        require(migratedWithoutOrphan == 0,
                "An orphan assignment must be ignored, not counted as migrated");
        try (Connection c = orphanDatabase.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 6,
                    "An orphan assignment prevented the v6 migration");
            require(!tableExists(c, "player_group_assignment"),
                    "The obsolete assignment table was not removed");
            require(groupId(c, 500, 10, 0) == 1,
                    "A player without an explicit assignment did not retain its default group");
            require(scalar(c, "SELECT COUNT(*) FROM team_player_relational WHERE assistant_group_id IS NULL") == 0,
                    "A player was left without an assistant group");
        }

        delete(root);
        System.out.println("PlayerGroupAssignmentMigrationHarness: OK");
    }

    private static void createV5Database(File file, boolean orphan) throws Exception {
        try (Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("CREATE TABLE schema_version(version INTEGER NOT NULL CHECK(version=5))");
            s.execute("INSERT INTO schema_version VALUES(5)");
            s.execute("CREATE TABLE schema_identity(schema_id TEXT NOT NULL)");
            try (PreparedStatement p = c.prepareStatement("INSERT INTO schema_identity(schema_id) VALUES(?)")) {
                p.setString(1, V5_ID);
                p.executeUpdate();
            }
            s.execute("CREATE TABLE player_group(group_id INTEGER PRIMARY KEY,tid INTEGER,code TEXT,name TEXT NOT NULL,sort_order INTEGER NOT NULL)");
            s.execute("CREATE TABLE player_group_assignment(tid INTEGER NOT NULL,pid INTEGER NOT NULL," +
                    "group_id INTEGER NOT NULL REFERENCES player_group(group_id) ON DELETE CASCADE,PRIMARY KEY(tid,pid))");
            s.execute("CREATE TABLE team_player_relational(tid INTEGER NOT NULL,pid INTEGER NOT NULL," +
                    "record_type TEXT NOT NULL,snapshot_round INTEGER NOT NULL DEFAULT 0,legacy_demarcation TEXT," +
                    "PRIMARY KEY(tid,pid,snapshot_round))");
            s.execute("CREATE TABLE team_player_snapshot(tid INTEGER,pid INTEGER,record_type TEXT,snapshot_round INTEGER," +
                    "snapshot_index INTEGER,round_no INTEGER,training_position TEXT)");

            s.execute("INSERT INTO player_group VALUES(1,NULL,'GK','Goalkeepers',1)");
            s.execute("INSERT INTO player_group VALUES(2,NULL,'DEF','Defenders',2)");
            s.execute("INSERT INTO player_group VALUES(3,NULL,'MID','Midfielders',3)");
            s.execute("INSERT INTO player_group VALUES(4,NULL,'ATT','Forwards',4)");
            s.execute("INSERT INTO player_group VALUES(5,NULL,'BANQUILLO','Bench',5)");
            s.execute("INSERT INTO player_group VALUES(6,NULL,'OTRA','Other',6)");
            s.execute("INSERT INTO player_group VALUES(7,500,NULL,'Custom group',7)");
            s.execute("INSERT INTO team_player_relational VALUES(500,10,'PLAYER',0,'GK')");
            s.execute("INSERT INTO team_player_relational VALUES(500,10,'PLAYER_HISTORY',1,'ATT')");
            s.execute("INSERT INTO team_player_relational VALUES(500,11,'PLAYER',0,'DEF')");
            s.execute("INSERT INTO team_player_relational VALUES(500,11,'PLAYER_HISTORY',1,'ATT')");
            s.execute("INSERT INTO team_player_relational VALUES(500,12,'PLAYER',0,NULL)");
            s.execute("INSERT INTO team_player_relational VALUES(10,10,'PLAYER',0,'ATT')");
            s.execute("INSERT INTO team_player_snapshot VALUES(500,10,'PLAYER',0,0,1200,'GK')");
            s.execute("INSERT INTO team_player_snapshot VALUES(500,10,'PLAYER_HISTORY',1,0,1199,'ATT')");
            s.execute("INSERT INTO team_player_snapshot VALUES(500,11,'PLAYER',0,0,1200,'MID')");
            s.execute("INSERT INTO team_player_snapshot VALUES(500,11,'PLAYER_HISTORY',1,0,1199,'ATT')");
            s.execute("INSERT INTO team_player_snapshot VALUES(500,12,'PLAYER',0,0,1200,NULL)");
            try (PreparedStatement p = c.prepareStatement(
                    "INSERT INTO player_group_assignment(tid,pid,group_id) VALUES(500,?,7)")) {
                p.setInt(1, orphan ? 99 : 10);
                p.executeUpdate();
            }
        }
    }

    private static int groupId(Connection c, int tid, int pid, int snapshotRound) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT assistant_group_id FROM team_player_relational WHERE tid=? AND pid=? AND snapshot_round=?")) {
            q.setInt(1, tid);
            q.setInt(2, pid);
            q.setInt(3, snapshotRound);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new SQLException("Missing player " + pid);
                return r.getInt(1);
            }
        }
    }

    private static int scalar(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new SQLException("No result for " + sql);
            return r.getInt(1);
        }
    }

    private static String string(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            if (!r.next()) throw new SQLException("No result for " + sql);
            return r.getString(1);
        }
    }

    private static boolean tableExists(Connection c, String table) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, table);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }

    private static boolean columnExists(Connection c, String table, String column) throws SQLException {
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
