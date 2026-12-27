import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Verifies the fresh SQLite v8 schema and typed player-group round-trip. */
public final class SqliteSchemaUpgradeHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sqlite-schema-bootstrap-");
        Path databaseFile = root.resolve("asistente.db");
        SqliteDatabase database = new SqliteDatabase(databaseFile.toFile(), true);
        database.initialize();
        database.verifySchema();

        SqliteDatabase factorxDatabase = new SqliteDatabase(root.resolve("factorx.db").toFile(), false);
        factorxDatabase.initialize();
        factorxDatabase.verifySchema();
        try (Connection connection = factorxDatabase.openConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE schema_identity SET schema_id='incompatible-factorx-test'");
        }
        boolean incompatibleFactorxRejected = false;
        try {
            factorxDatabase.verifySchema();
        } catch (SQLException expected) {
            incompatibleFactorxRejected = expected.getMessage().contains("schema identity is incompatible");
        }
        if (!incompatibleFactorxRejected)
            throw new AssertionError("Factor X schema identity mismatch was not rejected");

        try (Connection connection = database.openConnection()) {
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet result = statement.executeQuery("SELECT version FROM schema_version")) {
                if (!result.next() || result.getInt(1) != 8)
                    throw new AssertionError("A fresh installation must create schema 8 directly");
            }
            assertColumn(connection, "schema_identity", "schema_id");
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet result = statement.executeQuery("SELECT schema_id FROM schema_identity")) {
                if (!result.next() || !"sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills".equals(result.getString(1)))
                    throw new AssertionError("Fresh schema v8 identity is missing");
            }
            assertColumn(connection, "team_player_relational", "snapshot_round");
            assertColumn(connection, "team_player_relational", "player_tid");
            assertColumn(connection, "player_transfer_provenance", "seller_tid");
            assertColumn(connection, "app_user", "parent_user_id");
            assertColumn(connection, "app_user", "account_deletion_requested_at");
            assertColumn(connection, "player_group", "tid");
            String[] sumskillColumns = {
                "sumskill_rapidez", "sumskill_tecnica", "sumskill_pases",
                "sumskill_porteria", "sumskill_defensa", "sumskill_creacion", "sumskill_anotacion"
            };
            for (String column : sumskillColumns) {
                assertColumn(connection, "player_group", column);
                try (Statement statement = connection.createStatement();
                     java.sql.ResultSet result = statement.executeQuery(
                             "SELECT " + column + " FROM player_group WHERE tid IS NULL AND code='DEF'")) {
                    if (!result.next() || result.getInt(1) != 100)
                        throw new AssertionError("Fresh schema v8 must initialize " + column + " to 100");
                }
            }
            assertColumn(connection, "team_player_relational", "assistant_group_id");
            assertAbsentColumn(connection, "team_player_relational", "assistant_demarcation");
            assertAbsentColumn(connection, "team_player_relational", "legacy_demarcation");
            assertAbsentTable(connection, "team_junior_snapshot");
            assertAbsentTable(connection, "team_player_record_visibility");
            assertAbsentTable(connection, "legacy_import_manifest");
            assertAbsentTable(connection, "migration_marker");
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet result = statement.executeQuery("SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='player_group_assignment'")) {
                if (!result.next() || result.getInt(1) != 0)
                    throw new AssertionError("Schema v8 must not contain player_group_assignment");
            }
            int transferKeyColumns = 0;
            try (Statement statement = connection.createStatement();
                 java.sql.ResultSet columns = statement.executeQuery("PRAGMA table_info(player_transfer_provenance)")) {
                while (columns.next()) if (columns.getInt("pk") > 0) transferKeyColumns++;
            }
            if (transferKeyColumns != 3)
                throw new AssertionError("Transfer provenance must be keyed by destination, player and tenure");
        }

        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        com.formulamanager.sokker.entity.Usuario owner =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(123), "Schema test");
        Integer defaultAssistantGroupId;
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT group_id FROM player_group WHERE tid IS NULL AND code='DEF'");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next()) throw new AssertionError("Fresh schema is missing the default assistant group");
            defaultAssistantGroupId = Integer.valueOf(result.getInt(1));
        }
        java.util.Map<Integer, TeamPlayerRecord> players = new java.util.LinkedHashMap<Integer, TeamPlayerRecord>();
        players.put(Integer.valueOf(42), typedPlayer(123, 42, owner, defaultAssistantGroupId));
        players.put(Integer.valueOf(0), typedPlayer(123, 0, owner, defaultAssistantGroupId));
        dao.saveRelational(123, "PLAYER", players);
        if (!dao.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(0)))
            throw new AssertionError("Fresh schema must accept synthetic PID zero");
        if (!dao.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(42)))
            throw new AssertionError("Saving PID zero lost the ordinary player");
        TeamPlayerRecord loaded = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(42));
        if (loaded.assistantGroupId == null)
            throw new AssertionError("The player's assigned default assistant group was not persisted");
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT group_id FROM player_group WHERE tid IS NULL AND code='DEF'");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next() || loaded.assistantGroupId.intValue() != result.getInt(1))
                throw new AssertionError("A new player must default to the Sokker training demarcation group");
        }
        if (!loaded.assistantGroupId.equals(loaded.toEntity(owner, null).getGrupoId()))
            throw new AssertionError("Assistant group ID was lost in the entity round-trip");

        int customGroupId;
        try (Connection connection = database.openConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO player_group(tid,code,name,sort_order) VALUES(123,NULL,'Custom test group',7)");
             Statement query = connection.createStatement()) {
            insert.executeUpdate();
            try (java.sql.ResultSet result = query.executeQuery(
                    "SELECT group_id FROM player_group WHERE tid=123 AND name='Custom test group'")) {
                if (!result.next()) throw new AssertionError("Custom player group was not created");
                customGroupId = result.getInt(1);
            }
            try (PreparedStatement update = connection.prepareStatement(
                    "UPDATE team_player_relational SET assistant_group_id=? WHERE tid=123 AND pid=42")) {
                update.setInt(1, customGroupId);
                update.executeUpdate();
            }
        }
        TeamPlayerRecord customRecord = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(42));
        if (customRecord.assistantGroupId == null || customRecord.assistantGroupId.intValue() != customGroupId)
            throw new AssertionError("Custom assistant group was not loaded from the player row");
        java.util.Map<Integer, TeamPlayerRecord> incremental =
                new java.util.LinkedHashMap<Integer, TeamPlayerRecord>();
        incremental.put(Integer.valueOf(42), customRecord);
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                dao.saveTrainingSnapshotsWithinTransaction(connection, 123, "PLAYER", incremental, 1200);
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                throw e;
            }
        }
        TeamPlayerRecord incrementallySaved = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(42));
        if (incrementallySaved.assistantGroupId == null
                || incrementallySaved.assistantGroupId.intValue() != customGroupId)
            throw new AssertionError("Incremental training save overwrote the player's custom group");

        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery(
                     "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='team_player'")) {
            if (!result.next() || result.getInt(1) != 0)
                throw new AssertionError("Definitive schema must not contain the serialized player table");
        }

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

        Path oldV1File = root.resolve("old-v1.db");
        try (Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + oldV1File);
             Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)");
            statement.execute("INSERT INTO schema_version(version) VALUES(1)");
            statement.execute("CREATE TABLE legacy_properties_file(path TEXT PRIMARY KEY, content BLOB)");
            statement.execute("INSERT INTO legacy_properties_file(path,content) VALUES('old.properties',X'61')");
        }
        boolean oldV1Rejected = false;
        try {
            new SqliteDatabase(oldV1File.toFile(), true).initialize();
        } catch (SQLException expected) {
            oldV1Rejected = expected.getMessage().contains("Unsupported SQLite schema");
        }
        if (!oldV1Rejected) throw new AssertionError("An earlier schema 1 test database must not be reused");
        try (Connection connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + oldV1File);
             Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("SELECT content FROM legacy_properties_file")) {
            if (!result.next() || result.getBytes(1).length != 1)
                throw new AssertionError("Rejecting an earlier schema 1 database modified its data");
        }

        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            if (!result.next() || !"ok".equalsIgnoreCase(result.getString(1)))
                throw new AssertionError("Fresh SQLite schema failed integrity_check");
        }
        delete(root.toFile());
    }

    private static TeamPlayerRecord typedPlayer(int tid, int pid,
            com.formulamanager.sokker.entity.Usuario owner, Integer assistantGroupId) {
        com.formulamanager.sokker.entity.Jugador player = new com.formulamanager.sokker.entity.Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre("Player " + pid);
        player.setUsuario(owner);
        player.setGrupoId(assistantGroupId);
        player.setDemarcacion_entrenamiento(com.formulamanager.sokker.entity.Jugador.DEMARCACION.DEF);
        player.setJornada(Integer.valueOf(1200));
        player.setEdad(Integer.valueOf(20));
        player.setValor(Integer.valueOf(1000));
        return TeamPlayerRecord.fromEntity(player, tid);
    }

    private static void assertAbsentColumn(Connection connection, String table, String column) throws Exception {
        try (Statement statement = connection.createStatement();
             java.sql.ResultSet columns = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (columns.next()) if (column.equalsIgnoreCase(columns.getString("name")))
                throw new AssertionError("Fresh schema must not contain " + table + "." + column);
        }
    }

    private static void assertAbsentTable(Connection connection, String table) throws Exception {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            query.setString(1, table);
            try (java.sql.ResultSet result = query.executeQuery()) {
                if (result.next()) throw new AssertionError("Fresh schema must not contain " + table);
            }
        }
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
