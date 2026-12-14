package com.formulamanager.sokker.persistence;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileFilter;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Read-only access to source .properties documents during the one-way import. */
final class LegacyPropertiesFiles {
    private LegacyPropertiesFiles() {}

    static Map<String, File> list(File root, FileFilter filter, boolean recursive) throws IOException {
        if (root == null || !root.isDirectory())
            throw new IOException("Legacy properties directory does not exist: " + root);
        File canonicalRoot = root.getCanonicalFile();
        List<File> files = new ArrayList<File>();
        collect(canonicalRoot, canonicalRoot, filter, recursive, files);
        Collections.sort(files);
        Map<String, File> result = new LinkedHashMap<String, File>();
        for (File file : files) {
            String name = canonicalRoot.toPath().relativize(file.getCanonicalFile().toPath())
                    .toString().replace(File.separatorChar, '/');
            if ("iberica.properties".equalsIgnoreCase(file.getName())) continue;
            result.put(name, file);
        }
        return result;
    }

    private static void collect(File directory, File root, FileFilter filter, boolean recursive, List<File> files)
            throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Cannot enumerate legacy directory: " + directory);
        for (File child : children) {
            if (Files.isSymbolicLink(child.toPath())) {
                throw new IOException("Symbolic links are not allowed in the legacy properties inventory: " + child);
            }
            // A backup ZIP was accidentally created with a second
            // "asistente_backup" directory inside the real Asistente root.
            // That nested tree is not a second source installation: exclude it
            // consistently from every DAO, manifest and immutable source backup.
            if (directory.equals(root) && "asistente_backup".equalsIgnoreCase(root.getName())
                    && child.isDirectory() && "asistente_backup".equalsIgnoreCase(child.getName())) {
                continue;
            }
            if (child.isDirectory() && recursive) {
                collect(child, root, filter, true, files);
            } else if (child.isFile()) {
                String name = child.getName().toLowerCase(java.util.Locale.ROOT);
                boolean propertiesDocument = name.endsWith(".properties");
                // Factor X historical editions and numbered snapshots put the
                // edition/round after ".properties", so they do not have that
                // suffix at the end of the filename.
                boolean factorxEdition = name.matches("(?:historico\\.properties[0-9]+|config\\.properties[0-9]+)(?:_senior|_venezuela|_paraguay|_inter)?");
                boolean factorxSuffixed = name.matches("(?:config\\.properties(?:[0-9]+)?|historico\\.properties[0-9]+|factorx\\.properties)(?:_senior|_venezuela|_paraguay|_inter)");
                if ((propertiesDocument || factorxEdition || factorxSuffixed) && (filter == null || filter.accept(child)))
                    files.add(child);
            }
        }
    }

    static boolean hasImportManifest(Connection connection) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name='legacy_import_manifest'");
             ResultSet result = query.executeQuery()) {
            return result.next();
        }
    }

    static void recordImport(Connection connection, String path, File source, String domain)
            throws IOException, SQLException {
        if (connection == null || path == null || source == null || domain == null)
            throw new IllegalArgumentException("Import manifest arguments are required");
        byte[] bytes = Files.readAllBytes(source.toPath());
        final String checksum;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder value = new StringBuilder(64);
            for (byte b : digest) value.append(String.format("%02x", b & 0xff));
            checksum = value.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT sha256 FROM legacy_import_manifest WHERE path=? AND domain=?")) {
            query.setString(1, path);
            query.setString(2, domain);
            try (ResultSet result = query.executeQuery()) {
                if (result.next()) {
                    if (!checksum.equals(result.getString(1)))
                        throw new SQLException("Legacy source changed during/reafter import: " + path + " (" + domain + ")");
                    return;
                }
            }
        }
        try (PreparedStatement insert = connection.prepareStatement(
                "INSERT INTO legacy_import_manifest(path,domain,sha256,source_modified_at,imported_at) VALUES(?,?,?,?,?)")) {
            insert.setString(1, path);
            insert.setString(2, domain);
            insert.setString(3, checksum);
            insert.setLong(4, source.lastModified());
            insert.setLong(5, System.currentTimeMillis());
            insert.executeUpdate();
        }
    }

    static boolean verifyImport(Connection connection, String path, File source, String domain)
            throws IOException, SQLException {
        if (connection == null || path == null || source == null || domain == null)
            throw new IllegalArgumentException("Import manifest arguments are required");
        byte[] bytes = Files.readAllBytes(source.toPath());
        final String checksum;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder value = new StringBuilder(64);
            for (byte b : digest) value.append(String.format("%02x", b & 0xff));
            checksum = value.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT sha256,source_modified_at FROM legacy_import_manifest WHERE path=? AND domain=?")) {
            query.setString(1, path);
            query.setString(2, domain);
            try (ResultSet result = query.executeQuery()) {
                return result.next()
                        && checksum.equals(result.getString(1))
                        && source.lastModified() == result.getLong(2);
            }
        }
    }

    static boolean verifyGenericImport(Connection connection, String path, File source)
            throws IOException, SQLException {
        byte[] bytes = Files.readAllBytes(source.toPath());
        final String checksum;
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder value = new StringBuilder(64);
            for (byte b : digest) value.append(String.format("%02x", b & 0xff));
            checksum = value.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT sha256 FROM legacy_properties_file WHERE path=?")) {
            query.setString(1, path);
            try (ResultSet result = query.executeQuery()) {
                return result.next() && checksum.equals(result.getString(1));
            }
        }
    }

    static Properties load(File source) throws IOException {
        if (source == null || !source.isFile()) throw new IOException("Missing legacy properties source: " + source);
        byte[] bytes = Files.readAllBytes(source.toPath());
        Properties properties = new Properties();
        properties.load(new ByteArrayInputStream(bytes));
        return properties;
    }
}
