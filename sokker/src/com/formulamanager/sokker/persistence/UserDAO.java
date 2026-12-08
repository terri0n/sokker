package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * SQLite persistence for Asistente accounts. The serialized Usuario payload
 * remains the canonical representation of account settings; training rounds
 * and unmanaged property keys are stored separately without discarding them.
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
        private final String notes;
        private final Long deletionRequestedAt;
        private final Map<Integer, String> training;
        private final Properties extensions;

        public SaveData(String login, String serialized, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Properties extensions) {
            this(login, null, serialized, notes, deletionRequestedAt, training, extensions);
        }

        public SaveData(String login, String parentLogin, String serialized, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Properties extensions) {
            this.login = normalizeLogin(login);
            this.parentLogin = parentLogin == null ? null : normalizeLogin(parentLogin);
            if (this.login.startsWith("prueba/") != (this.parentLogin != null))
                throw new IllegalArgumentException("Test users require exactly one principal account reference");
            this.serialized = serialized;
            this.notes = notes == null ? "" : notes;
            this.deletionRequestedAt = deletionRequestedAt;
            this.training = training == null ? Collections.<Integer, String>emptyMap()
                    : Collections.unmodifiableMap(new TreeMap<Integer, String>(training));
            this.extensions = new Properties();
            if (extensions != null) this.extensions.putAll(extensions);
        }
        public String getLogin() { return login; }
        public String getParentLogin() { return parentLogin; }
        public String getUserType() { return parentLogin == null ? "ACCOUNT" : "TEST"; }
        public String getSerialized() { return serialized; }
        public String getNotes() { return notes; }
        public Long getDeletionRequestedAt() { return deletionRequestedAt; }
        public Map<Integer, String> getTraining() { return training; }
        public Properties getExtensions() {
            Properties copy = new Properties();
            copy.putAll(extensions);
            return copy;
        }
    }

    public static final class UserRecord {
        private final String serialized;
        private final String notes;
        private final Long deletionRequestedAt;
        private final Map<Integer, String> training;
        private final Properties extensions;
        private final long updatedAt;
        private final String userType;
        private final String parentLogin;

        private UserRecord(String serialized, String notes, Long deletionRequestedAt,
                Map<Integer, String> training, Properties extensions, long updatedAt, String userType, String parentLogin) {
            this.serialized = serialized;
            this.notes = notes;
            this.deletionRequestedAt = deletionRequestedAt;
            this.training = Collections.unmodifiableMap(training);
            this.extensions = extensions;
            this.updatedAt = updatedAt;
            this.userType = userType;
            this.parentLogin = parentLogin;
        }
        public String getUserType() { return userType; }
        public String getParentLogin() { return parentLogin; }
        public String getSerialized() { return serialized; }
        public String getNotes() { return notes; }
        public Long getDeletionRequestedAt() { return deletionRequestedAt; }
        public Map<Integer, String> getTraining() { return training; }
        public Properties getExtensions() { return extensions; }
        public long getUpdatedAt() { return updatedAt; }
    }

    public UserRecord load(String login) throws SQLException {
        String normalized = normalizeLogin(login);
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT user_id,serialized_data,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id FROM app_user WHERE login=?")) {
            q.setString(1, normalized);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                long id = r.getLong("user_id");
                Long deletion = r.getObject("account_deletion_requested_at") == null
                        ? null : Long.valueOf(r.getLong("account_deletion_requested_at"));
                Map<Integer, String> training = new TreeMap<Integer, String>();
                try (PreparedStatement t = c.prepareStatement(
                        "SELECT round_no,serialized_data FROM user_training WHERE user_id=? ORDER BY round_no")) {
                    t.setLong(1, id);
                    try (ResultSet tr = t.executeQuery()) {
                        while (tr.next()) training.put(Integer.valueOf(tr.getInt(1)), tr.getString(2));
                    }
                }
                Properties extensions = new Properties();
                try (PreparedStatement e = c.prepareStatement(
                        "SELECT property_key,property_value FROM user_property_extension WHERE user_id=?")) {
                    e.setLong(1, id);
                    try (ResultSet er = e.executeQuery()) {
                        while (er.next()) extensions.setProperty(er.getString(1), er.getString(2));
                    }
                }
                String serialized = r.getString("serialized_data");
                if (serialized == null) return null;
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
                return new UserRecord(serialized, r.getString("notes"),
                        deletion, training, extensions, r.getLong("updated_at"), userType, parentLogin);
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
                 "SELECT e.property_value FROM app_user u LEFT JOIN user_property_extension e "
                 + "ON e.user_id=u.user_id AND e.property_key=? WHERE u.login=?")) {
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
        if (data == null || data.getSerialized() == null)
            throw new IllegalArgumentException("serialized user is required");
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
                "INSERT INTO app_user(login,serialized_data,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id) " +
                "VALUES(?,?,?,?,?,?,(SELECT user_id FROM app_user WHERE login=?)) ON CONFLICT(login) DO UPDATE SET serialized_data=excluded.serialized_data," +
                "notes=excluded.notes,account_deletion_requested_at=excluded.account_deletion_requested_at," +
                "updated_at=excluded.updated_at,user_type=excluded.user_type,parent_user_id=excluded.parent_user_id")) {
            upsert.setString(1, data.getLogin());
            upsert.setString(2, data.getSerialized());
            upsert.setString(3, data.getNotes());
            if (data.getDeletionRequestedAt() == null) upsert.setNull(4, java.sql.Types.BIGINT);
            else upsert.setLong(4, data.getDeletionRequestedAt().longValue());
            upsert.setLong(5, updatedAt);
            upsert.setString(6, data.getUserType());
            upsert.setString(7, data.getParentLogin());
            upsert.executeUpdate();
        }
        try (PreparedStatement q = c.prepareStatement("SELECT user_id FROM app_user WHERE login=?")) {
            q.setString(1, data.getLogin());
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new SQLException("User upsert did not produce a row: " + data.getLogin());
                id = r.getLong(1);
            }
        }
        try (PreparedStatement d = c.prepareStatement("DELETE FROM user_training WHERE user_id=?")) {
            d.setLong(1, id); d.executeUpdate();
        }
        if (!data.getTraining().isEmpty()) try (PreparedStatement t = c.prepareStatement(
                "INSERT INTO user_training(user_id,round_no,serialized_data) VALUES(?,?,?)")) {
            for (Map.Entry<Integer, String> entry : data.getTraining().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null)
                    throw new IllegalArgumentException("Invalid training record");
                t.setLong(1, id); t.setInt(2, entry.getKey().intValue());
                t.setString(3, entry.getValue()); t.addBatch();
            }
            t.executeBatch();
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

    public boolean delete(String login) throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement d = c.prepareStatement("DELETE FROM app_user WHERE login=?")) {
            d.setString(1, normalizeLogin(login));
            return d.executeUpdate() > 0;
        }
    }

    public List<String> listLogins() throws SQLException {
        List<String> logins = new ArrayList<String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT login FROM app_user WHERE serialized_data IS NOT NULL AND user_type='ACCOUNT' ORDER BY login");
             ResultSet r = q.executeQuery()) {
            while (r.next()) logins.add(r.getString(1));
        }
        return Collections.unmodifiableList(logins);
    }

    public List<String> listRecentLogins(long since) throws SQLException {
        List<String> logins = new ArrayList<String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT login FROM app_user WHERE serialized_data IS NOT NULL AND user_type='ACCOUNT' AND updated_at>? ORDER BY updated_at DESC,login")) {
            q.setLong(1, since);
            try (ResultSet r = q.executeQuery()) { while (r.next()) logins.add(r.getString(1)); }
        }
        return Collections.unmodifiableList(logins);
    }

    public int count() throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT count(*) FROM app_user WHERE serialized_data IS NOT NULL AND user_type='ACCOUNT'");
             ResultSet r = q.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
    }

    /**
     * Moves imported legacy user documents into normalized user tables. Source
     * files are retained as recoverable backups.
     */
    public void migrateLegacy(SqlitePropertiesStore legacy, File root) throws IOException, SQLException {
        if (legacy == null || root == null) {
            throw new IllegalArgumentException("legacy store and root are required");
        }

        List<String> paths = new ArrayList<String>();
        for (String path : legacy.list(null, ".properties")) {
            String normalized = path.replace('\\', '/');
            if (normalized.matches("_[^/]+\\.properties") || normalized.matches("prueba/[0-9]+\\.properties")) {
                paths.add(normalized);
            }
        }
        Collections.sort(paths);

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
                        Properties properties = legacy.load(c, path);
                        migrateOne(c, path, properties, legacy.lastModified(c, path));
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

    private void migrateOne(Connection c, String path, Properties p, long updatedAt) throws SQLException {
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
        try (PreparedStatement i = c.prepareStatement(
                "INSERT INTO app_user(login,serialized_data,notes,account_deletion_requested_at,updated_at,user_type,parent_user_id) VALUES(?,?,?,?,?,?,(SELECT user_id FROM app_user WHERE login=?)) " +
                "ON CONFLICT(login) DO UPDATE SET serialized_data=excluded.serialized_data,notes=excluded.notes," +
                "account_deletion_requested_at=excluded.account_deletion_requested_at,updated_at=excluded.updated_at," +
                "user_type=excluded.user_type,parent_user_id=excluded.parent_user_id")) {
            i.setString(1, login); i.setString(2, purgeLegacyAutomaticUpdateSecrets(p.getProperty("usuario"))); i.setString(3, p.getProperty("notas", ""));
            if (deletion == null) i.setNull(4, java.sql.Types.BIGINT); else i.setLong(4, deletion.longValue());
            i.setLong(5, updatedAt); i.setString(6, testUser ? "TEST" : "ACCOUNT"); i.setString(7, parentLogin); i.executeUpdate();
        }
        try (PreparedStatement q = c.prepareStatement("SELECT user_id FROM app_user WHERE login=?")) {
            q.setString(1, login); try (ResultSet r = q.executeQuery()) { r.next(); id = r.getLong(1); }
        }
        try (PreparedStatement t = c.prepareStatement("INSERT INTO user_training(user_id,round_no,serialized_data) VALUES(?,?,?)");
             PreparedStatement e = c.prepareStatement("INSERT INTO user_property_extension(user_id,property_key,property_value) VALUES(?,?,?)")) {
            for (String key : p.stringPropertyNames()) {
                if (key.matches("entrenamiento[0-9]+")) {
                    t.setLong(1, id); t.setInt(2, Integer.parseInt(key.substring("entrenamiento".length())));
                    t.setString(3, p.getProperty(key)); t.addBatch();
                } else if (!"usuario".equals(key) && !"notas".equals(key) && !ACCOUNT_DELETION_KEY.equals(key)
                        && !(testUser && key.matches("[0-9]+"))) {
                    e.setLong(1, id); e.setString(2, key); e.setString(3, p.getProperty(key)); e.addBatch();
                }
            }
            t.executeBatch(); e.executeBatch();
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
                "SELECT login,serialized_data FROM app_user WHERE user_type='ACCOUNT' ORDER BY login")) {
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    String accountData = r.getString("serialized_data");
                    if (accountData == null) continue;
                    String[] accountFields = accountData.split(",", -1);
                    if (accountFields.length > 3 && tid.equals(accountFields[3]))
                        return r.getString("login");
                }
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
