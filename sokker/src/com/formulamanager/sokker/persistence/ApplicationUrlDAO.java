package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

/** Typed persistence for the application's named URL catalogue. */
public final class ApplicationUrlDAO {
    private final SqliteDatabase database;

    public ApplicationUrlDAO(SqliteDatabase database) {
        if (database == null || !database.isPlayerGroupsEnabled())
            throw new IllegalArgumentException("Asistente database required");
        this.database = database;
    }

    public static ApplicationUrlDAO forApplication() throws IOException {
        File file = SqlitePersistence.getAsistenteDatabaseFile();
        if (file == null) throw new IOException("SQLite Asistente database is not initialized");
        return new ApplicationUrlDAO(new SqliteDatabase(file, true));
    }

    public Map<String, String> loadAll() throws SQLException {
        Map<String, String> result = new LinkedHashMap<String, String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT property_key,property_value FROM application_url ORDER BY property_key");
             ResultSet r = q.executeQuery()) {
            while (r.next()) result.put(r.getString(1), r.getString(2));
        }
        return result;
    }

    public void replaceAll(Map<String, String> urls) throws SQLException {
        if (urls == null) throw new IllegalArgumentException("URL catalogue is required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement delete = c.prepareStatement("DELETE FROM application_url")) {
                    delete.executeUpdate();
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "INSERT INTO application_url(property_key,property_value,updated_at) VALUES(?,?,?)")) {
                    for (Map.Entry<String, String> entry : urls.entrySet()) {
                        if (entry.getKey() == null || entry.getKey().trim().length() == 0
                                || entry.getValue() == null)
                            throw new IllegalArgumentException("Invalid URL catalogue entry");
                        insert.setString(1, entry.getKey());
                        insert.setString(2, entry.getValue());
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
                throw new SQLException("Cannot replace application URL catalogue", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void clear() throws SQLException {
        try (Connection c = database.openConnection();
             PreparedStatement delete = c.prepareStatement("DELETE FROM application_url")) {
            delete.executeUpdate();
        }
    }

    public void migrateLegacy(File root) throws IOException, SQLException {
        if (root == null) throw new IllegalArgumentException("root is required");
        File source = new File(root, "URLs.properties");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement marker = c.prepareStatement(
                        "SELECT 1 FROM migration_marker WHERE name='application_urls_imported'");
                     ResultSet r = marker.executeQuery()) {
                    if (r.next()) {
                        c.rollback();
                        return;
                    }
                }
                Properties properties = source.isFile() ? LegacyPropertiesFiles.load(source) : new Properties();
                try (PreparedStatement delete = c.prepareStatement("DELETE FROM application_url")) {
                    delete.executeUpdate();
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "INSERT INTO application_url(property_key,property_value,updated_at) VALUES(?,?,?)")) {
                    for (String key : properties.stringPropertyNames()) {
                        insert.setString(1, key);
                        insert.setString(2, properties.getProperty(key));
                        insert.setLong(3, System.currentTimeMillis());
                        insert.addBatch();
                    }
                    insert.executeBatch();
                }
                Properties actual = new Properties();
                try (PreparedStatement query = c.prepareStatement(
                        "SELECT property_key,property_value FROM application_url");
                     ResultSet result = query.executeQuery()) {
                    while (result.next()) actual.setProperty(result.getString(1), result.getString(2));
                }
                if (!properties.equals(actual))
                    throw new SQLException("URLs.properties relational round-trip mismatch");
                if (source.isFile()) LegacyPropertiesFiles.recordImport(c, "URLs.properties", source, "APPLICATION_URL");
                try (PreparedStatement complete = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES('application_urls_imported',?)")) {
                    complete.setLong(1, System.currentTimeMillis());
                    complete.executeUpdate();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                if (e instanceof IOException) throw (IOException) e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException) e;
                throw new SQLException("Cannot import legacy URLs.properties", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }
}
