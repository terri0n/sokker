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
 * Administrator-only migration screen. The POST starts the migration in a
 * background thread; authenticated GET requests return its current phase.
 */
@WebServlet("/admin/migracion-sqlite")
public class MigracionSqliteServlet extends HttpServlet {
    private static final long serialVersionUID = 1L;
    private static final String SESSION_AUTHORIZED = "sqliteMigrationAuthorized";
    private static final Object LOCK = new Object();

    private static volatile String status = "NOT_STARTED";
    private static volatile String phase = "Esperando a que se inicie la migración";
    private static volatile String error;

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        response.setContentType("text/plain;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");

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

        synchronized (LOCK) {
            if (SqlitePersistence.isMigrationCompleted()) {
                status = "COMPLETED";
                phase = "Migración completada correctamente";
                error = null;
                response.getWriter().write(status);
                return;
            }
            if ("RUNNING".equals(status)) {
                response.setStatus(HttpServletResponse.SC_ACCEPTED);
                response.getWriter().write(status);
                return;
            }

            status = "RUNNING";
            phase = "Preparando la migración";
            error = null;
            Thread worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        SqlitePersistence.migrateLegacy(new SqlitePersistence.MigrationProgressListener() {
                            @Override
                            public void onPhase(String currentPhase) {
                                phase = currentPhase;
                                System.out.println("[Migración SQLite] " + currentPhase);
                            }
                        });
                        phase = "Migración completada correctamente";
                        status = "COMPLETED";
                    } catch (Exception e) {
                        error = describeFailure(e);
                        phase = "La migración ha fallado";
                        status = "FAILED";
                        System.err.println("[Migración SQLite] " + error);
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
        response.setHeader("Cache-Control", "no-store");
        // Create the session when the login page is first opened. This ensures
        // the browser receives its session cookie before the subsequent POST
        // and status-polling requests.
        HttpSession session = request.getSession(true);
        boolean authorized = Boolean.TRUE.equals(session.getAttribute(SESSION_AUTHORIZED));

        if (!authorized) {
            if ("XMLHttpRequest".equals(request.getHeader("X-Requested-With"))) {
                response.sendError(HttpServletResponse.SC_UNAUTHORIZED,
                        "La sesión de migración no está autorizada. Vuelve a cargar la página e inicia sesión.");
                return;
            }
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write(renderLoginPage());
            return;
        }

        response.setContentType("text/plain;charset=UTF-8");
        // A worker failure always takes precedence over the in-memory activation
        // flag; otherwise a stale flag could mask the actual migration error.
        if ("FAILED".equals(status)) {
            response.getWriter().write("FAILED\n" + phase);
            if (error != null) response.getWriter().write("\n" + error);
            return;
        }
        if ("RUNNING".equals(status)) {
            response.getWriter().write("RUNNING\n" + phase);
            return;
        }
        if (SqlitePersistence.isMigrationCompleted()) {
            response.getWriter().write("COMPLETED\nMigración completada correctamente");
            return;
        }
        if ("COMPLETED".equals(status)) {
            status = "FAILED";
            phase = "No se puede verificar la migración en las dos bases de datos SQLite";
            error = "Faltan una o ambas bases de datos, sus esquemas o los marcadores de finalización. "
                    + "La aplicación no debe considerarse migrada.";
            response.getWriter().write("FAILED\n" + phase + "\n" + error);
            return;
        }
        response.getWriter().write(status + "\n" + phase);
        if (error != null) response.getWriter().write("\n" + error);
    }

    /**
     * Used by the application availability filter. The status is switched to
     * RUNNING before the background worker is started, avoiding a request gap.
     */
    public static boolean isMigrationRunning() {
        return "RUNNING".equals(status);
    }

    private static String describeFailure(Throwable failure) {
        StringBuilder message = new StringBuilder();
        Throwable current = failure;
        int depth = 0;
        while (current != null && depth++ < 8) {
            if (message.length() > 0) message.append("\nCausa: ");
            message.append(current.getClass().getSimpleName());
            String detail = current.getMessage();
            if (detail != null && !detail.trim().isEmpty()) message.append(": ").append(detail.trim());
            Throwable next = current.getCause();
            if (next == current) break;
            current = next;
        }
        if (message.length() == 0) message.append("Error desconocido durante la migración");
        return message.toString();
    }

