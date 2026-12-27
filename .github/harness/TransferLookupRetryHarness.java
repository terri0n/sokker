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
        Integer defaultAssistantGroupId;
        try (java.sql.Connection connection = database.openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                     "SELECT group_id FROM player_group WHERE tid IS NULL AND code='OTRA'");
             java.sql.ResultSet result = query.executeQuery()) {
            if (!result.next()) throw new AssertionError("Fresh schema is missing the default OTRA assistant group");
            defaultAssistantGroupId = Integer.valueOf(result.getInt(1));
        }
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
        com.formulamanager.sokker.entity.Usuario owner =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(5588), "Retry Club");
        com.formulamanager.sokker.entity.Jugador archived = new com.formulamanager.sokker.entity.Jugador();
        archived.setPid(Integer.valueOf(40426869));
        archived.setTid(Integer.valueOf(5588));
        archived.setNombre("Archived player");
        archived.setGrupoId(defaultAssistantGroupId);
        archived.setUsuario(owner);
        archived.setJornada(Integer.valueOf(1200));
        java.util.Map<Integer, TeamPlayerRecord> archivedRecord = Collections.singletonMap(
                Integer.valueOf(40426869), TeamPlayerRecord.fromEntity(archived, 5588));
        dao.saveRelational(5588, "PLAYER_HISTORY", archivedRecord);
        dao.saveRelationalSnapshot(5588, "PLAYER", Collections.<Integer, TeamPlayerRecord>emptyMap(), null, null);
        require(dao.loadPendingTransferLookups(5588).contains(Integer.valueOf(40426869)),
                "Archiving a player must not discard a retry while its history record remains");
        dao.saveRelational(5588, "PLAYER_HISTORY", Collections.<Integer, TeamPlayerRecord>emptyMap());
        dao.saveRelationalSnapshot(5588, "PLAYER", Collections.<Integer, TeamPlayerRecord>emptyMap(), null, null);
        require(dao.loadPendingTransferLookups(5588).isEmpty(),
                "Removing the player from current and history must clean up its pending lookup");
        System.out.println("Transfer lookup retry harness passed");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
