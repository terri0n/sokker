package com.formulamanager.sokker.auxiliares;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.util.Cookie;

/**
 * Transporte HTTP directo para la API JSON de Sokker.
 * HtmlUnit conserva la sesión y las cookies para las lecturas HTML/XML heredadas,
 * pero las llamadas JSON evitan su capa HTTP y su identificación de navegador.
 */
public final class SokkerApiHttp {
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private SokkerApiHttp() {
    }

    public static void login(WebClient navegador, String url, String login, String password) throws IOException {
        if (login == null || login.isEmpty()) {
            throw new IOException("Sokker login is empty");
        }
        if (password == null || password.isEmpty()) {
            throw new IOException("Sokker password is empty");
        }
        String body = "{\"login\":\"" + escapeJson(login) + "\",\"password\":\""
                + escapeJson(password) + "\",\"remember\":false}";
        request(navegador, url, "POST", body);
    }

    public static String get(WebClient navegador, String url) throws IOException {
        return request(navegador, url, "GET", null);
    }
    /** Sokker rejects invalid credentials with HTTP 400 and the JSON body {"error":1}. */
    public static boolean isInvalidCredentialsResponse(int statusCode, String responseBody) {
        if (statusCode == 401) return true;
        if (statusCode != 400 || responseBody == null) return false;
        return responseBody.replaceAll("\\s+", "").equals("{\\"error\\":1}");
    }

    /**
     * Keeps remote diagnostics useful without exposing credentials or session material.
     */
    public static String safeResponseBody(String body, int maxLength) {
        String safe = body == null || body.trim().isEmpty() ? "(empty response)" : body;
        safe = safe.replaceAll("(?i)(\\\"(?:password|ipassword|token|authorization|cookie)\\\"\\s*:\\s*)\\\"(?:\\\\.|[^\\\"\\\\])*\\\"", "$1\\\"[redacted]\\\"");
        safe = safe.replaceAll("(?i)(password|ipassword|token|authorization|cookie)(\\s*[:=]\\s*)[^,;\\s}]+", "$1$2[redacted]");
        return safe.length() > maxLength ? safe.substring(0, maxLength) + " [truncated]" : safe;
    }

    private static String request(WebClient navegador, String urlText, String method, String requestBody)
            throws IOException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(urlText);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json, text/plain, */*");
            connection.setRequestProperty("User-Agent", Navegador.USER_AGENT);
            connection.setRequestProperty(Navegador.SOKKER_CLIENT_HEADER, Navegador.SOKKER_CLIENT_KEY);
            connection.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            addCookies(navegador, connection);

            if (requestBody != null) {
                byte[] bytes = requestBody.getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(bytes);
                }
            }

            int status = connection.getResponseCode();
            storeCookies(navegador, url, connection.getHeaderFields());
            String contentType = connection.getContentType();
            String responseBody = readResponse(connection, status);

            if (status < 200 || status >= 300) {
                throw new HttpStatusException(status, contentType, responseBody);
            }
            return responseBody;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void addCookies(WebClient navegador, HttpURLConnection connection) {
        if (navegador == null || navegador.getCookieManager() == null) {
            return;
        }
        Set<Cookie> cookies = navegador.getCookieManager().getCookies();
        if (cookies == null || cookies.isEmpty()) {
            return;
        }
        StringBuilder header = new StringBuilder();
        for (Cookie cookie : cookies) {
            if (header.length() > 0) {
                header.append("; ");
            }
            header.append(cookie.getName()).append('=').append(cookie.getValue());
        }
        connection.setRequestProperty("Cookie", header.toString());
    }

    private static void storeCookies(WebClient navegador, URL url, Map<String, List<String>> headers) {
        if (navegador == null || navegador.getCookieManager() == null || headers == null) {
            return;
        }
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (entry.getKey() == null || !"Set-Cookie".equalsIgnoreCase(entry.getKey())) {
                continue;
            }
            for (String header : entry.getValue()) {
                if (header == null) {
                    continue;
                }
                String first = header.split(";", 2)[0];
                int equals = first.indexOf('=');
                if (equals <= 0) {
                    continue;
                }
                String name = first.substring(0, equals).trim();
                String value = first.substring(equals + 1).trim();
                navegador.getCookieManager().addCookie(new Cookie(url.getHost(), name, value));
            }
        }
    }

    private static String readResponse(HttpURLConnection connection, int status) throws IOException {
        InputStream input = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
        if (input == null) {
            return "";
        }
        try (InputStream stream = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = stream.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String escapeJson(String value) {
        StringBuilder escaped = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
            case '\\': escaped.append("\\\\"); break;
            case '"': escaped.append("\\\""); break;
            case '\b': escaped.append("\\b"); break;
            case '\f': escaped.append("\\f"); break;
            case '\n': escaped.append("\\n"); break;
            case '\r': escaped.append("\\r"); break;
            case '\t': escaped.append("\\t"); break;
            default:
                if (c < 0x20) {
                    String hex = Integer.toHexString(c);
                    escaped.append("\\u");
                    for (int padding = hex.length(); padding < 4; padding++) escaped.append('0');
                    escaped.append(hex);
                } else {
                    escaped.append(c);
                }
            }
        }
        return escaped.toString();
    }

    public static final class HttpStatusException extends IOException {
        private static final long serialVersionUID = 1L;
        private final int statusCode;
        private final String contentType;
        private final String responseBody;

        private HttpStatusException(int statusCode, String contentType, String responseBody) {
            super("Sokker API returned HTTP " + statusCode + ": " + safeResponseBody(responseBody, 1500));
            this.statusCode = statusCode;
            this.contentType = contentType;
            this.responseBody = safeResponseBody(responseBody, 1500);
        }

        public int getStatusCode() { return statusCode; }
        public String getContentType() { return contentType; }
        public String getResponseBody() { return responseBody; }
    }
}
