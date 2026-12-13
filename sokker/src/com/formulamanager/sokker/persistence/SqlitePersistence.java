package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;

import com.formulamanager.sokker.bo.JugadorBO;

/**
 * Owns the two independent persistence domains used by the application.
 * Database schemas are prepared at startup, but legacy data is imported only
 * when an administrator explicitly starts the migration servlet.
 */
public final class SqlitePersistence {
    private static volatile SqlitePropertiesStore asistente;
    private static volatile SqlitePropertiesStore asistenteMigrationSource;
    private static volatile SqlitePropertiesStore factorxMigrationSource;
    private static volatile SqliteDatabase asistenteDatabase;
    private static volatile SqliteDatabase factorxDatabase;
    private static volatile File asistenteDatabaseFile;
    private static volatile File factorxDatabaseFile;
    private static volatile File factorxRoot;

    private SqlitePersistence() {}

    /**
     * Creates the database files and schemas only. It deliberately does not
     * import, modify or remove any legacy properties file.
     */
    public static synchronized void initialize(File asistenteDirectory, File factorxDirectory)
            throws IOException, SQLException {
        if (asistenteDirectory == null || factorxDirectory == null) {
            throw new IllegalArgumentException("Both data directories are required");
        }
        File asistenteRoot = asistenteDirectory.getCanonicalFile();
        File factorxDataRoot = factorxDirectory.getCanonicalFile();
        if (asistenteRoot.equals(factorxDataRoot)
                || asistenteRoot.toPath().startsWith(factorxDataRoot.toPath())
                || factorxDataRoot.toPath().startsWith(asistenteRoot.toPath())) {
            throw new IOException("Asistente and FactorX data directories must be independent");
        }

        if (asistenteDatabase != null) {
            if (!asistenteDatabaseFile.equals(new File(asistenteRoot, "asistente.db").getCanonicalFile())
                    || !factorxDatabaseFile.equals(new File(factorxDataRoot, "factorx.db").getCanonicalFile())) {
                throw new IllegalStateException("SQLite persistence is already configured for different directories");
            }
            return;
        }

        ensureDirectory(asistenteRoot);
        ensureDirectory(factorxDataRoot);
        SqliteDatabase newAsistenteDatabase = new SqliteDatabase(new File(asistenteRoot, "asistente.db"));
        SqliteDatabase newFactorxDatabase = new SqliteDatabase(new File(factorxDataRoot, "factorx.db"), false);

        // Store construction initializes only the schema; it does not import data.
        SqlitePropertiesStore newAsistenteSource =
                new SqlitePropertiesStore(newAsistenteDatabase, asistenteRoot);
        SqlitePropertiesStore newFactorxSource =
                new SqlitePropertiesStore(newFactorxDatabase, factorxDataRoot);

        asistenteDatabase = newAsistenteDatabase;
        factorxDatabase = newFactorxDatabase;
        asistenteDatabaseFile = newAsistenteDatabase.getDatabaseFile();
        factorxDatabaseFile = newFactorxDatabase.getDatabaseFile();
        asistenteMigrationSource = newAsistenteSource;
        factorxMigrationSource = newFactorxSource;

        // A previously completed migration is recognized on every restart;
        // startup still performs no import or source-file modification.
        if (migrationCompleted(newAsistenteDatabase, "migration_marker", "legacy_properties_migrated")
                && migrationCompleted(newFactorxDatabase, "factorx_migration", "legacy_properties_migrated")) {
            asistente = newAsistenteSource;
            factorxRoot = factorxDataRoot;
        }
    }

    /**
     * Imports both legacy persistence domains. This method is synchronized so
     * concurrent servlet requests cannot run overlapping migrations.
     * Source .properties files are retained as a recoverable backup.
     */
    public interface MigrationProgressListener {
        void onPhase(String phase);
    }

    public static synchronized void migrateLegacy() throws IOException, SQLException {
        migrateLegacy(null);
    }

