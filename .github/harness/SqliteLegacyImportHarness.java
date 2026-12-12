import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.DriverManager;
import java.util.Properties;

import com.formulamanager.sokker.persistence.LegacyPropertiesImporter;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePropertiesStore;

/** Regression harness for lossless, repeatable legacy .properties snapshot import. */
public class SqliteLegacyImportHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sa-legacy-import").toFile();
        File source = new File(root, "legacy");
        File nested = new File(source, "factorx");
        if (!nested.mkdirs()) throw new IllegalStateException("Cannot create fixture directory");
        byte[] original = ("usuario=alice,secret,\n" +
                "future_field=must_survive\n" +
                "entrenamiento1200=Porteria-Defensa---,\n" +
                "notas=áéíóú\n").getBytes(StandardCharsets.ISO_8859_1);
        File fixture = new File(source, "settings.properties");
        Files.write(fixture.toPath(), original);
        Files.write(new File(nested, "metadata.properties").toPath(),
                "0_pid=123\n0_future_skill=17\n".getBytes(StandardCharsets.ISO_8859_1));

        File dbFile = new File(root, "db/sokker.db");
        SqliteDatabase database = new SqliteDatabase(dbFile);
        LegacyPropertiesImporter importer = new LegacyPropertiesImporter(database, source);
        LegacyPropertiesImporter.ImportReport first = importer.importAll();
        require(first.getDiscovered() == 2, "Expected both root and nested properties files");
        require(first.getImported() == 2, "Expected two files imported");
        require("alice,secret,".equals(readProperty(database, "settings.properties", "usuario")),
                "Known property was not preserved");
        require("must_survive".equals(readProperty(database, "settings.properties", "future_field")),
                "Unknown property was not preserved");
        require("áéíóú".equals(readProperty(database, "settings.properties", "notas")),
                "ISO-8859-1 property value was not preserved");
        require("17".equals(readProperty(database, "factorx/metadata.properties", "0_future_skill")),
                "Nested FactorX property was not preserved");
        require(!hasColumn(database, "legacy_properties_file", "content"),
                "Original file BLOB duplicates the parsed key/value data");
        require("delete".equals(readJournalMode(database)),
                "Database must use DELETE journaling to avoid persistent sidecar files");
        require(!new File(dbFile.getAbsolutePath() + "-wal").exists(),
                "WAL sidecar must not be created");
        require(!new File(dbFile.getAbsolutePath() + "-shm").exists(),
                "SHM sidecar must not be created");
        require(!new File(dbFile.getAbsolutePath() + "-journal").exists(),
                "SQLite rollback journal must be removed after commit");

        SqlitePropertiesStore store = new SqlitePropertiesStore(database, source);
        Properties loaded = store.load("settings.properties");
        require(loaded != null && "must_survive".equals(loaded.getProperty("future_field")),
                "Properties compatibility store lost an unknown key");
        loaded.setProperty("notas", "actualizado");
        store.save("settings.properties", loaded);
        Properties roundTrip = store.load("settings.properties");
        require("must_survive".equals(roundTrip.getProperty("future_field")),
                "Properties round-trip lost an unknown key");
        require("actualizado".equals(roundTrip.getProperty("notas")),
                "Properties round-trip did not save the changed value");
        require(store.exists("settings.properties"), "Saved properties document is not discoverable");
        require(store.list("settings", ".properties").size() == 1,
                "SQLite path listing did not apply exact prefix/suffix filters");

        LegacyPropertiesImporter.ImportReport second = importer.importAll();
        require(second.getImported() == 0 && second.getUnchanged() == 2,
                "Repeated import must be idempotent");
        require("actualizado".equals(store.load("settings.properties").getProperty("notas")),
                "A later import overwrote data already modified in SQLite");
        require(java.util.Arrays.equals(original, Files.readAllBytes(fixture.toPath())),
                "Source file was modified");

        byte[] changedSource = ("usuario=alice,secret,\\n" +
                "future_field=changed-after-import\\n" +
                "entrenamiento1200=Porteria-Defensa---,\\n" +
                "notas=áéíóú\\n").getBytes(StandardCharsets.ISO_8859_1);
        Files.write(fixture.toPath(), changedSource);
        boolean changedLegacySourceRejected = false;
        try {
            importer.importAll();
        } catch (java.sql.SQLException expected) {
            changedLegacySourceRejected = true;
        }
        require(changedLegacySourceRejected,
                "A changed legacy source must stop migration instead of being silently retired");
        require("actualizado".equals(store.load("settings.properties").getProperty("notas")),
                "Rejecting a changed source must not overwrite SQLite data");
        require(java.util.Arrays.equals(changedSource, Files.readAllBytes(fixture.toPath())),
                "A changed legacy source must remain available for manual recovery");
        Files.write(fixture.toPath(), original);

        File external = new File(root, "outside/external.properties");
        if (!external.getParentFile().mkdirs()) throw new IllegalStateException("Cannot create external fixture");
        byte[] externalBytes = "external_value=2\nfuture_external_key=preserve\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        Files.write(external.toPath(), externalBytes);
        importer.importExternal(external, "external.properties");
        require("2".equals(readProperty(database, "external.properties", "external_value")),
                "External legacy properties were not imported");
        require("preserve".equals(readProperty(database, "external.properties", "future_external_key")),
                "Unknown external properties key was not preserved");
        require(external.isFile(), "External source was deleted before migration completion");
        boolean changedSourceRejected = false;
        Files.write(external.toPath(), "external_value=3\n".getBytes(StandardCharsets.ISO_8859_1));
        try {
            importer.importExternal(external, "external.properties");
        } catch (java.sql.SQLException expected) {
            changedSourceRejected = true;
        }
        require(changedSourceRejected, "Changed external source overwrote an existing SQLite document");
        require("2".equals(readProperty(database, "external.properties", "external_value")),
                "Rejected external import changed SQLite data");
        Files.write(external.toPath(), externalBytes);
        require(external.isFile()
                        && java.util.Arrays.equals(externalBytes, Files.readAllBytes(external.toPath())),
                "Imported external source must remain byte-for-byte intact after retries");

        // The production backup can accidentally contain a second
        // asistente_backup directory. This pass intentionally imports only
        // the principal root, but must still recurse into unrelated folders.
        File asistenteRoot = new File(root, "asistente_backup");
        File nestedAsistente = new File(asistenteRoot, "asistente_backup");
        File nestedFactorx = new File(asistenteRoot, "factorx");
        if (!nestedAsistente.mkdirs() || !nestedFactorx.mkdirs())
            throw new IllegalStateException("Cannot create nested Asistente inventory fixture");
        Files.write(new File(asistenteRoot, "principal.properties").toPath(),
                "principal=kept\\n".getBytes(StandardCharsets.ISO_8859_1));
        Files.write(new File(nestedAsistente, "ignored.properties").toPath(),
                "nested=ignored\\n".getBytes(StandardCharsets.ISO_8859_1));
        Files.write(new File(nestedFactorx, "metadata.properties").toPath(),
                "factorx=kept\\n".getBytes(StandardCharsets.ISO_8859_1));
        SqliteDatabase principalDatabase = new SqliteDatabase(new File(root, "principal-only.db"));
        LegacyPropertiesImporter principalImporter =
                new LegacyPropertiesImporter(principalDatabase, asistenteRoot);
        LegacyPropertiesImporter.ImportReport principalReport = principalImporter.importAll();
        require(principalReport.getDiscovered() == 2 && principalReport.getImported() == 2,
                "Principal Asistente import must skip only the accidentally nested Asistente root");
        require("kept".equals(readProperty(principalDatabase, "principal.properties", "principal")),
                "Principal Asistente document was not imported");
        require("kept".equals(readProperty(principalDatabase, "factorx/metadata.properties", "factorx")),
                "Unrelated nested Factor X document must remain importable");
        require(readProperty(principalDatabase, "asistente_backup/ignored.properties", "nested") == null,
                "Nested duplicate Asistente root was imported unexpectedly");
        require(new File(nestedAsistente, "ignored.properties").isFile(),
                "Skipping the nested tree must not delete its source files");

        verifyIntermediateSchemaRejected(root);
        System.out.println("SqliteLegacyImportHarness: OK");
    }

    private static void verifyIntermediateSchemaRejected(File root) throws Exception {
        File oldFile = new File(root, "intermediate/old.db");
        if (!oldFile.getParentFile().mkdirs()) throw new IllegalStateException("Cannot create intermediate fixture");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + oldFile.getAbsolutePath());
             Statement statement = c.createStatement()) {
            statement.execute("CREATE TABLE schema_version(version INTEGER NOT NULL)");
            statement.execute("INSERT INTO schema_version(version) VALUES(2)");
            statement.execute("CREATE TABLE disposable_test_data(value TEXT)");
            statement.execute("INSERT INTO disposable_test_data(value) VALUES('preserve')");
        }
        boolean rejected = false;
        try {
            new SqliteDatabase(oldFile).initialize();
        } catch (java.sql.SQLException expected) {
            rejected = expected.getMessage().contains("Unsupported SQLite schema");
        }
        require(rejected, "Intermediate SQLite databases must be rejected, not upgraded");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + oldFile.getAbsolutePath());
             Statement statement = c.createStatement();
             ResultSet result = statement.executeQuery("SELECT version FROM schema_version")) {
            require(result.next() && result.getInt(1) == 2,
                    "Rejecting an intermediate database changed its schema marker");
        }
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + oldFile.getAbsolutePath());
             PreparedStatement query = c.prepareStatement("SELECT value FROM disposable_test_data");
             ResultSet result = query.executeQuery()) {
            require(result.next() && "preserve".equals(result.getString(1)),
                    "Rejecting an intermediate database modified its data");
        }
    }

    private static String readProperty(SqliteDatabase database, String path, String key) throws Exception {
        try (Connection c = database.openConnection();
             PreparedStatement s = c.prepareStatement(
                     "SELECT property_value FROM legacy_properties_entry WHERE path=? AND property_key=?")) {
            s.setString(1, path);
            s.setString(2, key);
            try (ResultSet r = s.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    private static boolean hasColumn(SqliteDatabase database, String table, String column) throws Exception {
        try (Connection c = database.openConnection();
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (r.next()) if (column.equalsIgnoreCase(r.getString("name"))) return true;
            return false;
        }
    }

    private static String readJournalMode(SqliteDatabase database) throws Exception {
        try (Connection c = database.openConnection();
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery("PRAGMA journal_mode")) {
            return r.next() ? r.getString(1) : null;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
