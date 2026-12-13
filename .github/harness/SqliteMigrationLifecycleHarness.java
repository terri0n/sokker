import java.io.File;
import java.nio.file.Files;

import com.formulamanager.sokker.persistence.SqlitePersistence;

public final class SqliteMigrationLifecycleHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sokker-sqlite-lifecycle-").toFile();
        File asistente = new File(root, "asistente");
        File factorx = new File(root, "factorx");

        try {
            SqlitePersistence.initialize(asistente, factorx);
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
