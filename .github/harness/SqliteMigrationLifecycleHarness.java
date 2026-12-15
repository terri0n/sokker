import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;

public final class SqliteMigrationLifecycleHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sokker-sqlite-lifecycle-").toFile();
        File asistente = new File(root, "asistente");
        File factorx = new File(root, "factorx");
        Files.createDirectories(asistente.toPath());
        Files.createDirectories(factorx.toPath());
        File legacyGeneric = new File(asistente, "sample.properties");
        Files.write(legacyGeneric.toPath(),
                "sample.key=sample-value\n".getBytes(StandardCharsets.ISO_8859_1));

        try {
            SqlitePersistence.configure(asistente, factorx);
            File asistenteDb = new File(asistente, "asistente.db");
            File factorxDb = new File(factorx, "factorx.db");

            require(SqlitePersistence.isConfigured(), "Persistence directories were not configured");
            require(!asistenteDb.exists(), "Tomcat startup/configuration must not create asistente.db");
            require(!factorxDb.exists(), "Tomcat startup/configuration must not create factorx.db");
            require(!SqlitePersistence.isMigrationCompleted(),
                    "Missing databases must never be reported as a completed migration");

            SqlitePersistence.migrateLegacy();

            require(asistenteDb.isFile(), "Explicit migration did not create asistente.db");
            require(factorxDb.isFile(), "Explicit migration did not create factorx.db");
            require(SqlitePersistence.isMigrationCompleted(),
                    "Successful migration was not recognized as completed");
            require(!legacyGeneric.exists(),
                    "Successfully imported legacy .properties files must be removed after verification");
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT property_value FROM legacy_properties_entry WHERE path=? AND property_key=?")) {
                query.setString(1, "sample.properties");
                query.setString(2, "sample.key");
                try (ResultSet result = query.executeQuery()) {
                    require(result.next() && "sample-value".equals(result.getString(1)),
                            "Generic properties data was not preserved in SQLite before source cleanup");
                }
            }
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT 1 FROM sqlite_master WHERE type='table' AND name='team_player'");
                 ResultSet result = query.executeQuery()) {
                require(!result.next(), "Clean migration must not leave the obsolete serialized team_player table");
            }
            require(!new File(asistente, "sqlite-migration-backup.zip").exists(),
                    "Application migration must not create or manage the administrator's manual backup");
            require(!new File(factorx, "sqlite-migration-backup.zip").exists(),
                    "Factor X migration must not create or manage the administrator's manual backup");

            // Simulate an older completed installation that still has the
            // obsolete serialized table and lacks the optional import manifest.
            SqlitePersistence.shutdown();
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement create = connection.prepareStatement(
                         "CREATE TABLE team_player (tid INTEGER, pid INTEGER, payload BLOB)")) {
                create.executeUpdate();
            }
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement insert = connection.prepareStatement(
                         "INSERT INTO team_player(tid,pid,payload) VALUES(?,?,?)")) {
                insert.setInt(1, 123);
                insert.setInt(2, 456);
                insert.setBytes(3, new byte[] {1, 2, 3});
                insert.executeUpdate();
            }
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement drop = connection.prepareStatement("DROP TABLE legacy_import_manifest")) {
                drop.executeUpdate();
            }
            // Simulate a completed older installation missing a table that
            // the current schema initializer owns. Startup must restore the
            // schema before any typed DAO is allowed to query it.
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement drop = connection.prepareStatement("DROP TABLE app_user_account")) {
                drop.executeUpdate();
            }

            SqlitePersistence.configure(asistente, factorx);
            require(SqlitePersistence.isInitialized(),
                    "Completed installation without legacy_import_manifest was not activated");
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_user_account'");
                 ResultSet result = query.executeQuery()) {
                require(result.next(),
                        "Startup must initialize the current relational schema before activating completed databases");
            }
            require(SqlitePersistence.isMigrationCompleted(),
                    "Missing optional manifest table must not invalidate durable migration markers");
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT 1 FROM sqlite_master WHERE type='table' AND name='team_player'");
                 ResultSet result = query.executeQuery()) {
                require(!result.next(),
                        "Startup cutover must remove the obsolete serialized table from a completed installation");
            }

            // Reinitializing the schema must not require a backup marker or
            // re-import source files that were deliberately retired.
            SqlitePersistence.shutdown();
            new SqliteDatabase(asistenteDb).initialize();
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement delete = connection.prepareStatement(
                         "DELETE FROM migration_marker WHERE name IN (?,?,?,?,?)")) {
                delete.setString(1, "legacy_source_backup_created");
                delete.setString(2, "test_users_legacy_imported");
                delete.setString(3, "test_players_legacy_imported");
                delete.setString(4, "user_scout_imported");
                delete.setString(5, "legacy_storage_cleanup_completed");
                delete.executeUpdate();
            }

            // A pre-cutover installation may lack the newer split markers.
            // A new, unverified test source must still block destructive cleanup.
            File testSourceDirectory = new File(asistente, "prueba");
            Files.createDirectories(testSourceDirectory.toPath());
            File unverifiedTestSource = new File(testSourceDirectory, "999.properties");
            Files.write(unverifiedTestSource.toPath(),
                    "test.key=not-imported\n".getBytes(StandardCharsets.ISO_8859_1));
            SqlitePersistence.shutdown();
            boolean rejectedUnverifiedTestSource = false;
            try {
                SqlitePersistence.configure(asistente, factorx);
            } catch (java.sql.SQLException expected) {
                rejectedUnverifiedTestSource = true;
            }
            require(rejectedUnverifiedTestSource && unverifiedTestSource.isFile(),
                    "Missing test import markers must not permit cleanup of unverified test source files");
            Files.delete(unverifiedTestSource.toPath());
            Files.delete(testSourceDirectory.toPath());

            SqlitePersistence.shutdown();

            // Simulate an older, not-yet-cleaned SQLite installation whose
            // manifest table never existed, but whose NTDB.properties source
            // still needs importing. Scout data must survive this upgrade.
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection()) {
                try (PreparedStatement insertUser = connection.prepareStatement(
                        "INSERT INTO app_user(login,updated_at,user_type) VALUES(?,0,'ACCOUNT')")) {
                    insertUser.setString(1, "scout-owner");
                    insertUser.executeUpdate();
                    insertUser.setString(1, "scout-target");
                    insertUser.executeUpdate();
                }
                try (PreparedStatement insertAccount = connection.prepareStatement(
                        "INSERT INTO app_user_account(user_id,field_count,sentinel_present) " +
                        "SELECT user_id,1,0 FROM app_user WHERE login=?")) {
                    insertAccount.setString(1, "scout-owner");
                    insertAccount.executeUpdate();
                    insertAccount.setString(1, "scout-target");
                    insertAccount.executeUpdate();
                }
                try (PreparedStatement drop = connection.prepareStatement("DROP TABLE legacy_import_manifest")) {
                    drop.executeUpdate();
                }
            }
            File scoutSource = new File(asistente, "NTDB.properties");
            Files.write(scoutSource.toPath(),
                    "scout-owner=scout-target\\n".getBytes(StandardCharsets.ISO_8859_1));

            SqlitePersistence.configure(asistente, factorx);
            require(SqlitePersistence.isConfigured(),
                    "Existing databases were not configured after an application upgrade");
            require(SqlitePersistence.isInitialized(),
                    "Older SQLite installation without the scout marker must activate when NTDB.properties was already retired");
            require(SqlitePersistence.isMigrationCompleted(),
                    "Previously migrated SQLite databases must activate without backup markers");
            require(!scoutSource.exists(), "Imported NTDB.properties must be retired after successful cutover");
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT COUNT(*) FROM user_scout s " +
                         "JOIN app_user owner ON owner.user_id=s.owner_user_id " +
                         "JOIN app_user scout ON scout.user_id=s.scout_user_id " +
                         "WHERE owner.login=? AND scout.login=?")) {
                query.setString(1, "scout-owner");
                query.setString(2, "scout-target");
                try (ResultSet result = query.executeQuery()) {
                    require(result.next() && result.getInt(1) == 1,
                            "Scout relationships were not imported when the optional manifest table was absent");
                }
            }
            require(!legacyGeneric.exists(), "Startup must not recreate retired legacy source files");
            System.out.println("SqliteMigrationLifecycleHarness: OK");
        } finally {
            SqlitePersistence.shutdown();
            deleteRecursively(root);
        }
    }

    private static void deleteRecursively(File file) throws Exception {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteRecursively(child);
        }
        Files.deleteIfExists(file.toPath());
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
