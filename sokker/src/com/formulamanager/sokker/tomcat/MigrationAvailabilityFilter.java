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

import com.formulamanager.sokker.servlets.MigracionSqliteServlet;

/**
 * Temporarily blocks only the /asistente entry point while the legacy data
 * migration is running. Other application areas and the administration endpoint
 * remain available.
 */
@WebFilter(urlPatterns = {"/asistente", "/asistente/*"})
public class MigrationAvailabilityFilter implements Filter {

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        // No initialization required.
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        HttpServletResponse httpResponse = (HttpServletResponse) response;

        if (!MigracionSqliteServlet.isMigrationRunning()) {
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
                + "<title>Migration in progress</title>"
                + "<style>"
                + "body{font-family:Arial,sans-serif;margin:0;min-height:100vh;display:flex;"
                + "align-items:center;justify-content:center;background:#f5f6f8;color:#252a31}"
                + "main{max-width:520px;margin:24px;padding:32px;text-align:center;background:#fff;"
                + "border-radius:10px;box-shadow:0 2px 14px rgba(0,0,0,.08)}"
                + "h1{font-size:24px;margin:0 0 16px}p{font-size:16px;line-height:1.5;margin:0}"
                + "</style></head><body><main><h1>Migration in progress</h1>"
                + "<p>Sorry for the inconvenience.</p>"
                + "</main></body></html>");
    }

    @Override
    public void destroy() {
        // No resources to release.
    }
}
