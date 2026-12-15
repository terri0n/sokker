package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** Normalized many-to-many scout relationships between principal accounts. */
public final class UserScoutDAO {
    private final SqliteDatabase database;

    public UserScoutDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled())
            throw new IllegalArgumentException("Asistente database required");
        this.database = database;
    }

    public static UserScoutDAO forApplication() throws IOException {
        File file = SqlitePersistence.getAsistenteDatabaseFile();
        if (file == null) throw new IOException("SQLite Asistente database is not initialized");
        return new UserScoutDAO(new SqliteDatabase(file, true));
    }

    /**
     * Replaces one owner's list. Unknown logins are ignored as in the native
     * account relationship contract; an explicitly empty list remains distinct
     * from an owner who has never configured scouts.
     */
    public void replaceOutgoing(String ownerLogin, String scoutLogins) throws SQLException {
        String owner = normalize(ownerLogin);
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                long ownerId = requireAccount(c, owner);
                try (PreparedStatement marker = c.prepareStatement(
                        "INSERT OR IGNORE INTO user_scout_owner(owner_user_id) VALUES(?)")) {
                    marker.setLong(1, ownerId);
                    marker.executeUpdate();
                }
                try (PreparedStatement delete = c.prepareStatement(
                        "DELETE FROM user_scout WHERE owner_user_id=?")) {
                    delete.setLong(1, ownerId);
                    delete.executeUpdate();
                }
                if (scoutLogins != null && !scoutLogins.trim().isEmpty()) {
                    String[] tokens = scoutLogins.split(",", -1);
                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT OR IGNORE INTO user_scout(owner_user_id,scout_user_id,ordinal) VALUES(?,?,?)")) {
                        for (int i = 0; i < tokens.length; i++) {
                            String token = tokens[i].trim();
                            if (token.isEmpty()) continue;
                            Long scoutId = findAccount(c, token);
                            if (scoutId == null) continue;
                            insert.setLong(1, ownerId);
                            insert.setLong(2, scoutId.longValue());
                            insert.setInt(3, i);
                            insert.addBatch();
                        }
                        insert.executeBatch();
                    }
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Cannot replace scouts for " + owner, e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Returns null for never-configured accounts and an empty string for a cleared list. */
    public String loadOutgoing(String ownerLogin) throws SQLException {
        String owner = normalize(ownerLogin);
        try (Connection c = database.openConnection()) {
            Long foundOwnerId = findAccount(c, owner);
            if (foundOwnerId == null) return null;
            long ownerId = foundOwnerId.longValue();
            try (PreparedStatement marker = c.prepareStatement(
                    "SELECT 1 FROM user_scout_owner WHERE owner_user_id=?")) {
                marker.setLong(1, ownerId);
                try (ResultSet r = marker.executeQuery()) { if (!r.next()) return null; }
            }
            List<String> logins = new ArrayList<String>();
            try (PreparedStatement q = c.prepareStatement(
                    "SELECT u.login FROM user_scout s JOIN app_user u ON u.user_id=s.scout_user_id " +
                    "WHERE s.owner_user_id=? ORDER BY s.ordinal,s.scout_user_id")) {
                q.setLong(1, ownerId);
                try (ResultSet r = q.executeQuery()) { while (r.next()) logins.add(r.getString(1)); }
            }
            return join(logins);
        }
    }

    /** Loads the legacy NTDB map shape from normalized owner/scout rows. */
    public java.util.Map<String, String> loadAll() throws SQLException {
        java.util.Map<String, StringBuilder> values = new java.util.LinkedHashMap<String, StringBuilder>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT owner.login, scout.login FROM user_scout_owner configured " +
                     "JOIN app_user owner ON owner.user_id=configured.owner_user_id " +
                     "LEFT JOIN user_scout relation ON relation.owner_user_id=configured.owner_user_id " +
                     "LEFT JOIN app_user scout ON scout.user_id=relation.scout_user_id " +
                     "ORDER BY owner.login COLLATE NOCASE,relation.ordinal,relation.scout_user_id");
             ResultSet r = q.executeQuery()) {
            while (r.next()) {
                String owner = r.getString(1);
                String scout = r.getString(2);
                StringBuilder list = values.get(owner);
                if (list == null) {
                    list = new StringBuilder();
                    values.put(owner, list);
                }
                if (scout != null) {
                    if (list.length() > 0) list.append(',');
                    list.append(scout);
                }
            }
        }
        java.util.Map<String, String> result = new java.util.LinkedHashMap<String, String>();
        for (java.util.Map.Entry<String, StringBuilder> entry : values.entrySet())
            result.put(entry.getKey(), entry.getValue().toString());
        return result;
    }

    /** Atomically replaces the complete legacy NTDB map using normalized relationships. */
    public void replaceAll(java.util.Map<String, String> catalogue) throws SQLException {
        if (catalogue == null) throw new IllegalArgumentException("Scout catalogue is required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement deleteRelations = c.prepareStatement("DELETE FROM user_scout");
                     PreparedStatement deleteOwners = c.prepareStatement("DELETE FROM user_scout_owner")) {
                    deleteRelations.executeUpdate();
                    deleteOwners.executeUpdate();
                }
                try (PreparedStatement ownerInsert = c.prepareStatement(
                            "INSERT OR IGNORE INTO user_scout_owner(owner_user_id) VALUES(?)");
                     PreparedStatement relationInsert = c.prepareStatement(
                            "INSERT OR IGNORE INTO user_scout(owner_user_id,scout_user_id,ordinal) VALUES(?,?,?)")) {
                    for (java.util.Map.Entry<String, String> entry : catalogue.entrySet()) {
                        if (entry.getKey() == null || entry.getKey().trim().isEmpty())
                            throw new IllegalArgumentException("Invalid scout owner login");
                        Long ownerId = findAccount(c, entry.getKey());
                        if (ownerId == null) continue;
                        ownerInsert.setLong(1, ownerId.longValue());
                        ownerInsert.executeUpdate();
                        String csv = entry.getValue();
                        if (csv == null || csv.trim().isEmpty()) continue;
                        String[] tokens = csv.split(",", -1);
                        for (int i = 0; i < tokens.length; i++) {
                            String token = tokens[i].trim();
                            if (token.isEmpty()) continue;
                            Long scoutId = findAccount(c, token);
                            if (scoutId == null) continue;
                            relationInsert.setLong(1, ownerId.longValue());
                            relationInsert.setLong(2, scoutId.longValue());
                            relationInsert.setInt(3, i);
                            relationInsert.addBatch();
                        }
                    }
                    relationInsert.executeBatch();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot replace scout catalogue", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Owner logins whose configured list contains the requested scout account. */
    public List<String> loadOwners(String scoutLogin) throws SQLException {
        String scout = normalize(scoutLogin);
        List<String> owners = new ArrayList<String>();
        try (Connection c = database.openConnection()) {
            Long scoutId = findAccount(c, scout);
            if (scoutId == null) return owners;
            try (PreparedStatement q = c.prepareStatement(
                    "SELECT owner.login FROM user_scout s " +
                    "JOIN app_user owner ON owner.user_id=s.owner_user_id " +
                    "JOIN app_user_account owner_data ON owner_data.user_id=owner.user_id " +
                    "WHERE s.scout_user_id=? AND owner.user_type='ACCOUNT' ORDER BY owner.login COLLATE NOCASE")) {
                q.setLong(1, scoutId.longValue());
                try (ResultSet r = q.executeQuery()) { while (r.next()) owners.add(r.getString(1)); }
            }
        }
        return owners;
    }

    /** Removes both directions before account deletion; FK cascades provide a second safety net. */
    public void deleteReferences(String login) throws SQLException {
        String normalized = normalize(login);
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                Long id = findAccount(c, normalized);
                if (id != null) {
                    try (PreparedStatement d = c.prepareStatement("DELETE FROM user_scout WHERE scout_user_id=?")) {
                        d.setLong(1, id.longValue());
                        d.executeUpdate();
                    }
                    try (PreparedStatement d = c.prepareStatement("DELETE FROM user_scout_owner WHERE owner_user_id=?")) {
                        d.setLong(1, id.longValue());
                        d.executeUpdate();
                    }
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Imports NTDB.properties once, resolving only accounts already present in app_user. */
    public void migrateLegacy(File root) throws IOException, SQLException {
        if (root == null) throw new IllegalArgumentException("root is required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement marker = c.prepareStatement(
                        "SELECT 1 FROM migration_marker WHERE name='user_scout_imported'");
                     ResultSet r = marker.executeQuery()) {
                    if (r.next()) { c.commit(); return; }
                }
                File source = new File(root, "NTDB.properties");
                Properties properties = source.isFile() ? LegacyPropertiesFiles.load(source) : null;
                // The import manifest was added after some installations had already
                // migrated. Preserve scout import compatibility with those schemas:
                // the durable marker and relational round-trip verification remain
                // authoritative when this optional audit table is absent.
                if (source.isFile() && LegacyPropertiesFiles.hasImportManifest(c)) {
                    LegacyPropertiesFiles.recordImport(c, "NTDB.properties", source, "USER_SCOUT");
                }
                Set<Long> expectedOwners = new HashSet<Long>();
                Map<Long, List<String>> expectedEdges = new HashMap<Long, List<String>>();
                if (properties != null) {
                    for (String ownerLogin : properties.stringPropertyNames()) {
                        Long ownerId = findAccount(c, ownerLogin);
                        if (ownerId == null) continue;
                        expectedOwners.add(ownerId);
                        try (PreparedStatement marker = c.prepareStatement(
                                "INSERT OR IGNORE INTO user_scout_owner(owner_user_id) VALUES(?)")) {
                            marker.setLong(1, ownerId.longValue());
                            marker.executeUpdate();
                        }
                        String csv = properties.getProperty(ownerLogin, "");
                        List<String> expectedScouts = new ArrayList<String>();
                        Set<Long> seenScouts = new LinkedHashSet<Long>();
                        if (csv.trim().isEmpty()) {
                            expectedEdges.put(ownerId, expectedScouts);
                            continue;
                        }
                        String[] tokens = csv.split(",", -1);
                        try (PreparedStatement insert = c.prepareStatement(
                                "INSERT OR IGNORE INTO user_scout(owner_user_id,scout_user_id,ordinal) VALUES(?,?,?)")) {
                            for (int i = 0; i < tokens.length; i++) {
                                String token = tokens[i].trim();
                                if (token.isEmpty()) continue;
                                Long scoutId = findAccount(c, token);
                                if (scoutId == null || !seenScouts.add(scoutId)) continue;
                                expectedScouts.add(normalize(token));
                                insert.setLong(1, ownerId.longValue());
                                insert.setLong(2, scoutId.longValue());
                                insert.setInt(3, i);
                                insert.addBatch();
                            }
                            insert.executeBatch();
                        }
                        expectedEdges.put(ownerId, expectedScouts);
                    }
                }
                verifyImportedScoutRelations(c, expectedOwners, expectedEdges);
                try (PreparedStatement marker = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES('user_scout_imported',?)")) {
                    marker.setLong(1, System.currentTimeMillis());
                    marker.executeUpdate();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IOException) throw (IOException)e;
                throw new SQLException("Cannot import legacy scout relationships", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    private static void verifyImportedScoutRelations(Connection c, Set<Long> expectedOwners,
            Map<Long, List<String>> expectedEdges) throws SQLException {
        Set<Long> actualOwners = new HashSet<Long>();
        Map<Long, List<String>> actualEdges = new HashMap<Long, List<String>>();
        try (PreparedStatement query = c.prepareStatement("SELECT owner_user_id FROM user_scout_owner");
             ResultSet result = query.executeQuery()) {
            while (result.next()) {
                Long ownerId = Long.valueOf(result.getLong(1));
                actualOwners.add(ownerId);
                actualEdges.put(ownerId, new ArrayList<String>());
            }
        }
        try (PreparedStatement query = c.prepareStatement(
                "SELECT s.owner_user_id,u.login FROM user_scout s " +
                "JOIN app_user u ON u.user_id=s.scout_user_id ORDER BY s.owner_user_id,s.ordinal");
             ResultSet result = query.executeQuery()) {
            while (result.next()) {
                Long ownerId = Long.valueOf(result.getLong(1));
                List<String> scouts = actualEdges.get(ownerId);
                if (scouts == null) throw new SQLException("Scout edge has no configured owner row: " + ownerId);
                scouts.add(result.getString(2));
            }
        }
        if (!actualOwners.containsAll(expectedOwners))
            throw new SQLException("NTDB.properties owner round-trip mismatch");
        for (Map.Entry<Long, List<String>> entry : expectedEdges.entrySet()) {
            List<String> actual = actualEdges.get(entry.getKey());
            if (actual == null || !actual.containsAll(entry.getValue()))
                throw new SQLException("NTDB.properties scout round-trip mismatch for owner " + entry.getKey());
        }
    }

    private static long requireAccount(Connection c, String login) throws SQLException {
        Long id = findAccount(c, login);
        if (id == null) throw new SQLException("Principal account not found: " + login);
        return id.longValue();
    }

    private static Long findAccount(Connection c, String login) throws SQLException {
        // Scout ownership is defined by the principal account identity in
        // app_user. Account payload fields live in app_user_account, but are
        // irrelevant to resolving a scout relationship and that table may be
        // absent in older, partially upgraded SQLite schemas.
        try (PreparedStatement q = c.prepareStatement(
                "SELECT u.user_id FROM app_user u WHERE u.login=? AND u.user_type='ACCOUNT'")) {
            q.setString(1, normalize(login));
            try (ResultSet r = q.executeQuery()) { return r.next() ? Long.valueOf(r.getLong(1)) : null; }
        }
    }

    private static String normalize(String login) {
        if (login == null || login.trim().isEmpty()) throw new IllegalArgumentException("login is required");
        return login.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String join(List<String> values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) result.append(',');
            result.append(value);
        }
        return result.toString();
    }
}
