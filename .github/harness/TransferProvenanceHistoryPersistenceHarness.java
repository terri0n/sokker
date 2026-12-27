package com.formulamanager.sokker.dao;

import java.io.File;
import java.sql.Connection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Verifies transfer provenance using relational player records only. */
public final class TransferProvenanceHistoryPersistenceHarness {
    public static void main(String[] args) throws Exception {
        File databaseFile = File.createTempFile("sa-transfer-history", ".db");
        databaseFile.deleteOnExit();
        SqliteDatabase database = new SqliteDatabase(databaseFile, true);
        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        Integer defaultAssistantGroupId;
        try (Connection connection = database.openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                     "SELECT group_id FROM player_group WHERE tid IS NULL AND code='OTRA'");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next()) throw new AssertionError("Fresh schema is missing the default OTRA assistant group");
            defaultAssistantGroupId = Integer.valueOf(result.getInt(1));
        }
        int tid = 5661;
        int pid = 40426869;
        Map<Integer, TeamPlayerRecord> current = typedPlayer(tid, pid, 1200, defaultAssistantGroupId);
        Map<Integer, TeamPlayerRecord> history = typedPlayer(tid, pid, 1190, defaultAssistantGroupId);
        Map<Integer, Integer> rounds = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(1210));
        Map<Integer, Integer> sellerTids = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(5000));

        dao.saveRelationalSnapshot(tid, "PLAYER", current, rounds, sellerTids);
        require(Integer.valueOf(1210).equals(dao.loadTransferRound(tid, pid)),
                "Current player transfer boundary was not stored");
        require(Integer.valueOf(5000).equals(dao.loadTransferSellerTid(tid, pid)),
                "Current player seller TID was not stored");

        // Archiving moves the player between typed datasets without erasing
        // the independent incoming-transfer episode.
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveRelationalSnapshotWithinTransaction(connection, tid, "PLAYER",
                    Collections.<Integer, TeamPlayerRecord>emptyMap(), rounds, sellerTids, true);
            dao.saveRelationalSnapshotWithinTransaction(connection, tid, "PLAYER_HISTORY",
                    history, null, null, true);
            dao.cleanupTransferProvenanceWithinTransaction(connection, tid);
            connection.commit();
        }
        require(Integer.valueOf(1210).equals(dao.loadTransferRound(tid, pid)),
                "Archiving a player must retain the boundary needed to separate the seller's own weeks");
        require(Integer.valueOf(5000).equals(dao.loadTransferSellerTid(tid, pid)),
                "Archiving a player must retain the seller TID needed to resolve its account");

        // Refreshing only the round must not erase the separately stored seller.
        dao.saveRelationalSnapshot(tid, "PLAYER_HISTORY", history, rounds, null);
        require(Integer.valueOf(5000).equals(dao.loadTransferSellerTid(tid, pid)),
                "Refreshing a transfer round must preserve the seller TID");

        dao.markTransferLookupNone(tid, pid);
        require(dao.loadTransferRound(tid, pid) == null && dao.loadTransferSellerTid(tid, pid) == null,
                "A confirmed no-transfer result must hide stale transfer metadata from the current player");
        TeamPlayerDAO.FormerClubPlayerRecord preservedEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1250));
        require(preservedEpisode != null
                        && Integer.valueOf(1210).equals(preservedEpisode.getTransferRound())
                        && Integer.valueOf(5000).equals(preservedEpisode.getSellerTid()),
                "A NONE result must not delete historical transfer episodes");
        dao.clearTransferLookupNone(tid, pid);
        require(Integer.valueOf(1210).equals(dao.loadTransferRound(tid, pid)),
                "Clearing NONE when a transfer is confirmed must restore current transfer metadata");

        dao.markTransferLookupPending(tid, pid, "temporary API failure");
        require(dao.loadTransferRound(tid, pid) == null,
                "Pending lookups must not expose an older transfer as current");
        dao.clearTransferLookupPending(tid, pid);

        // The same club can receive the player again. Preserve both episodes
        // and select the one preceding the requested tenure boundary.
        Map<Integer, TeamPlayerRecord> returnedCurrent = typedPlayer(tid, pid, 1300, defaultAssistantGroupId, Integer.valueOf(1190));
        Map<Integer, Integer> returnRound = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(1300));
        Map<Integer, Integer> returnSeller = Collections.singletonMap(Integer.valueOf(pid), Integer.valueOf(6000));
        dao.saveRelationalSnapshot(tid, "PLAYER", returnedCurrent, returnRound, returnSeller);
        require(Integer.valueOf(1300).equals(dao.loadTransferRound(tid, pid)),
                "The latest return episode must be the current transfer boundary");
        require(Integer.valueOf(6000).equals(dao.loadTransferSellerTid(tid, pid)),
                "The latest return episode must retain its own seller TID");
        TeamPlayerDAO.FormerClubPlayerRecord firstEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1250));
        require(firstEpisode != null && Integer.valueOf(1210).equals(firstEpisode.getTransferRound())
                        && Integer.valueOf(5000).equals(firstEpisode.getSellerTid())
                        && firstEpisode.getCurrentRecord() != null && firstEpisode.getHistoricalRecord() == null
                        && hasSnapshot(firstEpisode.getCurrentRecord(), 1190)
                        && hasSnapshot(firstEpisode.getCurrentRecord(), 1300),
                "A lookup before the return must recover the merged record so the caller can trim the later tenure");
        TeamPlayerDAO.FormerClubPlayerRecord returnedEpisode =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1400));
        require(returnedEpisode != null && Integer.valueOf(1300).equals(returnedEpisode.getTransferRound())
                        && Integer.valueOf(6000).equals(returnedEpisode.getSellerTid())
                        && returnedEpisode.getCurrentRecord() != null && returnedEpisode.getHistoricalRecord() == null,
                "A lookup after the return must recover only the current returned tenure");

        TeamPlayerDAO.FormerClubPlayerRecord firstTenure =
                dao.loadFormerClubPlayerRecord(tid, pid, Integer.valueOf(1100));
        require(firstTenure != null && firstTenure.getTransferRound() == null
                        && Integer.valueOf(1210).equals(firstTenure.getNextTransferRound())
                        && firstTenure.getCurrentRecord() != null && firstTenure.getHistoricalRecord() == null
                        && hasSnapshot(firstTenure.getCurrentRecord(), 1190),
                "A lookup before the first known episode must expose the merged record and its upper boundary");

        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveRelationalSnapshotWithinTransaction(connection, tid, "PLAYER",
                    Collections.<Integer, TeamPlayerRecord>emptyMap(), Collections.<Integer, Integer>emptyMap(),
                    Collections.<Integer, Integer>emptyMap(), true);
            dao.saveRelationalSnapshotWithinTransaction(connection, tid, "PLAYER_HISTORY",
                    Collections.<Integer, TeamPlayerRecord>emptyMap(), null, null, true);
            dao.cleanupTransferProvenanceWithinTransaction(connection, tid);
            connection.commit();
        }
        require(dao.loadTransferRound(tid, pid) == null,
                "Removing a player from current and historical records must clean up its boundary");
    }

    private static Map<Integer, TeamPlayerRecord> typedPlayer(int tid, int pid, int round, Integer assistantGroupId) {
        return typedPlayer(tid, pid, round, assistantGroupId, null);
    }

    private static Map<Integer, TeamPlayerRecord> typedPlayer(int tid, int pid, int round,
            Integer assistantGroupId, Integer previousRound) {
        Usuario owner = new Usuario(Integer.valueOf(tid), "Owner " + tid);
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre("Player " + pid);
        player.setGrupoId(assistantGroupId);
        player.setUsuario(owner);
        player.setJornada(Integer.valueOf(round));
        player.setEdad(Integer.valueOf(20));
        player.setValor(Integer.valueOf(1000));
        if (previousRound != null) {
            Jugador previous = new Jugador();
            previous.setPid(Integer.valueOf(pid));
            previous.setTid(Integer.valueOf(tid));
            previous.setNombre("Player " + pid);
            previous.setGrupoId(assistantGroupId);
            previous.setUsuario(owner);
            previous.setJornada(previousRound);
            previous.setEdad(Integer.valueOf(20));
            previous.setValor(Integer.valueOf(900));
            player.setOriginal(previous);
        }
        Map<Integer, TeamPlayerRecord> result = new HashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(pid), TeamPlayerRecord.fromEntity(player, tid));
        return result;
    }

    private static boolean hasSnapshot(TeamPlayerRecord record, int round) {
        for (TeamPlayerRecord.Snapshot snapshot : record.snapshots) {
            if (snapshot.round != null && snapshot.round.intValue() == round) return true;
        }
        return false;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
