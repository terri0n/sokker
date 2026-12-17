package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * SQLite bootstrap for the two independent persistence domains.
 *
 * The database uses DELETE journaling so its directory contains no persistent
 * WAL/SHM sidecar files. The generic key/value source catalogue exists only in
 * Asistente for still-unmapped auxiliary documents; users, players and Factor X
 * are imported directly into their typed relational tables.
 */
public final class SqliteDatabase {
    private static final int SCHEMA_VERSION = 2;
    private static final String SCHEMA_ID = "sokker-native-relational-import-ntdb-aware";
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

    public Connection openConnection() throws SQLException {
        // Register explicitly: Tomcat's web-app classloader may not expose
        // JDBC service providers to DriverManager's automatic discovery.
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new SQLException("SQLite JDBC driver is not available", e);
        }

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
     * Applies the additive runtime schema needed by current player reads.
     * Older completed installations can have a valid relational database
     * created before record visibility was introduced. Startup repairs this
     * missing table without rerunning the legacy import or touching player data.
     */
    public void ensurePlayerRecordVisibilitySchema() throws SQLException {
        if (!playerGroupsEnabled) return;
        try (Connection connection = openConnection()) {
            connection.setAutoCommit(false);
            try {
                boolean relationalTableExists;
                try (PreparedStatement query = connection.prepareStatement(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='team_player_relational'");
                     ResultSet result = query.executeQuery()) {
                    relationalTableExists = result.next();
                }
                if (!relationalTableExists) {
                    throw new SQLException("Cannot apply player visibility schema: "
                            + "team_player_relational does not exist");
                }
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE IF NOT EXISTS team_player_record_visibility (" +
                            "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                            "snapshot_round INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL CHECK(active IN (0,1))," +
                            "PRIMARY KEY(tid,pid,record_type,snapshot_round)," +
                            "FOREIGN KEY(tid,pid,record_type,snapshot_round) " +
                            "REFERENCES team_player_relational(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("Cannot apply player visibility schema", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    public void initialize() throws SQLException, IOException {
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
                    if (currentVersion != SCHEMA_VERSION) {
                        throw new SQLException("Unsupported SQLite schema " + currentVersion
                                + ". This release creates schema " + SCHEMA_VERSION
                                + " directly from legacy .properties files; remove only the disposable test database.");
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
                    if (!SCHEMA_ID.equals(existingSchemaId)) {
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
                        statement.execute("CREATE TABLE schema_version (version INTEGER NOT NULL CHECK(version=2))");
                        statement.execute("INSERT INTO schema_version(version) VALUES(" + SCHEMA_VERSION + ")");
                        statement.execute("CREATE TABLE schema_identity (schema_id TEXT PRIMARY KEY NOT NULL)");
                        try (PreparedStatement identity = connection.prepareStatement(
                                "INSERT INTO schema_identity(schema_id) VALUES(?)")) {
                            identity.setString(1, SCHEMA_ID);
                            identity.executeUpdate();
                        }
                    }
                }
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE IF NOT EXISTS legacy_import_manifest (" +
                            "path TEXT NOT NULL,domain TEXT NOT NULL,sha256 TEXT NOT NULL," +
                            "source_modified_at INTEGER NOT NULL,imported_at INTEGER NOT NULL," +
                            "PRIMARY KEY(path,domain))");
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
            statement.execute("CREATE TABLE IF NOT EXISTS factorx_migration (name TEXT PRIMARY KEY NOT NULL, completed_at INTEGER NOT NULL)");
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
            statement.execute("CREATE TABLE IF NOT EXISTS migration_marker (" +
                    "name TEXT PRIMARY KEY NOT NULL," +
                    "completed_at INTEGER NOT NULL)");
            // Canonical typed player/junior rows are the only runtime store.
            // Legacy CSV exists only in the untouched source .properties files
            // and is parsed once by TeamPlayerDAO's one-way importer.
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_relational (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0)," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "is_junior INTEGER NOT NULL CHECK(is_junior IN (0,1))," +
                    "name TEXT, assistant_demarcation TEXT, country_id INTEGER, updated_at INTEGER," +
                    "updated INTEGER NOT NULL CHECK(updated IN (0,1)), cards INTEGER, national_team INTEGER," +
                    "injury INTEGER, sale_status INTEGER, notes TEXT, salary INTEGER, height INTEGER, weight INTEGER," +
                    "bmi INTEGER, talent REAL, highlight INTEGER NOT NULL CHECK(highlight IN (0,1))," +
                    "color TEXT, former_owner_login TEXT, bot INTEGER NOT NULL CHECK(bot IN (0,1))," +
                    "edition INTEGER, field_player INTEGER NOT NULL CHECK(field_player IN (0,1)), player_tid INTEGER NOT NULL CHECK(player_tid>=0)," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_relational_lookup " +
                    "ON team_player_relational(tid,record_type,pid)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_record_visibility (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL CHECK(active IN (0,1))," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round) " +
                    "REFERENCES team_player_relational(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_snapshot (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "snapshot_index INTEGER NOT NULL CHECK(snapshot_index>=0), round_no INTEGER, age INTEGER, value INTEGER," +
                    "condition_skill INTEGER, speed INTEGER, technique INTEGER, passing INTEGER, goalkeeping INTEGER," +
                    "defending INTEGER, playmaking INTEGER, scoring INTEGER, injury INTEGER, form INTEGER," +
                    "training_position TEXT, training_minutes REAL, experience INTEGER, tactical_discipline INTEGER," +
                    "teamwork INTEGER, advanced_training INTEGER NOT NULL CHECK(advanced_training IN (0,1))," +
                    "junior_level INTEGER, junior_weeks INTEGER," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round) REFERENCES team_player_relational(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_snapshot_round " +
                    "ON team_player_snapshot(tid,record_type,pid,round_no)");
            // Junior snapshots only need their progression data. Their chronological
            // identity is the Sokker round, so no synthetic snapshot index is stored.
            statement.execute("CREATE TABLE IF NOT EXISTS team_junior_snapshot (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, " +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('JUVENILE','JUVENILE_HISTORY')), " +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, round_no INTEGER NOT NULL, " +
                    "age INTEGER, junior_level INTEGER, junior_weeks INTEGER, " +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round,round_no), " +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round) " +
                    "REFERENCES team_player_relational(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_junior_snapshot_round " +
                    "ON team_junior_snapshot(tid,record_type,pid,round_no)");
            statement.execute("CREATE TABLE IF NOT EXISTS team_player_snapshot_extension (" +
                    "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                    "snapshot_index INTEGER NOT NULL, ordinal INTEGER NOT NULL CHECK(ordinal>=0), value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,record_type,snapshot_round,snapshot_index) REFERENCES team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index) ON DELETE CASCADE)");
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
                    "user_id INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "code TEXT," +
                    "name TEXT NOT NULL," +
                    "sort_order INTEGER NOT NULL," +
                    "CHECK ((user_id IS NULL AND code IS NOT NULL) OR (user_id IS NOT NULL AND code IS NULL)))");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_default_code " +
                    "ON player_group(code) WHERE user_id IS NULL");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_user_name " +
                    "ON player_group(user_id, lower(name)) WHERE user_id IS NOT NULL");
            statement.execute("CREATE TABLE IF NOT EXISTS player_group_assignment (" +
                    "user_id INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE," +
                    "tid INTEGER NOT NULL CHECK (tid > 0)," +
                    "pid INTEGER NOT NULL CHECK (pid > 0)," +
                    "group_id INTEGER NOT NULL REFERENCES player_group(group_id) ON DELETE CASCADE)");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_assignment_default " +
                    "ON player_group_assignment(tid, pid) WHERE user_id IS NULL");
            statement.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_player_group_assignment_user " +
                    "ON player_group_assignment(user_id, tid, pid) WHERE user_id IS NOT NULL");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_player_group_assignment_group " +
                    "ON player_group_assignment(group_id)");
            // Recreate these triggers so an account may assign one of the
            // shared built-in groups to itself without changing the shared row.
            statement.execute("DROP TRIGGER IF EXISTS trg_player_group_assignment_owner_insert");
            statement.execute("DROP TRIGGER IF EXISTS trg_player_group_assignment_owner_update");
            statement.execute("CREATE TRIGGER trg_player_group_assignment_owner_insert " +
                    "BEFORE INSERT ON player_group_assignment " +
                    "WHEN NOT EXISTS (SELECT 1 FROM player_group g WHERE g.group_id=NEW.group_id " +
                    "AND (g.user_id IS NEW.user_id OR (g.user_id IS NULL AND NEW.user_id IS NOT NULL))) " +
                    "BEGIN SELECT RAISE(ABORT, 'player group owner mismatch'); END");
            statement.execute("CREATE TRIGGER trg_player_group_assignment_owner_update " +
                    "BEFORE UPDATE OF user_id, group_id ON player_group_assignment " +
                    "WHEN NOT EXISTS (SELECT 1 FROM player_group g WHERE g.group_id=NEW.group_id " +
                    "AND (g.user_id=NEW.user_id OR (g.user_id IS NULL AND NEW.user_id IS NOT NULL))) " +
                    "BEGIN SELECT RAISE(ABORT, 'player group owner mismatch'); END");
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
                "INSERT OR IGNORE INTO player_group(user_id,code,name,sort_order) VALUES(NULL,?,?,?)")) {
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
