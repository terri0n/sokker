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

            // Simulate a database migrated by a release that did not yet store
            // the source-backup marker. Startup must defer activation, not abort
            // the whole Tomcat context; the explicit migration path repairs it.
            try (Connection connection = new SqliteDatabase(asistenteDb).openConnection();
                 PreparedStatement delete = connection.prepareStatement(
                         "DELETE FROM migration_marker WHERE name=?")) {
                delete.setString(1, "legacy_source_backup_created");
                require(delete.executeUpdate() == 1, "Could not simulate the missing legacy backup marker");
            }
            SqlitePersistence.shutdown();
            SqlitePersistence.configure(asistente, factorx);
            require(SqlitePersistence.isConfigured(),
                    "Existing databases were not configured after a missing backup marker");
            require(!SqlitePersistence.isMigrationCompleted(),
                    "SQLite must not activate before the missing backup marker is repaired");

            final boolean[] importedAgain = new boolean[] { false };
            SqlitePersistence.migrateLegacy(new SqlitePersistence.MigrationProgressListener() {
                @Override
                public void onPhase(String phase) {
                    if (phase.startsWith("Importando ")) importedAgain[0] = true;
                }
            });
            require(SqlitePersistence.isMigrationCompleted(),
                    "Explicit metadata upgrade did not repair the missing backup marker and activate SQLite");
            require(!importedAgain[0],
                    "An already migrated installation must not run the data importers again");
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
