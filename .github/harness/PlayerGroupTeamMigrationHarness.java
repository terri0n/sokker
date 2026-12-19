package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;

/** Exercises v4->v5 player-group ownership migration, winner selection and rollback. */
public final class PlayerGroupTeamMigrationHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("player-group-team-v4-").toFile();
        File file = new File(root, "asistente.db");
        createV4Database(file);
        SqliteDatabase database = new SqliteDatabase(file, true);

        try (Connection c = database.openConnection(); Statement s = c.createStatement()) {
            s.execute("CREATE TRIGGER reject_v5_marker BEFORE UPDATE ON schema_identity " +
                    "BEGIN SELECT RAISE(ABORT,'test rollback'); END");
        }
        boolean rolledBack = false;
        try {
            PlayerGroupTeamMigration.migrateIfRequired(database);
        } catch (SQLException expected) {
            rolledBack = true;
        }
        require(rolledBack, "The marker trigger did not abort the migration");
        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 4,
                    "Failed migration changed schema_version");
            require(columnExists(c, "player_group", "user_id"),
                    "Failed migration left the new group schema behind");
            require(scalar(c, "SELECT COUNT(*) FROM player_group_assignment") == 7,
                    "Failed migration changed player assignments");
            try (Statement s = c.createStatement()) { s.execute("DROP TRIGGER reject_v5_marker"); }
        }

        int copied = PlayerGroupTeamMigration.migrateIfRequired(database);
        require(copied == 4, "Expected four preserved assignments, got " + copied);
        require(PlayerGroupTeamMigration.migrateIfRequired(database) == -1,
                "A completed v5 migration must not run again");

        try (Connection c = database.openConnection()) {
            require(scalar(c, "SELECT version FROM schema_version") == 5,
                    "Migration did not advance schema version");
            require("sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups"
                    .equals(string(c, "SELECT schema_id FROM schema_identity")),
                    "Migration schema identity is incorrect");
            require(!columnExists(c, "player_group", "user_id")
                            && !columnExists(c, "player_group_assignment", "user_id"),
                    "User ownership columns remain in v5");
            require(scalar(c, "SELECT COUNT(*) FROM player_group_assignment WHERE tid=100 AND pid=1") == 1,
                    "Duplicate account assignments were not consolidated");
            require(groupName(c, 100, 1).equals("Strikers"),
                    "The account with the newest club round did not win");
            require(groupName(c, 100, 2).equals("common.goalkeepers"),
                    "Shared default assignment was not used as fallback");
            require(scalar(c, "SELECT COUNT(*) FROM player_group WHERE tid=100 AND name='Reserve'") == 1,
                    "An unassigned custom group of the winning account was not retained");
            require(groupName(c, 200, 4).equals("Strikers"),
                    "A custom group used by the winner in another team was not copied");
            require(groupName(c, 300, 5).equals("Left") || groupName(c, 300, 5).equals("Right"),
                    "The exact tie did not resolve to one randomly selected account");
            require(scalar(c, "SELECT COUNT(*) FROM player_group WHERE tid=300") == 1,
                    "Both sides of an exact account tie were retained");
            require(scalar(c, "SELECT COUNT(*) FROM player_group WHERE tid=100 AND name='Defenders'") == 0,
                    "A losing account's custom group was incorrectly merged");
            try (Statement s = c.createStatement();
                 ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                require(!r.next(), "Foreign-key violations remain after migration");
            }
            boolean crossTeamRejected = false;
            try (PreparedStatement insert = c.prepareStatement(
                    "INSERT INTO player_group_assignment(tid,pid,group_id) VALUES(200,99,?)")) {
                insert.setInt(1, groupId(c, 100, "Reserve"));
                insert.executeUpdate();
            } catch (SQLException expected) {
                crossTeamRejected = true;
            }
            require(crossTeamRejected, "A team was allowed to use another team's custom group");
            try (Statement s = c.createStatement();
                 ResultSet r = s.executeQuery("PRAGMA integrity_check")) {
                require(r.next() && "ok".equalsIgnoreCase(r.getString(1)),
                        "Migrated database failed integrity_check");
            }
        }
        delete(root);
        System.out.println("PlayerGroupTeamMigrationHarness: OK");
    }

    private static void createV4Database(File file) throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("PRAGMA foreign_keys=ON");
            s.execute("CREATE TABLE schema_version(version INTEGER NOT NULL CHECK(version=4))");
            s.execute("INSERT INTO schema_version VALUES(4)");
            s.execute("CREATE TABLE schema_identity(schema_id TEXT NOT NULL)");
            s.execute("INSERT INTO schema_identity VALUES(" +
                    "'sokker-native-relational-import-ntdb-aware-player-identity-age-repair')");
            s.execute("CREATE TABLE app_user(user_id INTEGER PRIMARY KEY,login TEXT,updated_at INTEGER,user_type TEXT)");
            s.execute("CREATE TABLE app_user_account(user_id INTEGER PRIMARY KEY,club_tid TEXT,club_round TEXT)");
            s.execute("CREATE TABLE player_group(group_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "user_id INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE,code TEXT,name TEXT NOT NULL," +
                    "sort_order INTEGER NOT NULL," +
                    "CHECK((user_id IS NULL AND code IS NOT NULL) OR (user_id IS NOT NULL AND code IS NULL)))");
            s.execute("CREATE TABLE player_group_assignment(user_id INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL," +
                    "group_id INTEGER NOT NULL REFERENCES player_group(group_id) ON DELETE CASCADE)");
            s.execute("CREATE UNIQUE INDEX uq_player_group_default_code ON player_group(code) WHERE user_id IS NULL");
            s.execute("CREATE UNIQUE INDEX uq_player_group_user_name ON player_group(user_id,lower(name)) WHERE user_id IS NOT NULL");
            s.execute("CREATE UNIQUE INDEX uq_player_group_assignment_default ON player_group_assignment(tid,pid) WHERE user_id IS NULL");
            s.execute("CREATE UNIQUE INDEX uq_player_group_assignment_user ON player_group_assignment(user_id,tid,pid) WHERE user_id IS NOT NULL");
            s.execute("CREATE INDEX idx_player_group_assignment_group ON player_group_assignment(group_id)");

            long date16 = Instant.parse("2026-12-16T12:00:00Z").toEpochMilli();
            long date17 = Instant.parse("2026-12-17T12:00:00Z").toEpochMilli();
            insertUser(c, 10, "winner", date16, "100", "1100");
            insertUser(c, 11, "older-round", date17, "100", "1099");
            insertUser(c, 12, "other-team", date17, "200", "1080");
            insertUser(c, 13, "tie-left", date16, "300", "1080");
            insertUser(c, 14, "tie-right", date16, "300", "1080");

            insertGroup(c, 1, null, "GK", "common.goalkeepers", 1);
            insertGroup(c, 10, 10, null, "Strikers", 7);
            insertGroup(c, 11, 10, null, "Reserve", 8);
            insertGroup(c, 12, 11, null, "Defenders", 7);
            insertGroup(c, 13, 12, null, "Midfielders", 7);
            insertGroup(c, 14, 13, null, "Left", 7);
            insertGroup(c, 15, 14, null, "Right", 7);

            insertAssignment(c, 10, 100, 1, 10);
            insertAssignment(c, 11, 100, 1, 12);
            insertAssignment(c, null, 100, 2, 1);
            insertAssignment(c, 10, 200, 4, 10);
            insertAssignment(c, 12, 200, 3, 13);
            insertAssignment(c, 13, 300, 5, 14);
            insertAssignment(c, 14, 300, 5, 15);
        }
    }

    private static void insertUser(Connection c, int id, String login, long updatedAt,
            String tid, String round) throws SQLException {
        try (PreparedStatement u = c.prepareStatement(
                "INSERT INTO app_user(user_id,login,updated_at,user_type) VALUES(?,?,?,'ACCOUNT')");
             PreparedStatement a = c.prepareStatement(
                "INSERT INTO app_user_account(user_id,club_tid,club_round) VALUES(?,?,?)")) {
            u.setInt(1, id); u.setString(2, login); u.setLong(3, updatedAt); u.executeUpdate();
            a.setInt(1, id); a.setString(2, tid); a.setString(3, round); a.executeUpdate();
        }
    }

    private static void insertGroup(Connection c, int id, Integer userId,
            String code, String name, int order) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO player_group(group_id,user_id,code,name,sort_order) VALUES(?,?,?,?,?)")) {
            p.setInt(1, id);
            if (userId == null) p.setNull(2, java.sql.Types.INTEGER); else p.setInt(2, userId);
            p.setString(3, code); p.setString(4, name); p.setInt(5, order); p.executeUpdate();
        }
    }

    private static void insertAssignment(Connection c, Integer userId, int tid, int pid, int groupId)
            throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO player_group_assignment(user_id,tid,pid,group_id) VALUES(?,?,?,?)")) {
            if (userId == null) p.setNull(1, java.sql.Types.INTEGER); else p.setInt(1, userId);
            p.setInt(2, tid); p.setInt(3, pid); p.setInt(4, groupId); p.executeUpdate();
        }
    }

    private static String groupName(Connection c, int tid, int pid) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT g.name FROM player_group_assignment a JOIN player_group g ON g.group_id=a.group_id " +
                "WHERE a.tid=? AND a.pid=?")) {
            q.setInt(1, tid); q.setInt(2, pid);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new AssertionError("Missing group assignment for " + tid + "/" + pid);
                return r.getString(1);
            }
        }
    }

    private static int groupId(Connection c, int tid, String name) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT group_id FROM player_group WHERE tid=? AND name=?")) {
            q.setInt(1, tid); q.setString(2, name);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new SQLException("Missing group " + name);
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
