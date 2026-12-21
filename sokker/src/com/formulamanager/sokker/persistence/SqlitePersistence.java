package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.SQLException;
import java.util.List;
import java.util.Properties;

/**
 * Owns the two independent persistence domains used by the application.
 * Startup configures database locations and applies versioned schema upgrades
 * and narrowly scoped data repairs. Legacy import is no longer part of the runtime.
 */
public final class SqlitePersistence {
    private static volatile SqlitePropertiesStore asistente;
    private static volatile File asistenteRoot;
    private static volatile SqliteDatabase asistenteDatabase;
    private static volatile SqliteDatabase factorxDatabase;
    private static volatile File asistenteDatabaseFile;
    private static volatile File factorxDatabaseFile;
    private static volatile File factorxRoot;
    private static volatile File factorxDataRoot;

    private SqlitePersistence() {}

    /**
     * Configures the two persistence roots. Existing Asistente databases receive
     * supported schema upgrades and approved data repairs before they are exposed to the app.
     * Initial schema creation is separate; no legacy files are imported.
     */
    public static synchronized void configure(File asistenteDirectory, File factorxDirectory)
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

        System.out.println("[SQLite] Preparando las bases de datos...");
        configureDatabaseObjects(asistenteRoot, factorxDataRoot);

        // Apply the ordered schema/data migrations before exposing the database.
        // They are transactional and do not create a separate database copy.
        if (asistenteDatabaseFile.isFile()) {
            System.out.println("[SQLite] Comprobando la migración de identidad de jugadores...");
            TeamPlayerIdentityMigration.migrateIfRequired(asistenteDatabase);
            System.out.println("[SQLite] Migración de identidad comprobada.");
            System.out.println("[SQLite] Comprobando la migración de reparación de edades v3->v4...");
            int correctedAges = TeamPlayerAgeRepairMigration.migrateIfRequired(asistenteDatabase);
            if (correctedAges >= 0) {
                System.out.println("[SQLite] Migración v3->v4 completada. Snapshots corregidos: "
                        + correctedAges + ".");
            } else {
                System.out.println("[SQLite] Reparación de edades ya aplicada.");
            }
            System.out.println("[SQLite] Comprobando la migración de grupos por equipo v4->v5...");
            int migratedAssignments = PlayerGroupTeamMigration.migrateIfRequired(asistenteDatabase);
            if (migratedAssignments >= 0) {
                System.out.println("[SQLite] Migración v4->v5 completada. Asignaciones conservadas: "
                        + migratedAssignments + ".");
            } else {
                System.out.println("[SQLite] Los grupos por equipo ya están migrados.");
            }
            System.out.println("[SQLite] Comprobando la migración de asignaciones al jugador v5->v6...");
            int migratedPlayerGroups = PlayerGroupAssignmentMigration.migrateIfRequired(asistenteDatabase);
            if (migratedPlayerGroups >= 0) {
                System.out.println("[SQLite] Migración v5->v6 completada. Asignaciones conservadas: "
                        + migratedPlayerGroups + ".");
            } else {
                System.out.println("[SQLite] Las asignaciones de grupo ya están migradas.");
            }
            System.out.println("[SQLite] Comprobando la limpieza del esquema v6->v7...");
            int removedLegacyObjects = AssistantGroupSchemaMigration.migrateIfRequired(asistenteDatabase);
            if (removedLegacyObjects >= 0) {
                System.out.println("[SQLite] Migración v6->v7 completada. Objetos legacy retirados: " + removedLegacyObjects + ".");
            } else {
                System.out.println("[SQLite] El esquema de grupos ya está limpio.");
            }
            System.out.println("[SQLite] Comprobando la migración de sumskills por grupo v7->v8...");
            int migratedGroupSumskills = PlayerGroupSumskillsMigration.migrateIfRequired(asistenteDatabase);
            if (migratedGroupSumskills >= 0) {
                System.out.println("[SQLite] Migración v7->v8 completada. Grupos preparados: "
                        + migratedGroupSumskills + ".");
            } else {
                System.out.println("[SQLite] Los sumskills por grupo ya están migrados.");
            }
        } else {
            System.out.println("[SQLite] No existe una base de datos Asistente previa; se omiten migraciones de datos.");
        }

