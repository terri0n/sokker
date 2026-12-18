package com.formulamanager.sokker.tomcat;

import java.io.IOException;
import java.io.PrintWriter;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletResponse;

import com.formulamanager.sokker.persistence.SqlitePersistence;

/**
 * Keeps requests away from persistence-backed application code until SQLite
 * migrations, repairs and activation have completed successfully.
 */
public final class SqliteStartupFilter implements Filter {
    private ServletContext servletContext;
    private static final String STARTUP_ERROR_ATTRIBUTE =
            ServletContextListener.class.getName() + ".startupError";

    @Override
    public void init(FilterConfig filterConfig) throws ServletException {
        servletContext = filterConfig.getServletContext();
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (SqlitePersistence.isInitialized()) {
            chain.doFilter(request, response);
            return;
        }

        HttpServletResponse httpResponse = (HttpServletResponse) response;
        boolean failed = servletContext.getAttribute(STARTUP_ERROR_ATTRIBUTE) != null;
        httpResponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        httpResponse.setHeader("Retry-After", "5");
        httpResponse.setContentType("text/html; charset=UTF-8");
        PrintWriter out = httpResponse.getWriter();
        out.println("<!doctype html>");
        out.println("<html><head><meta charset=\"UTF-8\">");
        if (!failed) out.println("<meta http-equiv=\"refresh\" content=\"5\">");
        out.println("<title>Sokker Asistente</title></head><body>");
        if (failed) {
            out.println("<h2>No se pudo iniciar Sokker Asistente</h2>");
            out.println("<p>La inicialización de la base de datos ha fallado. Consulta el log de Tomcat.</p>");
        } else {
            out.println("<h2>Iniciando Sokker Asistente...</h2>");
            out.println("<p>La base de datos se está preparando. Esta página se actualizará automáticamente.</p>");
        }
        out.println("</body></html>");
        out.flush();
    }

    @Override
    public void destroy() {
    }
}
