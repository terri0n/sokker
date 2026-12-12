package com.formulamanager.sokker.dao;

import java.io.File;
import java.sql.Connection;
import java.util.Collections;
import java.util.Map;

import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;

/** Verifies that a transferred player's source boundary survives archival. */
public final class TransferProvenanceHistoryPersistenceHarness {
    public static void main(String[] args) throws Exception {
        File databaseFile = File.createTempFile("sa-transfer-history", ".db");
        databaseFile.deleteOnExit();
        SqliteDatabase database = new SqliteDatabase(databaseFile, true);
        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        int tid = 5661;
        int pid = 40426869;
        Map<Integer, String> current = Collections.singletonMap(Integer.valueOf(pid), "player");
        Map<Integer, Integer> rounds = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(1210));
        Map<Integer, Integer> sellerTids = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(5000));

        dao.save(tid, "PLAYER", 0, current, rounds);
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveWithinTransaction(connection, tid, "PLAYER", 0,
                    Collections.<Integer, String>emptyMap(), rounds, sellerTids, true);
            dao.saveWithinTransaction(connection, tid, "PLAYER_HISTORY", 0, current);
            dao.cleanupTransferProvenanceWithinTransaction(connection, tid);
            connection.commit();
        }
        require(Integer.valueOf(1210).equals(dao.loadTransferRound(tid, pid)),
                "Archiving a player must retain the boundary needed to separate the seller's own weeks");
        require(Integer.valueOf(5000).equals(dao.loadTransferSellerTid(tid, pid)),
                "Archiving a player must retain the seller TID needed to resolve its account");

        // A legacy caller that only refreshes transfer rounds must not erase
        // the separately persisted seller identity.
        dao.save(tid, "PLAYER_HISTORY", 0, current, rounds);
        require(Integer.valueOf(5000).equals(dao.loadTransferSellerTid(tid, pid)),
                "Refreshing a transfer round must preserve the seller TID");

        // A successful lookup may confirm that the current tenure has no
        // incoming transfer. It must hide stale current metadata without
        // deleting the historical episode used by older training views.
        dao.markTransferLookupNone(tid, pid);
        require(dao.loadTransferRound(tid, pid) == null
                        && dao.loadTransferSellerTid(tid, pid) == null,
                "A confirmed no-transfer result must hide older transfer metadata from the current player");
        TeamPlayerDAO.PlayerTransferRecord noTransferCurrent =
                dao.loadPlayerTransferRecord(tid, pid, "PLAYER_HISTORY");
        require(noTransferCurrent != null && noTransferCurrent.getTransferRound() == null
                        && noTransferCurrent.getSellerTid() == null,
                "Current player detail must not expose a stale incoming transfer after a NONE result");
        TeamPlayerDAO.FormerClubPlayerRecord preservedEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1250));
        require(Integer.valueOf(1210).equals(preservedEpisode.getTransferRound())
                        && Integer.valueOf(5000).equals(preservedEpisode.getSellerTid()),
                "A NONE result must not delete historical transfer episodes");
        dao.clearTransferLookupNone(tid, pid);
        require(Integer.valueOf(1210).equals(dao.loadTransferRound(tid, pid)),
                "Clearing NONE when a transfer is confirmed must restore the current transfer metadata");

        // A transient failure also suppresses stale metadata until the retry succeeds.
        dao.markTransferLookupPending(tid, pid, "temporary API failure");
        require(dao.loadTransferRound(tid, pid) == null,
                "Pending lookups must not expose an older transfer as current");
        dao.clearTransferLookupPending(tid, pid);


        // The same club can receive the player again. Keep both incoming
        // episodes and select the one that existed before a later transfer.
        dao.save(tid, "PLAYER_HISTORY", 0, Collections.<Integer, String>emptyMap());
        Map<Integer, Integer> returnRound = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(1300));
        Map<Integer, Integer> returnSeller = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(6000));
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveWithinTransaction(connection, tid, "PLAYER", 0, current,
                    returnRound, returnSeller, false);
            connection.commit();
        }
        require(Integer.valueOf(1300).equals(dao.loadTransferRound(tid, pid)),
                "The latest return episode must be the current transfer boundary");
        require(Integer.valueOf(6000).equals(dao.loadTransferSellerTid(tid, pid)),
                "The latest return episode must retain its own seller TID");
        TeamPlayerDAO.PlayerTransferRecord currentEpisode =
                dao.loadPlayerTransferRecord(tid, pid, "PLAYER");
        require(currentEpisode != null
                        && Integer.valueOf(1300).equals(currentEpisode.getTransferRound())
                        && Integer.valueOf(6000).equals(currentEpisode.getSellerTid()),
                "Player detail must load exactly the latest episode after a return");
        TeamPlayerDAO.FormerClubPlayerRecord firstEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1250));
        require(Integer.valueOf(1210).equals(firstEpisode.getTransferRound())
                        && Integer.valueOf(5000).equals(firstEpisode.getSellerTid()),
                "A lookup before the return must recover the earlier tenure, not the latest one");
        TeamPlayerDAO.FormerClubPlayerRecord returnedEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1400));
        require(Integer.valueOf(1300).equals(returnedEpisode.getTransferRound())
                        && Integer.valueOf(6000).equals(returnedEpisode.getSellerTid()),
                "A lookup after the return must recover the returned tenure");

        TeamPlayerDAO.FormerClubPlayerRecord firstTenure =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1100));
        require(firstTenure != null && firstTenure.getTransferRound() == null
                        && Integer.valueOf(1210).equals(firstTenure.getNextTransferRound()),
                "A lookup before the first known episode must expose its upper boundary so the caller can isolate the initial tenure");

        dao.save(tid, "PLAYER", 0, Collections.<Integer, String>emptyMap(),
                Collections.<Integer, Integer>emptyMap());
        require(dao.loadTransferRound(tid, pid) == null,
                "Removing the player from both current and historical records must clean up its boundary");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
