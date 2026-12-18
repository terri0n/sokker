package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Owns the two independent persistence domains used by the application.
 * Startup configures database locations and applies versioned
 * schema upgrades and narrowly scoped data repairs. Initial database creation and legacy import remain explicit
 * administrator operations.
 */
public final class SqlitePersistence {
    private static volatile SqlitePropertiesStore asistente;
    private static volatile File asistenteMigrationRoot;
    private static volatile SqliteDatabase asistenteDatabase;
    private static volatile SqliteDatabase factorxDatabase;
    private static volatile File asistenteDatabaseFile;
    private static volatile File factorxDatabaseFile;
    private static volatile File factorxRoot;
    private static volatile File factorxSourceRoot;
    private static volatile boolean migrationInProgress;

    private SqlitePersistence() {}

    /**
     * Configures the two persistence roots. Existing Asistente databases receive
     * supported, versioned schema upgrades and approved data repairs before they are exposed to the app;
     * initial schema creation and legacy import remain explicit operations.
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

        if (asistenteDatabase != null) {
            if (!asistenteDatabaseFile.equals(new File(asistenteRoot, "asistente.db").getCanonicalFile())
                    || !factorxDatabaseFile.equals(new File(factorxDataRoot, "factorx.db").getCanonicalFile())) {
                throw new IllegalStateException("SQLite persistence is already configured for different directories");
            }
            TeamPlayerIdentityMigration.migrateIfRequired(asistenteDatabase);
            repairKnownPlayerData(asistenteDatabase);
            activateConfiguredDatabases();
            return;
        }

        SqliteDatabase newAsistenteDatabase = new SqliteDatabase(new File(asistenteRoot, "asistente.db"));
        SqliteDatabase newFactorxDatabase = new SqliteDatabase(new File(factorxDataRoot, "factorx.db"), false);
        asistenteDatabase = newAsistenteDatabase;
        factorxDatabase = newFactorxDatabase;
        asistenteDatabaseFile = newAsistenteDatabase.getDatabaseFile();
        factorxDatabaseFile = newFactorxDatabase.getDatabaseFile();
        factorxSourceRoot = factorxDataRoot;
        asistenteMigrationRoot = asistenteRoot;

        // Upgrade the team-player identity key and repair the specifically
        // identified round-1221 age error before exposing the database.
        // Neither operation creates a database copy or backup.
        TeamPlayerIdentityMigration.migrateIfRequired(asistenteDatabase);
        repairKnownPlayerData(asistenteDatabase);
        activateConfiguredDatabases();
    }

    /**
     * Explicitly creates the definitive SQLite files and schemas. Normal
     * application startup must call configure() instead.
     */
    public static synchronized void initialize(File asistenteDirectory, File factorxDirectory)
            throws IOException, SQLException {
        configure(asistenteDirectory, factorxDirectory);
        ensureDirectory(asistenteMigrationRoot);
        ensureDirectory(factorxSourceRoot);
        asistenteDatabase.initialize();
        factorxDatabase.initialize();
        activateIfComplete();
    }

    private static void repairKnownPlayerData(SqliteDatabase database) throws SQLException {
        int corrected = TeamPlayerAgeRepair.repairPrematureAgeIncrease(database);
        if (corrected > 0) {
            System.out.println("[SQLite] Corregida la edad prematura en jornada 1221: "
                    + corrected + " snapshots (comparación con jornada 1220).");
        }
    }

    private static void activateConfiguredDatabases() throws IOException, SQLException {
        if (asistente != null && factorxRoot != null) return;
        if (asistenteDatabase == null || factorxDatabase == null
                || !asistenteDatabaseFile.isFile() || !factorxDatabaseFile.isFile()) {
            throw new IOException("No se encuentran las bases de datos SQLite configuradas");
        }
        asistente = new SqlitePropertiesStore(asistenteDatabase, asistenteMigrationRoot, false);
        factorxRoot = factorxSourceRoot;
    }

