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
 * a completed migration. Only the maintenance logo and migration screen are
 * reachable before that point.
 */
@WebFilter(urlPatterns = {"/*"})
public class MigrationAvailabilityFilter implements Filter {

    private static final String MIGRATION_PATH = "/admin/migracion-sqlite";
    private static final String MAINTENANCE_LOGO_PATH = "/img/sa.webp";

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
        if (MIGRATION_PATH.equals(path) || MAINTENANCE_LOGO_PATH.equals(path)) {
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
                + "<html lang='en'><head><meta charset='UTF-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>Sokker Asistente</title>"
                + "<style>"
                + "body{font-family:Arial,sans-serif;margin:0;min-height:100vh;display:flex;"
                + "align-items:center;justify-content:center;background:#f5f6f8;color:#252a31}"
                + "main{max-width:560px;margin:24px;padding:36px 32px;text-align:center;background:#fff;"
                + "border-radius:10px;box-shadow:0 2px 14px rgba(0,0,0,.08)}"
                + "img{display:block;width:220px;max-width:80%;height:auto;margin:0 auto 30px}"
                + "h1{font-size:24px;margin:0 0 14px}"
                + "p{font-size:16px;line-height:1.55;margin:0}"
                + "</style></head><body><main>"
                + "<img src='" + httpRequest.getContextPath() + "/img/sa.webp' alt='Sokker Asistente'>"
                + "<h1>Page under maintenance</h1>"
                + "<p>Sorry for the inconvenience.</p>"
                + "</main></body></html>");
    }

    @Override
    public void destroy() {
        // No resources to release.
    }
}