    private String renderLoginPage() {
        return "<!DOCTYPE html><html lang='es'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Migración a SQLite</title><style>"
                + "body{font:16px Arial,sans-serif;max-width:680px;margin:40px auto;padding:0 18px;color:#222}"
                + "label{display:block;margin:14px 0 5px}input{box-sizing:border-box;width:100%;padding:10px}"
                + "button{margin-top:18px;padding:10px 18px;cursor:pointer}"
                + "#progress{margin-top:24px;padding:16px;background:#f2f2f2;border-radius:6px;white-space:pre-wrap}"
                + "</style></head><body><h1>Migración a SQLite</h1>"
                + "<p>La migración se ejecuta únicamente al solicitarla. No cierres esta página mientras se realiza.</p>"
                + "<form id='migrationForm'><label>Usuario administrador</label>"
                + "<input name='alogin' autocomplete='username' required>"
                + "<label>Contraseña</label><input name='apassword' type='password' autocomplete='current-password' required>"
                + "<button id='start' type='submit'>Iniciar migración</button></form>"
                + "<div id='progress' role='status'>Esperando a que se inicie la migración</div>"
                + "<script>"
                + "var endpoint=window.location.pathname,box=document.getElementById('progress'),button=document.getElementById('start'),timer=null;"
                + "function show(text){box.textContent=text;}"
                + "function poll(){fetch(endpoint,{cache:'no-store',credentials:'same-origin',headers:{'X-Requested-With':'XMLHttpRequest'}}).then(function(r){"
                + "if(!r.ok)throw new Error('No se pudo consultar el estado ('+r.status+')');return r.text();"
                + "}).then(function(t){show(t.replace(/\\n/g,'\\n'));if(t.indexOf('COMPLETED')===0||t.indexOf('FAILED')===0){"
                + "clearInterval(timer);button.disabled=false;} }).catch(function(e){show(e.message);});}"
                + "document.getElementById('migrationForm').addEventListener('submit',function(e){e.preventDefault();"
                + "button.disabled=true;show('Preparando la migración...');var data=new URLSearchParams(new FormData(this));"
                + "fetch(endpoint,{method:'POST',body:data,credentials:'same-origin'}).then(function(r){"
                + "if(!r.ok)return r.text().then(function(t){throw new Error(t||'Error HTTP '+r.status);});return r.text();"
                + "}).then(function(){poll();if(timer)clearInterval(timer);timer=setInterval(poll,1500);})"
                + ".catch(function(err){show(err.message);button.disabled=false;});});"
                + "</script></body></html>";
    }

    private boolean authenticateConfiguredAdmin(HttpServletRequest request) throws IOException {
        String login = request.getParameter("alogin");
        String password = request.getParameter("apassword");
        if (login == null || password == null || password.isEmpty()) return false;

        String configuredAdmin = SystemUtil.getVar(SystemUtil.LOGIN);
        if (configuredAdmin == null || !configuredAdmin.equalsIgnoreCase(login)) return false;

        if (SqlitePersistence.isMigrationCompleted()) {
            File databaseFile = SqlitePersistence.getAsistenteDatabaseFile();
            if (databaseFile == null || !databaseFile.isFile()) return false;
            try {
                UserDAO.UserRecord record = new UserDAO(new SqliteDatabase(databaseFile, true)).load(configuredAdmin);
                return record != null && record.matchesPasswordHash(Util.getMD5(password));
            } catch (Exception e) {
                // Once activated, a missing/corrupt relational account is an
                // authentication failure; never fall back to the retained source file.
                return false;
            }
        }

        // Before cutover, the source account file is the only authoritative
        // credential store and is needed to authenticate the migration admin.
        File accountFile = new File(SystemUtil.getVar(SystemUtil.PATH),
                "_" + configuredAdmin.toLowerCase(Locale.ROOT) + ".properties");
        if (!accountFile.isFile()) return false;
        Properties account = new Properties();
        try (FileInputStream input = new FileInputStream(accountFile)) {
            account.load(input);
        }
        String serializedUser = account.getProperty("usuario");
        if (serializedUser == null) return false;
        String[] fields = serializedUser.split(",", -1);
        return fields.length > 1 && Util.getMD5(password).equals(fields[1]);
    }
}
