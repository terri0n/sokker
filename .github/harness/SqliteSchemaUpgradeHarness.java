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
        verifyVersionSeventeenRelationalRoundMigration(root);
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


    /** Rebuilds a genuine v17 typed schema and verifies a lossless v18 upgrade. */
    private static void verifyVersionSeventeenRelationalRoundMigration(Path root) throws Exception {
        Path oldFile = root.resolve("v17/old.db");
        Files.createDirectories(oldFile.getParent());
        SqliteDatabase seed = new SqliteDatabase(oldFile.toFile(), true);
        seed.initialize();
        try (Connection connection = seed.openConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            statement.execute("DROP TABLE team_player_snapshot_extension");
            statement.execute("DROP TABLE team_player_snapshot");
            statement.execute("DROP TABLE team_player_relational");
            statement.execute("CREATE TABLE team_player_relational (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0)," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                    "is_junior INTEGER NOT NULL CHECK(is_junior IN (0,1))," +
                    "name TEXT, assistant_demarcation TEXT, country_id INTEGER, updated_at INTEGER," +
                    "updated INTEGER NOT NULL CHECK(updated IN (0,1)), cards INTEGER, national_team INTEGER," +
                    "injury INTEGER, sale_status INTEGER, notes TEXT, salary INTEGER, height INTEGER, weight INTEGER," +
                    "bmi INTEGER, talent REAL, highlight INTEGER NOT NULL CHECK(highlight IN (0,1))," +
                    "color TEXT, former_owner_login TEXT, bot INTEGER NOT NULL CHECK(bot IN (0,1))," +
                    "edition INTEGER, field_player INTEGER NOT NULL CHECK(field_player IN (0,1))," +
                    "PRIMARY KEY(tid,pid,record_type))");
            statement.execute("CREATE TABLE team_player_snapshot (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_index INTEGER NOT NULL CHECK(snapshot_index>=0), round_no INTEGER, age INTEGER, value INTEGER," +
                    "condition_skill INTEGER, speed INTEGER, technique INTEGER, passing INTEGER, goalkeeping INTEGER," +
                    "defending INTEGER, playmaking INTEGER, scoring INTEGER, injury INTEGER, form INTEGER," +
                    "training_position TEXT, training_minutes REAL, experience INTEGER, tactical_discipline INTEGER," +
                    "teamwork INTEGER, advanced_training INTEGER NOT NULL CHECK(advanced_training IN (0,1))," +
                    "junior_level INTEGER, junior_weeks INTEGER," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,record_type) REFERENCES team_player_relational(tid,pid,record_type) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE team_player_snapshot_extension (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_index INTEGER NOT NULL, ordinal INTEGER NOT NULL CHECK(ordinal>=0), value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_index) REFERENCES team_player_snapshot(tid,pid,record_type,snapshot_index) ON DELETE CASCADE)");
            statement.execute("INSERT INTO team_player_relational(tid,pid,record_type,is_junior,name,updated,highlight,bot,field_player) " +
                    "VALUES(123,42,'PLAYER',0,'v17-player',0,0,0,1)");
            statement.execute("INSERT INTO team_player_snapshot(tid,pid,record_type,snapshot_index,round_no,age,value,advanced_training) " +
                    "VALUES(123,42,'PLAYER',0,1200,20,1500,0)");
            statement.execute("INSERT INTO team_player_snapshot_extension(tid,pid,record_type,snapshot_index,ordinal,value) " +
                    "VALUES(123,42,'PLAYER',0,0,'future-v17-field')");
            statement.execute("UPDATE schema_version SET version=17");
            connection.commit();
        }

        SqliteDatabase upgraded = new SqliteDatabase(oldFile.toFile(), true);
        upgraded.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(upgraded);
        com.formulamanager.sokker.persistence.TeamPlayerRecord migrated =
                dao.loadRelational(123, "PLAYER", 0).get(Integer.valueOf(42));
        if (migrated == null || migrated.snapshots.size() != 1
                || !Integer.valueOf(1500).equals(migrated.snapshots.get(0).value)
                || !migrated.snapshots.get(0).extensions.contains("future-v17-field")) {
            throw new AssertionError("Schema v17 migration lost typed player or extension data");
        }
        dao.saveRelational(123, "PLAYER", 1200,
                java.util.Collections.singletonMap(Integer.valueOf(42), migrated));
        if (dao.loadRelational(123, "PLAYER", 1200).get(Integer.valueOf(42)) == null
                || dao.loadRelational(123, "PLAYER", 0).get(Integer.valueOf(42)) == null) {
            throw new AssertionError("Schema v18 does not isolate live and numbered backup rows");
        }
        try (Connection connection = upgraded.openConnection();
             java.sql.ResultSet result = connection.createStatement().executeQuery("PRAGMA foreign_key_check")) {
            if (result.next()) throw new AssertionError("Schema v17 migration left broken foreign keys");
        }
    }

    private static void delete(java.io.File file) {
        if (file.isDirectory()) {
            java.io.File[] children = file.listFiles();
            if (children != null) for (java.io.File child : children) delete(child);
        }
        file.delete();
    }
}
