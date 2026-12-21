package com.formulamanager.sokker.tomcat;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;
import java.util.ResourceBundle;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletContext;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

import com.formulamanager.sokker.persistence.SqlitePersistence;

/**
 * Keeps requests away from persistence-backed application code until SQLite
 * migrations, repairs and activation have completed successfully.
 */
public final class SqliteStartupFilter implements Filter {
    private static final String RESOURCE_BUNDLE =
            "com.formulamanager.sokker.idiomas.ApplicationResources";
    private static final String SESSION_LOCALE_ATTRIBUTE =
            "javax.servlet.jsp.jstl.fmt.locale.session";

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
        HttpServletRequest httpRequest = (HttpServletRequest) request;
        String requestPath = httpRequest.getRequestURI().substring(httpRequest.getContextPath().length());
        // The protected diagnostic endpoint must remain reachable when SQLite
        // startup/migration fails; the servlet enforces administrator access
        // and opens the configured database read-only.
        if ("/admin/sqlite-diagnostic".equals(requestPath)
                || SqlitePersistence.isInitialized()) {
            chain.doFilter(request, response);
            return;
        }

        HttpServletResponse httpResponse = (HttpServletResponse) response;
        boolean failed = servletContext.getAttribute(STARTUP_ERROR_ATTRIBUTE) != null;
        ResourceBundle messages = getMessages((HttpServletRequest) request);
        httpResponse.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
        httpResponse.setHeader("Retry-After", "5");
        httpResponse.setContentType("text/html; charset=UTF-8");
        PrintWriter out = httpResponse.getWriter();
        out.println("<!doctype html>");
        out.println("<html lang=\"" + messages.getLocale().getLanguage() + "\"><head><meta charset=\"UTF-8\">");
        if (!failed) out.println("<meta http-equiv=\"refresh\" content=\"5\">");
        out.println("<title>Sokker Asistente</title></head><body>");
        if (failed) {
            out.println("<h2>" + messages.getString("startup.failed") + "</h2>");
            out.println("<p>" + messages.getString("startup.failed.details") + "</p>");
        } else {
            out.println("<h2>" + messages.getString("startup.title") + "</h2>");
            out.println("<p>" + messages.getString("startup.wait") + "</p>");
        }
        out.println("</body></html>");
        out.flush();
    }

    private ResourceBundle getMessages(HttpServletRequest request) {
        Locale locale = request.getLocale();
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object sessionLocale = session.getAttribute(SESSION_LOCALE_ATTRIBUTE);
            if (sessionLocale instanceof Locale) {
                locale = (Locale) sessionLocale;
            }
        }

        String language = locale == null ? "en" : locale.getLanguage();
        if (!"es".equals(language) && !"en".equals(language) && !"fr".equals(language)
                && !"it".equals(language) && !"sk".equals(language)) {
            language = "en";
        }
        return ResourceBundle.getBundle(RESOURCE_BUNDLE, new Locale(language),
                servletContext.getClassLoader());
    }

    @Override
    public void destroy() {
    }
}
