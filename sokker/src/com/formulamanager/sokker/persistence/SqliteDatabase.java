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
 * SQLite bootstrap for the legacy Sokker Asistente data directory.
 *
 * The database uses DELETE journaling so its directory contains no persistent
 * WAL/SHM sidecar files. Legacy properties are represented once, as key/value
 * rows; the importer does not retain a second copy of each file's bytes.
 */
public final class SqliteDatabase {
    private static final int SCHEMA_VERSION = 18;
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

    public void initialize() throws SQLException, IOException {
        try (Connection connection = openConnection()) {
            // DELETE journaling avoids persistent -wal and -shm files beside the DB.
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=DELETE");
            }
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)");
                    statement.execute("INSERT INTO schema_version(version) SELECT 0 WHERE NOT EXISTS (SELECT 1 FROM schema_version)");
                }

                int currentVersion;
                try (Statement statement = connection.createStatement();
                     java.sql.ResultSet result = statement.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                    currentVersion = result.next() ? result.getInt(1) : 0;
                }
                if (currentVersion > SCHEMA_VERSION) {
                    throw new SQLException("Database schema " + currentVersion +
                            " is newer than supported schema " + SCHEMA_VERSION);
                }

                // Version 1 kept both the original file BLOB and its parsed
                // entries. Drop only the redundant BLOB; retain every key/value.
                if (currentVersion == 1 && hasColumn(connection, "legacy_properties_file", "content")) {
                    try (Statement statement = connection.createStatement()) {
                        statement.execute("ALTER TABLE legacy_properties_file DROP COLUMN content");
                    }
                }

                try (Statement statement = connection.createStatement()) {
                    statement.execute("CREATE TABLE IF NOT EXISTS legacy_properties_file (" +
                            "path TEXT PRIMARY KEY NOT NULL," +
                            "sha256 TEXT NOT NULL," +
                            "imported_at INTEGER NOT NULL)");
                    statement.execute("CREATE TABLE IF NOT EXISTS legacy_properties_entry (" +
                            "path TEXT NOT NULL REFERENCES legacy_properties_file(path) ON DELETE CASCADE," +
                            "property_key TEXT NOT NULL," +
                            "property_value TEXT NOT NULL," +
                            "PRIMARY KEY(path, property_key))");
                    statement.execute("CREATE INDEX IF NOT EXISTS idx_legacy_properties_key " +
                            "ON legacy_properties_entry(property_key)");
                    if (playerGroupsEnabled) {
                        createPlayerGroupSchema(connection);
                        if (currentVersion < 18) migrateTeamPlayerRelationalSnapshots(connection);
                    } else {
                        createFactorxSchema(connection);
                    }
                    statement.executeUpdate("UPDATE schema_version SET version=" + SCHEMA_VERSION);
                }
                connection.commit();
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) {
                    throw (SQLException) e;
                }
                if (e instanceof IOException) {
                    throw (IOException) e;
                }
                throw new SQLException("Cannot initialize SQLite schema", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }


    /**
     * Adds the backup-file round to every normalized player key. Existing
     * typed rows represent the live roster and therefore migrate to round 0.
     * Children are rebuilt before their parents so foreign-key enforcement
     * remains enabled throughout the surrounding schema transaction.
     */
    private static void migrateTeamPlayerRelationalSnapshots(Connection connection) throws SQLException {
        if (!hasColumn(connection, "team_player_relational", "snapshot_round")) {
            try (Statement s = connection.createStatement()) {
                s.execute("CREATE TABLE team_player_relational_v18 (" +
                        "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0)," +
                        "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                        "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                        "is_junior INTEGER NOT NULL CHECK(is_junior IN (0,1))," +
                        "name TEXT, assistant_demarcation TEXT, country_id INTEGER, updated_at INTEGER," +
                        "updated INTEGER NOT NULL CHECK(updated IN (0,1)), cards INTEGER, national_team INTEGER," +
                        "injury INTEGER, sale_status INTEGER, notes TEXT, salary INTEGER, height INTEGER, weight INTEGER," +
                        "bmi INTEGER, talent REAL, highlight INTEGER NOT NULL CHECK(highlight IN (0,1))," +
                        "color TEXT, former_owner_login TEXT, bot INTEGER NOT NULL CHECK(bot IN (0,1))," +
                        "edition INTEGER, field_player INTEGER NOT NULL CHECK(field_player IN (0,1))," +
                        "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
                s.execute("CREATE TABLE team_player_snapshot_v18 (" +
                        "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                        "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                        "snapshot_index INTEGER NOT NULL CHECK(snapshot_index>=0), round_no INTEGER, age INTEGER, value INTEGER," +
                        "condition_skill INTEGER, speed INTEGER, technique INTEGER, passing INTEGER, goalkeeping INTEGER," +
                        "defending INTEGER, playmaking INTEGER, scoring INTEGER, injury INTEGER, form INTEGER," +
                        "training_position TEXT, training_minutes REAL, experience INTEGER, tactical_discipline INTEGER," +
                        "teamwork INTEGER, advanced_training INTEGER NOT NULL CHECK(advanced_training IN (0,1))," +
                        "junior_level INTEGER, junior_weeks INTEGER," +
                        "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index)," +
                        "FOREIGN KEY(tid,pid,record_type,snapshot_round) REFERENCES team_player_relational_v18(tid,pid,record_type,snapshot_round) ON DELETE CASCADE)");
                s.execute("CREATE TABLE team_player_snapshot_extension_v18 (" +
                        "tid INTEGER NOT NULL, pid INTEGER NOT NULL, record_type TEXT NOT NULL," +
                        "snapshot_round INTEGER NOT NULL DEFAULT 0," +
                        "snapshot_index INTEGER NOT NULL, ordinal INTEGER NOT NULL CHECK(ordinal>=0), value TEXT NOT NULL," +
                        "PRIMARY KEY(tid,pid,record_type,snapshot_round,snapshot_index,ordinal)," +
                        "FOREIGN KEY(tid,pid,record_type,snapshot_round,snapshot_index) " +
                        "REFERENCES team_player_snapshot_v18(tid,pid,record_type,snapshot_round,snapshot_index) ON DELETE CASCADE)");
                s.execute("INSERT INTO team_player_relational_v18(tid,pid,record_type,snapshot_round,is_junior,name,assistant_demarcation,country_id,updated_at,updated,cards,national_team,injury,sale_status,notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player) " +
                        "SELECT tid,pid,record_type,0,is_junior,name,assistant_demarcation,country_id,updated_at,updated,cards,national_team,injury,sale_status,notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player FROM team_player_relational");
                s.execute("INSERT INTO team_player_snapshot_v18(tid,pid,record_type,snapshot_round,snapshot_index,round_no,age,value,condition_skill,speed,technique,passing,goalkeeping,defending,playmaking,scoring,injury,form,training_position,training_minutes,experience,tactical_discipline,teamwork,advanced_training,junior_level,junior_weeks) " +
                        "SELECT tid,pid,record_type,0,snapshot_index,round_no,age,value,condition_skill,speed,technique,passing,goalkeeping,defending,playmaking,scoring,injury,form,training_position,training_minutes,experience,tactical_discipline,teamwork,advanced_training,junior_level,junior_weeks FROM team_player_snapshot");
                s.execute("INSERT INTO team_player_snapshot_extension_v18(tid,pid,record_type,snapshot_round,snapshot_index,ordinal,value) " +
                        "SELECT tid,pid,record_type,0,snapshot_index,ordinal,value FROM team_player_snapshot_extension");
                s.execute("DROP TABLE team_player_snapshot_extension");
                s.execute("DROP TABLE team_player_snapshot");
                s.execute("DROP TABLE team_player_relational");
                s.execute("ALTER TABLE team_player_relational_v18 RENAME TO team_player_relational");
                s.execute("ALTER TABLE team_player_snapshot_v18 RENAME TO team_player_snapshot");
                s.execute("ALTER TABLE team_player_snapshot_extension_v18 RENAME TO team_player_snapshot_extension");
            }
        }
        try (Statement s = connection.createStatement()) {
            s.execute("DROP INDEX IF EXISTS idx_team_player_relational_lookup");
            s.execute("DROP INDEX IF EXISTS idx_team_player_snapshot_round");
            s.execute("CREATE INDEX idx_team_player_relational_lookup " +
                    "ON team_player_relational(tid,record_type,snapshot_round,pid)");
            s.execute("CREATE INDEX idx_team_player_snapshot_round " +
                    "ON team_player_snapshot(tid,record_type,snapshot_round,pid,round_no)");
        }
    }


    private static void migrateTeamPlayerPidZero(Connection connection) throws SQLException {
        String tableSql = null;
        try (PreparedStatement q = connection.prepareStatement(
                "SELECT sql FROM sqlite_master WHERE type='table' AND name='team_player'");
             ResultSet r = q.executeQuery()) {
            if (r.next()) tableSql = r.getString(1);
        }
        if (tableSql == null || !tableSql.contains("CHECK(pid>0)")) return;
        try (Statement s = connection.createStatement()) {
            s.execute("DROP INDEX IF EXISTS idx_team_player_lookup");
            s.execute("ALTER TABLE team_player RENAME TO team_player_before_pid_zero");
            s.execute("CREATE TABLE team_player (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0), " +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY')), " +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, serialized_data TEXT NOT NULL, " +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            s.execute("INSERT INTO team_player(tid,pid,record_type,snapshot_round,serialized_data) " +
                    "SELECT tid,pid,record_type,snapshot_round,serialized_data FROM team_player_before_pid_zero");
            s.execute("DROP TABLE team_player_before_pid_zero");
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
            statement.execute("CREATE TABLE IF NOT EXISTS team_player (" +
                    "tid INTEGER NOT NULL CHECK(tid>0), pid INTEGER NOT NULL CHECK(pid>=0)," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0, serialized_data TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            migrateTeamPlayerPidZero(connection);
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_lookup ON team_player(tid,record_type,snapshot_round,pid)");
            // Typed player/junior rows are introduced alongside the legacy
            // payload during the verified cutover. The legacy table remains
            // the import/rollback source until all readers and writers switch.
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
                    "edition INTEGER, field_player INTEGER NOT NULL CHECK(field_player IN (0,1))," +
                    "PRIMARY KEY(tid,pid,record_type,snapshot_round))");
            statement.execute("CREATE INDEX IF NOT EXISTS idx_team_player_relational_lookup " +
                    "ON team_player_relational(tid,record_type,pid)");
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
            addColumn(connection, "player_transfer_provenance", "seller_tid", "INTEGER CHECK(seller_tid IS NULL OR seller_tid>0)");
            migratePlayerTransferEpisodes(connection);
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
                    "login TEXT NOT NULL COLLATE NOCASE UNIQUE)");
            addColumn(connection, "app_user", "notes", "TEXT");
            addColumn(connection, "app_user", "account_deletion_requested_at", "INTEGER");
            addColumn(connection, "app_user", "updated_at", "INTEGER NOT NULL DEFAULT 0");
            addColumn(connection, "app_user", "user_type", "TEXT NOT NULL DEFAULT 'ACCOUNT'");
            addColumn(connection, "app_user", "parent_user_id", "INTEGER REFERENCES app_user(user_id) ON DELETE CASCADE");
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
            // Canonical relational training configuration. A pre-v15 user_training
            // table is deliberately not recreated: UserDAO detects it on upgrades,
            // converts its rows and drops it after a successful transaction.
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


    /**
     * Upgrades the former one-row-per-player provenance to one row per
     * destination tenure. Existing data becomes the first known episode.
     */
    private static void migratePlayerTransferEpisodes(Connection connection) throws SQLException {
        int primaryKeyColumns = 0;
        try (Statement q = connection.createStatement();
             ResultSet r = q.executeQuery("PRAGMA table_info(player_transfer_provenance)")) {
            while (r.next()) {
                if (r.getInt("pk") > 0) primaryKeyColumns++;
            }
        }
        if (primaryKeyColumns == 3) return;
        try (Statement s = connection.createStatement()) {
            s.execute("DROP TABLE IF EXISTS player_transfer_provenance_episodes");
            s.execute("CREATE TABLE player_transfer_provenance_episodes (" +
                    "destination_tid INTEGER NOT NULL CHECK(destination_tid>0)," +
                    "pid INTEGER NOT NULL CHECK(pid>0)," +
                    "transfer_round INTEGER NOT NULL CHECK(transfer_round>=0)," +
                    "seller_tid INTEGER CHECK(seller_tid IS NULL OR seller_tid>0)," +
                    "updated_at INTEGER NOT NULL," +
                    "PRIMARY KEY(destination_tid,pid,transfer_round))");
            s.execute("INSERT INTO player_transfer_provenance_episodes(destination_tid,pid,transfer_round,seller_tid,updated_at) " +
                    "SELECT destination_tid,pid,transfer_round,seller_tid,updated_at FROM player_transfer_provenance");
            s.execute("DROP TABLE player_transfer_provenance");
            s.execute("ALTER TABLE player_transfer_provenance_episodes RENAME TO player_transfer_provenance");
        }
    }

    private static void addColumn(Connection connection,String table,String column,String definition) throws SQLException {
        if(!hasColumn(connection,table,column)) {
            try(Statement statement=connection.createStatement()) {
                statement.execute("ALTER TABLE "+table+" ADD COLUMN "+column+" "+definition);
            }
        }
    }

    private static boolean hasColumn(Connection connection, String table, String column) throws SQLException {
        try (Statement statement = connection.createStatement();
             java.sql.ResultSet result = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (result.next()) {
                if (column.equalsIgnoreCase(result.getString("name"))) {
                    return true;
                }
            }
            return false;
        }
    }
}
