import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import com.formulamanager.sokker.auxiliares.SERVLET_ASISTENTE;
import com.formulamanager.sokker.auxiliares.SystemUtil;

/**
 * Regression coverage for exception aggregation, scope accumulation and legacy-log preservation.
 */
public class ExceptionLogHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sokker-exception-log-");
        try {
            Path tomcat = root.resolve("tomcat");
            Path webRoot = tomcat.resolve("webapps/ROOT");
            Path data = tomcat.resolve("data");
            Files.createDirectories(webRoot);
            Files.createDirectories(data);
            Files.createDirectories(tomcat.resolve("conf"));
            String serverXml = "<Server><GlobalNamingResources><Environment name=\"path\" value=\""
                    + data.toString().replace("&", "&amp;").replace("\"", "&quot;")
                    + "/\" type=\"java.lang.String\" /></GlobalNamingResources></Server>";
            Files.write(tomcat.resolve("conf/server.xml"), serverXml.getBytes(StandardCharsets.UTF_8));
            SystemUtil.REAL_PATH = webRoot.toString() + File.separator;

            Path log = tomcat.resolve("asistente-logs/__EXCEPTIONS.log");
            Files.createDirectories(log.getParent());
            String legacy = "26/12/26 10:00\tTID=10\n"
                    + "java.lang.IllegalStateException: legacy failure\n"
                    + "\tat example.Legacy.fail(Legacy.java:4)\n";
            Files.write(log, legacy.getBytes(StandardCharsets.UTF_8));

            IllegalArgumentException firstRoot = new IllegalArgumentException("same failure");
            firstRoot.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("example.Sample", "fail", "Sample.java", 42)
            });
            RuntimeException firstWrapper = new RuntimeException("first wrapper", firstRoot);
            firstWrapper.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("example.Endpoint", "invoke", "Endpoint.java", 10)
            });
            IllegalArgumentException secondRoot = new IllegalArgumentException("same failure");
            secondRoot.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("example.Sample", "fail", "Sample.java", 42)
            });
            IllegalStateException secondWrapper = new IllegalStateException("second wrapper", secondRoot);
            secondWrapper.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("example.Endpoint", "dispatch", "Endpoint.java", 20)
            });
            SERVLET_ASISTENTE.log_exception("TID=123", firstWrapper);
            SERVLET_ASISTENTE.log_exception("PID=456", secondWrapper);

            String result = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
            require(result.contains("Occurrences: 2"), "Equivalent exceptions were not aggregated");
            require(result.contains("Scope: MIXED"), "Mixed team/player scope was not retained");
            require(result.contains("TIDs: 123"), "Team ID was lost");
            require(result.contains("PIDs: 456"), "Player ID was lost");
            require(result.contains("legacy failure"), "Legacy exception entry was not preserved");

            IllegalArgumentException differentLine = new IllegalArgumentException("same failure");
            differentLine.setStackTrace(new StackTraceElement[] {
                    new StackTraceElement("example.Sample", "fail", "Sample.java", 43)
            });
            SERVLET_ASISTENTE.log_exception("TID=123", differentLine);
            result = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
            require(count(result, "[[EXCEPTION_GROUP]]") == 3,
                    "Exceptions from different source lines were incorrectly merged");

            System.out.println("ExceptionLogHarness OK");
        } finally {
            deleteRecursively(root);
        }
    }

    private static int count(String value, String token) {
        int count = 0;
        int offset = 0;
        while ((offset = value.indexOf(token, offset)) >= 0) {
            count++;
            offset += token.length();
        }
        return count;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void deleteRecursively(Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (Stream<Path> paths = Files.walk(path)) {
            paths.sorted(Comparator.reverseOrder()).forEach(item -> item.toFile().delete());
        }
    }
}
