package com.formulamanager.sokker.persistence;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Creates and verifies an immutable archive of every legacy properties source
 * before migration. The archive is deliberately outside the .properties
 * inventory and never replaces or modifies the original documents.
 */
final class LegacySourceBackup {
    static final String FILE_NAME = "sqlite-migration-backup.zip";
    private static final String MANIFEST_ENTRY = "__SOKKER_SQLITE_BACKUP_MANIFEST__.txt";
    private static final String MARKER = "legacy_source_backup_created";

    private LegacySourceBackup() {}

    static void ensure(SqliteDatabase database, File root, String markerTable)
            throws IOException, SQLException {
        validateMarkerTable(markerTable);
        File archive = new File(root, FILE_NAME);
        boolean markerExists = hasMarker(database, markerTable);
        if (!archive.isFile()) {
            if (markerExists) {
                throw new IOException("Migration source backup is missing: " + archive);
            }
            create(root, archive);
        }
        verify(root);
        if (!markerExists) mark(database, markerTable);
    }

    static void verify(SqliteDatabase database, File root, String markerTable)
            throws IOException, SQLException {
        validateMarkerTable(markerTable);
        if (!hasMarker(database, markerTable))
            throw new IOException("Migration source backup marker is missing for " + root);
        verify(root);
    }

    static void verify(File root) throws IOException {
        File archive = new File(root, FILE_NAME);
        if (!archive.isFile()) throw new IOException("Migration source backup is missing: " + archive);
        Map<String, File> sources = LegacyPropertiesFiles.list(root, null, true);
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry manifestEntry = zip.getEntry(MANIFEST_ENTRY);
            if (manifestEntry == null) throw new IOException("Migration source backup has no manifest: " + archive);
            Properties manifest = new Properties();
            try (InputStream input = zip.getInputStream(manifestEntry)) {
                manifest.load(input);
            }
            if (!"1".equals(manifest.getProperty("format_version")))
                throw new IOException("Unsupported migration source backup format: " + archive);
            int count;
            try {
                count = Integer.parseInt(manifest.getProperty("count", "-1"));
            } catch (NumberFormatException invalid) {
                throw new IOException("Invalid migration source backup manifest: " + archive, invalid);
            }
            if (count < 0 || count != sources.size() || zip.size() != count + 1)
                throw new IOException("Migration source backup inventory does not match " + root);

            Set<String> seen = new HashSet<String>();
            for (int i = 0; i < count; i++) {
                String prefix = "entry." + i + ".";
                String path = manifest.getProperty(prefix + "path");
                if (path == null || path.trim().isEmpty() || path.startsWith("/")
                        || path.contains("../") || path.equals("..") || path.indexOf('\\') >= 0
                        || !seen.add(path)) {
                    throw new IOException("Invalid or duplicate path in migration backup: " + path);
                }
                File source = sources.get(path);
                ZipEntry archived = zip.getEntry(path);
                if (source == null || archived == null)
                    throw new IOException("Migration backup is missing source entry: " + path);
                long size;
                try {
                    size = Long.parseLong(manifest.getProperty(prefix + "size", "-1"));
                } catch (NumberFormatException invalid) {
                    throw new IOException("Invalid source size in migration backup: " + path, invalid);
                }
                long modified;
                try {
                    modified = Long.parseLong(manifest.getProperty(prefix + "modified", "-1"));
                } catch (NumberFormatException invalid) {
                    throw new IOException("Invalid source timestamp in migration backup: " + path, invalid);
                }
                if (modified < 0 || source.lastModified() != modified
                        || archived.getSize() != size || Files.size(source.toPath()) != size)
                    throw new IOException("Migration backup size or timestamp metadata is invalid: " + path);
                String expectedHash = manifest.getProperty(prefix + "sha256");
                byte[] archivedBytes;
                try (InputStream input = zip.getInputStream(archived)) {
                    archivedBytes = readAll(input);
                }
                byte[] currentBytes = Files.readAllBytes(source.toPath());
                if (expectedHash == null || archivedBytes.length != size || currentBytes.length != size
                        || !expectedHash.equals(sha256(archivedBytes))
                        || !expectedHash.equals(sha256(currentBytes))) {
                    throw new IOException("Migration backup or retained source has changed: " + path);
                }
            }
            if (seen.size() != sources.size()) {
                throw new IOException("Migration source backup does not contain the complete inventory: " + root);
            }
        }
    }

    private static void create(File root, File archive) throws IOException {
        Map<String, File> sources = LegacyPropertiesFiles.list(root, null, true);
        Properties manifest = new Properties();
        manifest.setProperty("format_version", "1");
        manifest.setProperty("count", String.valueOf(sources.size()));
        int index = 0;
        for (Map.Entry<String, File> entry : sources.entrySet()) {
            byte[] bytes = Files.readAllBytes(entry.getValue().toPath());
            String prefix = "entry." + index++ + ".";
            manifest.setProperty(prefix + "path", entry.getKey());
            manifest.setProperty(prefix + "size", String.valueOf(bytes.length));
            manifest.setProperty(prefix + "modified", String.valueOf(entry.getValue().lastModified()));
            manifest.setProperty(prefix + "sha256", sha256(bytes));
        }

        ByteArrayOutputStream manifestBytes = new ByteArrayOutputStream();
        manifest.store(manifestBytes, "Immutable Sokker Asistente/FactorX migration source inventory");
        File temporary = Files.createTempFile(root.toPath(), ".sqlite-source-backup-", ".tmp").toFile();
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary.toPath()))) {
                zip.putNextEntry(new ZipEntry(MANIFEST_ENTRY));
                zip.write(manifestBytes.toByteArray());
                zip.closeEntry();
                for (Map.Entry<String, File> entry : sources.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(Files.readAllBytes(entry.getValue().toPath()));
                    zip.closeEntry();
                }
            }
            try {
                try {
                    Files.move(temporary.toPath(), archive.toPath(), StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException unsupported) {
                    Files.move(temporary.toPath(), archive.toPath());
                }
            } catch (FileAlreadyExistsException raced) {
                // Another application instance created the immutable archive first.
            }
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
    }

    private static boolean hasMarker(SqliteDatabase database, String table) throws SQLException {
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement("SELECT 1 FROM " + table + " WHERE name=?")) {
            query.setString(1, MARKER);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void mark(SqliteDatabase database, String table) throws SQLException {
        try (Connection connection = database.openConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT OR IGNORE INTO " + table + "(name,completed_at) VALUES(?,?)")) {
            insert.setString(1, MARKER);
            insert.setLong(2, System.currentTimeMillis());
            insert.executeUpdate();
        }
    }

    private static void validateMarkerTable(String table) {
        if (!"migration_marker".equals(table) && !"factorx_migration".equals(table))
            throw new IllegalArgumentException("Unsupported migration marker table: " + table);
    }

    private static byte[] readAll(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }

    private static String sha256(byte[] bytes) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder value = new StringBuilder(digest.length * 2);
            for (byte b : digest) value.append(String.format("%02x", b & 0xff));
            return value.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }
}
