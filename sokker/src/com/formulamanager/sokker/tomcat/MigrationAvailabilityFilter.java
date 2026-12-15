package com.formulamanager.sokker.tomcat;

import java.io.IOException;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.annotation.WebFilter;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.persistence.SqlitePersistence;

/**
 * Keeps the whole application unavailable until both SQLite databases report
 * a completed migration. Only the migration screen and its status/start requests
 * are reachable before that point.
 */
@WebFilter(urlPatterns = {"/*"})
public class MigrationAvailabilityFilter implements Filter {

    private static final String MIGRATION_PATH = "/admin/migracion-sqlite";

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        // No initialization required.
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        String path = httpRequest.getRequestURI().substring(httpRequest.getContextPath().length());
        if (MIGRATION_PATH.equals(path)) {
            chain.doFilter(request, response);
            return;
        }

        if (SqlitePersistence.isMigrationCompleted()) {
            chain.doFilter(request, response);
            return;
        }

        httpResponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        httpResponse.setContentType("text/html;charset=UTF-8");
        httpResponse.setCharacterEncoding("UTF-8");
        httpResponse.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        httpResponse.setHeader("Retry-After", "30");
        httpResponse.getWriter().write(
                "<!DOCTYPE html>"
                + "<html lang='es'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Sokker Asistente - Migración necesaria</title>"
                + "<style>"
                + "body{font-family:Arial,sans-serif;margin:0;min-height:100vh;display:flex;"
                + "align-items:center;justify-content:center;background:#f5f6f8;color:#252a31}"
                + "main{max-width:560px;margin:24px;padding:32px;text-align:center;background:#fff;"
                + "border-radius:10px;box-shadow:0 2px 14px rgba(0,0,0,.08)}"
                + "h1{font-size:24px;margin:0 0 16px}p{font-size:16px;line-height:1.55;margin:0 0 14px}"
                + "a{display:inline-block;margin-top:8px;padding:11px 18px;background:#2463a6;color:#fff;"
                + "text-decoration:none;border-radius:5px}a:hover{background:#194d85}"
                + "</style></head><body><main><h1>Aplicación todavía no disponible</h1>"
                + "<p>Antes de utilizar Sokker Asistente es necesario completar la migración de los datos "
                + "a la nueva base de datos SQLite.</p>"
                + "<p>No se ha iniciado la migración o no se ha podido verificar que haya terminado "
                + "correctamente. Por seguridad, el acceso a la aplicación permanece bloqueado.</p>"
                + "<a href='" + httpRequest.getContextPath() + MIGRATION_PATH
                + "'>Ir a la página de migración</a>"
                + "</main></body></html>");
    }

    @Override
    public void destroy() {
        // No resources to release.
    }
}