    public static synchronized void migrateLegacy(MigrationProgressListener progress)
            throws IOException, SQLException {
        if (asistenteDatabase == null || factorxDatabase == null
                || asistenteMigrationSource == null || factorxMigrationSource == null) {
            throw new IllegalStateException("SQLite schemas have not been initialized");
        }

        File asistenteRoot = asistenteMigrationSource.getRoot();
        File currentFactorxRoot = factorxMigrationSource.getRoot();

        if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated")) {
            reportPhase(progress, "Importando propiedades generales de Sokker Asistente");
            LegacyPropertiesImporter importer =
                    new LegacyPropertiesImporter(asistenteDatabase, asistenteRoot);
            File legacyIberica = new File(JugadorBO.PATH_BASE, "iberica.properties");
            importer.importExternal(legacyIberica, "iberica.properties");
            importer.importAll();

            reportPhase(progress, "Migrando jugadores, juveniles y equipos");
            new TeamPlayerDAO(asistenteDatabase).migrateLegacy(asistenteMigrationSource, asistenteRoot);

            reportPhase(progress, "Migrando usuarios, cuentas y preferencias");
            new UserDAO(asistenteDatabase).migrateLegacy(asistenteMigrationSource, asistenteRoot);
            reportPhase(progress, "Confirmando migración de Sokker Asistente");
            markMigrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated");
        }

        if (!migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")) {
            reportPhase(progress, "Importando propiedades generales de Factor X");
            new LegacyPropertiesImporter(factorxDatabase, currentFactorxRoot).importAll();

            reportPhase(progress, "Migrando jugadores, históricos y formaciones de Factor X");
            new FactorxDAO(factorxDatabase).migrateLegacy(factorxMigrationSource, currentFactorxRoot);
            reportPhase(progress, "Confirmando migración de Factor X");
            markMigrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated");
        }

