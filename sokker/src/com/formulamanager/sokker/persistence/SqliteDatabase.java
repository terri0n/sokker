package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Enumeration;

/**
 * SQLite bootstrap for the two independent persistence domains.
 *
 * The database uses DELETE journaling so its directory contains no persistent
 * WAL/SHM sidecar files. The generic key/value source catalogue exists only in
 * Asistente for still-unmapped auxiliary documents; users, players and Factor X
 * are imported directly into their typed relational tables.
 */
public final class SqliteDatabase {
    private static final int ASISTENTE_SCHEMA_VERSION = 8;
    private static final int FACTORX_SCHEMA_VERSION = 2;
    private static final String ASISTENTE_SCHEMA_ID = "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
    private static final String FACTORX_SCHEMA_ID = "sokker-native-relational-import-ntdb-aware";
    private final File databaseFile;
    private final boolean playerGroupsEnabled;

    public SqliteDatabase(File databaseFile) {
        this(databaseFile, true);
    }

    public SqliteDatabase(File databaseFile, boolean playerGroupsEnabled) {
        if (databaseFile == null) {
            throw new IllegalArgumentException("databaseFile is required");
        }
        this.databaseFile = databaseFile.getAbsoluteFile();
        this.playerGroupsEnabled = playerGroupsEnabled;
    }

    public File getDatabaseFile() {
        return databaseFile;
    }

    public boolean isPlayerGroupsEnabled() {
        return playerGroupsEnabled;
    }

    private static synchronized void ensureDriverRegistered() throws SQLException {
        final Class<?> driverClass;
        try {
            driverClass = Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver is not available", e);
        }

        Enumeration<Driver> drivers = DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            Driver driver = drivers.nextElement();
            if (driverClass.isInstance(driver)
                    && driver.getClass().getClassLoader() == SqliteDatabase.class.getClassLoader()) {
                return;
            }
        }

        try {
            DriverManager.registerDriver((Driver) driverClass.getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException e) {
            throw new SQLException("SQLite JDBC driver could not be registered", e);
        }
    }