        System.out.println("[SQLite] Activando persistencia...");
        activateConfiguredDatabases();
        System.out.println("[SQLite] Persistencia lista.");
    }

    /**
     * Explicitly creates the SQLite files and schemas for a new installation.
     * Existing databases are upgraded before initialize() validates their DDL.
     */
    public static synchronized void initialize(File asistenteDirectory, File factorxDirectory)
            throws IOException, SQLException {
        if (asistenteDirectory == null || factorxDirectory == null) {
            throw new IllegalArgumentException("Both data directories are required");
        }
        File asistenteRoot = asistenteDirectory.getCanonicalFile();
        File factorxDataRoot = factorxDirectory.getCanonicalFile();
        validateIndependentRoots(asistenteRoot, factorxDataRoot);
        ensureDirectory(asistenteRoot);
        ensureDirectory(factorxDataRoot);
        configureDatabaseObjects(asistenteRoot, factorxDataRoot);

        if (asistenteDatabaseFile.isFile()) {
            TeamPlayerIdentityMigration.migrateIfRequired(asistenteDatabase);
            TeamPlayerAgeRepairMigration.migrateIfRequired(asistenteDatabase);
            PlayerGroupTeamMigration.migrateIfRequired(asistenteDatabase);
            PlayerGroupAssignmentMigration.migrateIfRequired(asistenteDatabase);
            AssistantGroupSchemaMigration.migrateIfRequired(asistenteDatabase);
            PlayerGroupSumskillsMigration.migrateIfRequired(asistenteDatabase);
        }
        asistenteDatabase.initialize();
        factorxDatabase.initialize();
        activateConfiguredDatabases();
    }

    private static void configureDatabaseObjects(File asistenteRoot, File factorxDataRoot)
            throws IOException {
        File expectedAsistente = new File(asistenteRoot, "asistente.db").getCanonicalFile();
        File expectedFactorx = new File(factorxDataRoot, "factorx.db").getCanonicalFile();
        if (asistenteDatabase != null) {
            if (!asistenteDatabaseFile.equals(expectedAsistente) || !factorxDatabaseFile.equals(expectedFactorx)) {
                throw new IllegalStateException("SQLite persistence is already configured for different directories");
            }
            return;
        }
        SqliteDatabase newAsistenteDatabase = new SqliteDatabase(expectedAsistente);
        SqliteDatabase newFactorxDatabase = new SqliteDatabase(expectedFactorx, false);
        asistenteDatabase = newAsistenteDatabase;
        factorxDatabase = newFactorxDatabase;
        asistenteDatabaseFile = newAsistenteDatabase.getDatabaseFile();
        factorxDatabaseFile = newFactorxDatabase.getDatabaseFile();
        SqlitePersistence.factorxDataRoot = factorxDataRoot;
        SqlitePersistence.asistenteRoot = asistenteRoot;
    }

    private static void validateIndependentRoots(File asistenteRoot, File factorxDataRoot) throws IOException {
        if (asistenteRoot.equals(factorxDataRoot)
                || asistenteRoot.toPath().startsWith(factorxDataRoot.toPath())
                || factorxDataRoot.toPath().startsWith(asistenteRoot.toPath())) {
            throw new IOException("Asistente and FactorX data directories must be independent");
        }
    }

    private static void activateConfiguredDatabases() throws IOException, SQLException {
        if (asistente != null && factorxRoot != null) return;
        if (asistenteDatabase == null || factorxDatabase == null
                || !asistenteDatabaseFile.isFile() || !factorxDatabaseFile.isFile()) {
            throw new IOException("No se encuentran las bases de datos SQLite configuradas");
        }
        asistente = new SqlitePropertiesStore(asistenteDatabase, asistenteRoot, false);
        factorxRoot = factorxDataRoot;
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
            if (relative.matches("_[^/]+\\.properties")) {
                throw new IllegalStateException("Account data must be accessed through UserDAO: " + file);
            }
            if ("IPs.properties".equalsIgnoreCase(relative)
                    || "URLs.properties".equalsIgnoreCase(relative)
                    || "NTDB.properties".equalsIgnoreCase(relative)) {
                throw new IllegalStateException("Typed application catalogue must use its dedicated DAO: " + file);
            }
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
        asistenteRoot = null;
        asistenteDatabase = null;
        factorxDatabase = null;
        asistenteDatabaseFile = null;
        factorxDatabaseFile = null;
        factorxRoot = null;
        factorxDataRoot = null;
    }
}
