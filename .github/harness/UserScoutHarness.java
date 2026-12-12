package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.util.Properties;

/** Verifies normalized scout relationships and legacy NTDB import behavior. */
public final class UserScoutHarness {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("sokker-user-scout-").toFile();
        SqliteDatabase database = new SqliteDatabase(new File(dir, "asistente.db"), true);
        database.initialize();
        UserDAO users = new UserDAO(database);
        UserScoutDAO scouts = new UserScoutDAO(database);
        Properties extensions = new Properties();
        users.save(new UserDAO.SaveData("owner", null, "owner", "", null,
                Collections.<Integer, String>emptyMap(), extensions));
        users.save(new UserDAO.SaveData("scout", null, "scout", "", null,
                Collections.<Integer, String>emptyMap(), extensions));
        users.save(new UserDAO.SaveData("scout2", null, "scout2", "", null,
                Collections.<Integer, String>emptyMap(), extensions));
        users.save(new UserDAO.SaveData("never", null, "never", "", null,
                Collections.<Integer, String>emptyMap(), extensions));

        require(scouts.loadOutgoing("never") == null,
                "An account without a configured scout list must remain distinguishable");
        scouts.replaceOutgoing("owner", "scout,missing,SCOUT2,scout");
        require("scout,scout2".equals(scouts.loadOutgoing("OWNER")),
                "Scout order, case normalization, duplicate elimination and unknown-login filtering must be preserved");
        require(scouts.loadOwners("SCOUT").size() == 1
                        && "owner".equals(scouts.loadOwners("scout").get(0)),
                "Incoming scout relationships must resolve to their owner accounts");
        java.util.Map<String, String> allScouts = scouts.loadAll();
        require("scout,scout2".equals(allScouts.get("owner")),
                "The legacy NTDB map view must be reconstructed from normalized relationships");
        allScouts.put("owner", "scout2");
        scouts.replaceAll(allScouts);
        require("scout2".equals(scouts.loadOutgoing("owner")),
                "Replacing the NTDB map must atomically replace normalized outgoing relationships");

        scouts.replaceOutgoing("owner", "");
        require("".equals(scouts.loadOutgoing("owner")),
                "An explicitly cleared scout list must remain configured and empty");

        Properties old = new Properties();
        old.setProperty("scout2", "scout,not-an-account");
        old.setProperty("missing-owner", "scout");
        File legacyFile = new File(dir, "NTDB.properties");
        try (java.io.OutputStream output = Files.newOutputStream(legacyFile.toPath())) {
            old.store(output, null);
        }
        byte[] legacyBefore = Files.readAllBytes(legacyFile.toPath());
        scouts.migrateLegacy(dir);
        require("scout".equals(scouts.loadOutgoing("scout2")),
                "Legacy NTDB entries must import only resolved account references");
        scouts.replaceOutgoing("scout2", "");
        scouts.migrateLegacy(legacy);
        require("".equals(scouts.loadOutgoing("scout2")),
                "Legacy scout import must be idempotent and not overwrite live changes");
        require(java.util.Arrays.equals(legacyBefore, Files.readAllBytes(legacyFile.toPath())),
                "Legacy NTDB source must remain unchanged after import and live updates");

        scouts.deleteReferences("scout");
        require(scouts.loadOwners("scout").isEmpty(),
                "Deleting a scout account must remove incoming relationships");
        require("".equals(scouts.loadOutgoing("scout2")),
                "Removing an incoming edge must not delete the owner's configured list");
        users.delete("owner");
        require(scouts.loadOutgoing("owner") == null,
                "Deleting an owner account must remove its configured-list marker");
        System.out.println("User scout harness passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
