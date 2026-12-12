package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.util.Set;
import java.util.Collections;

/** Verifies failed transfer lookups remain retryable across DAO instances. */
public final class TransferLookupRetryHarness {
    public static void main(String[] args) throws Exception {
        File dir = Files.createTempDirectory("sokker-transfer-retry-").toFile();
        SqliteDatabase database = new SqliteDatabase(new File(dir, "asistente.db"), true);
        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        require(dao.loadPendingTransferLookups(5588).isEmpty(), "New database must have no pending lookups");
        dao.markTransferLookupPending(5588, 40426869, "temporary HTTP 503");
        Set<Integer> pending = dao.loadPendingTransferLookups(5588);
        require(pending.size() == 1 && pending.contains(Integer.valueOf(40426869)),
                "A failed lookup must be persisted for the next roster refresh");
        dao.markTransferLookupPending(5588, 40426869, "temporary timeout");
        require(dao.loadPendingTransferLookups(5588).contains(Integer.valueOf(40426869)),
                "Updating the failure must not duplicate or lose the pending PID");
        dao.clearTransferLookupPending(5588, 40426869);
        require(dao.loadPendingTransferLookups(5588).isEmpty(),
                "A successful retry must clear the pending marker");

        dao.markTransferLookupPending(5588, 40426869, "retry after archive");
        dao.save(5588, "PLAYER_HISTORY", 0, Collections.singletonMap(Integer.valueOf(40426869), "legacy"));
        dao.save(5588, "PLAYER", 0, Collections.<Integer, String>emptyMap());
        require(dao.loadPendingTransferLookups(5588).contains(Integer.valueOf(40426869)),
                "Archiving a player must not discard a retry while its history record remains");
        dao.save(5588, "PLAYER_HISTORY", 0, Collections.<Integer, String>emptyMap());
        dao.save(5588, "PLAYER", 0, Collections.<Integer, String>emptyMap());
        require(dao.loadPendingTransferLookups(5588).isEmpty(),
                "Removing the player from current and history must clean up its pending lookup");
        System.out.println("Transfer lookup retry harness passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