    private static void activateIfComplete() throws IOException, SQLException {
        if (asistente != null && factorxRoot != null) return;
        if (asistenteDatabase == null || factorxDatabase == null
                || asistenteMigrationRoot == null || factorxSourceRoot == null) return;
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated")
                || !migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")) return;

        // Older completed installations may predate the dedicated scout
        // import marker. If cutover cleanup was already finalized, the legacy
        // source is intentionally gone and must not be re-imported. Otherwise,
        // import NTDB.properties now when it is still available.
        ensureUserScoutImport(asistenteMigrationRoot);
        verifyBeforeActivation(asistenteMigrationRoot, factorxSourceRoot);
        requireCompleteDomainImports(asistenteMigrationRoot);
        cleanupLegacyStorage(asistenteMigrationRoot, factorxSourceRoot);
        asistente = new SqlitePropertiesStore(asistenteDatabase, asistenteMigrationRoot);
        factorxRoot = factorxSourceRoot;
    }

    /**
     * Imports both legacy persistence domains. This method is synchronized so
     * concurrent servlet requests cannot run overlapping migrations.
     * Legacy .properties source files are retained after import so older application versions
     * can continue using the same data directories. Only obsolete SQLite-internal storage is
     * finalized after every import and round-trip check succeeds.
     */
    public interface MigrationProgressListener {
        void onPhase(String phase);
    }

    public static synchronized void migrateLegacy() throws IOException, SQLException {
        migrateLegacy(null);
    }

    public static synchronized void migrateLegacy(MigrationProgressListener progress)
            throws IOException, SQLException {
        if (migrationInProgress) throw new IllegalStateException("SQLite migration is already running");
        migrationInProgress = true;
        try {
            migrateLegacyInternal(progress);
        } finally {
            migrationInProgress = false;
        }
    }

    private static void migrateLegacyInternal(MigrationProgressListener progress)
            throws IOException, SQLException {
        if (asistenteDatabase == null || factorxDatabase == null
                || asistenteMigrationRoot == null || factorxSourceRoot == null) {
            throw new IllegalStateException("SQLite schemas have not been initialized");
        }

        File asistenteRoot = asistenteMigrationRoot;
        File currentFactorxRoot = factorxSourceRoot;

        // Create the definitive database files and schemas on explicit migration
        // request, never as a side effect of ordinary Tomcat startup.
        ensureDirectory(asistenteRoot);
        ensureDirectory(currentFactorxRoot);
        asistenteDatabase.initialize();
        factorxDatabase.initialize();

        boolean asistenteLegacyImported =
                migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated");
        boolean factorxLegacyImported =
                migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated");

        // Once both domains have been activated, repeated servlet submissions
        // are a true no-op. New files created after cutover are not retroactively
        // imported into a live database.
        if (asistente != null && factorxRoot != null && asistenteLegacyImported && factorxLegacyImported) {
            reportPhase(progress, "SQLite ya estaba activado; no hay nada que migrar");
            return;
        }

        if (!asistenteLegacyImported) {
            reportPhase(progress, "Importando propiedades generales de Sokker Asistente");
            LegacyPropertiesImporter importer =
                    new LegacyPropertiesImporter(asistenteDatabase, asistenteRoot);
            importer.importAll();
        }

        // Import IP penalty counters from the generic legacy document before
        // the servlet paths switch to their atomic relational DAO.
        new LoginIpPenaltyDAO(asistenteDatabase).migrateLegacy(asistenteRoot);

        // URLs are a typed application catalogue, not generic auxiliary data.
        // Import them before the source-manifest verification and activation.
        reportPhase(progress, "Importando catálogo de URLs de la aplicación");
        new ApplicationUrlDAO(asistenteDatabase).migrateLegacy(asistenteRoot);

        // These domain migrations have their own markers. Run them even when
        // the general import was completed by an earlier application version:
        // this allows new, separately managed legacy documents to be imported.
        // Accounts must be present before player import: their club TIDs
        // disambiguate low numeric NTDB selection filenames from club files.
        reportPhase(progress, "Importando cuentas, entrenamiento y preferencias en tablas relacionales");
        new UserDAO(asistenteDatabase).migrateLegacy(asistenteRoot);

        reportPhase(progress, "Importando jugadores, juveniles, históricos y backups en tablas relacionales");
        new TeamPlayerDAO(asistenteDatabase).migrateLegacy(asistenteRoot);

        new UserScoutDAO(asistenteDatabase).migrateLegacy(asistenteRoot);

        // Player, junior, history and backup files are imported directly by
        // TeamPlayerDAO into their normalized tables; no serialized backfill phase remains.

        if (!asistenteLegacyImported) {
            reportPhase(progress, "Confirmando migración de Sokker Asistente");
            markMigrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated");
        }

        if (!migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")) {
            reportPhase(progress, "Importando directamente jugadores, históricos, snapshots y formaciones de Factor X");
            new FactorxDAO(factorxDatabase).migrateLegacy(currentFactorxRoot);
            reportPhase(progress, "Confirmando migración relacional de Factor X");
            markMigrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated");
        }

        reportPhase(progress, "Verificando inventario, hashes, round-trip e integridad referencial");
        verifyBeforeActivation(asistenteRoot, currentFactorxRoot);
        requireCompleteDomainImports(asistenteRoot);

        reportPhase(progress, "Eliminando almacenamiento legacy ya migrado");
        cleanupLegacyStorage(asistenteRoot, currentFactorxRoot);

        reportPhase(progress, "Verificando y activando la persistencia SQLite");
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_properties_migrated")
                || !migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")) {
            throw new SQLException("Migration markers are missing after migration");
        }

