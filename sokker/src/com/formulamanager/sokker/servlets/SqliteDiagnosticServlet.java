package com.formulamanager.sokker.servlets;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

import org.sqlite.SQLiteConfig;

import com.formulamanager.sokker.auxiliares.SystemUtil;

/**
 * Read-only SQLite diagnostics. This servlet deliberately does not depend on
 * SqlitePersistence: it must remain usable when application DB initialization fails.
 */
public final class SqliteDiagnosticServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private static final String CSRF = SqliteDiagnosticServlet.class.getName() + ".csrf";
    private static final String DIAGNOSTIC_KEY = "sqliteDiagnosticKey";

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        HttpSession session = request.getSession(true);
        String token = (String) session.getAttribute(CSRF);
        if (token == null) {
            byte[] bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
            StringBuilder value = new StringBuilder(64);
            for (byte b : bytes) value.append(String.format("%02x", b & 255));
            token = value.toString();
            session.setAttribute(CSRF, token);
        }
        request.setAttribute("sqliteDiagnosticCsrf", token);
        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        response.setHeader("X-Content-Type-Options", "nosniff");
        request.getRequestDispatcher("/WEB-INF/sqlite-diagnostic.jsp").forward(request, response);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        response.setCharacterEncoding("UTF-8");
        response.setContentType("text/plain;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");

        HttpSession session = request.getSession(false);
        Object token = session == null ? null : session.getAttribute(CSRF);
        String suppliedToken = request.getHeader("X-CSRF-Token");
        if (!(token instanceof String) || suppliedToken == null || !MessageDigest.isEqual(
                ((String) token).getBytes("UTF-8"), suppliedToken.getBytes("UTF-8"))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Invalid CSRF token");
            return;
        }

        // A normal administrator session remains convenient, but the configured
        // Tomcat key is the recovery path when SQLite prevents login.
        if (!isAdminSession(session) && !hasValidDiagnosticKey(request)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED,
                    "A valid SQLite diagnostic key is required");
            return;
        }

        PrintWriter out = response.getWriter();
        try {
            runDiagnostic(out);
        } catch (Exception e) {
            getServletContext().log("SQLite diagnostic failed", e);
            response.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            out.println("FATAL ERROR: " + safeMessage(e));
        }
    }

    private static boolean isAdminSession(HttpSession session) {
        return session != null && session.getAttribute("usuario") != null
                && session.getAttribute("admin") != null;
    }

    private static boolean hasValidDiagnosticKey(HttpServletRequest request) {
        String supplied = request.getHeader("X-SQLite-Diagnostic-Key");
        if (supplied == null || supplied.isEmpty()) return false;
        try {
            String configured = SystemUtil.getVar(DIAGNOSTIC_KEY);
            return configured != null && !configured.trim().isEmpty()
                    && MessageDigest.isEqual(configured.trim().getBytes("UTF-8"),
                            supplied.getBytes("UTF-8"));
        } catch (Exception e) {
            request.getServletContext().log(
                    "SQLite diagnostic key is not configured in Tomcat server.xml", e);
            return false;
        }
    }

    private static void runDiagnostic(PrintWriter out) throws SQLException, IOException {
        // Resolve the exact same data root used by ServletContextListener, without
        // consulting SqlitePersistence (which is unavailable after startup failure).
        String configuredPath = SystemUtil.getVar(SystemUtil.PATH);
        if (configuredPath == null || configuredPath.trim().isEmpty()) {
            throw new IOException("Tomcat path environment entry is empty");
        }
        File root = new File(configuredPath).getCanonicalFile();
        File database = new File(root, "asistente.db").getCanonicalFile();
        if (!database.toPath().startsWith(root.toPath())) {
            throw new IOException("Configured database path is invalid");
        }
        if (!database.isFile() || !database.canRead()) {
            throw new SQLException("Configured Asistente database is missing or unreadable");
        }

        out.println("SOKKER ASISTENTE - SQLITE READ-ONLY DIAGNOSTIC");
        out.println("Generated: " + new java.util.Date());
        out.println("Database: " + database.getName());
        out.println("Size: " + database.length() + " bytes");
        out.println("Engine: Xerial SQLite JDBC (same driver as the application)");
        out.println("Mode: READ ONLY; PRAGMA query_only=ON");
        out.println("Database root resolved from Tomcat conf/server.xml path entry.");
        out.println("No DDL, DML, migrations, repairs, VACUUM or REINDEX are executed.");
        out.println();

        SQLiteConfig config = new SQLiteConfig();
        config.setReadOnly(true);
        Properties properties = config.toProperties();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + database.getAbsolutePath(), properties);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA query_only=ON");
            statement.execute("PRAGMA busy_timeout=10000");
            connection.setAutoCommit(false);
            appendQuery(out, statement, "SQLITE VERSION",
                    "SELECT sqlite_version() AS sqlite_version");
            appendQuery(out, statement, "APPLICATION SCHEMA VERSION",
                    "SELECT version FROM schema_version");
            appendQuery(out, statement, "SCHEMA IDENTITY",
                    "SELECT schema_id FROM schema_identity");
            appendQuery(out, statement, "RELEVANT TABLES, INDEXES AND TRIGGERS",
                    "SELECT type,name,tbl_name,sql FROM sqlite_master "
                    + "WHERE type IN ('table','index','trigger') AND "
                    + "(name LIKE '%team_player%' OR name LIKE '%player_group%' "
                    + "OR tbl_name LIKE '%team_player%' OR tbl_name LIKE '%player_group%' "
                    + "OR name IN ('schema_version','schema_identity')) ORDER BY type,name");
            appendQuery(out, statement, "PRAGMA quick_check", "PRAGMA quick_check");
            appendQuery(out, statement, "PRAGMA integrity_check", "PRAGMA integrity_check");
            appendQuery(out, statement, "PRAGMA foreign_key_check", "PRAGMA foreign_key_check");
        }
        out.println("=== END ===");
        out.flush();
    }

    private static void appendQuery(PrintWriter out, Statement statement, String label, String sql) {
        out.println("=== " + label + " ===");
        try (ResultSet result = statement.executeQuery(sql)) {
            int columns = result.getMetaData().getColumnCount();
            boolean rows = false;
            while (result.next()) {
                rows = true;
                for (int i = 1; i <= columns; i++) {
                    if (i > 1) out.print(" | ");
                    String value = result.getString(i);
                    out.print(value == null ? "<NULL>" : value.replace('\r', ' ').replace('\n', ' '));
                }
                out.println();
            }
            if (!rows) out.println("<no rows>");
        } catch (SQLException e) {
            out.println("ERROR: " + safeMessage(e));
        }
        out.println();
    }

    private static String safeMessage(Exception error) {
        String message = error.getMessage();
        return message == null ? error.getClass().getSimpleName()
                : message.replace('\r', ' ').replace('\n', ' ');
    }
}
