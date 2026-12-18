package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.util.Collections;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/** Verifies normalized scout relationships without legacy-file import. */
public final class UserScoutHarness {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("sokker-user-scout-").toFile();
        SqliteDatabase database = new SqliteDatabase(new File(dir, "asistente.db"), true);
        database.initialize();
        UserDAO users = new UserDAO(database);
        UserScoutDAO scouts = new UserScoutDAO(database);
        createAccount(database, "owner");
        createAccount(database, "scout");
        createAccount(database, "scout2");
        createAccount(database, "never");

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
                "The NTDB map view must be reconstructed from normalized relationships");
        allScouts.put("owner", "scout2");
        scouts.replaceAll(allScouts);
        require("scout2".equals(scouts.loadOutgoing("owner")),
                "Replacing the scout map must atomically replace normalized outgoing relationships");

        scouts.replaceOutgoing("owner", "");
        require("".equals(scouts.loadOutgoing("owner")),
                "An explicitly cleared scout list must remain configured and empty");
        scouts.deleteReferences("scout");
        require(scouts.loadOwners("scout").isEmpty(),
                "Deleting a scout account must remove incoming relationships");
        require("".equals(scouts.loadOutgoing("owner")),
                "Removing an incoming edge must not delete the owner's configured list");
        users.delete("owner");
        require(scouts.loadOutgoing("owner") == null,
                "Deleting an owner account must remove its configured-list marker");
        System.out.println("User scout harness passed");
    }

    private static void createAccount(SqliteDatabase database, String login) throws Exception {
        try (Connection connection = database.openConnection()) {
            try (PreparedStatement user = connection.prepareStatement(
                    "INSERT INTO app_user(login,user_type) VALUES(?,'ACCOUNT')")) {
                user.setString(1, login);
                user.executeUpdate();
            }
            long userId;
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("SELECT last_insert_rowid()")) {
                if (!result.next()) throw new AssertionError("Could not create account " + login);
                userId = result.getLong(1);
            }
            try (PreparedStatement account = connection.prepareStatement(
                    "INSERT INTO app_user_account(user_id,field_count,sentinel_present) VALUES(?,?,?)")) {
                account.setLong(1, userId);
                account.setInt(2, 0);
                account.setInt(3, 0);
                account.executeUpdate();
            }
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
