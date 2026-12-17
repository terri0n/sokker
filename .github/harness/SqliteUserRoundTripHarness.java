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
import com.formulamanager.sokker.persistence.UserDAO;
import com.formulamanager.sokker.persistence.UserTrainingRoundCodec;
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
        String[] baseUserFields = serializedUser.split(",", -1);
        if (baseUserFields.length <= 70 || !"*".equals(baseUserFields[baseUserFields.length - 1]))
            throw new AssertionError("Legacy Usuario fixture does not match the audited serialization layout");
        String[] userFields = baseUserFields.clone();
        // Supply a valid historical Usuario model payload so the normal
        // BO hydration/save path exercises the real constructor contract.
        userFields[18] = "-1.094";
        userFields[19] = "1.094";
        userFields[20] = "1.0";
        userFields[21] = "0.15";
        userFields[22] = "-0.14";
        userFields[23] = "0.662";
        userFields[24] = "0.882";
        userFields[25] = "1.0";
        userFields[26] = "1.0";
        userFields[27] = "0.809";
        userFields[28] = "1.0";
        userFields[29] = "0.809";
        for (int i = 30; i <= 57; i++) userFields[i] = "50";
        for (int i = 58; i <= 66; i++) userFields[i] = "false";
        userFields[68] = "1.1";
        userFields[70] = "future-account-field";
        userFields[71] = "";
        userFields[67] = "obsolete-plaintext-secret";
        userFields[69] = "bGVnYWN5LXNlY3JldA==";
        legacy.setProperty("usuario", String.join(",", userFields));
        legacy.setProperty("notas", "nota original");
        legacy.setProperty("entrenamiento12", "Rapidez,DEF,1;2;3;4;5;6;7;8,3.50,2.50,old-extra,,*");
        legacy.setProperty("entrenamiento88", "Rapidez,DEF,coach,5.5,4.5,*");
        legacy.setProperty("entrenamiento993", "Porteria-Defensa---,,1;2;3;4;5;6;7;8,5.500,4.250,new-extra,*");
        legacy.setProperty("entrenamiento995", ",,,,future-only,*");
        legacy.setProperty("account_deletion_requested_at", "1700000000000");
        legacy.setProperty("future_user_field", "keep-me");
        legacy.setProperty("training.former_club_sharing", "true");
        legacy.setProperty("ui.compact_tables", "true");
        try (FileOutputStream out = new FileOutputStream(source)) { legacy.store(out, null); }
        byte[] originalSource = Files.readAllBytes(source.toPath());

        SqliteDatabase database = new SqliteDatabase(databaseFile);
        new LegacyPropertiesImporter(database, root).importAll();
        UserDAO dao = new UserDAO(database);
        try (java.sql.Connection connection = database.openConnection();
             java.sql.ResultSet columns = connection.createStatement().executeQuery("PRAGMA table_info(app_user)")) {
            while (columns.next()) if ("serialized_data".equals(columns.getString("name")))
                throw new AssertionError("New databases must not create app_user.serialized_data");
        }
        dao.migrateLegacy(root);
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement q = connection.prepareStatement(
                     "SELECT COUNT(*) FROM sqlite_master WHERE type='table' AND name='user_training'");
             java.sql.ResultSet r = q.executeQuery()) {
            if (!r.next() || r.getInt(1) != 0)
                throw new AssertionError("New databases must not create the serialized user_training table");
        }

        if (!source.isFile()) throw new AssertionError("Legacy user source must remain available after import");
        if (!java.util.Arrays.equals(originalSource, Files.readAllBytes(source.toPath())))
            throw new AssertionError("Legacy user source was modified during import");
        UserDAO.UserRecord record = dao.load("LEVI");
        if (record == null) throw new AssertionError("Migrated user missing");
        if (!record.matchesPasswordHash("md5") || record.matchesPasswordHash("wrong"))
            throw new AssertionError("Typed administrator credential verification is incorrect");
        com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData typedRound =
                record.getTrainingRounds().get(Integer.valueOf(12));
        if (typedRound == null || typedRound.getFormatVersion() != 0
                || !"Rapidez".equals(typedRound.getTraining(0))
                || !"DEF".equals(typedRound.getDemarcation())
                || !"3.50".equals(typedRound.getAssistantLevel())
                || !"2.50".equals(typedRound.getJuniorLevel())
                || !typedRound.getExtensions().contains("old-extra"))
            throw new AssertionError("Legacy training round was not exposed as typed relational data");
        com.formulamanager.sokker.persistence.UserTrainingRoundCodec.RoundData modernRound =
                record.getTrainingRounds().get(Integer.valueOf(993));
        if (modernRound == null || modernRound.getFormatVersion() != 1
                || !"Porteria".equals(modernRound.getTraining(0))
                || !"Defensa".equals(modernRound.getTraining(1))
                || !"5.500".equals(modernRound.getAssistantLevel()))
            throw new AssertionError("Modern training round was not exposed as typed relational data");
        String[] expectedUserFields = userFields.clone();
        expectedUserFields[67] = "";
        expectedUserFields[69] = "";
        String expectedAccountPayload = String.join(",", expectedUserFields);
        if (!expectedAccountPayload.equals(record.getSerialized()))
            throw new AssertionError("Named account columns or ordered future fields did not round-trip; expected=" + expectedAccountPayload + "; actual=" + record.getSerialized());
        if (!record.getSerialized().contains("future-account-field"))
            throw new AssertionError("Unknown trailing account fields were lost");
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement q = connection.prepareStatement(
                     "SELECT club_tid,national_team_tid,default_tid,club_name,national_team_name," +
                     "club_round,national_team_round,failed_attempts,ntdb_enabled,locale,country_id,numbers,receive_ntdb " +
                     "FROM app_user_account WHERE user_id=(SELECT user_id FROM app_user WHERE login='levi')");
             java.sql.ResultSet r = q.executeQuery()) {
            if (!r.next() || !"123".equals(r.getString(1)) || !"456".equals(r.getString(2))
                    || !"123".equals(r.getString(3)) || !"Club".equals(r.getString(4))
                    || !"NT".equals(r.getString(5)) || !"88".equals(r.getString(6))
                    || !"77".equals(r.getString(7)) || !"0".equals(r.getString(8))
                    || !"false".equals(r.getString(9)) || !"EN".equals(r.getString(10))
                    || !"34".equals(r.getString(11)) || !"false".equals(r.getString(12))
                    || !"false".equals(r.getString(13)))
                throw new AssertionError("Known Usuario fields were not mapped to their named account columns");
        }
        if (!"nota original".equals(record.getNotes())) throw new AssertionError("Legacy account notes were lost: " + record.getNotes());

        // Exercise the new runtime write path: a field list goes directly
        // to named columns without constructing the old comma-delimited payload.
        java.util.List<String> directFields = new java.util.ArrayList<String>(
                java.util.Arrays.asList(expectedUserFields));
        directFields.set(6, "Updated Club");
        dao.save(UserDAO.SaveData.fromAccountFields("levi", null, directFields,
                "nota actualizada", record.getDeletionRequestedAt(),
                record.getTraining(), record.getExtensions()));
        record = dao.load("levi");
        if (!"Updated Club".equals(record.getSerialized().split(",", -1)[6])
                || !"future-account-field".equals(record.getSerialized().split(",", -1)[70])
                || !"".equals(record.getSerialized().split(",", -1)[71]))
            throw new AssertionError("Direct account-field persistence lost named values or ordered extensions");
        if (!"nota actualizada".equals(record.getNotes()))
            throw new AssertionError("Direct account-field persistence lost account notes");

        if (record.getSerialized().contains("obsolete-plaintext-secret")
                || record.getSerialized().contains("bGVnYWN5LXNlY3JldA=="))
            throw new AssertionError("Retired auto-update credentials survived legacy import");
        if (!Long.valueOf(1700000000000L).equals(record.getDeletionRequestedAt()))
            throw new AssertionError("Deletion timestamp was lost");
        if (!"Rapidez,DEF,coach,5.5,4.5,*".equals(record.getTraining().get(88)))
            throw new AssertionError("Legacy training history or malformed coach fallback was lost");
        if (!"Rapidez,DEF,1;2;3;4;5;6;7;8,3.50,2.50,old-extra,,*".equals(record.getTraining().get(12)))
            throw new AssertionError("Legacy training vector or ordered unknown tokens were lost");
        if (!"Porteria-Defensa---,,1;2;3;4;5;6;7;8,5.500,4.250,new-extra,*".equals(record.getTraining().get(993)))
            throw new AssertionError("Four-formation training or exact decimal levels were lost: " + record.getTraining().get(993));

        // No intermediate SQLite training table is supported. All rounds are
        // imported directly from the original account .properties document.
        UserDAO.UserRecord afterLegacyImport = dao.load("levi");
        if (afterLegacyImport.getTrainingRounds().size() != 4)
            throw new AssertionError("Legacy .properties training rounds were not all imported");

        // Exercise the normal typed write path used by UsuarioBO. No training
        // row is serialized to a comma-delimited payload on this path.
        java.util.Map<Integer, UserTrainingRoundCodec.RoundData> typedRounds =
                new java.util.TreeMap<Integer, UserTrainingRoundCodec.RoundData>(afterLegacyImport.getTrainingRounds());
        typedRounds.put(Integer.valueOf(994), UserTrainingRoundCodec.create(1, 5,
                new String[] {"Porteria", "Defensa", "", ""}, null, null,
                new Integer[] {1, 2, 3, 4, 5, 6, 7, 8}, null, "7.50", "6.25",
                java.util.Arrays.asList("typed-extra", "")));
        dao.save(UserDAO.SaveData.fromRelationalData("levi", null, afterLegacyImport.getAccountFields(),
                afterLegacyImport.getNotes(), afterLegacyImport.getDeletionRequestedAt(),
                typedRounds, afterLegacyImport.getExtensions()));
        afterLegacyImport = dao.load("levi");
        UserTrainingRoundCodec.RoundData typedCurrentRound = afterLegacyImport.getTrainingRounds().get(Integer.valueOf(994));
        if (typedCurrentRound == null || typedCurrentRound.getFormatVersion() != 1
                || !"Porteria".equals(typedCurrentRound.getTraining(0))
                || !"Defensa".equals(typedCurrentRound.getTraining(1))
                || typedCurrentRound.getCoachSkills()[0].intValue() != 1
                || typedCurrentRound.getCoachSkills()[7].intValue() != 8
                || !"7.50".equals(typedCurrentRound.getAssistantLevel())
                || !"6.25".equals(typedCurrentRound.getJuniorLevel())
                || !typedCurrentRound.getExtensions().equals(java.util.Arrays.asList("typed-extra", "")))
            throw new AssertionError("Typed training round save did not preserve its fields and opaque extensions");

        // Exercise the real UsuarioBO save path with a valid account and a
        // round whose only content is an unknown extension. The original
        // account fixture above also contains a malformed coach fallback,
        // which is tested at the DAO boundary and is intentionally not parsed
        // into a live coach object here.
        java.util.List<String> saveTestFields = new java.util.ArrayList<String>(
                java.util.Arrays.asList(expectedUserFields));
        saveTestFields.set(0, "save-test");
        java.util.Map<Integer, UserTrainingRoundCodec.RoundData> saveTestRounds =
                new java.util.TreeMap<Integer, UserTrainingRoundCodec.RoundData>();
        saveTestRounds.put(Integer.valueOf(995), UserTrainingRoundCodec.create(0, 5,
                new String[4], null, new Integer[8], null, null,
                java.util.Arrays.asList("future-only")));
        Properties saveTestExtensions = new Properties();
        saveTestExtensions.setProperty("ui.compact_tables", "true");
        dao.save(UserDAO.SaveData.fromRelationalData("save-test", null, saveTestFields,
                "normal save test", null, saveTestRounds, saveTestExtensions));
        Usuario loadedForSave = UsuarioBO.leer_usuario("save-test", false);
        if (loadedForSave == null) throw new AssertionError("Could not hydrate account for normal save test");
        if (!loadedForSave.isCompact_tables())
            throw new AssertionError("UsuarioBO did not hydrate the compact tables preference");
        dao.save(UsuarioBO.preparar_guardado(loadedForSave));
        UserDAO.UserRecord afterNormalSave = dao.load("save-test");
        if (afterNormalSave == null || afterNormalSave.getAccountFields().size() <= 71
                || !"future-account-field".equals(afterNormalSave.getAccountFields().get(70))
                || !"".equals(afterNormalSave.getAccountFields().get(71)))
            throw new AssertionError("Normal UsuarioBO save discarded unknown trailing account fields");
        if (!"true".equals(afterNormalSave.getExtensions().getProperty("ui.compact_tables")))
            throw new AssertionError("Normal UsuarioBO save discarded the compact tables preference");
        UserTrainingRoundCodec.RoundData unknownOnlyRound =
                afterNormalSave.getTrainingRounds().get(Integer.valueOf(995));
        if (unknownOnlyRound == null || !unknownOnlyRound.getExtensions().contains("future-only"))
            throw new AssertionError("Normal UsuarioBO save discarded a training round containing only unknown fields");
        if (!dao.delete("save-test"))
            throw new AssertionError("Could not clean up the isolated normal-save test account");

        if (!"keep-me".equals(record.getExtensions().getProperty("future_user_field")))
            throw new AssertionError("Unknown user property was lost");
        if (!"true".equals(record.getExtensions().getProperty("training.former_club_sharing")))
            throw new AssertionError("Former-club sharing preference was lost during legacy import");
        if (!"true".equals(record.getExtensions().getProperty("ui.compact_tables")))
            throw new AssertionError("Compact tables preference was lost during legacy import");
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

        Map<Integer, String> training = new HashMap<Integer, String>(afterLegacyImport.getTraining());
        training.put(89, "Defensa,,,,,*");
        training.put(993, "Defensa-Porteria---,,8;7;6;5;4;3;2;1,6.25,4.75,new-extra,*");
        Properties extensions = record.getExtensions();
        extensions.setProperty("future_second_field", "also-kept");
        extensions.setProperty("training.former_club_sharing", "false");
        dao.save("levi", record.getSerialized(), "nota modificada", record.getDeletionRequestedAt(), training, extensions);

        UserDAO.UserRecord reloaded = dao.load("levi");
        if (!"nota modificada".equals(reloaded.getNotes())) throw new AssertionError("Updated notes were not saved");
        if (!"Defensa,,,,,*".equals(reloaded.getTraining().get(89))) throw new AssertionError("New training row missing");
        if (!"Rapidez,DEF,1;2;3;4;5;6;7;8,3.50,2.50,old-extra,,*".equals(reloaded.getTraining().get(12)))
            throw new AssertionError("Legacy training unknown tokens were not round-tripped");
        if (!"Defensa-Porteria---,,8;7;6;5;4;3;2;1,6.25,4.75,new-extra,*".equals(reloaded.getTraining().get(993)))
            throw new AssertionError("Edited current training round lost typed fields or opaque extensions");
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement q = connection.prepareStatement(
                     "SELECT COUNT(*) FROM user_training_round WHERE user_id=(SELECT user_id FROM app_user WHERE login='levi')");
             java.sql.ResultSet r = q.executeQuery()) {
            if (!r.next() || r.getInt(1) != 6)
                throw new AssertionError("Expected six normalized training rounds after preserving the unknown-only round");
        }
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement q = connection.prepareStatement(
                     "SELECT format_version,coach_rapidez,coach_anotacion,assistant_level,junior_level " +
                     "FROM user_training_round WHERE user_id=(SELECT user_id FROM app_user WHERE login='levi') AND round_no=993");
             java.sql.ResultSet r = q.executeQuery()) {
            if (!r.next() || r.getInt(1) != 1 || r.getInt(2) != 7 || r.getInt(3) != 1
                    || !"6.25".equals(r.getString(4)) || !"4.75".equals(r.getString(5)))
                throw new AssertionError("Current training round was not stored in typed columns");
        }
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement q = connection.prepareStatement(
                     "SELECT COUNT(*) FROM user_training_extension WHERE user_id=(SELECT user_id FROM app_user WHERE login='levi')");
             java.sql.ResultSet r = q.executeQuery()) {
            if (!r.next() || r.getInt(1) != 5)
                throw new AssertionError("Ordered unknown training fields were not stored separately; actual="
                        + (r.isClosed() ? "closed" : r.getInt(1)));
        }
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
        rejectDuplicateNormalizedAccounts();
        rejectDuplicateTestUsers();
        preserveIndependentAccountsWithSameTeamTid();
    }

    private static void preserveIndependentAccountsWithSameTeamTid() throws Exception {
        File root = Files.createTempDirectory("sa-same-team-accounts-").toFile();
        Properties first = new Properties();
        first.setProperty("usuario", "overmind,shared-hash,sokker,143649");
        first.setProperty("notas", "configuración de Overmind");
        first.setProperty("entrenamiento1100",
                "Rapidez,DEF,1;2;3;4;5;6;7;8,3.50,2.50,*");
        first.setProperty("national_selection", "overmind-selection");
        Properties second = new Properties();
        // Real-backup regression: the filename is a distinct local identity,
        // although the old positional Usuario payload still says "overmind".
        second.setProperty("usuario", "overmind,shared-hash,sokker,143649");
        second.setProperty("notas", "configuración de SkywalkerPUCP");
        second.setProperty("entrenamiento1100",
                "Porteria,DEF,8;7;6;5;4;3;2;1,4.50,3.50,*");
        second.setProperty("national_selection", "skywalker-selection");
        try (FileOutputStream output = new FileOutputStream(new File(root, "_overmind.properties"))) {
            first.store(output, null);
        }
        try (FileOutputStream output = new FileOutputStream(new File(root, "_skywalkerpucp.properties"))) {
            second.store(output, null);
        }

        SqliteDatabase database = new SqliteDatabase(new File(root, "asistente.db"), true);
        database.initialize();
        UserDAO dao = new UserDAO(database);
        dao.migrateLegacy(root);
        if (dao.count() != 2) throw new AssertionError("Accounts sharing a club TID must remain independent");
        UserDAO.UserRecord overmind = dao.load("overmind");
        UserDAO.UserRecord skywalker = dao.load("skywalkerpucp");
        if (overmind == null || skywalker == null)
            throw new AssertionError("Both local accounts sharing a club TID must be imported");
        if (!"overmind".equals(overmind.getAccountFields().get(0))
                || !"skywalkerpucp".equals(skywalker.getAccountFields().get(0)))
            throw new AssertionError("Account identity must come from each source filename");
        if (!"143649".equals(overmind.getAccountFields().get(3))
                || !"143649".equals(skywalker.getAccountFields().get(3)))
            throw new AssertionError("Shared Sokker club identity was not preserved");
        if (!"Rapidez,DEF,1;2;3;4;5;6;7;8,3.50,2.50,*".equals(overmind.getTraining().get(1100))
                || !"Porteria,DEF,8;7;6;5;4;3;2;1,4.50,3.50,*".equals(skywalker.getTraining().get(1100)))
            throw new AssertionError("Training histories of accounts sharing a club were merged or overwritten");
        if (!"overmind-selection".equals(overmind.getExtensions().getProperty("national_selection"))
                || !"skywalker-selection".equals(skywalker.getExtensions().getProperty("national_selection")))
            throw new AssertionError("Account-specific selection settings were not preserved independently");
        delete(root);
    }

    private static void rejectDuplicateNormalizedAccounts() throws Exception {
        File root = Files.createTempDirectory("sa-user-login-collision-").toFile();
        Properties first = new Properties();
        first.setProperty("usuario", "alice,hash,sokker,123,456,123,Club,NT,88,77,0,false,EN,34,false,false");
        Properties second = new Properties();
        second.setProperty("usuario", "ALICE,hash,sokker,123,456,123,Club,NT,88,77,0,false,EN,34,false,false");
        try (FileOutputStream output = new FileOutputStream(new File(root, "_alice.properties"))) {
            first.store(output, null);
        }
        try (FileOutputStream output = new FileOutputStream(new File(root, "_ALICE.properties"))) {
            second.store(output, null);
        }
        SqliteDatabase database = new SqliteDatabase(new File(root, "asistente.db"), true);
        database.initialize();
        boolean rejected = false;
        try {
            new UserDAO(database).migrateLegacy(root);
        } catch (java.sql.SQLException expected) {
            rejected = expected.getMessage().contains("normalize to login");
        }
        if (!rejected) throw new AssertionError("Case-variant account files must not overwrite one another");
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement("SELECT COUNT(*) FROM app_user_account");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next() || result.getInt(1) != 0)
                throw new AssertionError("A rejected duplicate account inventory wrote partial account data");
        }
        delete(root);
    }

    private static void rejectDuplicateTestUsers() throws Exception {
        File root = Files.createTempDirectory("sa-test-user-tid-collision-").toFile();
        File testDirectory = new File(root, "prueba");
        if (!testDirectory.mkdirs()) throw new AssertionError("Could not create test-user source directory");
        Properties first = new Properties();
        Properties second = new Properties();
        try (FileOutputStream output = new FileOutputStream(new File(testDirectory, "123.properties"))) {
            first.store(output, null);
        }
        try (FileOutputStream output = new FileOutputStream(new File(testDirectory, "00123.properties"))) {
            second.store(output, null);
        }
        SqliteDatabase database = new SqliteDatabase(new File(root, "asistente.db"), true);
        database.initialize();
        boolean rejected = false;
        try {
            new UserDAO(database).migrateLegacy(root);
        } catch (java.sql.SQLException expected) {
            rejected = expected.getMessage().contains("Multiple test-user source files normalize to TID");
        }
        if (!rejected) throw new AssertionError("Leading-zero test-user paths must not overwrite one test user");
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement("SELECT COUNT(*) FROM app_user");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next() || result.getInt(1) != 0)
                throw new AssertionError("Rejected test-user source collision wrote partial user data");
        }
        delete(root);
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }
}
