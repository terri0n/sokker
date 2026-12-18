import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.File;

import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.bo.JugadorBO;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.auxiliares.ApplicationTaskManager;

import javax.servlet.ServletContext;
import javax.servlet.ServletContextEvent;

import com.formulamanager.sokker.tomcat.ServletContextListener;

public class ServletContextLifecycleHarness {
    public static void main(String[] args) throws Exception {
        Path tomcat = Files.createTempDirectory("sqlite-servlet-lifecycle-");
        Path webapp = tomcat.resolve("webapps/sokker");
        Path data = tomcat.resolve("data");
        Path home = tomcat.resolve("home");
        Files.createDirectories(webapp);
        Files.createDirectories(data);
        Files.createDirectories(home.resolve("factorx"));
        Files.createDirectories(tomcat.resolve("conf"));
        String dataPath = data.toAbsolutePath().toString() + File.separator;
        String serverXml = "<Server><GlobalNamingResources><Environment name='path' value='"
                + dataPath.replace("&", "&amp;").replace("'", "&apos;")
                + "' type='java.lang.String'/></GlobalNamingResources></Server>";
        Files.write(tomcat.resolve("conf/server.xml"), serverXml.getBytes(StandardCharsets.UTF_8));
        SystemUtil.REAL_PATH = webapp.toAbsolutePath().toString() + File.separator;
        JugadorBO.PATH_BASE = home.toAbsolutePath().toString() + File.separator;
        com.formulamanager.sokker.bo.FactorxJugadorBO.PATH_BASE = home.toAbsolutePath().toString() + File.separator;

        // Prepare only disposable databases so the listener can complete its
        // asynchronous configure path without touching any user or production data.
        SqlitePersistence.initialize(data.toFile(), home.resolve("factorx").toFile());
        SqlitePersistence.shutdown();

        Set<Thread> before = new HashSet<Thread>(Thread.getAllStackTraces().keySet());
        ServletContext context = (ServletContext) Proxy.newProxyInstance(
                ServletContextLifecycleHarness.class.getClassLoader(),
                new Class<?>[] { ServletContext.class },
                new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] methodArgs) {
                        if ("getRealPath".equals(method.getName())) {
                            return webapp.toAbsolutePath().toString() + File.separator;
                        }
                        Class<?> type = method.getReturnType();
                        if (type == boolean.class) return Boolean.FALSE;
                        if (type == int.class) return Integer.valueOf(0);
                        if (type == long.class) return Long.valueOf(0L);
                        return null;
                    }
                });

        ServletContextListener listener = new ServletContextListener();
        ServletContextEvent event = new ServletContextEvent(context);
        Thread worker = null;
        try {
            listener.contextInitialized(event);
            long deadline = System.currentTimeMillis() + 10000L;
            while (!SqlitePersistence.isInitialized() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25L);
            }
            if (!SqlitePersistence.isInitialized()) {
                throw new AssertionError("SQLite startup worker must initialize the disposable databases");
            }
            worker = findNewNonDaemonThread(before);
            if (worker == null) {
                throw new AssertionError("ServletContextListener must start a background worker");
            }

            final CountDownLatch taskStarted = new CountDownLatch(1);
            final AtomicBoolean taskInterrupted = new AtomicBoolean(false);
            require(ApplicationTaskManager.submit(new Runnable() {
                @Override
                public void run() {
                    taskStarted.countDown();
                    try {
                        new CountDownLatch(1).await();
                    } catch (InterruptedException e) {
                        taskInterrupted.set(true);
                        Thread.currentThread().interrupt();
                    }
                }
            }), "The application task manager must accept work while the context is active");
            require(taskStarted.await(5L, TimeUnit.SECONDS), "Managed background task did not start");

            listener.contextDestroyed(event);
            require(taskInterrupted.get(), "Context shutdown must interrupt active background tasks");
            require(!ApplicationTaskManager.submit(new Runnable() {
                @Override
                public void run() {
                }
            }), "The application task manager must reject work after context shutdown");
            assertSqliteDriverRegistered(false);

            // Driver deregistration must not prevent a later startup in the same classloader.
            try (Connection ignored = new SqliteDatabase(data.resolve("driver-reload.db").toFile()).openConnection()) {
                // Opening the disposable database forces idempotent driver registration.
            }
            assertSqliteDriverRegistered(true);
            SqliteDatabase.deregisterDriver();

            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (!before.contains(thread) && thread.isAlive() && !thread.isDaemon()) {
                    thread.join(1000L);
                    if (thread.isAlive()) {
                        throw new AssertionError("ServletContextListener workers must stop when the web context is destroyed");
                    }
                }
            }
        } finally {
            stopNewNonDaemonThreads(before);
        }
    }

    private static void assertSqliteDriverRegistered(boolean expected) throws Exception {
        boolean registered = false;
        java.util.Enumeration<Driver> drivers = DriverManager.getDrivers();
        while (drivers.hasMoreElements()) {
            if ("org.sqlite.JDBC".equals(drivers.nextElement().getClass().getName())) {
                registered = true;
                break;
            }
        }
        if (registered != expected) {
            throw new AssertionError("Unexpected SQLite JDBC driver registration state: " + registered);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static Thread findNewNonDaemonThread(Set<Thread> before) throws InterruptedException {
        for (int attempt = 0; attempt < 20; attempt++) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (!before.contains(thread) && thread.isAlive() && !thread.isDaemon()) {
                    return thread;
                }
            }
            Thread.sleep(25L);
        }
        return null;
    }

    private static void stopNewNonDaemonThreads(Set<Thread> before) throws InterruptedException {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (!before.contains(thread) && thread.isAlive() && !thread.isDaemon()) {
                thread.interrupt();
                thread.join(1000L);
            }
        }
    }
}
