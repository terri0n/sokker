package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Consistent SQLite online backup and bounded-size email attachments.
 * The database is streamed directly into ZIP-compressed, email-sized fragments
 * while an SQLite read transaction prevents concurrent commits. No intermediate
 * uncompressed database or complete ZIP file is created.
 */
public final class SqliteBackupService {
    public static final long MAX_EMAIL_PART_BYTES = 20L * 1024L * 1024L;
    private static final int BUFFER_SIZE = 64 * 1024;

    private SqliteBackupService() {}

    /**
     * Receives one completed compressed fragment. Implementations must not retain
     * the byte array after returning unless they intentionally accept that memory cost.
     */
    public interface PartConsumer {
        void accept(String fileName, byte[] content, int partNumber) throws Exception;
        void complete(String generation, int totalParts) throws Exception;
    }

    // Keep streamed attachments at the established 20 MiB limit used by existing Gmail backups.
    public static final int MAX_STREAMED_EMAIL_PART_BYTES = 20 * 1024 * 1024;

    /**
     * Compresses a consistent database image and hands each bounded fragment to
     * the consumer immediately. No backup fragment is written to disk.
     */
    public static void createAndConsumeParts(File databaseFile, String databasePrefix,
            PartConsumer consumer) throws IOException, SQLException {
        if (databaseFile == null || !databaseFile.isFile()) {
            throw new IOException("SQLite database does not exist: " + databaseFile);
        }
        if (databasePrefix == null || !databasePrefix.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid backup prefix");
        }
        if (consumer == null) throw new IllegalArgumentException("Backup part consumer is required");

        String generation = databasePrefix + "-" + timestamp();
        StreamingSegmentedOutputStream segmented = new StreamingSegmentedOutputStream(
                generation, MAX_STREAMED_EMAIL_PART_BYTES, consumer);
        try {
            createCompressedSnapshot(databaseFile, segmented, databasePrefix + ".db");
            segmented.finish();
            if (segmented.getPartCount() < 1) {
                throw new IOException("SQLite backup produced no email fragments");
            }
            consumer.complete(generation, segmented.getPartCount());
        } catch (IOException e) {
            throw e;
        } catch (SQLException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Could not deliver streamed SQLite backup", e);
        } finally {
            segmented.closeWithoutDelivery();
        }
    }

    private static final class StreamingSegmentedOutputStream extends OutputStream {
        private final String generation;
        private final int maximumPartBytes;
        private final PartConsumer consumer;
        private byte[] buffer;
        private int count;
        private int partNumber;
        private boolean finished;

        private StreamingSegmentedOutputStream(String generation, int maximumPartBytes,
                PartConsumer consumer) {
            this.generation = generation;
            this.maximumPartBytes = maximumPartBytes;
            this.consumer = consumer;
            this.buffer = new byte[maximumPartBytes];
        }

        @Override
        public void write(int value) throws IOException {
            ensureOpen();
            buffer[count++] = (byte) value;
            if (count == maximumPartBytes) emitPart();
        }

        @Override
        public void write(byte[] source, int offset, int length) throws IOException {
            if (source == null) throw new NullPointerException("source");
            if (offset < 0 || length < 0 || length > source.length - offset) {
                throw new IndexOutOfBoundsException();
            }
            ensureOpen();
            while (length > 0) {
                int copied = Math.min(length, maximumPartBytes - count);
                System.arraycopy(source, offset, buffer, count, copied);
                count += copied;
                offset += copied;
                length -= copied;
                if (count == maximumPartBytes) emitPart();
            }
        }

        private void emitPart() throws IOException {
            if (count == 0) return;
            partNumber++;
            String name = generation + ".part"
                    + String.format(Locale.ROOT, "%04dof0000", partNumber);
            byte[] content = count == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, count);
            try {
                consumer.accept(name, content, partNumber);
            } catch (Exception e) {
                throw new IOException("Could not send SQLite backup fragment " + partNumber, e);
            }
            count = 0;
            buffer = new byte[maximumPartBytes];
        }