        reportPhase(progress, "Verificando y activando la persistencia SQLite");
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated")
                || !migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")) {
            throw new SQLException("Migration markers are missing after migration");
        }

        // Activate SQLite routing only after both domains have completed.
        asistente = asistenteMigrationSource;
        factorxRoot = currentFactorxRoot;
        reportPhase(progress, "Migración completada correctamente");
    }

    private static void reportPhase(MigrationProgressListener progress, String phase) {
        if (progress != null) progress.onPhase(phase);
    }

    private static boolean migrationCompleted(SqliteDatabase database, String table, String name)
            throws SQLException {
        if (database == null || database.getDatabaseFile() == null
                || !database.getDatabaseFile().isFile()) return false;
        try (Connection connection = database.openConnection();
             PreparedStatement tableQuery = connection.prepareStatement(
                     "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            tableQuery.setString(1, table);
            try (ResultSet tableResult = tableQuery.executeQuery()) {
                if (!tableResult.next()) return false;
            }
        }
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT 1 FROM " + table + " WHERE name=?")) {
            query.setString(1, name);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void markMigrationCompleted(SqliteDatabase database, String table, String name)
            throws SQLException {
        try (Connection connection = database.openConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO " + table + "(name,completed_at) VALUES(?,?)")) {
            insert.setString(1, name);
            insert.setLong(2, System.currentTimeMillis());
            insert.executeUpdate();
        }
    }

    public static SqlitePropertiesStore forFile(File file) throws IOException {
        if (file == null) return null;
        File canonical = file.getCanonicalFile();
        File currentFactorxRoot = factorxRoot;
        if (currentFactorxRoot != null && canonical.toPath().startsWith(currentFactorxRoot.toPath())) {
            throw new IllegalStateException("Factor X data must be accessed through FactorxDAO: " + file);
        }
        SqlitePropertiesStore currentAsistente = asistente;
        if (currentAsistente != null && canonical.toPath().startsWith(currentAsistente.getRoot().toPath())) {
            String relative = currentAsistente.relativePath(canonical);
            if (TeamPlayerDAO.isManagedPath(relative)) {
                throw new IllegalStateException("Team player data must be accessed through TeamPlayerDAO: " + file);
            }
            return currentAsistente;
        }
        return null;
    }

    private static void ensureDirectory(File directory) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs() && !directory.isDirectory()) {
            throw new IOException("Cannot create data directory: " + directory);
        }
    }

    public static Properties load(File file) throws IOException {
        SqlitePropertiesStore store = forFile(file);
        if (store == null) throw new IOException("No SQLite store configured for " + file);
        try {
            return store.load(store.relativePath(file));
        } catch (SQLException e) {
            throw new IOException("Cannot read SQLite properties: " + file, e);
        }
    }

    public static boolean exists(File file) throws IOException {
        SqlitePropertiesStore store = forFile(file);
        if (store == null) throw new IOException("No SQLite store configured for " + file);
        try {
            return store.exists(store.relativePath(file));
        } catch (SQLException e) {
            throw new IOException("Cannot check SQLite properties: " + file, e);
        }
    }

    public static void save(File file, Properties properties) throws IOException {
        SqlitePropertiesStore store = forFile(file);
        if (store == null) throw new IOException("No SQLite store configured for " + file);
        try {
            store.save(store.relativePath(file), properties);
        } catch (SQLException e) {
            throw new IOException("Cannot save SQLite properties: " + file, e);
        }
    }

    public static boolean delete(File file) throws IOException {
        SqlitePropertiesStore store = forFile(file);
        if (store == null) throw new IOException("No SQLite store configured for " + file);
        try {
            return store.delete(store.relativePath(file));
        } catch (SQLException e) {
            throw new IOException("Cannot delete SQLite properties: " + file, e);
        }
    }

    public static List<String> list(File root, String prefix, String suffix) throws IOException {
        SqlitePropertiesStore store = forFile(root);
        if (store == null) throw new IOException("No SQLite store configured for " + root);
        try {
            return store.list(prefix, suffix);
        } catch (SQLException e) {
            throw new IOException("Cannot list SQLite properties below " + root, e);
        }
    }

    public static long lastModified(File file) throws IOException {
        SqlitePropertiesStore store = forFile(file);
        if (store == null) throw new IOException("No SQLite store configured for " + file);
        try {
            return store.lastModified(store.relativePath(file));
        } catch (SQLException e) {
            throw new IOException("Cannot read SQLite properties timestamp: " + file, e);
        }
    }

    public static boolean isManagedPlayerFile(File file) throws IOException {
        SqlitePropertiesStore current = asistente;
        return current != null && file != null
                && TeamPlayerDAO.isManagedPath(current.relativePath(file));
    }

    public static boolean isInitialized() {
        return asistente != null && factorxRoot != null;
    }

    public static boolean isMigrationCompleted() {
        if (asistente == null || factorxRoot == null
                || asistenteDatabase == null || factorxDatabase == null
                || asistenteDatabaseFile == null || factorxDatabaseFile == null
                || !asistenteDatabaseFile.isFile() || !factorxDatabaseFile.isFile()) {
            return false;
        }
        try {
            return migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated")
                    && migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated");
        } catch (SQLException e) {
            return false;
        }
    }

    public static boolean isConfigured() {
        return asistenteDatabase != null && factorxDatabase != null;
    }

    public static File getAsistenteDatabaseFile() {
        return asistenteDatabaseFile;
    }

    public static File getFactorxDatabaseFile() {
        return factorxDatabaseFile;
    }

    public static synchronized void shutdown() {
        asistente = null;
        asistenteMigrationSource = null;
        factorxMigrationSource = null;
        asistenteDatabase = null;
        factorxDatabase = null;
        asistenteDatabaseFile = null;
        factorxDatabaseFile = null;
        factorxRoot = null;
    }
}
