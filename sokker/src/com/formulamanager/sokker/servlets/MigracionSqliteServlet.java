package com.formulamanager.sokker.servlets;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.Properties;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.UserDAO;

/**
 * Explicit, administrator-authenticated entry point for the legacy properties
 * migration. POST starts the work asynchronously; GET reports its status.
 */
@WebServlet("/admin/migracion-sqlite")
public class MigracionSqliteServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private static final String SESSION_AUTHORIZED = "sqliteMigrationAuthorized";
    private static final Object LOCK = new Object();

    private static volatile String status = "NOT_STARTED";
    private static volatile String error;

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        response.setContentType("text/plain;charset=UTF-8");

        if (!authenticateConfiguredAdmin(request)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Credenciales de administrador incorrectas");
            return;
        }
        request.getSession(true).setAttribute(SESSION_AUTHORIZED, Boolean.TRUE);

        if (!SqlitePersistence.isConfigured()) {
            response.sendError(HttpServletResponse.SC_SERVICE_UNAVAILABLE,
                    "Los esquemas SQLite todavía no están inicializados");
            return;
        }
        if (SqlitePersistence.isMigrationCompleted()) {
            status = "COMPLETED";
            error = null;
            response.setStatus(HttpServletResponse.SC_OK);
            response.getWriter().write(status);
            return;
        }

        synchronized (LOCK) {
            if (SqlitePersistence.isMigrationCompleted()) {
                status = "COMPLETED";
                error = null;
                response.setStatus(HttpServletResponse.SC_OK);
                response.getWriter().write(status);
                return;
            }
            if ("RUNNING".equals(status)) {
                response.setStatus(HttpServletResponse.SC_ACCEPTED);
                response.getWriter().write(status);
                return;
            }

            status = "RUNNING";
            error = null;
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        SqlitePersistence.migrateLegacy();
                        status = "COMPLETED";
                    } catch (Exception e) {
                        error = e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
                        status = "FAILED";
                        e.printStackTrace();
                    }
                }
            }, "sqlite-legacy-migration");
            worker.setDaemon(true);
            worker.start();
        }

        response.setStatus(HttpServletResponse.SC_ACCEPTED);
        response.getWriter().write("RUNNING");
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        if (session == null || !Boolean.TRUE.equals(session.getAttribute(SESSION_AUTHORIZED))) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }

        response.setContentType("text/plain;charset=UTF-8");
        if (SqlitePersistence.isMigrationCompleted()) {
            response.getWriter().write("COMPLETED");
        } else {
            response.getWriter().write(status);
            if (error != null) {
                response.getWriter().write("\n" + error);
            }
        }
    }

    private boolean authenticateConfiguredAdmin(HttpServletRequest request) throws IOException {
        String login = request.getParameter("alogin");
        String password = request.getParameter("apassword");
        if (login == null || password == null || password.isEmpty()) return false;

        String configuredAdmin = SystemUtil.getVar(SystemUtil.LOGIN);
        if (configuredAdmin == null || !configuredAdmin.equalsIgnoreCase(login)) return false;

        String serializedUser = null;

        // A previous interrupted migration may already have normalized the
        // administrator account and retired its source file.
        File databaseFile = SqlitePersistence.getAsistenteDatabaseFile();
        if (databaseFile != null && databaseFile.isFile()) {
            try {
                UserDAO.UserRecord record = new UserDAO(new SqliteDatabase(databaseFile, true)).load(configuredAdmin);
                if (record != null) serializedUser = record.getSerialized();
            } catch (Exception ignored) {
                // Fall back to the original account file if the DB has no usable user record yet.
            }
        }

        if (serializedUser == null) {
            File accountFile = new File(SystemUtil.getVar(SystemUtil.PATH),
                    "_" + configuredAdmin.toLowerCase(Locale.ROOT) + ".properties");
            if (!accountFile.isFile()) return false;

            Properties account = new Properties();
            try (FileInputStream input = new FileInputStream(accountFile)) {
                account.load(input);
            }
            serializedUser = account.getProperty("usuario");
        }

        if (serializedUser == null) return false;
        String[] fields = serializedUser.split(",", -1);
        return fields.length > 1 && Util.getMD5(password).equals(fields[1]);
    }
}