    /**
     * Releases the driver registered by this web application classloader.
     * A later initialization in the same classloader can register it again.
     */
    public static synchronized void deregisterDriver() throws SQLException {
        Enumeration<Driver> drivers = DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            Driver driver = drivers.nextElement();
            if ("org.sqlite.JDBC".equals(driver.getClass().getName())
                    && driver.getClass().getClassLoader() == SqliteDatabase.class.getClassLoader()) {
                DriverManager.deregisterDriver(driver);
            }
        }
    }

    public Connection openConnection() throws SQLException {
        ensureDriverRegistered();

        File parent = databaseFile.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new SQLException("Cannot create SQLite directory: " + parent);
        }
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath());
        boolean ok = false;
        try {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys=ON");
                statement.execute("PRAGMA busy_timeout=10000");
                statement.execute("PRAGMA synchronous=FULL");
            }
            ok = true;
            return connection;
        } finally {
            if (!ok) {
                connection.close();
            }
        }
    }

    /**
     * Read-only startup validation. It never creates, upgrades, or repairs schema objects.
     */
    public void verifySchema() throws SQLException {
        if (!databaseFile.isFile()) {
            throw new SQLException("SQLite database does not exist: " + databaseFile);
        }
        int expectedVersion = playerGroupsEnabled ? ASISTENTE_SCHEMA_VERSION : FACTORX_SCHEMA_VERSION;
        String expectedIdentity = playerGroupsEnabled ? ASISTENTE_SCHEMA_ID : FACTORX_SCHEMA_ID;
        try (Connection connection = openConnection()) {
            int currentVersion;
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!result.next()) throw new SQLException("SQLite schema version is missing in " + databaseFile);
                currentVersion = result.getInt(1);
            } catch (SQLException e) {
                throw new SQLException("SQLite database has no valid schema_version table: " + databaseFile, e);
            }
            if (currentVersion != expectedVersion) {
                throw new SQLException("Unsupported SQLite schema " + currentVersion + " in " + databaseFile
                        + "; this application requires schema " + expectedVersion);
            }
            String actualIdentity;
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                if (!result.next()) throw new SQLException("SQLite schema identity is missing in " + databaseFile);
                actualIdentity = result.getString(1);
            } catch (SQLException e) {
                throw new SQLException("SQLite database has no valid schema_identity table: " + databaseFile, e);
            }
            if (!expectedIdentity.equals(actualIdentity)) {
                throw new SQLException("SQLite schema identity is incompatible in " + databaseFile
                        + ": found '" + actualIdentity + "', expected '" + expectedIdentity + "'");
            }
        }
    }

    public void initialize() throws SQLException, IOException {
        int schemaVersion = playerGroupsEnabled ? ASISTENTE_SCHEMA_VERSION : FACTORX_SCHEMA_VERSION;
        String schemaId = playerGroupsEnabled ? ASISTENTE_SCHEMA_ID : FACTORX_SCHEMA_ID;
        try (Connection connection = openConnection()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=DELETE");
            }
            connection.setAutoCommit(false);
            try {
                boolean versionTableExists;
                try (PreparedStatement query = connection.prepareStatement(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='schema_version'");
                     ResultSet result = query.executeQuery()) {
                    versionTableExists = result.next();
                }
                if (versionTableExists) {
                    int currentVersion;
                    try (Statement statement = connection.createStatement();
                         ResultSet result = statement.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                        currentVersion = result.next() ? result.getInt(1) : 0;
                    }
                    if (currentVersion != schemaVersion) {
                        throw new SQLException("Unsupported SQLite schema " + currentVersion
                                + ". Run the ordered SQLite migrations before initialization; never remove an existing player database.");
                    }
                    String existingSchemaId = null;
                    try (PreparedStatement query = connection.prepareStatement(
                            "SELECT 1 FROM sqlite_master WHERE type='table' AND name='schema_identity'");
                         ResultSet result = query.executeQuery()) {
                        if (!result.next()) {
                            throw new SQLException("SQLite schema 1 belongs to an earlier development database. "
                                    + "It is not upgraded; initialize a fresh database from legacy .properties files.");
                        }
                    }
                    try (Statement statement = connection.createStatement();
                         ResultSet result = statement.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                        if (result.next()) existingSchemaId = result.getString(1);
                    }
                    if (!schemaId.equals(existingSchemaId)) {
                        throw new SQLException("SQLite schema identity is incompatible with this release. "
                                + "Intermediate test databases are not upgraded.");
                    }
                } else {
                    try (Statement query = connection.createStatement();
                         ResultSet result = query.executeQuery(
                                 "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' LIMIT 1")) {
                        if (result.next()) throw new SQLException(
                                "Existing SQLite database has no supported schema marker; "
                                + "intermediate test databases are not upgraded.");
                    }
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("CREATE TABLE schema_version (version INTEGER NOT NULL CHECK(version=" + schemaVersion + "))");
                        statement.execute("INSERT INTO schema_version(version) VALUES(" + schemaVersion + ")");
                        statement.execute("CREATE TABLE schema_identity (schema_id TEXT PRIMARY KEY NOT NULL)");
                        try (PreparedStatement identity = connection.prepareStatement(
                                "INSERT INTO schema_identity(schema_id) VALUES(?)")) {
                            identity.setString(1, schemaId);
                            identity.executeUpdate();
                        }
                    }
                }
                if (playerGroupsEnabled) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("CREATE TABLE IF NOT EXISTS legacy_properties_file (" +
                                "path TEXT PRIMARY KEY NOT NULL,sha256 TEXT NOT NULL,imported_at INTEGER NOT NULL)");
                        statement.execute("CREATE TABLE IF NOT EXISTS legacy_properties_entry (" +
                                "path TEXT NOT NULL REFERENCES legacy_properties_file(path) ON DELETE CASCADE," +
                                "property_key TEXT NOT NULL,property_value TEXT NOT NULL,PRIMARY KEY(path,property_key))");
                        statement.execute("CREATE INDEX IF NOT EXISTS idx_legacy_properties_key " +
                                "ON legacy_properties_entry(property_key)");
                    }
                    createPlayerGroupSchema(connection);
                } else {
                    createFactorxSchema(connection);
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                if (e instanceof IOException) throw (IOException) e;
                throw new SQLException("Cannot initialize SQLite schema", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private static void createFactorxSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE IF NOT EXISTS factorx_formation (scope TEXT PRIMARY KEY NOT NULL, formation TEXT NOT NULL)");
            statement.execute("CREATE TABLE IF NOT EXISTS factorx_property_extension (path TEXT NOT NULL, property_key TEXT NOT NULL, property_value TEXT NOT NULL, PRIMARY KEY(path,property_key))");
            statement.execute("CREATE TABLE IF NOT EXISTS factorx_player (" +
                    "scope TEXT NOT NULL CHECK(scope IN ('junior','senior','Venezuela','Paraguay'))," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('CURRENT','HISTORY','SNAPSHOT'))," +
                    "edition INTEGER NOT NULL, snapshot_round INTEGER NOT NULL DEFAULT 0, pid INTEGER NOT NULL," +
                    "name TEXT, team TEXT, tid INTEGER, age INTEGER, value INTEGER, round_no INTEGER, position TEXT," +
                    "condicion INTEGER, rapidez INTEGER, tecnica INTEGER, pases INTEGER, porteria INTEGER, defensa INTEGER, creacion INTEGER, anotacion INTEGER," +
                    "original_value INTEGER, original_round INTEGER, original_condicion INTEGER, original_rapidez INTEGER," +
                    "original_tecnica INTEGER, original_pases INTEGER, original_porteria INTEGER, original_defensa INTEGER," +
                    "original_creacion INTEGER, original_anotacion INTEGER," +
                    "PRIMARY KEY(scope,record_type,edition,snapshot_round,pid))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_factorx_player_history ON factorx_player(scope,record_type,edition,pid)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_factorx_player_tid ON factorx_player(scope,tid,pid)");
        }
    }

    private static void createPlayerGroupSchema(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            // Canonical typed player/junior rows are the only runtime store.
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_relational (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0)," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "is_junior INTEGER NOT NULL CHECK(is_junior IN (0,1))," +
                    "name TEXT, assistant_group_id INTEGER REFERENCES player_group(group_id) ON DELETE SET NULL," +
                    "country_id INTEGER, updated_at INTEGER," +
                    "updated INTEGER NOT NULL CHECK(updated IN (0,1)), cards INTEGER, national_team INTEGER," +
                    "injury INTEGER, sale_status INTEGER, notes TEXT, salary INTEGER, height INTEGER, weight INTEGER," +
                    "bmi INTEGER, talent REAL, highlight INTEGER NOT NULL CHECK(highlight IN (0,1))," +
                    "color TEXT, former_owner_login TEXT, bot INTEGER NOT NULL CHECK(bot IN (0,1))," +
                    "edition INTEGER, field_player INTEGER NOT NULL CHECK(field_player IN (0,1)), player_tid INTEGER NOT NULL CHECK(player_tid>=0)," +
                    "PRIMARY KEY(tid,pid,snapshot_round))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_relational_lookup " +
                    "ON team_player_relational(tid,record_type,pid)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_relational_group " +
                    "ON team_player_relational(tid,assistant_group_id,pid)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_snapshot (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "snapshot_index INTEGER NOT NULL CHECK(snapshot_index>=0), round_no INTEGER, age INTEGER, value INTEGER," +
                    "condition_skill INTEGER, speed INTEGER, technique INTEGER, passing INTEGER, goalkeeping INTEGER," +
                    "defending INTEGER, playmaking INTEGER, scoring INTEGER, injury INTEGER, form INTEGER," +
                    "training_position TEXT, training_minutes REAL, experience INTEGER, tactical_discipline INTEGER," +
                    "teamwork INTEGER, advanced_training INTEGER NOT NULL CHECK(advanced_training IN (0,1))," +
                    "junior_level INTEGER, junior_weeks INTEGER," +
                    "PRIMARY KEY(tid,pid,snapshot_round,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,snapshot_round) REFERENCES team_player_relational(tid,pid,snapshot_round) ON DELETE CASCADE)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_snapshot_round " +
                    "ON team_player_snapshot(tid,record_type,pid,round_no)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_snapshot_extension (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "snapshot_index INTEGER NOT NULL, ordinal INTEGER NOT NULL CHECK(ordinal>=0), value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,snapshot_round,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,snapshot_round,snapshot_index) REFERENCES team_player_snapshot(tid,pid,snapshot_round,snapshot_index) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_document (" +
                    "source_path TEXT PRIMARY KEY NOT NULL, tid INTEGER NOT NULL, " +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY')), " +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, updated_at INTEGER NOT NULL)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_document_lookup " +
                    "ON team_player_document(tid,record_type,snapshot_round,updated_at)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_extension (" +
                    "tid INTEGER NOT NULL, record_type TEXT NOT NULL, snapshot_round INTEGER NOT NULL," +
                    "property_key TEXT NOT NULL, property_value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,record_type,snapshot_round,property_key))");
            // Transfer ownership is a relation of the destination roster entry,
            // not a property of an individual serialized training snapshot.
            statement.execute("CREATE TABLE IF NOT EXISTS player_transfer_provenance (" +
                    "destination_tid INTEGER NOT NULL CHECK(destination_tid>0)," +
                    "pid INTEGER NOT NULL CHECK(pid>0)," +
                    "transfer_round INTEGER NOT NULL CHECK(transfer_round>=0)," +
                    "seller_tid INTEGER CHECK(seller_tid IS NULL OR seller_tid>0)," +
                    "updated_at INTEGER NOT NULL," +
                    "PRIMARY KEY(destination_tid,pid,transfer_round))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_player_transfer_provenance_pid " +
                    "ON player_transfer_provenance(pid)");
            // Failed lookups remain retryable after the player has entered the
            // roster. A transient Sokker API failure must not permanently lose
            // the transfer boundary.
            statement.execute("CREATE TABLE IF NOT EXISTS player_transfer_lookup_pending (" +
                    "destination_tid INTEGER NOT NULL CHECK(destination_tid>0)," +
                    "pid INTEGER NOT NULL CHECK(pid>0)," +
                    "last_attempt_at INTEGER NOT NULL," +
                    "error_message TEXT," +
                    "PRIMARY KEY(destination_tid,pid))");
            // A successful experience lookup may explicitly confirm that the
            // current tenure did not begin with a transfer. Keep this state
            // separate from immutable historical transfer episodes.
            statement.execute("CREATE TABLE IF NOT EXISTS player_transfer_lookup_none (" +
                    "destination_tid INTEGER NOT NULL CHECK(destination_tid>0)," +
                    "pid INTEGER NOT NULL CHECK(pid>0)," +
                    "confirmed_at INTEGER NOT NULL," +
                    "PRIMARY KEY(destination_tid,pid))");
            statement.execute("CREATE TABLE IF NOT EXISTS app_user ("+
                    "user_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "login TEXT NOT NULL COLLATE NOCASE UNIQUE," +
                    "notes TEXT,account_deletion_requested_at INTEGER," +
                    "updated_at INTEGER NOT NULL DEFAULT 0,user_type TEXT NOT NULL DEFAULT 'ACCOUNT'," +
                    "parent_user_id INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE)");
            StringBuilder accountSchema = new StringBuilder(
                    "CREATE TABLE IF NOT EXISTS app_user_account (" +
                    "user_id INTEGER PRIMARY KEY REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "field_count INTEGER NOT NULL CHECK(field_count BETWEEN 1 AND 70)," +
                    "sentinel_present INTEGER NOT NULL CHECK(sentinel_present IN (0,1))");
            for (String column : UserAccountCodec.COLUMN_NAMES) {
                accountSchema.append(",").append(column).append(" TEXT");
            }
            accountSchema.append(")");
            statement.execute(accountSchema.toString());
            statement.execute("CREATE INDEX IF NOT EXISTS idx_app_user_account_club_tid ON app_user_account(club_tid)");
            statement.execute("CREATE TABLE IF NOT EXISTS app_user_account_extension (" +
                    "user_id INTEGER NOT NULL REFERENCES app_user_account(user_id) ON DELETE CASCADE," +
                    "ordinal INTEGER NOT NULL CHECK(ordinal>=0)," +
                    "value TEXT NOT NULL," +
                    "PRIMARY KEY(user_id,ordinal))");
            // Canonical relational training configuration imported directly from legacy user properties.
            statement.execute("CREATE TABLE IF NOT EXISTS user_training_round (" +
                    "user_id INTEGER NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "round_no INTEGER NOT NULL," +
                    "format_version INTEGER NOT NULL CHECK(format_version IN (0,1))," +
                    "base_field_count INTEGER NOT NULL CHECK(base_field_count BETWEEN 2 AND 5)," +
                    "sentinel_present INTEGER NOT NULL CHECK(sentinel_present IN (0,1))," +
                    "training_0 TEXT, training_1 TEXT, training_2 TEXT, training_3 TEXT," +
                    "training_type_overflow TEXT, demarcation TEXT," +
                    "coach_condition INTEGER, coach_rapidez INTEGER, coach_tecnica INTEGER, coach_pases INTEGER," +
                    "coach_porteria INTEGER, coach_defensa INTEGER, coach_creacion INTEGER, coach_anotacion INTEGER," +
                    "coach_payload_fallback TEXT, assistant_level TEXT, junior_level TEXT," +
                    "PRIMARY KEY(user_id,round_no))");
            statement.execute("CREATE TABLE IF NOT EXISTS user_training_extension (" +
                    "user_id INTEGER NOT NULL, round_no INTEGER NOT NULL," +
                    "ordinal INTEGER NOT NULL CHECK(ordinal>=0), value TEXT NOT NULL," +
                    "PRIMARY KEY(user_id,round_no,ordinal)," +
                    "FOREIGN KEY(user_id,round_no) REFERENCES user_training_round(user_id,round_no) ON DELETE CASCADE)");

            statement.execute("CREATE TABLE IF NOT EXISTS user_scout_owner (" +
                    "owner_user_id INTEGER PRIMARY KEY REFERENCES app_user(user_id) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS user_scout (" +
                    "owner_user_id INTEGER NOT NULL REFERENCES user_scout_owner(owner_user_id) ON DELETE CASCADE," +
                    "scout_user_id INTEGER NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "ordinal INTEGER NOT NULL CHECK(ordinal>=0)," +
                    "PRIMARY KEY(owner_user_id,scout_user_id)," +
                    "UNIQUE(owner_user_id,ordinal))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_user_scout_target ON user_scout(scout_user_id,owner_user_id)");
            statement.execute("CREATE TABLE IF NOT EXISTS user_property_extension (" +
                    "user_id INTEGER NOT NULL REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "property_key TEXT NOT NULL, property_value TEXT NOT NULL, PRIMARY KEY(user_id,property_key))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_app_user_updated ON app_user(updated_at)");
            // Login penalties are shared operational state, updated atomically
            // by concurrent servlet requests and decremented by the daily worker.
            statement.execute("CREATE TABLE IF NOT EXISTS login_ip_penalty (" +
                    "ip TEXT PRIMARY KEY NOT NULL," +
                    "penalty INTEGER NOT NULL CHECK(penalty>0)," +
                    "updated_at INTEGER NOT NULL)");
            statement.execute("CREATE TABLE IF NOT EXISTS application_url (" +
                    "property_key TEXT PRIMARY KEY NOT NULL,property_value TEXT NOT NULL," +
                    "updated_at INTEGER NOT NULL)");
            statement.execute("CREATE TABLE IF NOT EXISTS player_group (" +
                    "group_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "tid INTEGER CHECK(tid IS NULL OR tid>0)," +
                    "code TEXT,name TEXT NOT NULL,sort_order INTEGER NOT NULL," +
                    "sumskill_rapidez INTEGER NOT NULL DEFAULT 100,sumskill_tecnica INTEGER NOT NULL DEFAULT 100," +
                    "sumskill_pases INTEGER NOT NULL DEFAULT 100,sumskill_porteria INTEGER NOT NULL DEFAULT 100," +
                    "sumskill_defensa INTEGER NOT NULL DEFAULT 100,sumskill_creacion INTEGER NOT NULL DEFAULT 100," +
                    "sumskill_anotacion INTEGER NOT NULL DEFAULT 100," +
                    "CHECK ((tid IS NULL AND code IS NOT NULL) OR (tid IS NOT NULL AND code IS NULL)))");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_default_code " +
                    "ON player_group(code) WHERE tid IS NULL");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_team_name " +
                    "ON player_group(tid,lower(name)) WHERE tid IS NOT NULL");
            statement.execute("DROP TRIGGER IF EXISTS trg_team_player_group_insert");
            statement.execute("DROP TRIGGER IF EXISTS trg_team_player_group_update");
            statement.execute("CREATE TRIGGER trg_team_player_group_insert " +
                    "BEFORE INSERT ON team_player_relational " +
                    "WHEN NEW.assistant_group_id IS NOT NULL AND NOT EXISTS " +
                    "(SELECT 1 FROM player_group g WHERE g.group_id=NEW.assistant_group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT, 'player group team mismatch'); END");
            statement.execute("CREATE TRIGGER trg_team_player_group_update " +
                    "BEFORE UPDATE OF assistant_group_id,tid ON team_player_relational " +
                    "WHEN NEW.assistant_group_id IS NOT NULL AND NOT EXISTS " +
                    "(SELECT 1 FROM player_group g WHERE g.group_id=NEW.assistant_group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT, 'player group team mismatch'); END");
        }
        String[][] defaults = {
            {"GK", "common.goalkeepers", "1"},
            {"DEF", "common.defenders", "2"},
            {"MID", "common.midfielders", "3"},
            {"ATT", "common.forwards", "4"},
            {"BANQUILLO", "common.bench", "5"},
            {"OTRA", "common.other_position", "6"}
        };
        try (java.sql.PreparedStatement insert = connection.prepareStatement(
                "INSERT OR IGNORE INTO player_group(tid,code,name,sort_order) VALUES(NULL,?,?,?)")) {
            for (String[] group : defaults) {
                insert.setString(1, group[0]);
                insert.setString(2, group[1]);
                insert.setInt(3, Integer.parseInt(group[2]));
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }


}
