import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.persistence.ApplicationUrlDAO;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePropertiesStore;

/** Verifies URLs.properties is imported and used through its typed DAO. */
public final class ApplicationUrlPersistenceHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("asistente-urls-");
        Path factorx = Files.createTempDirectory("factorx-urls-");
        try {
            Path source = root.resolve("URLs.properties");
            String original = "player=https://sokker.org/player/\nnews=https://sokker.org/news/\n";
            Files.write(source, original.getBytes(StandardCharsets.ISO_8859_1));
            Path settings = root.resolve("settings.properties");
            byte[] settingsBytes = "theme=dark\\n".getBytes(StandardCharsets.ISO_8859_1);
            Files.write(settings, settingsBytes);
            byte[] before = Files.readAllBytes(source);
            long sourceModified = source.toFile().lastModified();

            SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            SqlitePersistence.migrateLegacy();
            File assistantBackup = root.resolve("sqlite-migration-backup.zip").toFile();
            File factorxBackup = factorx.resolve("sqlite-migration-backup.zip").toFile();
            require(assistantBackup.isFile() && factorxBackup.isFile(),
                    "Migration must create immutable source archives for both persistence domains");
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(assistantBackup)) {
                require(zip.getEntry("URLs.properties") != null && zip.getEntry("settings.properties") != null,
                        "The assistant backup archive must contain every source properties document");
            }
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(factorxBackup)) {
                require(zip.getEntry("__SOKKER_SQLITE_BACKUP_MANIFEST__.txt") != null,
                        "The Factor X backup archive must contain its inventory even when it has no source files");
            }
            ApplicationUrlDAO dao = new ApplicationUrlDAO(
                    new com.formulamanager.sokker.persistence.SqliteDatabase(
                            SqlitePersistence.getAsistenteDatabaseFile(), true));
            Map<String, String> imported = dao.loadAll();
            require("https://sokker.org/player/".equals(imported.get("player"))
                            && "https://sokker.org/news/".equals(imported.get("news")),
                    "URLs.properties was not imported into application_url");
            require(Util.leer_hashmap("URLs").equals(imported),
                    "The application URL consumer is not reading the typed DAO");
            requireTypedDaoOwnership(root.resolve("URLs.properties").toFile(),
                    "URL catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(root.resolve("IPs.properties").toFile(),
                    "IP catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(root.resolve("NTDB.properties").toFile(),
                    "Scout catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(root.resolve("_destination.properties").toFile(),
                    "Account documents must not be accessible through the generic properties store");
            SqlitePropertiesStore genericStore = new SqlitePropertiesStore(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true), root.toFile());
            for (String typedPath : new String[] {"URLs.properties", "IPs.properties", "NTDB.properties",
                    "_destination.properties", "123.properties"}) {
                requireGenericStoreRejects(genericStore, typedPath);
            }

            HashMap<String, String> updated = new HashMap<String, String>(imported);
            updated.put("training", "https://sokker.org/training/");
            Util.guardar_hashmap(updated, "URLs");
            require("https://sokker.org/training/".equals(dao.loadAll().get("training")),
                    "URL catalogue writes did not reach the relational table");
            require(java.util.Arrays.equals(before, Files.readAllBytes(source)),
                    "The original URLs.properties backup was modified during import or updates");

            SqlitePersistence.shutdown();
            Files.write(source, (original + "tampered=true\\n").getBytes(StandardCharsets.ISO_8859_1));
            boolean changedSourceRejected = false;
            try {
                SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            } catch (Exception expected) {
                changedSourceRejected = true;
            }
            require(changedSourceRejected && !SqlitePersistence.isMigrationCompleted(),
                    "Restart must not activate SQLite when a retained source hash no longer matches");

            SqlitePersistence.shutdown();
            Files.write(source, before);
            require(source.toFile().setLastModified(sourceModified), "Could not restore source timestamp fixture");
            SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            require(SqlitePersistence.isMigrationCompleted(),
                    "A restart with restored source files must be able to verify and activate");

            SqlitePersistence.shutdown();
            require(source.toFile().setLastModified(sourceModified + 2000L),
                    "Could not modify source timestamp fixture");
            boolean timestampChangeRejected = false;
            try {
                SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            } catch (Exception expected) {
                timestampChangeRejected = true;
            }
            require(timestampChangeRejected && !SqlitePersistence.isMigrationCompleted(),
                    "Restart must reject activation when a retained source timestamp no longer matches");

            SqlitePersistence.shutdown();
            require(source.toFile().setLastModified(sourceModified), "Could not restore source timestamp");
            Files.delete(settings);
            boolean missingSourceRejected = false;
            try {
                SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            } catch (Exception expected) {
                missingSourceRejected = true;
            }
            require(missingSourceRejected && !SqlitePersistence.isMigrationCompleted(),
                    "Restart must reject activation when an imported source file is missing");
        } finally {
            SqlitePersistence.shutdown();
            delete(root.toFile());
            delete(factorx.toFile());
        }
        System.out.println("ApplicationUrlPersistenceHarness: OK");
    }

    private static void requireGenericStoreRejects(SqlitePropertiesStore store, String path) throws Exception {
        boolean loadRejected = false;
        try {
            store.load(path);
        } catch (IllegalStateException expected) {
            loadRejected = true;
        }
        require(loadRejected, "Generic store must not load typed document " + path);
        boolean existsRejected = false;
        try {
            store.exists(path);
        } catch (IllegalStateException expected) {
            existsRejected = true;
        }
        require(existsRejected, "Generic store must not inspect typed document " + path);
        boolean saveRejected = false;
        try {
            store.save(path, new java.util.Properties());
        } catch (IllegalStateException expected) {
            saveRejected = true;
        }
        require(saveRejected, "Generic store must not save typed document " + path);
        boolean deleteRejected = false;
        try {
            store.delete(path);
        } catch (IllegalStateException expected) {
            deleteRejected = true;
        }
        require(deleteRejected, "Generic store must not delete typed document " + path);
    }

    private static void requireTypedDaoOwnership(File file, String message) throws Exception {
        boolean rejected = false;
        try {
            SqlitePersistence.forFile(file);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        require(rejected, message);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
