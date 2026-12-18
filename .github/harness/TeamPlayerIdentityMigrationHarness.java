package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Exercises independent v2->v3 identity and v3->v4 age-repair migrations. */
public final class TeamPlayerIdentityMigrationHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("team-player-identity-v2-").toFile();
        File databaseFile = new File(root, "asistente.db");
        createVersionTwoDatabase(databaseFile);
        SqliteDatabase database = new SqliteDatabase(databaseFile, true);

        TeamPlayerIdentityMigration.migrateIfRequired(database);
        TeamPlayerIdentityMigration.migrateIfRequired(database);

        try (Connection connection = database.openConnection()) {
            require(scalar(connection, "SELECT version FROM schema_version") == 3,
                    "Identity migration must stop at schema v3");
            require("sokker-native-relational-import-ntdb-aware-player-identity".equals(
                    string(connection, "SELECT schema_id FROM schema_identity")),
                    "Identity migration schema identity was not upgraded");
            require(scalar(connection, "SELECT age FROM team_player_snapshot WHERE pid=100 AND round_no=1221") == 21,
                    "The v2->v3 identity migration must not run the age repair");
            require(scalar(connection, "SELECT COUNT(*) FROM team_player_relational WHERE pid=100 AND snapshot_round=0") == 1,
                    "Duplicate historical parent was not removed");
            require("PLAYER".equals(string(connection,
                    "SELECT record_type FROM team_player_relational WHERE pid=100 AND snapshot_round=0")),
                    "The current player row was not retained");
            require(scalar(connection, "SELECT COUNT(*) FROM team_player_snapshot WHERE pid=100 AND snapshot_round=0") == 2,
                    "Current snapshots were not retained");
            require(scalar(connection, "SELECT COUNT(*) FROM team_player_snapshot_extension WHERE pid=100 AND snapshot_round=0") == 1,
                    "Historical extensions were not removed with their duplicate row");
            require(scalar(connection, "SELECT COUNT(*) FROM team_player_relational WHERE pid=101") == 1,
                    "A non-duplicate historical player was removed");
            require(scalar(connection, "SELECT COUNT(*) FROM sqlite_master WHERE type='trigger' " +
                    "AND name IN ('trg_team_player_identity_insert','trg_team_player_identity_update')") == 2,
                    "In-place identity triggers are missing");
        }

        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TRIGGER reject_v4_marker BEFORE UPDATE ON schema_identity " +
                    "BEGIN SELECT RAISE(ABORT,'test rollback'); END");
        }
        boolean failedAtomically = false;
        try {
            TeamPlayerAgeRepairMigration.migrateIfRequired(database);
        } catch (SQLException expected) {
            failedAtomically = true;
        }
        require(failedAtomically, "The test trigger did not abort the v3->v4 migration");
        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement()) {
            require(scalar(connection, "SELECT version FROM schema_version") == 3,
                    "A failed age repair must leave the schema at v3");
            require(scalar(connection, "SELECT age FROM team_player_snapshot WHERE pid=100 AND round_no=1221") == 21,
                    "A failed age repair must roll back its data changes");
            statement.execute("DROP TRIGGER reject_v4_marker");
        }

        int corrected = TeamPlayerAgeRepairMigration.migrateIfRequired(database);
        require(corrected == 1, "Expected exactly one premature round-1221 age correction, got " + corrected);
        require(TeamPlayerAgeRepairMigration.migrateIfRequired(database) == -1,
                "The v3->v4 age repair must not run again after migration");
        TeamPlayerIdentityMigration.migrateIfRequired(database);
        try (Connection connection = database.openConnection()) {
            require(scalar(connection, "SELECT version FROM schema_version") == 4,
                    "Age repair migration did not upgrade schema to v4");
            require("sokker-native-relational-import-ntdb-aware-player-identity-age-repair".equals(
                    string(connection, "SELECT schema_id FROM schema_identity")),
                    "Age repair migration schema identity was not upgraded");
            require(scalar(connection, "SELECT age FROM team_player_snapshot WHERE pid=100 AND round_no=1221") == 20,
                    "Round 1221 age was not restored to the round 1220 age");
            require(scalar(connection, "SELECT age FROM team_player_snapshot WHERE pid=102 AND round_no=1221") == 21,
                    "A backup snapshot generation was modified");
            require(scalar(connection, "SELECT age FROM team_player_snapshot WHERE pid=103 AND round_no=1221") == 21,
                    "An ambiguous round 1220 age was modified");
        }

        boolean duplicateRejected = false;
        try (Connection connection = database.openConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO team_player_relational(tid,pid,record_type,snapshot_round) VALUES(1,100,'PLAYER_HISTORY',0)")) {
            insert.executeUpdate();
        } catch (SQLException expected) {
            duplicateRejected = true;
        }
        require(duplicateRejected, "The identity trigger accepted a cross-type duplicate PID");

        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA defer_foreign_keys=ON");
                statement.executeUpdate("UPDATE team_player_relational SET record_type='PLAYER_HISTORY' WHERE tid=1 AND pid=100");
                statement.executeUpdate("UPDATE team_player_snapshot SET record_type='PLAYER_HISTORY' WHERE tid=1 AND pid=100");
                statement.executeUpdate("UPDATE team_player_snapshot_extension SET record_type='PLAYER_HISTORY' WHERE tid=1 AND pid=100");
            }
            connection.commit();
        }
        boolean secondTypeRejected = false;
        try (Connection connection = database.openConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO team_player_relational(tid,pid,record_type,snapshot_round) VALUES(1,100,'PLAYER',0)")) {
            insert.executeUpdate();
        } catch (SQLException expected) {
            secondTypeRejected = true;
        }
        require(secondTypeRejected, "The identity trigger did not protect a reclassified player");
        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA foreign_key_check")) {
            require(!result.next(), "Foreign-key violations remain after migration and reclassification");
        }

        File[] files = root.listFiles();
        require(files != null, "Cannot inspect migration directory");
        for (File file : files) {
            if (databaseFile.equals(file)) continue;
            require("asistente.db-journal".equals(file.getName()) && file.length() == 0L,
                    "The migration created an unexpected database copy or backup file: " + file);
        }
        System.out.println("TeamPlayerIdentityMigrationHarness: OK");
    }

    private static void createVersionTwoDatabase(File file) throws Exception {
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL CHECK(version=2))");
            statement.execute("INSERT INTO schema_version VALUES(2)");
            statement.execute("CREATE TABLE schema_identity(schema_id TEXT NOT NULL)");
            statement.execute("INSERT INTO schema_identity VALUES('sokker-native-relational-import-ntdb-aware')");
            statement.execute("CREATE TABLE team_player_relational(" +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL,snapshot_round INTEGER NOT NULL," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            statement.execute("CREATE TABLE team_player_snapshot(" +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL,snapshot_round INTEGER NOT NULL," +
                    "snapshot_index INTEGER NOT NULL,round_no INTEGER,age INTEGER," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round) " +
                    "REFERENCES team_player_relational(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE team_player_snapshot_extension(" +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL,snapshot_round INTEGER NOT NULL," +
                    "snapshot_index INTEGER NOT NULL,ordinal INTEGER NOT NULL,value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round,snapshot_index) " +
                    "REFERENCES team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index) ON DELETE CASCADE)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,100,'PLAYER',0)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,100,'PLAYER_HISTORY',0)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,101,'PLAYER_HISTORY',0)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,100,'PLAYER',1)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,102,'PLAYER',1)");
            statement.execute("INSERT INTO team_player_relational VALUES(1,103,'PLAYER',0)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,100,'PLAYER',0,0,1220,20)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,100,'PLAYER',0,1,1221,21)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,100,'PLAYER_HISTORY',0,0,1220,19)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,101,'PLAYER_HISTORY',0,0,1220,18)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,100,'PLAYER',1,0,1220,20)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,102,'PLAYER',1,0,1220,20)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,102,'PLAYER',1,1,1221,21)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,103,'PLAYER',0,0,1220,19)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,103,'PLAYER',0,1,1220,20)");
            statement.execute("INSERT INTO team_player_snapshot VALUES(1,103,'PLAYER',0,2,1221,21)");
            statement.execute("INSERT INTO team_player_snapshot_extension VALUES(1,100,'PLAYER',0,0,0,'keep')");
            statement.execute("INSERT INTO team_player_snapshot_extension VALUES(1,100,'PLAYER_HISTORY',0,0,0,'delete')");
        }
    }

    private static int scalar(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            if (!result.next()) throw new SQLException("No scalar result for " + sql);
            return result.getInt(1);
        }
    }

    private static String string(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(sql)) {
            if (!result.next()) throw new SQLException("No scalar result for " + sql);
            return result.getString(1);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
