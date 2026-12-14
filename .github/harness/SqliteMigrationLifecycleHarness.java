import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;

public final class SqliteMigrationLifecycleHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sokker-sqlite-lifecycle-").toFile();
        File asistente = new File(root, "asistente");
        File factorx = new File(root, "factorx");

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

            require(!new File(asistente, "sqlite-migration-backup.zip").exists(),
                    "Application migration must not create or manage the administrator's manual backup");
            require(!new File(factorx, "sqlite-migration-backup.zip").exists(),
                    "Factor X migration must not create or manage the administrator's manual backup");

            // Simulate an older completed installation whose SQLite schema
            // predates the optional source-manifest table. Startup must validate
            // database integrity and activate without attempting a re-import.
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement drop = connection.prepareStatement(
                         "DROP TABLE legacy_import_manifest")) {
                drop.executeUpdate();
            }

            // A legacy serialized table can survive an earlier cutover. It is
            // inert in the current DAO layer and must not prevent activation or
            // be dropped automatically (it may contain recoverable old data).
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
            SqlitePersistence.shutdown();
            SqlitePersistence.configure(asistente, factorx);
            require(SqlitePersistence.isInitialized(),
                    "Completed installation without legacy_import_manifest was not activated");
            require(SqlitePersistence.isMigrationCompleted(),
                    "Missing optional manifest table must not invalidate durable migration markers");

            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT tid,pid,payload FROM team_player");
                 java.sql.ResultSet result = query.executeQuery()) {
                require(result.next() && result.getInt(1) == 123 && result.getInt(2) == 456
                                && java.util.Arrays.equals(result.getBytes(3), new byte[] {1, 2, 3}),
                        "Startup must preserve the obsolete serialized table and its contents");
            }

            // Restore a fresh schema for the existing backup-marker compatibility case.
            SqlitePersistence.shutdown();
            new SqliteDatabase(asistenteDb).initialize();
                        // Simulate an installation migrated by the previous release: both
            // data-completion markers exist, but no backup archive/marker exists.
            // The newer release must activate directly without asking to migrate
            // again or managing the administrator's manual backups.
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement delete = connection.prepareStatement(
                         "DELETE FROM migration_marker WHERE name=?")) {
                delete.setString(1, "legacy_source_backup_created");
                delete.executeUpdate();
            }
            SqlitePersistence.shutdown();
            SqlitePersistence.configure(asistente, factorx);
            require(SqlitePersistence.isConfigured(),
                    "Existing databases were not configured after an application upgrade");
            require(SqlitePersistence.isMigrationCompleted(),
                    "Previously migrated SQLite databases must activate without backup markers");
            require(!new File(asistente, "sqlite-migration-backup.zip").exists(),
                    "Startup must not create a manual backup archive");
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
