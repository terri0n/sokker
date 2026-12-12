package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Atomic persistence for the shared login-IP penalty counter.
 *
 * The daily worker decrements every positive counter once per day. Request
 * handlers increment by their existing per-endpoint amount; no read/modify/
 * write cycle is performed in application memory.
 */
public final class LoginIpPenaltyDAO {
    private final SqliteDatabase database;

    public LoginIpPenaltyDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled())
            throw new IllegalArgumentException("Asistente database required");
        this.database = database;
    }

    public static LoginIpPenaltyDAO forApplication() throws IOException {
        File file = SqlitePersistence.getAsistenteDatabaseFile();
        if (file == null) throw new IOException("SQLite Asistente database is not initialized");
        return new LoginIpPenaltyDAO(new SqliteDatabase(file, true));
    }

    public static int incrementApplication(String ip, int amount) throws IOException {
        try { return forApplication().increment(ip, amount); }
        catch (SQLException e) { throw new IOException("Cannot update login IP penalty", e); }
    }

    public static void decrementApplication() throws IOException {
        try { forApplication().decrementAll(); }
        catch (SQLException e) { throw new IOException("Cannot decay login IP penalties", e); }
    }

    public static void clearApplication() throws IOException {
        try { forApplication().clear(); }
        catch (SQLException e) { throw new IOException("Cannot clear login IP penalties", e); }
    }


    /** Atomically adds a positive penalty and returns the resulting total. */
    public int increment(String ip, int amount) throws SQLException {
        validateIp(ip);
        if (amount <= 0) throw new IllegalArgumentException("amount must be positive");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement upsert = c.prepareStatement(
                        "INSERT INTO login_ip_penalty(ip,penalty,updated_at) VALUES(?,?,?) " +
                        "ON CONFLICT(ip) DO UPDATE SET penalty=login_ip_penalty.penalty+excluded.penalty," +
                        "updated_at=excluded.updated_at")) {
                    upsert.setString(1, ip);
                    upsert.setInt(2, amount);
                    upsert.setLong(3, System.currentTimeMillis());
                    upsert.executeUpdate();
                }
                int total;
                try (PreparedStatement q = c.prepareStatement(
                        "SELECT penalty FROM login_ip_penalty WHERE ip=?")) {
                    q.setString(1, ip);
                    try (ResultSet r = q.executeQuery()) {
                        if (!r.next()) throw new SQLException("IP penalty disappeared during increment");
                        total = r.getInt(1);
                    }
                }
                c.commit();
                return total;
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public int get(String ip) throws SQLException {
        validateIp(ip);
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT penalty FROM login_ip_penalty WHERE ip=?")) {
            q.setString(1, ip);
            try (ResultSet r = q.executeQuery()) { return r.next() ? r.getInt(1) : 0; }
        }
    }

    public Map<String, String> loadAll() throws SQLException {
        Map<String, String> result = new LinkedHashMap<String, String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement("SELECT ip,penalty FROM login_ip_penalty ORDER BY ip");
             ResultSet r = q.executeQuery()) {
            while (r.next()) result.put(r.getString(1), Integer.toString(r.getInt(2)));
        }
        return result;
    }

    public void replaceAll(Map<String, String> penalties) throws SQLException {
        if (penalties == null) throw new IllegalArgumentException("IP penalties are required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement delete = c.prepareStatement("DELETE FROM login_ip_penalty")) {
                    delete.executeUpdate();
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "INSERT INTO login_ip_penalty(ip,penalty,updated_at) VALUES(?,?,?)")) {
                    for (Map.Entry<String, String> entry : penalties.entrySet()) {
                        String ip = entry.getKey();
                        if (ip == null || ip.trim().length() == 0 || entry.getValue() == null)
                            throw new IllegalArgumentException("Invalid IP penalty entry");
                        int penalty;
                        try { penalty = Integer.parseInt(entry.getValue()); }
                        catch (NumberFormatException invalid) {
                            throw new IllegalArgumentException("Invalid IP penalty for " + ip, invalid);
                        }
                        if (penalty < 0) throw new IllegalArgumentException("Negative IP penalty for " + ip);
                        if (penalty == 0) continue;
                        insert.setString(1, ip);
                        insert.setInt(2, penalty);
                        insert.setLong(3, System.currentTimeMillis());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException) e;
                throw new SQLException("Cannot replace IP penalties", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Imports the old IPs.properties map once, without deleting or rewriting
     * the source document. Existing runtime counters always win on re-entry.
     */
    public void migrateLegacy(File root) throws IOException, SQLException {
        if (root == null) throw new IllegalArgumentException("root is required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement marker = c.prepareStatement(
                        "SELECT 1 FROM migration_marker WHERE name='login_ip_penalty_imported'");
                     ResultSet r = marker.executeQuery()) {
                    if (r.next()) {
                        c.commit();
                        return;
                    }
                }
                File source = new File(root, "IPs.properties");
                java.util.Properties properties = source.isFile() ? LegacyPropertiesFiles.load(source) : null;
                if (source.isFile()) LegacyPropertiesFiles.recordImport(c, "IPs.properties", source, "IP_PENALTY");
                if (properties != null && !properties.isEmpty()) {
                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT OR IGNORE INTO login_ip_penalty(ip,penalty,updated_at) VALUES(?,?,?)")) {
                        for (String ip : properties.stringPropertyNames()) {
                            String raw = properties.getProperty(ip);
                            int penalty;
                            try { penalty = Integer.parseInt(raw); }
                            catch (RuntimeException e) {
                                throw new SQLException("Invalid legacy IP penalty for key " + ip, e);
                            }
                            if (ip == null || ip.trim().length() == 0 || penalty < 0)
                                throw new SQLException("Invalid legacy IP penalty entry");
                            if (penalty == 0) continue;
                            insert.setString(1, ip);
                            insert.setInt(2, penalty);
                            insert.setLong(3, System.currentTimeMillis());
                            insert.addBatch();
                        }
                        insert.executeBatch();
                    }
                }
                java.util.Properties expected = new java.util.Properties();
                if (properties != null) {
                    for (String key : properties.stringPropertyNames()) {
                        int penalty;
                        try { penalty = Integer.parseInt(properties.getProperty(key)); }
                        catch (RuntimeException invalid) {
                            throw new SQLException("Invalid legacy IP penalty for key " + key, invalid);
                        }
                        if (penalty > 0) expected.setProperty(key, String.valueOf(penalty));
                    }
                }
                java.util.Properties actual = new java.util.Properties();
                try (PreparedStatement query = c.prepareStatement("SELECT ip,penalty FROM login_ip_penalty");
                     ResultSet result = query.executeQuery()) {
                    while (result.next()) actual.setProperty(result.getString(1), String.valueOf(result.getInt(2)));
                }
                if (!expected.equals(actual)) throw new SQLException("IPs.properties relational round-trip mismatch");
                try (PreparedStatement marker = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES('login_ip_penalty_imported',?)")) {
                    marker.setLong(1, System.currentTimeMillis());
                    marker.executeUpdate();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IOException) throw (IOException)e;
                throw new SQLException("Cannot import legacy IP penalties", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Performs the existing daily decay: subtract one and remove zero rows. */
    public int decrementAll() throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                int changed;
                try (PreparedStatement u = c.prepareStatement(
                        "UPDATE login_ip_penalty SET penalty=penalty-1,updated_at=? WHERE penalty>1")) {
                    u.setLong(1, System.currentTimeMillis());
                    changed = u.executeUpdate();
                }
                try (PreparedStatement d = c.prepareStatement("DELETE FROM login_ip_penalty WHERE penalty<=1")) {
                    changed += d.executeUpdate();
                }
                c.commit();
                return changed;
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void clear() throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement d = c.prepareStatement("DELETE FROM login_ip_penalty")) {
            d.executeUpdate();
        }
    }

    private static void validateIp(String ip) {
        if (ip == null || ip.trim().length() == 0)
            throw new IllegalArgumentException("IP address is required");
    }
}
