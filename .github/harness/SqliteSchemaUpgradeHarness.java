import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

/** Verifies the single initial SQLite schema; intermediate SQLite upgrades are unsupported. */
public final class SqliteSchemaUpgradeHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sqlite-schema-bootstrap-");
        Path databaseFile = root.resolve("asistente.db");
        SqliteDatabase database = new SqliteDatabase(databaseFile.toFile(), true);
        database.initialize();

        try (Connection connection = database.openConnection()) {
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet result = statement.executeQuery("SELECT version FROM schema_version")) {
                if (!result.next() || result.getInt(1) != 1)
                    throw new AssertionError("A fresh installation must create schema 1 directly");
            }
            assertColumn(connection, "team_player_relational", "snapshot_round");
            assertColumn(connection, "player_transfer_provenance", "seller_tid");
            assertColumn(connection, "app_user", "parent_user_id");
            assertColumn(connection, "app_user", "account_deletion_requested_at");
            int transferKeyColumns = 0;
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet columns = statement.executeQuery("PRAGMA table_info(player_transfer_provenance)")) {
                while (columns.next()) if (columns.getInt("pk") > 0) transferKeyColumns++;
            }
            if (transferKeyColumns != 3)
                throw new AssertionError("Transfer provenance must be keyed by destination, player and tenure");
        }

        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        java.util.Map<Integer, String> players = new java.util.LinkedHashMap<Integer, String>();
        players.put(Integer.valueOf(42), "player");
        players.put(Integer.valueOf(0), "test-player");
        dao.save(123, "PLAYER", 0, players);
        if (!"test-player".equals(dao.load(123, "PLAYER", 0).get(Integer.valueOf(0))))
            throw new AssertionError("Fresh schema must accept synthetic PID zero");
        if (!"player".equals(dao.load(123, "PLAYER", 0).get(Integer.valueOf(42))))
            throw new AssertionError("Saving PID zero lost the ordinary player");

        Path intermediateFile = root.resolve("intermediate.db");
        try (Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + intermediateFile);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)");
            statement.execute("INSERT INTO schema_version(version) VALUES(2)");
            statement.execute("CREATE TABLE disposable_test_data(value TEXT)");
        }
        boolean rejected = false;
        try {
            new SqliteDatabase(intermediateFile.toFile(), true).initialize();
        } catch (SQLException expected) {
            rejected = expected.getMessage().contains("Unsupported SQLite schema");
                    // An intermediate test database is deliberately not an upgrade source.
        }
        if (!rejected) throw new AssertionError("Intermediate SQLite databases must not be upgraded");
        try (Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + intermediateFile);
             Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("SELECT version FROM schema_version")) {
            if (!result.next() || result.getInt(1) != 2)
                throw new AssertionError("Rejected intermediate database was modified");
        }

        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            if (!result.next() || !"ok".equalsIgnoreCase(result.getString(1)))
                throw new AssertionError("Fresh SQLite schema failed integrity_check");
        }
        delete(root.toFile());
    }

    private static void assertColumn(Connection connection, String table, String expected) throws Exception {
        try (Statement statement = connection.createStatement();
             java.sql.ResultSet columns = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (columns.next()) if (expected.equalsIgnoreCase(columns.getString("name"))) return;
        }
        throw new AssertionError("Fresh schema is missing " + table + "." + expected);
    }

    private static void delete(java.io.File file) {
        if (file.isDirectory()) {
            java.io.File[] children = file.listFiles();
            if (children != null) for (java.io.File child : children) delete(child);
        }
        file.delete();
    }
}
