import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.persistence.ApplicationUrlDAO;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePropertiesStore;

/** Verifies typed URL persistence and generic properties storage without imports. */
public final class ApplicationUrlPersistenceHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("asistente-urls-");
        Path factorx = Files.createTempDirectory("factorx-urls-");
        try {
            SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            ApplicationUrlDAO dao = new ApplicationUrlDAO(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true));
            Map<String, String> initial = new HashMap<String, String>();
            initial.put("player", "https://sokker.org/player/");
            initial.put("news", "https://sokker.org/news/");
            dao.replaceAll(initial);
            Map<String, String> stored = dao.loadAll();
            require(initial.equals(stored), "URL catalogue was not persisted in application_url");
            require(Util.leer_hashmap("URLs").equals(stored),
                    "The application URL consumer is not reading the typed DAO");

            requireTypedDaoOwnership(new File(root.toFile(), "URLs.properties"),
                    "URL catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(new File(root.toFile(), "IPs.properties"),
                    "IP catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(new File(root.toFile(), "NTDB.properties"),
                    "Scout catalogue must not be accessible through the generic properties store");
            requireTypedDaoOwnership(new File(root.toFile(), "_destination.properties"),
                    "Account documents must not be accessible through the generic properties store");

            SqlitePropertiesStore genericStore = new SqlitePropertiesStore(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true), root.toFile());
            for (String typedPath : new String[] {"URLs.properties", "IPs.properties", "NTDB.properties",
                    "_destination.properties", "123.properties"}) {
                requireGenericStoreRejects(genericStore, typedPath);
            }
            Properties settings = new Properties();
            settings.setProperty("theme", "dark");
            genericStore.save("settings.properties", settings);

            HashMap<String, String> updated = new HashMap<String, String>(stored);
            updated.put("training", "https://sokker.org/training/");
            Util.guardar_hashmap(updated, "URLs");
            require("https://sokker.org/training/".equals(dao.loadAll().get("training")),
                    "URL catalogue writes did not reach the relational table");
            require("dark".equals(genericStore.load("settings.properties").getProperty("theme")),
                    "Generic properties data was not retained in SQLite");

            SqlitePersistence.shutdown();
            SqlitePersistence.initialize(root.toFile(), factorx.toFile());
            ApplicationUrlDAO restarted = new ApplicationUrlDAO(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true));
            require("https://sokker.org/training/".equals(restarted.loadAll().get("training")),
                    "Restart lost the updated typed URL catalogue");
            require("dark".equals(new SqlitePropertiesStore(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true), root.toFile())
                    .load("settings.properties").getProperty("theme")),
                    "Restart lost generic properties data");
        } finally {
            SqlitePersistence.shutdown();
            delete(root.toFile());
            delete(factorx.toFile());
        }
        System.out.println("ApplicationUrlPersistenceHarness: OK");
    }

    private static void requireGenericStoreRejects(SqlitePropertiesStore store, String path) throws Exception {
        boolean loadRejected = false;
        try { store.load(path); } catch (IllegalStateException expected) { loadRejected = true; }
        require(loadRejected, "Generic store must not load typed document " + path);
        boolean existsRejected = false;
        try { store.exists(path); } catch (IllegalStateException expected) { existsRejected = true; }
        require(existsRejected, "Generic store must not inspect typed document " + path);
        boolean saveRejected = false;
        try { store.save(path, new Properties()); } catch (IllegalStateException expected) { saveRejected = true; }
        require(saveRejected, "Generic store must not save typed document " + path);
        boolean deleteRejected = false;
        try { store.delete(path); } catch (IllegalStateException expected) { deleteRejected = true; }
        require(deleteRejected, "Generic store must not delete typed document " + path);
    }

    private static void requireTypedDaoOwnership(File file, String message) throws Exception {
        boolean rejected = false;
        try { SqlitePersistence.forFile(file); } catch (IllegalStateException expected) { rejected = true; }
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
