import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.auxiliares.SokkerApiHttp;
import com.gargoylesoftware.htmlunit.Page;
import com.gargoylesoftware.htmlunit.WebClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

public final class ApiTransportHarness {
    private ApiTransportHarness() {
    }

    public static void main(String[] args) throws Exception {
        loginAndJsonRequestsBypassHtmlUnitAndKeepSession();
        invalidCredentialsResponseIsRecognized();
        errorBodiesAreSafeToDisplay();
        System.out.println("API transport harness OK");
    }

    private static void invalidCredentialsResponseIsRecognized() {
        if (!SokkerApiHttp.isInvalidCredentialsResponse(400, "{\\"error\\":1}")) {
            throw new AssertionError("Sokker HTTP 400 error 1 must be treated as rejected credentials");
        }
        if (!SokkerApiHttp.isInvalidCredentialsResponse(401, "{}")) {
            throw new AssertionError("HTTP 401 must be treated as rejected credentials");
        }
        if (SokkerApiHttp.isInvalidCredentialsResponse(400, "{\\"error\\":2}")
                || SokkerApiHttp.isInvalidCredentialsResponse(500, "{\\"error\\":1}")
                || SokkerApiHttp.isInvalidCredentialsResponse(400, null)) {
            throw new AssertionError("Unrelated API errors must not be reported as bad credentials");
        }
    }

    private static void loginAndJsonRequestsBypassHtmlUnitAndKeepSession() throws Exception {
        final String expectedBody = "{\"login\":\"user\",\"password\":\"p\\\"ass\\\\word\",\"remember\":false}";
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/auth/login", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                if (!"POST".equals(exchange.getRequestMethod())
                        || !expectedBody.equals(read(exchange.getRequestBody()))
                        || !Navegador.SOKKER_CLIENT_KEY.equals(exchange.getRequestHeaders().getFirst(Navegador.SOKKER_CLIENT_HEADER))) {
                    respond(exchange, 400, "invalid login request");
                    return;
                }
                exchange.getResponseHeaders().add("Set-Cookie", "PHPSESSID=test-session; Path=/; HttpOnly");
                respond(exchange, 200, "{\"ok\":true}");
            }
        });
        server.createContext("/api/current", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                String cookie = exchange.getRequestHeaders().getFirst("Cookie");
                if (cookie == null || !cookie.contains("PHPSESSID=test-session")
                        || !Navegador.SOKKER_CLIENT_KEY.equals(exchange.getRequestHeaders().getFirst(Navegador.SOKKER_CLIENT_HEADER))) {
                    respond(exchange, 401, "session cookie or client header missing");
                    return;
                }
                respond(exchange, 200, "{\"ok\":true}");
            }
        });
        server.createContext("/api/bad", new HttpHandler() {
            @Override
            public void handle(HttpExchange exchange) throws IOException {
                respond(exchange, 400, "{\"error\":1}");
            }
        });
        server.start();

        WebClient navegador = new WebClient() {
            private static final long serialVersionUID = 1L;
            @Override
            public <P extends Page> P getPage(String url) {
                throw new AssertionError("JSON API requests must not go through HtmlUnit");
            }
        };

        try {
            String base = "http://127.0.0.1:" + server.getAddress().getPort();
            SokkerApiHttp.login(navegador, base + "/api/auth/login", "user", "p\"ass\\word");
            String current = SokkerApiHttp.get(navegador, base + "/api/current");
            if (!"{\"ok\":true}".equals(current)) {
                throw new AssertionError("Unexpected /api/current response: " + current);
            }
            try {
                SokkerApiHttp.get(navegador, base + "/api/bad");
                throw new AssertionError("HTTP 400 must be reported");
            } catch (SokkerApiHttp.HttpStatusException expected) {
                if (expected.getStatusCode() != 400 || !"{\"error\":1}".equals(expected.getResponseBody())) {
                    throw new AssertionError("HTTP status and response body must remain visible");
                }
            }
        } finally {
            navegador.close();
            server.stop(0);
        }
    }

    private static void errorBodiesAreSafeToDisplay() {
        String body = SokkerApiHttp.safeResponseBody(
                "{\"error\":3,\"token\":\"secret-value\",\"password\":\"secret-password\"}", 1500);
        if (body.contains("secret-value") || body.contains("secret-password")
                || !body.contains("\"error\":3") || !body.contains("[redacted]")) {
            throw new AssertionError("Sokker error details must retain diagnostic codes and redact credentials: " + body);
        }
        String longBody = SokkerApiHttp.safeResponseBody(repeat('x', 1600), 1500);
        if (longBody.length() >= 1600 || !longBody.endsWith("[truncated]")) {
            throw new AssertionError("Sokker error body must be bounded before display");
        }
    }

    private static String repeat(char value, int count) {
        StringBuilder result = new StringBuilder(count);
        for (int i = 0; i < count; i++) result.append(value);
        return result.toString();
    }

    private static String read(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[1024];
        int read;
        while ((read = input.read(buffer)) != -1) {
            output.write(buffer, 0, read);
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