        // Activate SQLite routing only after both domains have completed.
        asistente = new SqlitePropertiesStore(asistenteDatabase, asistenteMigrationRoot);
        factorxRoot = currentFactorxRoot;
        reportPhase(progress, "Migración completada correctamente");
    }

    private static void verifyBeforeActivation(File asistenteRoot, File factorxDataRoot)
            throws IOException, SQLException {
        verifyDatabaseIntegrity(asistenteDatabase, true);
        verifyDatabaseIntegrity(factorxDatabase, false);

        try (Connection connection = asistenteDatabase.openConnection()) {
            // Older completed installations may predate the source manifest
            // table. Their durable migration marker and relational data remain
            // authoritative; do not force a destructive/repeated import merely
            // to recreate an audit table that was not part of that schema.
            // Once cleanup has started, source files and their audit rows may
            // already have been removed. The durable per-domain import markers
            // and relational integrity checks then become the cutover authority.
            if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_cleanup_completed")
                    && tableExists(connection, "legacy_import_manifest")) {
            Map<String, File> files = LegacyPropertiesFiles.list(asistenteRoot, null, true);
            for (Map.Entry<String, File> entry : files.entrySet()) {
                String path = entry.getKey();
                File source = entry.getValue();
                if (path.matches("_[^/]+\\.properties")) {
                    requireManifest(connection, path, source, "USER");
                } else if (TeamPlayerDAO.isManagedPath(path)) {
                    Properties properties = LegacyPropertiesFiles.load(source);
                    if (path.startsWith("prueba/")) requireManifest(connection, path, source, "USER");
                    if (TeamPlayerDAO.isPlayerGroupAssignmentDocument(properties)) {
                        requireManifest(connection, path, source, "GENERIC");
                        if (!LegacyPropertiesFiles.verifyGenericImport(connection, path, source))
                            throw new SQLException("Player group source is not imported or has changed: " + path);
                    } else {
                        requireManifest(connection, path, source, "TEAM_PLAYER");
                    }
                } else if ("IPs.properties".equalsIgnoreCase(path)) {
                    requireManifest(connection, path, source, "IP_PENALTY");
                } else if ("NTDB.properties".equalsIgnoreCase(path)) {
                    requireManifest(connection, path, source, "USER_SCOUT");
                } else if ("URLs.properties".equalsIgnoreCase(path)) {
                    requireManifest(connection, path, source, "APPLICATION_URL");
                } else {
                    requireManifest(connection, path, source, "GENERIC");
                    if (!LegacyPropertiesFiles.verifyGenericImport(connection, path, source))
                        throw new SQLException("Unclassified or changed Asistente properties source: " + path);
                }
            }
            verifyManifestSources(connection, files, "USER", "TEAM_PLAYER", "IP_PENALTY",
                    "USER_SCOUT", "APPLICATION_URL", "GENERIC");
            }
        }

        try (Connection connection = factorxDatabase.openConnection()) {
            // Apply the same compatibility rule to Factor X databases created
            // before the import manifest was introduced.
            if (!migrationCompleted(factorxDatabase, "factorx_migration", "legacy_storage_cleanup_completed")
                    && tableExists(connection, "legacy_import_manifest")) {
            Map<String, File> files = LegacyPropertiesFiles.list(factorxDataRoot, null, true);
            for (Map.Entry<String, File> entry : files.entrySet()) {
                String path = entry.getKey();
                if (!FactorxDAO.isFactorxDocument(path))
                    throw new SQLException("Unclassified Factor X properties source: " + path);
                requireManifest(connection, path, entry.getValue(), "FACTOR_X");
            }
            verifyManifestSources(connection, files, "FACTOR_X");
            }
        }
    }

    private static void ensureUserScoutImport(File asistenteRoot) throws IOException, SQLException {
        if (migrationCompleted(asistenteDatabase, "migration_marker", "user_scout_imported")
                || migrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_cleanup_completed")) {
            return;
        }
        File source = new File(asistenteRoot, "NTDB.properties");
        if (source.isFile()) {
            new UserScoutDAO(asistenteDatabase).migrateLegacy(asistenteRoot);
        }
    }

    /**
     * All typed imports must have committed before legacy files or the old
     * serialized player table can be retired.
     */
    private static void requireCompleteDomainImports(File asistenteRoot) throws IOException, SQLException {
        String[] asistenteMarkers = {
            "legacy_properties_migrated",
            "users_legacy_imported",
            "player_groups_legacy_imported",
            "team_players_legacy_imported"
        };
        for (String marker : asistenteMarkers) {
            if (!migrationCompleted(asistenteDatabase, "migration_marker", marker)) {
                throw new SQLException("Cannot clean legacy storage: missing Asistente import marker " + marker);
            }
        }

        // The scout marker was introduced after some SQLite installations
        // had already completed legacy cleanup. In that case NTDB.properties
        // has intentionally been retired, so its absence is not an incomplete
        // import. If cleanup is not complete, a remaining source must have
        // been imported by ensureUserScoutImport() above.
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "user_scout_imported")
                && !migrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_cleanup_completed")
                && new File(asistenteRoot, "NTDB.properties").isFile()) {
            throw new SQLException("Cannot clean legacy storage: NTDB.properties is present but scout relationships are not imported");
        }

        // Older installations may have completed the account/player import
        // before the dedicated test-user/test-player markers were introduced.
        // A missing split marker is compatible only when no corresponding
        // source remains, or every remaining source is checksum-verified in
        // the import manifest. Unverified files must never be retired.
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "test_users_legacy_imported")
                && !testSourcesAreImported(asistenteRoot, false)) {
            throw new SQLException("Cannot clean legacy storage: test-user import is incomplete");
        }
        if (!migrationCompleted(asistenteDatabase, "migration_marker", "test_players_legacy_imported")
                && !testSourcesAreImported(asistenteRoot, true)) {
            throw new SQLException("Cannot clean legacy storage: test-player import is incomplete");
        }

        if (!migrationCompleted(factorxDatabase, "factorx_migration", "legacy_properties_migrated")
                || !migrationCompleted(factorxDatabase, "factorx_migration", "factorx-normalized-v1")) {
            throw new SQLException("Cannot clean legacy storage: Factor X relational import is incomplete");
        }
    }

    private static boolean testSourcesAreImported(File root, boolean players)
            throws IOException, SQLException {
        Map<String, File> files = LegacyPropertiesFiles.list(root, null, true);
        Map<String, File> testSources = new java.util.LinkedHashMap<String, File>();
        for (Map.Entry<String, File> entry : files.entrySet()) {
            String path = entry.getKey().replace('\\', '/');
            boolean testSource = players
                    ? TeamPlayerDAO.isManagedPath(path) && path.startsWith("prueba/")
                    : path.matches("prueba/[0-9]+\\.properties");
            if (testSource) testSources.put(path, entry.getValue());
        }
        if (testSources.isEmpty()) return true;

        try (Connection connection = asistenteDatabase.openConnection()) {
            if (!tableExists(connection, "legacy_import_manifest")) return false;
            String domain = players ? "TEAM_PLAYER" : "USER";
            for (Map.Entry<String, File> entry : testSources.entrySet()) {
                if (!LegacyPropertiesFiles.verifyImport(connection, entry.getKey(), entry.getValue(), domain))
                    return false;
            }
        }
        return true;
    }

    /**
     * One-way cutover finalization. It is deliberately idempotent so a restart
     * can finish deleting source files after an interrupted cleanup. The
     * manifest is cleared only after verifyBeforeActivation has checked it.
     */
    private static void cleanupLegacyStorage(File asistenteRoot, File factorxRoot)
            throws IOException, SQLException {
        requireCompleteDomainImports(asistenteRoot);
        Map<String, File> factorxSources = LegacyPropertiesFiles.list(factorxRoot, null, true);
        for (String path : factorxSources.keySet()) {
            if (!FactorxDAO.isFactorxDocument(path)) {
                throw new SQLException("Cannot remove unclassified Factor X source file: " + path);
            }
        }
        boolean compactRequired = !migrationCompleted(
                asistenteDatabase, "migration_marker", "legacy_storage_compacted");
        boolean factorxCompactRequired = !migrationCompleted(
                factorxDatabase, "factorx_migration", "legacy_storage_compacted");
        boolean obsoleteTableFound;
        try (Connection connection = asistenteDatabase.openConnection()) {
            connection.setAutoCommit(false);
            try {
                obsoleteTableFound = tableExists(connection, "team_player");
                if (obsoleteTableFound) {
                    try (PreparedStatement drop = connection.prepareStatement("DROP TABLE team_player")) {
                        drop.executeUpdate();
                    }
                }
                if (tableExists(connection, "legacy_import_manifest")) {
                    try (PreparedStatement clear = connection.prepareStatement("DELETE FROM legacy_import_manifest")) {
                        clear.executeUpdate();
                    }
                }
                if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_cleanup_completed")) {
                    try (PreparedStatement marker = connection.prepareStatement(
                            "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                        marker.setString(1, "legacy_storage_cleanup_completed");
                        marker.setLong(2, System.currentTimeMillis());
                        marker.executeUpdate();
                    }
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("Cannot remove obsolete serialized player storage", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
        try (Connection connection = factorxDatabase.openConnection()) {
            connection.setAutoCommit(false);
            try {
                if (tableExists(connection, "legacy_import_manifest")) {
                    try (PreparedStatement clear = connection.prepareStatement("DELETE FROM legacy_import_manifest")) {
                        clear.executeUpdate();
                    }
                }
                if (!migrationCompleted(factorxDatabase, "factorx_migration", "legacy_storage_cleanup_completed")) {
                    try (PreparedStatement marker = connection.prepareStatement(
                            "INSERT INTO factorx_migration(name,completed_at) VALUES(?,?)")) {
                        marker.setString(1, "legacy_storage_cleanup_completed");
                        marker.setLong(2, System.currentTimeMillis());
                        marker.executeUpdate();
                    }
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("Cannot finalize Factor X legacy storage cleanup", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }

        // Keep all imported .properties files in place. Older Sokker Asistente
        // releases still use them and may run against these data directories.
        // The SQLite cutover must not retire or rewrite those compatibility sources.

        // DROP TABLE frees pages for reuse; VACUUM returns them to the
        // filesystem so obsolete serialized payloads do not keep occupying disk.
        if (compactRequired || obsoleteTableFound) {
            try (Connection connection = asistenteDatabase.openConnection();
                 PreparedStatement vacuum = connection.prepareStatement("VACUUM")) {
                vacuum.executeUpdate();
            }
            if (!migrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_compacted")) {
                markMigrationCompleted(asistenteDatabase, "migration_marker", "legacy_storage_compacted");
            }
        }
        if (factorxCompactRequired) {
            try (Connection connection = factorxDatabase.openConnection();
                 PreparedStatement vacuum = connection.prepareStatement("VACUUM")) {
                vacuum.executeUpdate();
            }
            markMigrationCompleted(factorxDatabase, "factorx_migration", "legacy_storage_compacted");
        }
        try (Connection connection = asistenteDatabase.openConnection()) {
            if (tableExists(connection, "team_player")) {
                throw new SQLException("Obsolete serialized team_player table remains after cleanup");
            }
        }
    }

    private static boolean tableExists(Connection connection, String table) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            query.setString(1, table);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void verifyManifestSources(Connection connection, Map<String, File> sources, String... domains)
            throws SQLException {
        if (domains == null || domains.length == 0) return;
        StringBuilder sql = new StringBuilder("SELECT path,domain FROM legacy_import_manifest WHERE domain IN (");
        for (int i = 0; i < domains.length; i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
        }
        sql.append(')');
        try (PreparedStatement query = connection.prepareStatement(sql.toString())) {
            for (int i = 0; i < domains.length; i++) query.setString(i + 1, domains[i]);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    String path = result.getString(1);
                    if (!sources.containsKey(path))
                        throw new SQLException("Imported source file is missing: " + path
                                + " (" + result.getString(2) + ")");
                }
            }
        }
    }

    private static void requireManifest(Connection connection, String path, File source, String domain)
            throws IOException, SQLException {
        if (!LegacyPropertiesFiles.verifyImport(connection, path, source, domain))
            throw new SQLException("Missing or changed source checksum for " + domain + ": " + path);
    }

    private static void verifyDatabaseIntegrity(SqliteDatabase database, boolean asistenteDomain)
            throws SQLException {
        try (Connection connection = database.openConnection();
             PreparedStatement integrity = connection.prepareStatement("PRAGMA integrity_check");
             ResultSet result = integrity.executeQuery()) {
            if (!result.next() || !"ok".equalsIgnoreCase(result.getString(1)))
                throw new SQLException("SQLite integrity_check failed for " + database.getDatabaseFile());
        }
        try (Connection connection = database.openConnection();
             PreparedStatement foreignKeys = connection.prepareStatement("PRAGMA foreign_key_check");
             ResultSet result = foreignKeys.executeQuery()) {
            if (result.next())
                throw new SQLException("SQLite foreign_key_check failed for " + database.getDatabaseFile()
                        + " at table " + result.getString(1));
        }
    }

    private static void reportPhase(MigrationProgressListener progress, String phase) {
        if (progress != null) progress.onPhase(phase);
    }

    private static boolean migrationCompleted(SqliteDatabase database, String table, String name)
            throws SQLException {
        if (database == null || !database.getDatabaseFile().isFile()) return false;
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

    public static boolean isMigrationCompleted() {
        // The in-memory routing objects are not proof of a durable migration:
        // database files may have been removed or replaced while Tomcat stayed up.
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
            // A missing/corrupt schema must never be reported as COMPLETED.
            return false;
        }
    }

    public static boolean isMigrationInProgress() {
        return migrationInProgress;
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
        asistenteMigrationRoot = null;
        asistenteDatabase = null;
        factorxDatabase = null;
        asistenteDatabaseFile = null;
        factorxDatabaseFile = null;
        factorxRoot = null;
        factorxSourceRoot = null;
    }
}