        private void finish() throws IOException {
            if (finished) return;
            emitPart();
            finished = true;
            buffer = null;
        }

        private int getPartCount() {
            return partNumber;
        }

        private void ensureOpen() throws IOException {
            if (finished || buffer == null) throw new IOException("Backup stream is closed");
        }

        @Override
        public void close() throws IOException {
            finish();
        }

        private void closeWithoutDelivery() {
            finished = true;
            buffer = null;
        }
    }

    public static List<File> createParts(File databaseFile, File destinationDirectory,
            String databasePrefix) throws IOException, SQLException {
        if (databaseFile == null || !databaseFile.isFile()) {
            throw new IOException("SQLite database does not exist: " + databaseFile);
        }
        if (destinationDirectory == null || !destinationDirectory.isDirectory()) {
            throw new IOException("Backup destination directory does not exist: " + destinationDirectory);
        }
        if (databasePrefix == null || !databasePrefix.matches("[a-zA-Z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid backup prefix");
        }

        List<File> staging = new ArrayList<File>();
        List<File> created = new ArrayList<File>();
        SegmentedOutputStream segmented = new SegmentedOutputStream(
                destinationDirectory, MAX_EMAIL_PART_BYTES, staging);
        boolean completed = false;
        String generation = databasePrefix + "-" + timestamp();
        try {
            createCompressedSnapshot(databaseFile, segmented, databasePrefix + ".db");
            int totalParts = staging.size();
            if (totalParts < 1 || totalParts > 9999) {
                throw new IOException("SQLite backup requires an unsupported number of email fragments: " + totalParts);
            }
            verifyCompressedParts(staging, databasePrefix + ".db");

            for (int i = 0; i < totalParts; i++) {
                File part = new File(destinationDirectory,
                        generation + ".part" + String.format(Locale.ROOT, "%04dof%04d", i + 1, totalParts));
                moveAtomically(staging.get(i), part);
                if (part.length() > MAX_EMAIL_PART_BYTES) {
                    Files.deleteIfExists(part.toPath());
                    throw new IOException("Backup part exceeds email size limit: " + part);
                }
                created.add(part);
            }
            completed = true;
            return Collections.unmodifiableList(created);
        } finally {
            try { segmented.close(); } catch (IOException ignored) {}
            for (File part : staging) Files.deleteIfExists(part.toPath());
            if (!completed) {
                for (File part : created) Files.deleteIfExists(part.toPath());
            }
        }
    }

    public static List<File> listParts(File directory, String databasePrefix) throws IOException {
        File[] files = directory.listFiles();
        if (files == null) throw new IOException("Cannot list backup directory: " + directory);
        String prefix = databasePrefix + "-";
        java.util.regex.Pattern partPattern = java.util.regex.Pattern.compile(
                "^" + java.util.regex.Pattern.quote(prefix)
                + "([0-9]{8}T[0-9]{6}Z)\\.part([0-9]{4})of([0-9]{4})$");
        java.util.Map<String, java.util.Map<Integer, File>> generations =
                new java.util.TreeMap<String, java.util.Map<Integer, File>>();
        java.util.Map<String, Integer> expectedCounts = new java.util.HashMap<String, Integer>();
        java.util.Set<String> invalidGenerations = new java.util.HashSet<String>();
        for (File file : files) {
            if (!file.isFile() || !file.getName().startsWith(prefix)) continue;
            java.util.regex.Matcher matcher = partPattern.matcher(file.getName());
            if (!matcher.matches()) continue;
            if (file.length() > MAX_EMAIL_PART_BYTES) {
                throw new IOException("Existing backup part exceeds 20 MiB: " + file);
            }
            String generation = matcher.group(1);
            int partNumber = Integer.parseInt(matcher.group(2));
            int total = Integer.parseInt(matcher.group(3));
            if (total < 1 || partNumber < 1 || partNumber > total) {
                invalidGenerations.add(generation);
                continue;
            }
            Integer previousTotal = expectedCounts.put(generation, Integer.valueOf(total));
            if (previousTotal != null && previousTotal.intValue() != total) {
                invalidGenerations.add(generation);
            }
            java.util.Map<Integer, File> generationParts = generations.get(generation);
            if (generationParts == null) {
                generationParts = new java.util.TreeMap<Integer, File>();
                generations.put(generation, generationParts);
            }
            if (generationParts.put(Integer.valueOf(partNumber), file) != null) {
                invalidGenerations.add(generation);
            }
        }

        List<File> parts = new ArrayList<File>();
        for (java.util.Map.Entry<String, java.util.Map<Integer, File>> generation : generations.entrySet()) {
            String key = generation.getKey();
            int total = expectedCounts.get(key).intValue();
            java.util.Map<Integer, File> generationParts = generation.getValue();
            if (invalidGenerations.contains(key) || generationParts.size() != total) continue;
            boolean complete = true;
            for (int partNumber = 1; partNumber <= total; partNumber++) {
                if (!generationParts.containsKey(Integer.valueOf(partNumber))) {
                    complete = false;
                    break;
                }
            }
            if (complete) parts.addAll(generationParts.values());
        }
        Collections.sort(parts);
        return parts;
    }

    public static void restoreParts(List<File> parts, File destination) throws IOException {
        if (parts == null || parts.isEmpty() || destination == null) {
            throw new IllegalArgumentException("Backup parts and destination are required");
        }
        List<File> ordered = new ArrayList<File>(parts);
        Collections.sort(ordered);
        String generation = null;
        int expectedPart = 1;
        java.util.regex.Pattern partPattern = java.util.regex.Pattern.compile("^([a-zA-Z0-9_-]+-[0-9]{8}T[0-9]{6}Z)\\.part([0-9]{4})of([0-9]{4})$");
        int totalParts = -1;
        for (File part : ordered) {
            java.util.regex.Matcher matcher = partPattern.matcher(part.getName());
            if (!matcher.matches()) throw new IOException("Invalid SQLite backup part name: " + part);
            if (generation == null) generation = matcher.group(1);
            if (!generation.equals(matcher.group(1))) throw new IOException("Cannot mix SQLite backup generations");
            int partNumber = Integer.parseInt(matcher.group(2));
            int declaredTotal = Integer.parseInt(matcher.group(3));
            if (totalParts < 0) totalParts = declaredTotal;
            if (declaredTotal != totalParts || (totalParts < 1 && totalParts != 0))
                throw new IOException("Inconsistent SQLite backup fragment count: " + part);
            if (partNumber != expectedPart++) throw new IOException("Missing or duplicated SQLite backup part: " + part);
            if (!part.isFile() || part.length() > MAX_EMAIL_PART_BYTES)
                throw new IOException("Invalid SQLite backup part size: " + part);
        }
        // Streamed email backups use of0000 because the final fragment count
        // is not known when earlier fragments are sent. Their completeness is
        // established by the separate BACKUP COMPLETE email.
        if (totalParts > 0 && ordered.size() != totalParts) {
            throw new IOException("Incomplete SQLite backup: expected " + totalParts + " fragments, received " + ordered.size());
        }
        if (totalParts == 0 && ordered.isEmpty()) {
            throw new IOException("Incomplete streamed SQLite backup");
        }
        File temporaryArchive = File.createTempFile("sokker-restore-", ".zip",
                destination.getAbsoluteFile().getParentFile());
        File temporaryDatabase = File.createTempFile("sokker-restore-", ".db",
                destination.getAbsoluteFile().getParentFile());
        boolean completed = false;
        try {
            try (OutputStream output = new FileOutputStream(temporaryArchive)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                for (File part : ordered) {
                    try (InputStream input = new FileInputStream(part)) {
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                }
                output.flush();
            }

            restoreZipSnapshot(temporaryArchive, temporaryDatabase);
            verifyIntegrity(temporaryDatabase);
            moveAtomically(temporaryDatabase, destination);
            completed = true;
        } catch (SQLException e) {
            throw new IOException("Restored SQLite database failed integrity check", e);
        } finally {
            Files.deleteIfExists(temporaryArchive.toPath());
            if (!completed) Files.deleteIfExists(temporaryDatabase.toPath());
        }
    }

    /**
     * Streams the live database directly into compressed ZIP fragments. The
     * shared rollback-journal read transaction keeps the database file stable
     * while it is streamed, without creating an intermediate database or ZIP.
     */
    private static void createCompressedSnapshot(File databaseFile, OutputStream compressedOutput,
            String entryName) throws IOException, SQLException {
        try (Connection connection = java.sql.DriverManager.getConnection(
                    "jdbc:sqlite:" + databaseFile.getAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=30000");
            statement.execute("PRAGMA synchronous=FULL");
            try (ResultSet mode = statement.executeQuery("PRAGMA journal_mode")) {
                if (!mode.next() || !"delete".equalsIgnoreCase(mode.getString(1))) {
                    throw new SQLException("Compressed backup requires SQLite DELETE journal mode");
                }
            }

            connection.setAutoCommit(false);
            boolean committed = false;
            try {
                try (ResultSet integrity = statement.executeQuery("PRAGMA integrity_check")) {
                    if (!integrity.next() || !"ok".equalsIgnoreCase(integrity.getString(1)) || integrity.next()) {
                        throw new SQLException("SQLite integrity_check failed before backup: " + databaseFile);
                    }
                }
                try (ZipOutputStream output = new ZipOutputStream(compressedOutput)) {
                    output.putNextEntry(new ZipEntry(entryName));
                    try (InputStream input = new FileInputStream(databaseFile)) {
                        byte[] buffer = new byte[BUFFER_SIZE];
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                    output.closeEntry();
                }
                connection.commit();
                committed = true;
            } finally {
                if (!committed) {
                    try { connection.rollback(); } catch (SQLException ignored) {}
                }
                connection.setAutoCommit(true);
            }
        }
    }

    /** Verifies the ZIP entry CRC while reading the concatenated compressed fragments. */
    private static void verifyCompressedParts(List<File> parts, String expectedEntry) throws IOException {
        try (ZipInputStream input = new ZipInputStream(new ConcatenatedFileInputStream(parts))) {
            ZipEntry entry = input.getNextEntry();
            if (entry == null || entry.isDirectory() || !expectedEntry.equals(entry.getName())) {
                throw new IOException("Compressed SQLite backup has an unexpected database entry");
            }
            byte[] buffer = new byte[BUFFER_SIZE];
            while (input.read(buffer) != -1) {
                // Reading to EOF verifies the ZIP entry CRC.
            }
            input.closeEntry();
            if (input.getNextEntry() != null) {
                throw new IOException("Compressed SQLite backup contains unexpected additional entries");
            }
        }
    }

    private static final class SegmentedOutputStream extends OutputStream {
        private final File directory;
        private final long maximumPartBytes;
        private final List<File> parts;
        private OutputStream current;
        private long currentBytes;
        private boolean closed;

        private SegmentedOutputStream(File directory, long maximumPartBytes, List<File> parts) {
            this.directory = directory;
            this.maximumPartBytes = maximumPartBytes;
            this.parts = parts;
        }

        private void ensurePart() throws IOException {
            if (closed) throw new IOException("Compressed backup stream is closed");
            if (current != null && currentBytes < maximumPartBytes) return;
            closeCurrent();
            File part = Files.createTempFile(directory.toPath(), "sokker-part-", ".tmp").toFile();
            parts.add(part);
            current = new FileOutputStream(part);
            currentBytes = 0L;
        }

        @Override
        public void write(int value) throws IOException {
            ensurePart();
            current.write(value);
            currentBytes++;
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            if (buffer == null) throw new NullPointerException("buffer");
            if (offset < 0 || length < 0 || length > buffer.length - offset) {
                throw new IndexOutOfBoundsException();
            }
            while (length > 0) {
                ensurePart();
                int count = (int)Math.min((long)length, maximumPartBytes - currentBytes);
                current.write(buffer, offset, count);
                currentBytes += count;
                offset += count;
                length -= count;
            }
        }

        @Override
        public void flush() throws IOException {
            if (current != null) current.flush();
        }

        private void closeCurrent() throws IOException {
            if (current != null) {
                try { current.close(); } finally { current = null; }
            }
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            try { closeCurrent(); } finally { closed = true; }
        }
    }

    private static final class ConcatenatedFileInputStream extends InputStream {
        private final List<File> files;
        private int nextFile;
        private InputStream current;
        private boolean closed;

        private ConcatenatedFileInputStream(List<File> files) {
            this.files = files;
        }

        private boolean ensureInput() throws IOException {
            if (closed) throw new IOException("Compressed backup input is closed");
            while (current == null && nextFile < files.size()) {
                current = new FileInputStream(files.get(nextFile++));
            }
            return current != null;
        }

        @Override
        public int read() throws IOException {
            while (ensureInput()) {
                int value = current.read();
                if (value >= 0) return value;
                current.close();
                current = null;
            }
            return -1;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (buffer == null) throw new NullPointerException("buffer");
            if (offset < 0 || length < 0 || length > buffer.length - offset) {
                throw new IndexOutOfBoundsException();
            }
            if (length == 0) return 0;
            while (ensureInput()) {
                int count = current.read(buffer, offset, length);
                if (count >= 0) return count;
                current.close();
                current = null;
            }
            return -1;
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            if (current != null) current.close();
        }
    }

    /**
     * Extracts the single database entry from a compressed SQLite snapshot.
     * Entry names are deliberately restricted to a plain .db filename: restore
     * never extracts arbitrary ZIP paths or accepts an archive with extra files.
     */
    private static void restoreZipSnapshot(File archive, File destination) throws IOException {
        if (archive == null || !archive.isFile() || destination == null) {
            throw new IOException("SQLite snapshot archive and destination are required");
        }
        try (ZipInputStream input = new ZipInputStream(new FileInputStream(archive))) {
            ZipEntry entry = input.getNextEntry();
            if (entry == null || entry.isDirectory()) {
                throw new IOException("SQLite snapshot archive has no database entry");
            }
            String entryName = entry.getName();
            if (entryName == null || !entryName.matches("[a-zA-Z0-9_-]+\\.db")) {
                throw new IOException("SQLite snapshot archive contains an invalid database entry");
            }
            try (OutputStream output = new FileOutputStream(destination, false)) {
                byte[] buffer = new byte[BUFFER_SIZE];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    output.write(buffer, 0, count);
                }
                output.flush();
            }
            input.closeEntry();
            if (input.getNextEntry() != null) {
                throw new IOException("SQLite snapshot archive contains unexpected additional entries");
            }
        }
        if (!destination.isFile() || destination.length() == 0L) {
            throw new IOException("SQLite snapshot archive contains an empty database");
        }
    }

    private static void verifyIntegrity(File databaseFile) throws SQLException {
        try (Connection connection = java.sql.DriverManager.getConnection(
                    "jdbc:sqlite:" + databaseFile.getAbsolutePath());
             Statement statement = connection.createStatement();
             ResultSet integrity = statement.executeQuery("PRAGMA integrity_check")) {
            if (!integrity.next() || !"ok".equalsIgnoreCase(integrity.getString(1)) || integrity.next()) {
                throw new SQLException("SQLite integrity_check failed for restored database: " + databaseFile);
            }
        }
    }

    private static void moveAtomically(File source, File destination) throws IOException {
        try {
            Files.move(source.toPath(), destination.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(source.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String timestamp() {
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date());
    }
}
