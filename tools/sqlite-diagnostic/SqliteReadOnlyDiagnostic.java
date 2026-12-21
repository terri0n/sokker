import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Properties;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.sqlite.SQLiteConfig;

/**
 * Read-only diagnostic for Sokker Asistente SQLite databases.
 * It never creates a database and never executes DDL/DML or repair commands.
 */
public final class SqliteReadOnlyDiagnostic {
    private static final String NL = System.lineSeparator();

    private SqliteReadOnlyDiagnostic() {
    }

    public static void main(String[] args) {
        if (args.length < 1 || args.length > 2) {
            System.err.println("Usage: java SqliteReadOnlyDiagnostic <asistente.db> [output-file]");
            System.exit(2);
        }

        File database;
        try {
            database = new File(args[0]).getCanonicalFile();
        } catch (Exception e) {
            System.err.println("ERROR: Cannot resolve database path: " + e.getMessage());
            System.exit(2);
            return;
        }

        if (!database.isFile()) {
            System.err.println("ERROR: Database file does not exist or is not a regular file: " + database);
            System.err.println("No database was created.");
            System.exit(2);
            return;
        }

        StringBuilder report = new StringBuilder();
        line(report, "SOKKER ASISTENTE - SQLITE READ-ONLY DIAGNOSTIC");
        line(report, "Generated: " + new Date());
        line(report, "Database: " + database.getAbsolutePath());
        line(report, "File size: " + database.length() + " bytes");
        line(report, "Java: " + System.getProperty("java.version"));
        line(report, "JDBC driver: Xerial SQLite JDBC (project dependency 3.50.3.0)");
        line(report, "");
        line(report, "SAFETY: connection opened in READ-ONLY mode; PRAGMA query_only=ON.");
        line(report, "No schema changes, data changes, migrations, or repairs are performed.");
        line(report, "");

        boolean connectionOpened = false;
        try {
            Class.forName("org.sqlite.JDBC");
            SQLiteConfig config = new SQLiteConfig();
            config.setReadOnly(true);
            Properties properties = config.toProperties();

            try (Connection connection = DriverManager.getConnection(
                    "jdbc:sqlite:" + database.getAbsolutePath(), properties)) {
                connectionOpened = true;
                try (Statement statement = connection.createStatement()) {
                    statement.execute("PRAGMA query_only=ON");
                }

                line(report, "=== CONNECTION ===");
                querySingleValue(connection, report, "SELECT sqlite_version()", "SQLite version");
                querySingleValue(connection, report, "PRAGMA schema_version", "schema_version (SQLite internal)");
                querySingleValue(connection, report, "PRAGMA user_version", "user_version");
                line(report, "");

                line(report, "=== APPLICATION SCHEMA VERSION ===");
                runQuery(connection, report, "SELECT version FROM schema_version", "schema_version table");
                runQuery(connection, report, "SELECT schema_id FROM schema_identity", "schema_identity table");
                line(report, "");

                line(report, "=== RELEVANT TABLES AND INDEXES ===");
                runQuery(connection, report,
                        "SELECT type, name, tbl_name, sql FROM sqlite_master " +
                        "WHERE type IN ('table','index','trigger') " +
                        "AND (name LIKE '%team_player%' OR name LIKE '%player_group%' " +
                        "OR tbl_name LIKE '%team_player%' OR tbl_name LIKE '%player_group%' " +
                        "OR name IN ('schema_version','schema_identity')) ORDER BY type, name",
                        "Relevant objects from sqlite_master");
                line(report, "");

                line(report, "=== PRAGMA quick_check ===");
                runQuery(connection, report, "PRAGMA quick_check", "PRAGMA quick_check");
                line(report, "");

                line(report, "=== PRAGMA integrity_check ===");
                runQuery(connection, report, "PRAGMA integrity_check", "PRAGMA integrity_check");
                line(report, "");

                line(report, "=== PRAGMA foreign_key_check ===");
                runQuery(connection, report, "PRAGMA foreign_key_check", "PRAGMA foreign_key_check");
                line(report, "");
                line(report, "=== END ===");
            }
        } catch (Throwable e) {
            line(report, "=== FATAL ERROR ===");
            appendException(report, e);
            if (!connectionOpened) {
                line(report, "The database could not be opened in read-only mode.");
            }
        }

        String result = report.toString();
        System.out.print(result);
        try {
            Path output;
            if (args.length == 2) {
                output = Paths.get(args[1]).toAbsolutePath();
            } else {
                String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
                output = Paths.get("sqlite-diagnostic-" + stamp + ".txt").toAbsolutePath();
            }
            Files.write(output, result.getBytes(StandardCharsets.UTF_8));
            System.out.println(NL + "Report saved to: " + output);
        } catch (Exception e) {
            System.err.println(NL + "WARNING: Could not save report: " + e.getMessage());
            System.err.println("The diagnostic output is still available above; copy it to a text file.");
        }
    }

    private static void querySingleValue(Connection connection, StringBuilder report,
                                         String sql, String label) {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            line(report, label + ": " + (result.next() ? result.getString(1) : "<no rows>"));
        } catch (SQLException e) {
            line(report, label + ": ERROR");
            appendException(report, e);
        }
    }

    private static void runQuery(Connection connection, StringBuilder report,
                                 String sql, String label) {
        line(report, "-- " + label);
        int rows = 0;
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            while (result.next()) {
                rows++;
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= columns; i++) {
                    if (i > 1) row.append(" | ");
                    String value = result.getString(i);
                    row.append(result.getMetaData().getColumnLabel(i)).append("=")
                       .append(value == null ? "<NULL>" : value);
                }
                line(report, row.toString());
            }
            if (rows == 0) line(report, "<no rows>");
            else line(report, "Rows: " + rows);
        } catch (SQLException e) {
            line(report, "ERROR after " + rows + " row(s):");
            appendException(report, e);
        }
    }

    private static void appendException(StringBuilder report, Throwable error) {
        StringWriter buffer = new StringWriter();
        error.printStackTrace(new PrintWriter(buffer));
        report.append(buffer.toString());
        if (!buffer.toString().endsWith(NL)) report.append(NL);
    }

    private static void line(StringBuilder report, String value) {
        report.append(value).append(NL);
    }
}
