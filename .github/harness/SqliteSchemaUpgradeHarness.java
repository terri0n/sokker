import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

/** Verifies schema v6 upgrades without losing existing rows and accepts PID zero. */
public final class SqliteSchemaUpgradeHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sqlite-schema-upgrade-");
        SqliteDatabase database = new SqliteDatabase(root.resolve("asistente.db").toFile(), true);
        database.initialize();

        try (Connection connection = database.openConnection(); Statement statement = connection.createStatement()) {
            statement.execute("DROP INDEX IF EXISTS idx_team_player_lookup");
            statement.execute("DROP TABLE team_player");
            statement.execute("CREATE TABLE team_player (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>0), " +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY')), " +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, serialized_data TEXT NOT NULL, " +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            try (PreparedStatement insert = connection.prepareStatement(
                    "INSERT INTO team_player(tid,pid,record_type,snapshot_round,serialized_data) VALUES(123,42,'PLAYER',0,'old-player')")) {
                insert.executeUpdate();
            }
            statement.execute("DROP TABLE IF EXISTS player_transfer_provenance");
            statement.execute("CREATE TABLE player_transfer_provenance (" +
                    "destination_tid INTEGER NOT NULL, pid INTEGER NOT NULL, " +
                    "transfer_round INTEGER NOT NULL, updated_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(destination_tid,pid))");
            statement.execute("INSERT INTO player_transfer_provenance(destination_tid,pid,transfer_round,updated_at) " +
                    "VALUES(123,42,1210,1)");
            statement.execute("UPDATE schema_version SET version=6");
        }

        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        if (!"old-player".equals(dao.load(123, "PLAYER", 0).get(42)))
            throw new AssertionError("Schema upgrade lost an existing player row");
        if (!Integer.valueOf(1210).equals(dao.loadTransferRound(123, 42)))
            throw new AssertionError("Schema upgrade lost existing transfer-round provenance");
        boolean sellerColumnFound = false;
        int provenancePrimaryKeyColumns = 0;
        try (Connection connection = database.openConnection();
             java.sql.ResultSet columns = connection.createStatement().executeQuery("PRAGMA table_info(player_transfer_provenance)")) {
            while (columns.next()) {
                if ("seller_tid".equalsIgnoreCase(columns.getString("name"))) sellerColumnFound = true;
                if (columns.getInt("pk") > 0) provenancePrimaryKeyColumns++;
            }
        }
        if (!sellerColumnFound) throw new AssertionError("Schema upgrade did not add seller_tid");
        if (provenancePrimaryKeyColumns != 3)
            throw new AssertionError("Schema upgrade did not migrate provenance to a per-tenure primary key");
        java.util.Map<Integer, String> upgradedPlayers = new java.util.LinkedHashMap<Integer, String>();
        upgradedPlayers.put(Integer.valueOf(42), "old-player");
        upgradedPlayers.put(Integer.valueOf(0), "test-player");
        dao.save(123, "PLAYER", 0, upgradedPlayers);
        if (!"test-player".equals(dao.load(123, "PLAYER", 0).get(0)))
            throw new AssertionError("Upgraded schema does not accept synthetic PID zero");
        if (!"old-player".equals(dao.load(123, "PLAYER", 0).get(42)))
            throw new AssertionError("Saving PID zero lost an existing player");
        try (Connection connection = database.openConnection(); Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            if (!result.next() || !"ok".equalsIgnoreCase(result.getString(1)))
                throw new AssertionError("SQLite integrity check failed after schema upgrade");
        }
        verifyVersionEightTenureMigration(root);
        delete(root.toFile());
    }

    private static void verifyVersionEightTenureMigration(Path root) throws Exception {
        Path oldFile = root.resolve("v8/old.db");
        Files.createDirectories(oldFile.getParent());
        try (Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + oldFile.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)");
            statement.execute("INSERT INTO schema_version(version) VALUES(8)");
            statement.execute("CREATE TABLE player_transfer_provenance (" +
                    "destination_tid INTEGER NOT NULL, pid INTEGER NOT NULL, " +
                    "transfer_round INTEGER NOT NULL, seller_tid INTEGER, updated_at INTEGER NOT NULL, " +
                    "PRIMARY KEY(destination_tid,pid))");
            statement.execute("INSERT INTO player_transfer_provenance(destination_tid,pid,transfer_round,seller_tid,updated_at) " +
                    "VALUES(456,789,1300,321,10)");
        }
        SqliteDatabase upgraded = new SqliteDatabase(oldFile.toFile(), true);
        upgraded.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(upgraded);
        if (!Integer.valueOf(1300).equals(dao.loadTransferRound(456, 789))
                || !Integer.valueOf(321).equals(dao.loadTransferSellerTid(456, 789))) {
            throw new AssertionError("Schema v8 upgrade lost transfer episode data");
        }
        int primaryKeyColumns = 0;
        try (Connection connection = upgraded.openConnection();
             java.sql.ResultSet columns = connection.createStatement().executeQuery("PRAGMA table_info(player_transfer_provenance)")) {
            while (columns.next()) if (columns.getInt("pk") > 0) primaryKeyColumns++;
        }
        if (primaryKeyColumns != 3)
            throw new AssertionError("Schema v8 provenance was not migrated to the per-tenure key");
    }

    private static void delete(java.io.File file) {
        if (file.isDirectory()) {
            java.io.File[] children = file.listFiles();
            if (children != null) for (java.io.File child : children) delete(child);
        }
        file.delete();
    }
}
