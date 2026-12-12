package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

/** Verifies atomic increments, daily decay, and administrative clearing. */
public final class LoginIpPenaltyHarness {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("sokker-ip-penalty-").toFile();
        SqliteDatabase database = new SqliteDatabase(new File(dir, "asistente.db"), true);
        database.initialize();
        LoginIpPenaltyDAO dao = new LoginIpPenaltyDAO(database);
        java.util.Properties oldCounters = new java.util.Properties();
        oldCounters.setProperty("198.51.100.1", "7");
        oldCounters.setProperty("198.51.100.2", "0");
        Path legacyFile = new File(dir, "IPs.properties").toPath();
        try (java.io.OutputStream output = Files.newOutputStream(legacyFile)) {
            oldCounters.store(output, null);
        }
        byte[] legacyBefore = Files.readAllBytes(legacyFile);
        dao.migrateLegacy(dir);
        require(dao.get("198.51.100.1") == 7 && dao.get("198.51.100.2") == 0,
                "Legacy IP counters must be imported into the relational table");
        dao.increment("198.51.100.1", 2);
        dao.migrateLegacy(legacy);
        require(dao.get("198.51.100.1") == 9,
                "Re-running the importer must not overwrite live counters");
        require(java.util.Arrays.equals(legacyBefore, Files.readAllBytes(legacyFile)),
                "Legacy IP source document must remain unchanged after import and live updates");

        dao.clear();

        require(dao.get("192.0.2.10") == 0, "Unknown IP must start at zero");
        require(dao.increment("192.0.2.10", 1) == 1, "Login failure increment must be one");
        require(dao.increment("192.0.2.10", 4) == 5, "SETE/other failure increment must be four");
        require(dao.get("192.0.2.10") == 5, "Counter must persist across DAO reads");
        require(dao.decrementAll() == 1 && dao.get("192.0.2.10") == 4,
                "Daily decay must subtract exactly one");
        require(dao.decrementAll() == 1 && dao.get("192.0.2.10") == 3,
                "Repeated daily decay must remain linear");
        dao.increment("192.0.2.11", 1);
        require(dao.decrementAll() == 2, "Decay must remove entries reaching zero");
        require(dao.get("192.0.2.11") == 0, "Zero counters must be deleted");
        dao.clear();
        require(dao.get("192.0.2.10") == 0, "Administrative clear must remove all counters");
        boolean rejected = false;
        try { dao.increment(" ", 1); } catch (IllegalArgumentException expected) { rejected = true; }
        require(rejected, "Blank IP addresses must be rejected");
        System.out.println("Login IP penalty harness passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
