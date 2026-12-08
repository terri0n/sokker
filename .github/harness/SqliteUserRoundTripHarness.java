import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.persistence.LegacyPropertiesImporter;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.bo.UsuarioBO;
import com.formulamanager.sokker.persistence.SqlitePropertiesStore;
import com.formulamanager.sokker.persistence.UserDAO;
import com.formulamanager.sokker.entity.Usuario;

/** Exercises the complete legacy-account migration and SQLite round trip. */
public final class SqliteUserRoundTripHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sa-users-").toFile();
        File factorxRoot = Files.createTempDirectory("sa-factorx-").toFile();
        SqlitePersistence.initialize(root, factorxRoot);
        File databaseFile = new File(root, "asistente.db");
        File source = new File(root, "_levi.properties");
        Properties legacy = new Properties();
        String serializedUser = "levi,md5,sokker,123,456,123,Club,NT,88,77,0,false,EN,34,false,false,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,,*";
        String[] userFields = serializedUser.split(",", -1);
        if (userFields.length <= 70 || !"*".equals(userFields[userFields.length - 1]))
            throw new AssertionError("Legacy Usuario fixture does not match the audited serialization layout");
        userFields[67] = "obsolete-plaintext-secret";
        userFields[69] = "bGVnYWN5LXNlY3JldA==";
        legacy.setProperty("usuario", String.join(",", userFields));
        legacy.setProperty("notas", "nota original");
        legacy.setProperty("entrenamiento88", "Porteria-Defensa---,,coach,5.5,4.5,*");
        legacy.setProperty("account_deletion_requested_at", "1700000000000");
        legacy.setProperty("future_user_field", "keep-me");
        legacy.setProperty("training.former_club_sharing", "true");
        try (FileOutputStream out = new FileOutputStream(source)) { legacy.store(out, null); }
        byte[] originalSource = Files.readAllBytes(source.toPath());

        SqliteDatabase database = new SqliteDatabase(databaseFile);
        new LegacyPropertiesImporter(database, root).importAll();
        SqlitePropertiesStore legacyStore = new SqlitePropertiesStore(database, root);
        UserDAO dao = new UserDAO(database);
        dao.migrateLegacy(legacyStore, root);

        if (!source.isFile()) throw new AssertionError("Legacy user source must remain available after import");
        if (!java.util.Arrays.equals(originalSource, Files.readAllBytes(source.toPath())))
            throw new AssertionError("Legacy user source was modified during import");
        UserDAO.UserRecord record = dao.load("LEVI");
        if (record == null) throw new AssertionError("Migrated user missing");
        if (!"nota original".equals(record.getNotes())) throw new AssertionError("Notes were lost");
        if (record.getSerialized().contains("obsolete-plaintext-secret")
                || record.getSerialized().contains("bGVnYWN5LXNlY3JldA=="))
            throw new AssertionError("Retired auto-update credentials survived legacy import");
        if (!Long.valueOf(1700000000000L).equals(record.getDeletionRequestedAt()))
            throw new AssertionError("Deletion timestamp was lost");
        if (!"Porteria-Defensa---,,coach,5.5,4.5,*".equals(record.getTraining().get(88)))
            throw new AssertionError("Training history was lost");
        if (!"keep-me".equals(record.getExtensions().getProperty("future_user_field")))
            throw new AssertionError("Unknown user property was lost");
        if (!"true".equals(record.getExtensions().getProperty("training.former_club_sharing")))
            throw new AssertionError("Former-club sharing preference was lost during legacy import");
        if (!"true".equals(dao.loadExtensionProperty("levi", "training.former_club_sharing")))
            throw new AssertionError("Lightweight preference lookup did not read the imported value");
        Usuario sessionUser = new Usuario(Integer.valueOf(123), "Club");
        sessionUser.setLogin("levi");
        sessionUser.setCompartir_entrenamiento_traspasados(false);
        if (!UsuarioBO.refrescar_preferencia_compartir_entrenamiento(sessionUser)
                || !sessionUser.isCompartir_entrenamiento_traspasados())
            throw new AssertionError("Request preference refresh did not load persisted opt-in");
        if (dao.loadExtensionProperty("levi", "missing_preference") != null)
            throw new AssertionError("Missing extension lookup must return null");
        Usuario defaultUser = new Usuario(Integer.valueOf(123), "Club");
        if (defaultUser.isCompartir_entrenamiento_traspasados()
                || Boolean.parseBoolean(record.getExtensions().getProperty("missing_preference", "false")))
            throw new AssertionError("Missing account preferences must default to false");

        Map<Integer, String> training = new HashMap<Integer, String>(record.getTraining());
        training.put(89, "Defensa,,,,,*");
        Properties extensions = record.getExtensions();
        extensions.setProperty("future_second_field", "also-kept");
        extensions.setProperty("training.former_club_sharing", "false");
        dao.save("levi", record.getSerialized(), "nota modificada", record.getDeletionRequestedAt(), training, extensions);

        UserDAO.UserRecord reloaded = dao.load("levi");
        if (!"nota modificada".equals(reloaded.getNotes())) throw new AssertionError("Updated notes were not saved");
        if (!"Defensa,,,,,*".equals(reloaded.getTraining().get(89))) throw new AssertionError("New training row missing");
        if (!"keep-me".equals(reloaded.getExtensions().getProperty("future_user_field"))
                || !"also-kept".equals(reloaded.getExtensions().getProperty("future_second_field")))
            throw new AssertionError("Unknown extension properties were not round-tripped");
        if (!"false".equals(reloaded.getExtensions().getProperty("training.former_club_sharing")))
            throw new AssertionError("Former-club sharing preference was not updated in SQLite");
        if (!"false".equals(dao.loadExtensionProperty("LEVI", "training.former_club_sharing")))
            throw new AssertionError("Lightweight preference lookup did not observe the updated value");
        sessionUser.setCompartir_entrenamiento_traspasados(true);
        if (!UsuarioBO.refrescar_preferencia_compartir_entrenamiento(sessionUser)
                || sessionUser.isCompartir_entrenamiento_traspasados())
            throw new AssertionError("A changed preference was not refreshed into an existing session object");
        if (!record.getSerialized().equals(reloaded.getSerialized()))
            throw new AssertionError("Changing the preference must not alter positional Usuario serialization");
        if (dao.count() != 1 || !dao.listLogins().contains("levi"))
            throw new AssertionError("User listing/count is inconsistent");
        dao.setUpdatedAt("levi", 1234L);
        if (dao.load("levi").getUpdatedAt() != 1234L)
            throw new AssertionError("User activity timestamp could not be restored");
        if (!dao.listRecentLogins(1000L).contains("levi"))
            throw new AssertionError("Restored user activity timestamp is not used by recent-user listing");
        if (!dao.delete("levi") || dao.load("levi") != null)
            throw new AssertionError("User deletion failed");
        SqlitePersistence.shutdown();
        delete(root);
        delete(factorxRoot);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
