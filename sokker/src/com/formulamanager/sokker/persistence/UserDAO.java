package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;

/**
 * SQLite persistence for Asistente accounts. Account fields and training
 * rounds are stored in named relational columns. The positional Usuario
 * payload remains only as an in-memory compatibility boundary until the
 * current model is migrated away from its legacy constructor.
 */
public final class UserDAO {
    private final SqliteDatabase database;

    public UserDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled()) {
            throw new IllegalArgumentException("Asistente database required");
        }
        this.database = database;
    }

    public static final class SaveData {
        private final String login;
        private final String parentLogin;
        private final String serialized;
        private final List<String> accountFields;
        private final String notes;
        private final Long deletionRequestedAt;
        private final Map<Integer, String> training;
        private final Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds;
        private final Properties extensions;

        public SaveData(String login, String serialized, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Properties extensions) {
            this(login, null, serialized, null, notes, deletionRequestedAt, training, null, extensions);
        }

        public SaveData(String login, String parentLogin, String serialized, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Properties extensions) {
            this(login, parentLogin, serialized, null, notes, deletionRequestedAt, training, null, extensions);
        }

        private SaveData(String login, String parentLogin, String serialized, List<String> accountFields,
                String notes, Long deletionRequestedAt, Map<Integer, String> training,
                Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds, Properties extensions) {
            this.login = normalizeLogin(login);
            this.parentLogin = parentLogin == null ? null : normalizeLogin(parentLogin);
            if (this.login.startsWith("prueba/") != (this.parentLogin != null))
                throw new IllegalArgumentException("Test users require exactly one principal account reference");
            this.serialized = serialized;
            this.accountFields = accountFields == null ? null
                    : Collections.unmodifiableList(new ArrayList<String>(accountFields));
            this.notes = notes == null ? "" : notes;
            this.deletionRequestedAt = deletionRequestedAt;
            this.training = training == null ? Collections.<Integer, String>emptyMap()
                    : Collections.unmodifiableMap(new TreeMap<Integer, String>(training));
            this.trainingRounds = trainingRounds == null ? null
                    : Collections.unmodifiableMap(new TreeMap<Integer, UserTrainingRoundCodec.RoundData>(trainingRounds));
            this.extensions = new Properties();
            if (extensions != null) this.extensions.putAll(extensions);
        }

        public static SaveData fromAccountFields(String login, String parentLogin, List<String> accountFields,
                String notes, Long deletionRequestedAt, Map<Integer, String> training, Properties extensions) {
            if (accountFields == null) throw new IllegalArgumentException("Account fields are required");
            return new SaveData(login, parentLogin, null, accountFields, notes,
                    deletionRequestedAt, training, null, extensions);
        }

        public static SaveData fromRelationalData(String login, String parentLogin, List<String> accountFields,
                String notes, Long deletionRequestedAt,
                Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds, Properties extensions) {
            if (accountFields == null || trainingRounds == null)
                throw new IllegalArgumentException("Relational account and training data are required");
            return new SaveData(login, parentLogin, null, accountFields, notes,
                    deletionRequestedAt, null, trainingRounds, extensions);
        }

        public String getLogin() { return login; }
        public String getParentLogin() { return parentLogin; }
        public String getUserType() { return parentLogin == null ? "ACCOUNT" : "TEST"; }
        public String getSerialized() { return serialized; }
        public List<String> getAccountFields() { return accountFields; }
        public String getNotes() { return notes; }
        public Long getDeletionRequestedAt() { return deletionRequestedAt; }
        public Map<Integer, String> getTraining() { return training; }
        public Map<Integer, UserTrainingRoundCodec.RoundData> getTrainingRounds() { return trainingRounds; }
        public Properties getExtensions() {
            Properties copy = new Properties();
            copy.putAll(extensions);
            return copy;
        }
    }

    public static final class UserRecord {
        private final String login;
        private final UserAccountCodec.AccountData accountData;
        private final String notes;
        private final Long deletionRequestedAt;
        private final Map<Integer, String> training;
        private final Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds;
        private final Properties extensions;
        private final long updatedAt;
        private final String userType;
        private final String parentLogin;

        private UserRecord(String login, UserAccountCodec.AccountData accountData, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds,
                Properties extensions, long updatedAt, String userType, String parentLogin) {
            this.login = login;
            this.accountData = accountData;
            this.notes = notes;
            this.deletionRequestedAt = deletionRequestedAt;
            this.training = Collections.unmodifiableMap(training);
            this.trainingRounds = Collections.unmodifiableMap(trainingRounds);
            this.extensions = extensions;
            this.updatedAt = updatedAt;
            this.userType = userType;
            this.parentLogin = parentLogin;
        }
        public String getUserType() { return userType; }
        public String getParentLogin() { return parentLogin; }
        /** Checks the stored credential hash without rebuilding the legacy positional payload. */
        public boolean matchesPasswordHash(String candidateHash) {
            return candidateHash != null && accountData != null
                    && accountData.fieldCount > 1 && candidateHash.equals(accountData.values[1]);
        }
        /** Legacy diagnostic/export view; runtime model loading uses getAccountFields(). */
        public String getSerialized() { return accountData.toLegacyPayload(login); }
        public List<String> getAccountFields() { return accountData.toFields(login); }
        public String getNotes() { return notes; }
        public Long getDeletionRequestedAt() { return deletionRequestedAt; }
        /** Legacy view retained for import/export callers; runtime reads use typed rounds. */
        public Map<Integer, String> getTraining() { return training; }
        public Map<Integer, UserTrainingRoundCodec.RoundData> getTrainingRounds() { return trainingRounds; }
        public Properties getExtensions() { return extensions; }
        public long getUpdatedAt() { return updatedAt; }
    }

    /**
     * Resolves only the real accounts belonging to the requested Sokker clubs.
     * This avoids loading every account and its complete training history when
     * a roster needs to restore a small set of former-club references.
     */
    public Map<Integer, List<String>> loadAccountLoginsByClubTids(Set<Integer> clubTids) throws SQLException {
        List<Integer> tids = new ArrayList<Integer>();
        if (clubTids != null) {
            for (Integer tid : clubTids) {
                if (tid != null && tid.intValue() > 0 && !tids.contains(tid)) tids.add(tid);
            }
        }
        Map<Integer, List<String>> result = new HashMap<Integer, List<String>>();
        if (tids.isEmpty()) return result;

        StringBuilder sql = new StringBuilder(
                "SELECT CAST(a.club_tid AS INTEGER),u.login FROM app_user u " +
                "JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' AND a.club_tid IN (");
        for (int i = 0; i < tids.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
        }
        sql.append(") ORDER BY CAST(a.club_tid AS INTEGER),u.login");

        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql.toString())) {
            for (int i = 0; i < tids.size(); i++) q.setString(i + 1, String.valueOf(tids.get(i)));
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    int tid = r.getInt(1);
                    List<String> logins = result.get(Integer.valueOf(tid));
                    if (logins == null) {
                        logins = new ArrayList<String>();
                        result.put(Integer.valueOf(tid), logins);
                    }
                    logins.add(r.getString(2));
                }
            }
        }
        return result;
    }

    /**
     * Reads only the account-deletion timestamp. The assistant page needs this
     * value on every request, so loading the full account and training history
     * here would be unnecessary and potentially expensive.
     */
    public Long loadDeletionRequestedAt(String login) throws SQLException {
        String normalized = normalizeLogin(login);
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT account_deletion_requested_at FROM app_user WHERE login=?")) {
            q.setString(1, normalized);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                long timestamp = r.getLong(1);
                return r.wasNull() ? null : Long.valueOf(timestamp);
            }
        }
    }

    public UserRecord load(String login) throws SQLException {
        String normalized = normalizeLogin(login);
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT user_id,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id FROM app_user WHERE login=?")) {
            q.setString(1, normalized);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                long id = r.getLong("user_id");
                Long deletion = r.getObject("account_deletion_requested_at") == null
                        ? null : Long.valueOf(r.getLong("account_deletion_requested_at"));
                Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds = loadTrainingRounds(c, id);
                Map<Integer, String> training = toLegacyTraining(trainingRounds);
                Properties extensions = new Properties();
                try (PreparedStatement e = c.prepareStatement(
                        "SELECT property_key,property_value FROM user_property_extension WHERE user_id=?")) {
                    e.setLong(1, id);
                    try (ResultSet er = e.executeQuery()) {
                        while (er.next()) extensions.setProperty(er.getString(1), er.getString(2));
                    }
                }
                UserAccountCodec.AccountData accountData = loadAccountData(c, id, normalized);
                if (accountData == null) return null;
                String parentLogin = null;
                long parentId = r.getLong("parent_user_id");
                if (!r.wasNull()) try (PreparedStatement parent = c.prepareStatement("SELECT login FROM app_user WHERE user_id=?")) {
                    parent.setLong(1, parentId);
                    try (ResultSet pr = parent.executeQuery()) { if (pr.next()) parentLogin = pr.getString(1); }
                }
                String userType = r.getString("user_type");
                if ("TEST".equals(userType) && parentLogin == null)
                    throw new SQLException("Test user has no principal account: " + normalized);
                if ("ACCOUNT".equals(userType) && parentLogin != null)
                    throw new SQLException("Principal account cannot have a parent: " + normalized);
                return new UserRecord(normalized, accountData, r.getString("notes"),
                        deletion, training, trainingRounds, extensions, r.getLong("updated_at"), userType, parentLogin);
            }
        }
    }

    /**
     * Reads one unmanaged account extension without loading the serialized user
     * payload or the account's training history.
     */
    public String loadExtensionProperty(String login, String propertyKey) throws SQLException {
        String normalized = normalizeLogin(login);
        if (propertyKey == null || propertyKey.trim().length() == 0)
            throw new IllegalArgumentException("property key is required");
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT e.property_value FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id " +
                 "LEFT JOIN user_property_extension e ON e.user_id=u.user_id AND e.property_key=? WHERE u.login=?")) {
            q.setString(1, propertyKey);
            q.setString(2, normalized);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    public void save(SaveData data) throws SQLException {
        if (data == null) throw new IllegalArgumentException("user data is required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveWithinTransaction(c, data);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot save user " + data.getLogin(), e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void save(String login, String serialized, String notes,
            Long deletionRequestedAt, Map<Integer, String> training, Properties extensions)
            throws SQLException {
        String parentLogin = null;
        String normalized = normalizeLogin(login);
        if (normalized.startsWith("prueba/")) {
            try (Connection c = database.openConnection();
                 PreparedStatement q = c.prepareStatement(
                     "SELECT parent.login FROM app_user test JOIN app_user parent ON parent.user_id=test.parent_user_id " +
                     "WHERE test.login=? AND test.user_type='TEST'")) {
                q.setString(1, normalized);
                try (ResultSet r = q.executeQuery()) { if (r.next()) parentLogin = r.getString(1); }
            }
        }
        SaveData data = new SaveData(login, parentLogin, serialized, notes, deletionRequestedAt, training, extensions);
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveWithinTransaction(c, data);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot save user " + data.getLogin(), e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void saveWithinTransaction(Connection c, SaveData data) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (data == null || (data.getSerialized() == null && data.getAccountFields() == null))
            throw new IllegalArgumentException("account data is required");
        long id;
        if ("TEST".equals(data.getUserType())) {
            try (PreparedStatement parent = c.prepareStatement(
                    "SELECT user_id FROM app_user WHERE login=? AND user_type='ACCOUNT'")) {
                parent.setString(1, data.getParentLogin());
                try (ResultSet result = parent.executeQuery()) {
                    if (!result.next()) throw new SQLException("Principal account not found for test user " + data.getLogin());
                }
            }
        }
        long updatedAt = System.currentTimeMillis();
        try (PreparedStatement previous = c.prepareStatement("SELECT updated_at FROM app_user WHERE login=?")) {
            previous.setString(1, data.getLogin());
            try (ResultSet result = previous.executeQuery()) {
                if (result.next()) {
                    long previousUpdatedAt = result.getLong(1);
                    long nextVersion = previousUpdatedAt == Long.MAX_VALUE ? Long.MAX_VALUE : previousUpdatedAt + 1L;
                    updatedAt = Math.max(updatedAt, nextVersion);
                }
            }
        }
        try (PreparedStatement upsert = c.prepareStatement(
                "INSERT INTO app_user(login,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id) " +
                "VALUES(?,?,?,?,?,(SELECT user_id FROM app_user WHERE login=?)) ON CONFLICT(login) DO UPDATE SET " +
                "notes=excluded.notes,account_deletion_requested_at=excluded.account_deletion_requested_at," +
                "updated_at=excluded.updated_at,user_type=excluded.user_type,parent_user_id=excluded.parent_user_id")) {
            upsert.setString(1, data.getLogin());
            upsert.setString(2, data.getNotes());
            if (data.getDeletionRequestedAt() == null) upsert.setNull(3, java.sql.Types.BIGINT);
            else upsert.setLong(3, data.getDeletionRequestedAt().longValue());
            upsert.setLong(4, updatedAt);
            upsert.setString(5, data.getUserType());
            upsert.setString(6, data.getParentLogin());
            upsert.executeUpdate();
        }
        try (PreparedStatement q = c.prepareStatement("SELECT user_id FROM app_user WHERE login=?")) {
            q.setString(1, data.getLogin());
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new SQLException("User upsert did not produce a row: " + data.getLogin());
                id = r.getLong(1);
            }
        }
        if (data.getAccountFields() != null)
            insertAccountFields(c, id, data.getLogin(), data.getAccountFields());
        else
            insertAccountData(c, id, purgeLegacyAutomaticUpdateSecrets(data.getSerialized()), data.getLogin(), true);
        // Explicitly clear children as well as parents. This also handles
        // databases created before the extension FK was introduced.
        try (PreparedStatement d = c.prepareStatement("DELETE FROM user_training_extension WHERE user_id=?")) {
            d.setLong(1, id); d.executeUpdate();
        }
        try (PreparedStatement d = c.prepareStatement("DELETE FROM user_training_round WHERE user_id=?")) {
            d.setLong(1, id); d.executeUpdate();
        }
        if (data.getTrainingRounds() != null) {
            for (Map.Entry<Integer, UserTrainingRoundCodec.RoundData> entry : data.getTrainingRounds().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null)
                    throw new IllegalArgumentException("Invalid typed training record");
                insertTrainingRound(c, id, entry.getKey().intValue(), entry.getValue(), true);
            }
        } else {
            for (Map.Entry<Integer, String> entry : data.getTraining().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null)
                    throw new IllegalArgumentException("Invalid training record");
                insertTrainingRound(c, id, entry.getKey().intValue(), entry.getValue(), true);
            }
        }
        try (PreparedStatement d = c.prepareStatement("DELETE FROM user_property_extension WHERE user_id=?")) {
            d.setLong(1, id); d.executeUpdate();
        }
        Properties extensions = data.getExtensions();
        if (!extensions.isEmpty()) try (PreparedStatement e = c.prepareStatement(
                "INSERT INTO user_property_extension(user_id,property_key,property_value) VALUES(?,?,?)")) {
            for (String key : extensions.stringPropertyNames()) {
                e.setLong(1, id); e.setString(2, key); e.setString(3, extensions.getProperty(key)); e.addBatch();
            }
            e.executeBatch();
        }
    }

    public void setUpdatedAt(String login, long updatedAt) throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement u = c.prepareStatement("UPDATE app_user SET updated_at=? WHERE login=?")) {
            u.setLong(1, updatedAt);
            u.setString(2, normalizeLogin(login));
            if (u.executeUpdate() == 0) throw new SQLException("User not found: " + login);
        }
    }

    /** Updates deletion metadata without rewriting or serializing account settings. */
    public boolean requestDeletion(String login, long requestedAt) throws SQLException {
        String normalized = normalizeLogin(login);
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                long userId;
                long previousUpdatedAt;
                try (PreparedStatement q = c.prepareStatement(
                        "SELECT u.user_id,u.updated_at FROM app_user u " +
                        "JOIN app_user_account a ON a.user_id=u.user_id WHERE u.login=? AND u.user_type='ACCOUNT'")) {
                    q.setString(1, normalized);
                    try (ResultSet r = q.executeQuery()) {
                        if (!r.next()) { c.rollback(); return false; }
                        userId = r.getLong(1);
                        previousUpdatedAt = r.getLong(2);
                    }
                }
                long nextUpdatedAt = previousUpdatedAt == Long.MAX_VALUE
                        ? Long.MAX_VALUE : Math.max(System.currentTimeMillis(), previousUpdatedAt + 1L);
                try (PreparedStatement u = c.prepareStatement(
                        "UPDATE app_user SET account_deletion_requested_at=?,updated_at=? WHERE user_id=?")) {
                    u.setLong(1, requestedAt);
                    u.setLong(2, nextUpdatedAt);
                    u.setLong(3, userId);
                    if (u.executeUpdate() != 1) throw new SQLException("Account disappeared during deletion request");
                }
                c.commit();
                return true;
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public boolean delete(String login) throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement d = c.prepareStatement("DELETE FROM app_user WHERE login=?")) {
            d.setString(1, normalizeLogin(login));
            return d.executeUpdate() > 0;
        }
    }

    /** Lightweight fields required by the administrator's account list. */
    public static final class AdminUserSummary {
        private final String login;
        private final long updatedAt;
        private final Long deletionRequestedAt;
        private final String clubTid;
        private AdminUserSummary(String login, long updatedAt, Long deletionRequestedAt, String clubTid) {
            this.login = login; this.updatedAt = updatedAt;
            this.deletionRequestedAt = deletionRequestedAt; this.clubTid = clubTid;
        }
        public String getLogin() { return login; }
        public long getUpdatedAt() { return updatedAt; }
        public Long getDeletionRequestedAt() { return deletionRequestedAt; }
        public String getClubTid() { return clubTid; }
    }

    /** Reads admin-list fields in one query, without loading account payloads or training history. */
    public List<AdminUserSummary> listAdminUserSummaries() throws SQLException {
        List<AdminUserSummary> users = new ArrayList<AdminUserSummary>();
        String sql = "SELECT u.login,u.updated_at,u.account_deletion_requested_at,a.club_tid " +
                "FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' ORDER BY u.login";
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql);
             ResultSet r = q.executeQuery()) {
            while (r.next()) {
                Object deletionValue = r.getObject("account_deletion_requested_at");
                Long deletion = deletionValue == null ? null
                        : Long.valueOf(r.getLong("account_deletion_requested_at"));
                users.add(new AdminUserSummary(r.getString("login"), r.getLong("updated_at"),
                        deletion, r.getString("club_tid")));
            }
        }
        return Collections.unmodifiableList(users);
    }

    public List<String> listLogins() throws SQLException {
        List<String> logins = new ArrayList<String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT u.login FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT' ORDER BY u.login");
             ResultSet r = q.executeQuery()) {
            while (r.next()) logins.add(r.getString(1));
        }
        return Collections.unmodifiableList(logins);
    }

    public List<String> listRecentLogins(long since) throws SQLException {
        List<String> logins = new ArrayList<String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT u.login FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT' AND u.updated_at>? ORDER BY u.updated_at DESC,u.login")) {
            q.setLong(1, since);
            try (ResultSet r = q.executeQuery()) { while (r.next()) logins.add(r.getString(1)); }
        }
        return Collections.unmodifiableList(logins);
    }

    public int count() throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT count(*) FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT'");
             ResultSet r = q.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
    }

    /**
     * Moves imported legacy user documents into normalized user tables. Source
     * files are retained as recoverable backups.
     */
    public void migrateLegacy(File root) throws IOException, SQLException {
        if (root == null) {
            throw new IllegalArgumentException("root is required");
        }

        java.util.Map<String, File> allSourceFiles = LegacyPropertiesFiles.list(root, null, true);
        java.util.Map<String, File> sourceFiles = new java.util.LinkedHashMap<String, File>();
        for (Map.Entry<String, File> source : allSourceFiles.entrySet()) {
            String path = source.getKey();
            if (path.matches("_[^/]+\\.properties") || path.matches("prueba/[0-9]+\\.properties"))
                sourceFiles.put(path, source.getValue());
        }
        List<String> paths = new ArrayList<String>(sourceFiles.keySet());
        Collections.sort(paths);
        validateUniqueAccountPaths(paths);

        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                boolean accountsDone;
                boolean testUsersDone;
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1, "users_legacy_imported");
                    try (ResultSet r = q.executeQuery()) { accountsDone = r.next(); }
                }
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1, "test_users_legacy_imported");
                    try (ResultSet r = q.executeQuery()) { testUsersDone = r.next(); }
                }
                for (String path : paths) {
                    boolean testPath = path.startsWith("prueba/");
                    if (testPath ? !testUsersDone : !accountsDone) {
                        File source = sourceFiles.get(path);
                        Properties properties = LegacyPropertiesFiles.load(source);
                        migrateOne(c, path, properties, source);
                    }
                }
                if (!accountsDone) try (PreparedStatement marker = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    marker.setString(1, "users_legacy_imported");
                    marker.setLong(2, System.currentTimeMillis());
                    marker.executeUpdate();
                }
                if (!testUsersDone) try (PreparedStatement marker = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    marker.setString(1, "test_users_legacy_imported");
                    marker.setLong(2, System.currentTimeMillis());
                    marker.executeUpdate();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof IOException) throw (IOException) e;
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("User migration failed", e);
            } finally {
                c.setAutoCommit(true);
            }
        }

        // Legacy account files remain untouched as recoverable source copies.
    }

    private static void validateUniqueAccountPaths(List<String> paths) throws SQLException {
        Map<String, String> sourceByLogin = new HashMap<String, String>();
        Map<Integer, String> testSourceByTid = new HashMap<Integer, String>();
        for (String path : paths) {
            if (path.matches("_[^/]+\\.properties")) {
                String login = normalizeLogin(path.substring(1, path.length() - ".properties".length()));
                String previous = sourceByLogin.put(login, path);
                if (previous != null) {
                    throw new SQLException("Multiple account source files normalize to login '" + login
                            + "': " + previous + " and " + path);
                }
            } else if (path.matches("prueba/[0-9]+\\.properties")) {
                String value = path.substring("prueba/".length(), path.length() - ".properties".length());
                final int tid;
                try {
                    tid = Integer.parseInt(value);
                } catch (NumberFormatException invalid) {
                    throw new SQLException("Invalid test-user TID in " + path, invalid);
                }
                String previous = testSourceByTid.put(Integer.valueOf(tid), path);
                if (previous != null) {
                    throw new SQLException("Multiple test-user source files normalize to TID " + tid
                            + ": " + previous + " and " + path);
                }
            }
        }
    }

    private void migrateOne(Connection c, String path, Properties p, File source) throws SQLException {
        long updatedAt = source.lastModified();
        if (p == null || p.getProperty("usuario") == null)
            throw new SQLException("Invalid legacy user document: " + path);
        boolean testUser = path.startsWith("prueba/");
        String login = normalizeLogin(testUser
                ? path.substring(0, path.length() - ".properties".length())
                : path.substring(1, path.length() - ".properties".length()));
        String parentLogin = testUser ? findParentLogin(c, p) : null;
        if (testUser && parentLogin == null)
            throw new SQLException("Cannot identify principal account for test user " + login);
        Long deletion = null;
        String deletionValue = p.getProperty("account_deletion_requested_at");
        if (deletionValue != null) try { deletion = Long.valueOf(deletionValue); } catch (NumberFormatException e) {
            throw new SQLException("Invalid account deletion timestamp for " + login, e);
        }
        long id;
        String serialized = purgeLegacyAutomaticUpdateSecrets(p.getProperty("usuario"));
        if (!testUser) serialized = replaceLegacyAccountLogin(serialized, login, path);
        try (PreparedStatement i = c.prepareStatement(
                "INSERT INTO app_user(login,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id) VALUES(?,?,?,?,?,(SELECT user_id FROM app_user WHERE login=?)) " +
                "ON CONFLICT(login) DO UPDATE SET notes=excluded.notes," +
                "account_deletion_requested_at=excluded.account_deletion_requested_at,updated_at=excluded.updated_at," +
                "user_type=excluded.user_type,parent_user_id=excluded.parent_user_id")) {
            i.setString(1, login); i.setString(2, p.getProperty("notas", ""));
            if (deletion == null) i.setNull(3, java.sql.Types.BIGINT); else i.setLong(3, deletion.longValue());
            i.setLong(4, updatedAt); i.setString(5, testUser ? "TEST" : "ACCOUNT"); i.setString(6, parentLogin); i.executeUpdate();
        }
        try (PreparedStatement q = c.prepareStatement("SELECT user_id FROM app_user WHERE login=?")) {
            q.setString(1, login); try (ResultSet r = q.executeQuery()) { r.next(); id = r.getLong(1); }
        }
        insertAccountData(c, id, serialized, login, true);
        try (PreparedStatement e = c.prepareStatement("INSERT INTO user_property_extension(user_id,property_key,property_value) VALUES(?,?,?)")) {
            for (String key : p.stringPropertyNames()) {
                if (key.matches("entrenamiento[0-9]+")) {
                    int round = Integer.parseInt(key.substring("entrenamiento".length()));
                    insertTrainingRound(c, id, round, p.getProperty(key), true);
                } else if (!"usuario".equals(key) && !"notas".equals(key) && !ACCOUNT_DELETION_KEY.equals(key)
                        && !(testUser && key.matches("[0-9]+"))) {
                    e.setLong(1, id); e.setString(2, key); e.setString(3, p.getProperty(key)); e.addBatch();
                }
            }
            e.executeBatch();
        }

        // Verify the complete typed account, every training round and all
        // unknown property extensions before the document transaction commits.
        UserAccountCodec.AccountData expectedAccount;
        UserAccountCodec.AccountData actualAccount = loadAccountData(c, id, login);
        try {
            expectedAccount = UserAccountCodec.parse(serialized, login);
        } catch (IllegalArgumentException malformed) {
            throw new SQLException("Cannot verify account fields for " + login, malformed);
        }
        if (actualAccount == null
                || !expectedAccount.toLegacyPayload(login).equals(actualAccount.toLegacyPayload(login))) {
            throw new SQLException("Account field round-trip mismatch for " + login);
        }

        Map<Integer, UserTrainingRoundCodec.RoundData> expectedTraining =
                new TreeMap<Integer, UserTrainingRoundCodec.RoundData>();
        for (String key : p.stringPropertyNames()) {
            if (!key.matches("entrenamiento[0-9]+")) continue;
            int round = Integer.parseInt(key.substring("entrenamiento".length()));
            try {
                expectedTraining.put(Integer.valueOf(round), UserTrainingRoundCodec.parse(p.getProperty(key)));
            } catch (IllegalArgumentException malformed) {
                throw new SQLException("Cannot verify training round " + round + " for " + login, malformed);
            }
        }
        Map<Integer, UserTrainingRoundCodec.RoundData> actualTraining = loadTrainingRounds(c, id);
        if (!expectedTraining.keySet().equals(actualTraining.keySet())) {
            throw new SQLException("Training round set mismatch for " + login);
        }
        for (Integer round : expectedTraining.keySet()) {
            if (!expectedTraining.get(round).toLegacyPayload().equals(actualTraining.get(round).toLegacyPayload())) {
                throw new SQLException("Training round round-trip mismatch for " + login + " at " + round);
            }
        }

        Properties expectedExtensions = new Properties();
        for (String key : p.stringPropertyNames()) {
            if (!"usuario".equals(key) && !"notas".equals(key) && !ACCOUNT_DELETION_KEY.equals(key)
                    && !key.matches("entrenamiento[0-9]+")
                    && !(testUser && key.matches("[0-9]+"))) {
                expectedExtensions.setProperty(key, p.getProperty(key));
            }
        }
        Properties actualExtensions = new Properties();
        try (PreparedStatement q = c.prepareStatement(
                "SELECT property_key,property_value FROM user_property_extension WHERE user_id=?")) {
            q.setLong(1, id);
            try (ResultSet rows = q.executeQuery()) {
                while (rows.next()) actualExtensions.setProperty(rows.getString(1), rows.getString(2));
            }
        }
        if (!expectedExtensions.equals(actualExtensions)) {
            throw new SQLException("Unknown account property round-trip mismatch for " + login);
        }
        try {
            LegacyPropertiesFiles.recordImport(c, path, source, "USER");
        } catch (IOException changedSource) {
            throw new SQLException("Cannot checksum user source " + path, changedSource);
        }
    }

    /**
     * The filename is the local account identity. Some real legacy backups
     * contain a stale/different login in Usuario's first positional field
     * (for example, two local accounts pointing at the same Sokker club).
     * Normalize only that first field; every remaining field and extension
     * must remain byte-for-byte unchanged for the typed round-trip.
     */
    private static String replaceLegacyAccountLogin(String serialized, String login, String path)
            throws SQLException {
        if (serialized == null) throw new SQLException("Missing serialized account data for " + path);
        int separator = serialized.indexOf(',');
        if (separator == 0) throw new SQLException("Invalid serialized account login in " + path);
        // A few old/test account documents contain only the login token.
        // They are valid minimal payloads and must remain importable.
        return separator < 0 ? login : login + serialized.substring(separator);
    }

    private UserAccountCodec.AccountData loadAccountData(Connection c, long userId, String login) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT field_count,sentinel_present");
        for (String column : UserAccountCodec.COLUMN_NAMES) sql.append(",").append(column);
        sql.append(" FROM app_user_account WHERE user_id=?");
        UserAccountCodec.AccountData data = new UserAccountCodec.AccountData();
        try (PreparedStatement q = c.prepareStatement(sql.toString())) {
            q.setLong(1, userId);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                data.fieldCount = r.getInt("field_count");
                data.sentinelPresent = r.getInt("sentinel_present") != 0;
                for (int i = 1; i < UserAccountCodec.COLUMN_NAMES.length + 1; i++)
                    data.values[i] = r.getString(UserAccountCodec.COLUMN_NAMES[i - 1]);
            }
        }
        try (PreparedStatement q = c.prepareStatement(
                "SELECT value FROM app_user_account_extension WHERE user_id=? ORDER BY ordinal")) {
            q.setLong(1, userId);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) data.extensions.add(r.getString(1));
            }
        }
        return data;
    }

    private void insertAccountData(Connection c, long userId, String serialized,
            String login, boolean replace) throws SQLException {
        final UserAccountCodec.AccountData data;
        try {
            data = UserAccountCodec.parse(serialized, login);
        } catch (IllegalArgumentException e) {
            throw new SQLException("Invalid account data for " + login, e);
        }
        writeAccountData(c, userId, data, replace);
    }

    private void insertAccountFields(Connection c, long userId, String login,
            List<String> fields) throws SQLException {
        final UserAccountCodec.AccountData data;
        try {
            data = UserAccountCodec.parseFields(fields, login);
        } catch (IllegalArgumentException e) {
            throw new SQLException("Invalid account fields for " + login, e);
        }
        // Runtime model fields deliberately omit the legacy '*' sentinel and
        // future positional fields. Preserve both from the existing relational
        // row; new accounts retain the historical sentinel in compatibility views.
        UserAccountCodec.AccountData previous = loadAccountData(c, userId, login);
        if (previous != null) {
            if (data.extensions.isEmpty()) data.extensions.addAll(previous.extensions);
            if (!data.sentinelPresent) data.sentinelPresent = previous.sentinelPresent;
        } else if (!data.sentinelPresent) {
            data.sentinelPresent = true;
        }
        writeAccountData(c, userId, data, true);
    }

    private void writeAccountData(Connection c, long userId,
            UserAccountCodec.AccountData data, boolean replace) throws SQLException {
        StringBuilder columns = new StringBuilder("user_id,field_count,sentinel_present");
        StringBuilder placeholders = new StringBuilder("?,?,?");
        for (String column : UserAccountCodec.COLUMN_NAMES) {
            columns.append(",").append(column);
            placeholders.append(",?");
        }
        String mode = replace ? "INSERT OR REPLACE" : "INSERT OR IGNORE";
        String sql = mode + " INTO app_user_account(" + columns + ") VALUES(" + placeholders + ")";
        int inserted;
        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setLong(1, userId);
            p.setInt(2, data.fieldCount);
            p.setInt(3, data.sentinelPresent ? 1 : 0);
            for (int i = 1; i < UserAccountCodec.COLUMN_NAMES.length + 1; i++)
                p.setString(i + 3, data.values[i]);
            inserted = p.executeUpdate();
        }
        if (inserted == 0) return;
        if (!data.extensions.isEmpty()) try (PreparedStatement e = c.prepareStatement(
                "INSERT INTO app_user_account_extension(user_id,ordinal,value) VALUES(?,?,?)")) {
            for (int i = 0; i < data.extensions.size(); i++) {
                e.setLong(1, userId);
                e.setInt(2, i);
                e.setString(3, data.extensions.get(i));
                e.addBatch();
            }
            e.executeBatch();
        }
    }

    private Map<Integer, UserTrainingRoundCodec.RoundData> loadTrainingRounds(
            Connection c, long userId) throws SQLException {
        Map<Integer, List<String>> extensions = new HashMap<Integer, List<String>>();
        try (PreparedStatement q = c.prepareStatement(
                "SELECT round_no,value FROM user_training_extension WHERE user_id=? ORDER BY round_no,ordinal")) {
            q.setLong(1, userId);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    Integer round = Integer.valueOf(r.getInt(1));
                    List<String> values = extensions.get(round);
                    if (values == null) {
                        values = new ArrayList<String>();
                        extensions.put(round, values);
                    }
                    values.add(r.getString(2));
                }
            }
        }

        Map<Integer, UserTrainingRoundCodec.RoundData> training =
                new TreeMap<Integer, UserTrainingRoundCodec.RoundData>();
        String sql = "SELECT round_no,format_version,base_field_count,sentinel_present," +
                "training_0,training_1,training_2,training_3,training_type_overflow,demarcation," +
                "coach_condition,coach_rapidez,coach_tecnica,coach_pases,coach_porteria,coach_defensa," +
                "coach_creacion,coach_anotacion,coach_payload_fallback,assistant_level,junior_level " +
                "FROM user_training_round WHERE user_id=? ORDER BY round_no";
        try (PreparedStatement q = c.prepareStatement(sql)) {
            q.setLong(1, userId);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    UserTrainingRoundCodec.RoundData data = new UserTrainingRoundCodec.RoundData();
                    data.formatVersion = r.getInt("format_version");
                    data.baseFieldCount = r.getInt("base_field_count");
                    data.sentinelPresent = r.getInt("sentinel_present") != 0;
                    for (int i = 0; i < 4; i++) data.training[i] = r.getString("training_" + i);
                    data.trainingTypeOverflow = r.getString("training_type_overflow");
                    data.demarcation = r.getString("demarcation");
                    String[] coachColumns = {"coach_condition", "coach_rapidez", "coach_tecnica",
                            "coach_pases", "coach_porteria", "coach_defensa", "coach_creacion", "coach_anotacion"};
                    for (int i = 0; i < coachColumns.length; i++) {
                        int value = r.getInt(coachColumns[i]);
                        data.coachSkills[i] = r.wasNull() ? null : Integer.valueOf(value);
                    }
                    data.coachPayloadFallback = r.getString("coach_payload_fallback");
                    data.assistantLevel = r.getString("assistant_level");
                    data.juniorLevel = r.getString("junior_level");
                    List<String> extra = extensions.get(Integer.valueOf(r.getInt("round_no")));
                    if (extra != null) data.extensions.addAll(extra);
                    training.put(Integer.valueOf(r.getInt("round_no")), data);
                }
            }
        }

        return training;
    }

    private static Map<Integer, String> toLegacyTraining(
            Map<Integer, UserTrainingRoundCodec.RoundData> trainingRounds) {
        Map<Integer, String> training = new TreeMap<Integer, String>();
        for (Map.Entry<Integer, UserTrainingRoundCodec.RoundData> entry : trainingRounds.entrySet())
            training.put(entry.getKey(), entry.getValue().toLegacyPayload());
        return training;
    }

    private void insertTrainingRound(Connection c, long userId, int round,
            String serialized, boolean replace) throws SQLException {
        final UserTrainingRoundCodec.RoundData data;
        try {
            data = UserTrainingRoundCodec.parse(serialized);
        } catch (IllegalArgumentException e) {
            throw new SQLException("Invalid training configuration for user_id " + userId
                    + " round " + round, e);
        }
        insertTrainingRound(c, userId, round, data, replace);
    }

    private void insertTrainingRound(Connection c, long userId, int round,
            UserTrainingRoundCodec.RoundData data, boolean replace) throws SQLException {
        if (replace) try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM user_training_extension WHERE user_id=? AND round_no=?")) {
            d.setLong(1, userId);
            d.setInt(2, round);
            d.executeUpdate();
        }
        String insertMode = replace ? "INSERT OR REPLACE" : "INSERT OR IGNORE";
        String sql = insertMode + " INTO user_training_round(user_id,round_no,format_version,base_field_count," +
                "sentinel_present,training_0,training_1,training_2,training_3,training_type_overflow,demarcation," +
                "coach_condition,coach_rapidez,coach_tecnica,coach_pases,coach_porteria,coach_defensa," +
                "coach_creacion,coach_anotacion,coach_payload_fallback,assistant_level,junior_level) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        int inserted;
        try (PreparedStatement p = c.prepareStatement(sql)) {
            p.setLong(1, userId);
            p.setInt(2, round);
            p.setInt(3, data.formatVersion);
            p.setInt(4, data.baseFieldCount);
            p.setInt(5, data.sentinelPresent ? 1 : 0);
            for (int i = 0; i < 4; i++) p.setString(6 + i, data.training[i]);
            p.setString(10, data.trainingTypeOverflow);
            p.setString(11, data.demarcation);
            for (int i = 0; i < 8; i++) {
                Integer skill = data.coachSkills[i];
                if (skill == null) p.setNull(12 + i, java.sql.Types.INTEGER);
                else p.setInt(12 + i, skill.intValue());
            }
            p.setString(20, data.coachPayloadFallback);
            p.setString(21, data.assistantLevel);
            p.setString(22, data.juniorLevel);
            inserted = p.executeUpdate();
        }
        if (inserted == 0) return;
        if (!data.extensions.isEmpty()) try (PreparedStatement e = c.prepareStatement(
                "INSERT INTO user_training_extension(user_id,round_no,ordinal,value) VALUES(?,?,?,?)")) {
            for (int i = 0; i < data.extensions.size(); i++) {
                e.setLong(1, userId);
                e.setInt(2, round);
                e.setInt(3, i);
                e.setString(4, data.extensions.get(i));
                e.addBatch();
            }
            e.executeBatch();
        }
    }

    private String findParentLogin(Connection c, Properties testProperties) throws SQLException {
        String serialized = testProperties.getProperty("usuario");
        if (serialized == null) return null;
        String[] fields = serialized.split(",", -1);
        if (fields.length <= 3) return null;
        String tid = fields[3];
        // Several real accounts may legitimately share a TID. They represent
        // the same team for this relationship, so choose one deterministically.
        try (PreparedStatement q = c.prepareStatement(
                "SELECT u.login FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' AND a.club_tid=? ORDER BY u.login")) {
            q.setString(1, tid);
            try (ResultSet r = q.executeQuery()) {
                if (r.next()) return r.getString(1);
            }
        }
        return null;
    }

    /**
     * The two historical auto-update credential slots are no longer used.
     * Clear them during import, but leave any unknown trailing fields intact.
     */
    private static String purgeLegacyAutomaticUpdateSecrets(String serialized) {
        if (serialized == null) return null;
        String[] values = serialized.split(",", -1);
        int end = -1;
        for (int i = 0; i < values.length; i++) {
            if ("*".equals(values[i])) {
                end = i;
                break;
            }
        }
        if (end > 67) values[67] = ""; // Obsolete plaintext credential slot.
        if (end > 69) values[69] = ""; // Retired Base64 auto-update credential.
        return String.join(",", values);
    }

    private static final String ACCOUNT_DELETION_KEY = "account_deletion_requested_at";

    private static String normalizeLogin(String login) {
        if (login == null || login.trim().isEmpty()) throw new IllegalArgumentException("login is required");
        String value = login.toLowerCase(java.util.Locale.ROOT);
        if (value.indexOf('/') >= 0 && !value.matches("prueba/[0-9]+"))
            throw new IllegalArgumentException("Invalid login: " + login);
        return value;
    }
}
