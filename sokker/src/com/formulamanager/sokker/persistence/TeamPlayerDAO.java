package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Team-owned Asistente player and junior records. Player identity is (tid,pid). */
public final class TeamPlayerDAO {
    private static final Pattern PATH = Pattern.compile("^(?:backup/)?(?:prueba/)?([0-9]+)(?:_([0-9]+))?(?:(_historico)(_juveniles)?|(_juveniles)(_historico)?)?\\.properties$");
    private static final Pattern PID = Pattern.compile("[0-9]+");
    private final SqliteDatabase database;

    /** Former-club snapshots and the incoming-transfer boundaries that select the tenure. */
    public static final class FormerClubPlayerRecord {
        private final TeamPlayerRecord currentRecord;
        private final TeamPlayerRecord historicalRecord;
        private final Integer transferRound;
        private final Integer sellerTid;
        private final Integer nextTransferRound;
        private FormerClubPlayerRecord(TeamPlayerRecord currentRecord, TeamPlayerRecord historicalRecord,
                Integer round, Integer seller, Integer nextRound) {
            this.currentRecord=currentRecord;
            this.historicalRecord=historicalRecord;
            transferRound=round;
            sellerTid=seller;
            nextTransferRound=nextRound;
        }
        public TeamPlayerRecord getCurrentRecord() { return currentRecord; }
        public TeamPlayerRecord getHistoricalRecord() { return historicalRecord; }
        public Integer getTransferRound() { return transferRound; }
        public Integer getSellerTid() { return sellerTid; }
        public Integer getNextTransferRound() { return nextTransferRound; }
    }

    public TeamPlayerDAO(SqliteDatabase database) {
        if(database==null || !database.isPlayerGroupsEnabled()) throw new IllegalArgumentException("Asistente database required");
        this.database=database;
    }

    public static boolean isManagedPath(String path) {
        return path!=null && PATH.matcher(path.replace('\\','/')).matches();
    }

    public void save(int tid,String recordType,int snapshotRound,Map<Integer,String> players) throws SQLException {
        save(tid, recordType, snapshotRound, players, null);
    }

    /**
     * Saves player snapshots and any known transfer-round metadata atomically.
     * Missing metadata never deletes an already known transfer boundary.
     */
    public void save(int tid,String recordType,int snapshotRound,Map<Integer,String> players,
            Map<Integer,Integer> transferRounds) throws SQLException {
        save(tid, recordType, snapshotRound, players, transferRounds, null);
    }

    /** Atomically writes the compatibility payload and its normalized typed counterpart. */
    public void saveWithRelational(int tid, String recordType, int snapshotRound,
            Map<Integer, String> players, Map<Integer, TeamPlayerRecord> relationalPlayers,
            Map<Integer, Integer> transferRounds) throws SQLException {
        if (players == null || relationalPlayers == null || !players.keySet().equals(relationalPlayers.keySet()))
            throw new IllegalArgumentException("Legacy and relational player IDs must match");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveWithinTransaction(c, tid, recordType, snapshotRound, players, transferRounds, false);
                saveRelationalWithinTransaction(c, tid, recordType, snapshotRound, relationalPlayers);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException) e;
                throw new SQLException("Cannot save relational team players for tid " + tid, e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void save(int tid,String recordType,int snapshotRound,Map<Integer,String> players,
            Map<Integer,Integer> transferRounds, Map<Integer,Integer> sellerTids) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveWithinTransaction(c, tid, recordType, snapshotRound, players,
                        transferRounds, sellerTids, false);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot save team players for tid " + tid, e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void saveWithinTransaction(Connection c,int tid,String recordType,int snapshotRound,
            Map<Integer,String> players) throws SQLException {
        saveWithinTransaction(c, tid, recordType, snapshotRound, players, null);
    }

    public void saveWithinTransaction(Connection c,int tid,String recordType,int snapshotRound,
            Map<Integer,String> players, Map<Integer,Integer> transferRounds) throws SQLException {
        saveWithinTransaction(c, tid, recordType, snapshotRound, players, transferRounds, false);
    }

    public void saveWithinTransaction(Connection c,int tid,String recordType,int snapshotRound,
            Map<Integer,String> players, Map<Integer,Integer> transferRounds,
            boolean deferTransferCleanup) throws SQLException {
        saveWithinTransaction(c, tid, recordType, snapshotRound, players, transferRounds, null, deferTransferCleanup);
    }

    public void saveWithinTransaction(Connection c,int tid,String recordType,int snapshotRound,
            Map<Integer,String> players, Map<Integer,Integer> transferRounds,
            Map<Integer,Integer> sellerTids, boolean deferTransferCleanup) throws SQLException {
        validate(tid,recordType,snapshotRound);
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        try(PreparedStatement d=c.prepareStatement(
                "DELETE FROM team_player WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            d.setInt(1,tid); d.setString(2,recordType); d.setInt(3,snapshotRound); d.executeUpdate();
        }
        try(PreparedStatement d=c.prepareStatement(
                "DELETE FROM team_player_document WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            d.setInt(1,tid); d.setString(2,recordType); d.setInt(3,snapshotRound); d.executeUpdate();
        }
        try(PreparedStatement doc=c.prepareStatement(
                "INSERT INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) VALUES(?,?,?,?,?)")) {
            doc.setString(1,canonicalPath(tid,recordType,snapshotRound));
            doc.setInt(2,tid); doc.setString(3,recordType); doc.setInt(4,snapshotRound);
            doc.setLong(5,System.currentTimeMillis()); doc.executeUpdate();
        }
        try(PreparedStatement i=c.prepareStatement(
                "INSERT INTO team_player(tid,pid,record_type,snapshot_round,serialized_data) VALUES(?,?,?,?,?)")) {
            for(Map.Entry<Integer,String> player:players.entrySet()) {
                if(player.getKey()==null || player.getKey().intValue()<0 || player.getValue()==null)
                    throw new IllegalArgumentException("Invalid player record");
                i.setInt(1,tid); i.setInt(2,player.getKey()); i.setString(3,recordType);
                i.setInt(4,snapshotRound); i.setString(5,player.getValue()); i.addBatch();
            }
            i.executeBatch();
        }
        // Transfer provenance is needed while the player remains in either
        // the current roster or the historical roster. Atomic team updates defer
        // cleanup until both snapshots have been replaced.
        if ("PLAYER".equals(recordType) && snapshotRound == 0 && tid > 0 && !deferTransferCleanup) {
            cleanupTransferProvenanceWithinTransaction(c, tid);
        }
        if (transferRounds != null && tid > 0) {
            // Never REPLACE the row: doing so would erase seller_tid when a
            // caller only refreshes the transfer round.
            try (PreparedStatement insert = c.prepareStatement(
                    "INSERT OR IGNORE INTO player_transfer_provenance(destination_tid,pid,transfer_round,updated_at) VALUES(?,?,?,?)");
                 PreparedStatement update = c.prepareStatement(
                    "UPDATE player_transfer_provenance SET updated_at=? WHERE destination_tid=? AND pid=? AND transfer_round=?")) {
                for (Map.Entry<Integer,Integer> transfer : transferRounds.entrySet()) {
                    if (transfer.getKey() == null || transfer.getKey().intValue() <= 0
                            || transfer.getValue() == null || transfer.getValue().intValue() < 0) {
                        throw new IllegalArgumentException("Invalid player transfer provenance");
                    }
                    long now = System.currentTimeMillis();
                    insert.setInt(1, tid);
                    insert.setInt(2, transfer.getKey().intValue());
                    insert.setInt(3, transfer.getValue().intValue());
                    insert.setLong(4, now);
                    insert.addBatch();

                    update.setLong(1, now);
                    update.setInt(2, tid);
                    update.setInt(3, transfer.getKey().intValue());
                    update.setInt(4, transfer.getValue().intValue());
                    update.addBatch();
                }
                insert.executeBatch();
                update.executeBatch();
            }
        }
        if (sellerTids != null && tid > 0) {
            try (PreparedStatement p = c.prepareStatement(
                    "UPDATE player_transfer_provenance SET seller_tid=?,updated_at=? WHERE destination_tid=? AND pid=? AND transfer_round=?")) {
                for (Map.Entry<Integer,Integer> seller : sellerTids.entrySet()) {
                    if (seller.getKey() == null || seller.getKey().intValue() <= 0
                            || seller.getValue() == null || seller.getValue().intValue() <= 0
                            || transferRounds == null || !transferRounds.containsKey(seller.getKey())) {
                        throw new IllegalArgumentException("Invalid or incomplete seller team provenance");
                    }
                    p.setInt(1, seller.getValue().intValue());
                    p.setLong(2, System.currentTimeMillis());
                    p.setInt(3, tid);
                    p.setInt(4, seller.getKey().intValue());
                    p.setInt(5, transferRounds.get(seller.getKey()).intValue());
                    p.addBatch();
                }
                int[] updated = p.executeBatch();
                for (int count : updated) {
                    if (count == 0) throw new SQLException("Seller provenance has no matching transfer boundary");
                }
            }
        }
    }

    public void cleanupTransferProvenanceWithinTransaction(Connection c, int tid) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_provenance WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT pid FROM team_player WHERE tid=? AND record_type IN ('PLAYER','PLAYER_HISTORY') AND snapshot_round=0 UNION SELECT pid FROM team_player_relational WHERE tid=? AND snapshot_round=0 AND record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.setInt(3, tid);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_lookup_pending WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT pid FROM team_player WHERE tid=? AND record_type IN ('PLAYER','PLAYER_HISTORY') AND snapshot_round=0 UNION SELECT pid FROM team_player_relational WHERE tid=? AND snapshot_round=0 AND record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.setInt(3, tid);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_lookup_none WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT pid FROM team_player WHERE tid=? AND record_type IN ('PLAYER','PLAYER_HISTORY') AND snapshot_round=0 UNION SELECT pid FROM team_player_relational WHERE tid=? AND snapshot_round=0 AND record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.setInt(3, tid);
            p.executeUpdate();
        }
    }

    public Map<Integer,Integer> loadTransferRounds(int destinationTid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        Map<Integer,Integer> result = new LinkedHashMap<Integer,Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT p.pid,MAX(p.transfer_round) FROM player_transfer_provenance p WHERE p.destination_tid=? AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid) GROUP BY p.pid")) {
            q.setInt(1, destinationTid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) result.put(Integer.valueOf(r.getInt(1)), Integer.valueOf(r.getInt(2)));
            }
        }
        return result;
    }

    public Map<Integer,Integer> loadTransferSellerTids(int destinationTid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        Map<Integer,Integer> result = new LinkedHashMap<Integer,Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT p.pid,p.seller_tid FROM player_transfer_provenance p " +
                     "JOIN (SELECT pid,MAX(transfer_round) transfer_round FROM player_transfer_provenance WHERE destination_tid=? GROUP BY pid) latest " +
                     "ON latest.pid=p.pid AND latest.transfer_round=p.transfer_round " +
                     "WHERE p.destination_tid=? AND p.seller_tid IS NOT NULL AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid)")) {
            q.setInt(1, destinationTid);
            q.setInt(2, destinationTid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) result.put(Integer.valueOf(r.getInt(1)), Integer.valueOf(r.getInt(2)));
            }
        }
        return result;
    }

    /** Players whose transfer provenance lookup failed and must be retried. */
    public java.util.Set<Integer> loadPendingTransferLookups(int destinationTid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        java.util.Set<Integer> result = new java.util.LinkedHashSet<Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT pid FROM player_transfer_lookup_pending WHERE destination_tid=? ORDER BY pid")) {
            q.setInt(1, destinationTid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) result.add(Integer.valueOf(r.getInt(1)));
            }
        }
        return result;
    }

    /** Whether the current roster lookup suppresses older transfer episodes. */
    public boolean isTransferLookupSuppressed(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        if (pid <= 0) return false;
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT EXISTS(SELECT 1 FROM player_transfer_lookup_pending WHERE destination_tid=? AND pid=?) " +
                     "OR EXISTS(SELECT 1 FROM player_transfer_lookup_none WHERE destination_tid=? AND pid=?)")) {
            q.setInt(1, destinationTid);
            q.setInt(2, pid);
            q.setInt(3, destinationTid);
            q.setInt(4, pid);
            try (ResultSet r = q.executeQuery()) {
                return r.next() && r.getInt(1) != 0;
            }
        }
    }

    public void markTransferLookupPending(int destinationTid, int pid, String error) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) throw new IllegalArgumentException("destination tid and pid must be positive");
        try (Connection c = database.openConnection();
             PreparedStatement p = c.prepareStatement(
                     "INSERT INTO player_transfer_lookup_pending(destination_tid,pid,last_attempt_at,error_message) VALUES(?,?,?,?) " +
                     "ON CONFLICT(destination_tid,pid) DO UPDATE SET last_attempt_at=excluded.last_attempt_at,error_message=excluded.error_message")) {
            p.setInt(1, destinationTid);
            p.setInt(2, pid);
            p.setLong(3, System.currentTimeMillis());
            p.setString(4, error == null ? "Transfer lookup failed" : error);
            p.executeUpdate();
        }
    }

    /** Records a successful lookup that explicitly found no incoming transfer. */
    public void markTransferLookupNone(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) throw new IllegalArgumentException("destination tid and pid must be positive");
        try (Connection c = database.openConnection();
             PreparedStatement p = c.prepareStatement(
                     "INSERT OR REPLACE INTO player_transfer_lookup_none(destination_tid,pid,confirmed_at) VALUES(?,?,?)")) {
            p.setInt(1, destinationTid);
            p.setInt(2, pid);
            p.setLong(3, System.currentTimeMillis());
            p.executeUpdate();
        }
    }

    /** A confirmed transfer supersedes a previous no-transfer result. */
    public void clearTransferLookupNone(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) return;
        try (Connection c = database.openConnection();
             PreparedStatement p = c.prepareStatement(
                     "DELETE FROM player_transfer_lookup_none WHERE destination_tid=? AND pid=?")) {
            p.setInt(1, destinationTid);
            p.setInt(2, pid);
            p.executeUpdate();
        }
    }

    public void clearTransferLookupPending(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) return;
        try (Connection c = database.openConnection();
             PreparedStatement p = c.prepareStatement(
                     "DELETE FROM player_transfer_lookup_pending WHERE destination_tid=? AND pid=?")) {
            p.setInt(1, destinationTid);
            p.setInt(2, pid);
            p.executeUpdate();
        }
    }
    public Integer loadTransferSellerTid(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) return null;
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT seller_tid FROM player_transfer_provenance p WHERE destination_tid=? AND pid=? AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid) ORDER BY transfer_round DESC LIMIT 1")) {
            q.setInt(1, destinationTid);
            q.setInt(2, pid);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                int sellerTid = r.getInt(1);
                return r.wasNull() ? null : Integer.valueOf(sellerTid);
            }
        }
    }

    public Integer loadTransferRound(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) return null;
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT transfer_round FROM player_transfer_provenance p WHERE destination_tid=? AND pid=? AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_pending x WHERE x.destination_tid=p.destination_tid AND x.pid=p.pid) AND NOT EXISTS (SELECT 1 FROM player_transfer_lookup_none n WHERE n.destination_tid=p.destination_tid AND n.pid=p.pid) ORDER BY transfer_round DESC LIMIT 1")) {
            q.setInt(1, destinationTid);
            q.setInt(2, pid);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? Integer.valueOf(r.getInt(1)) : null;
            }
        }
    }

    /** Saves normalized player/junior rows without producing a serialized payload. */
    public void saveRelational(int tid, String recordType, Map<Integer, TeamPlayerRecord> records)
            throws SQLException {
        saveRelational(tid, recordType, 0, records);
    }

    /** Saves one independent normalized roster snapshot, including numbered backups. */
    public void saveRelational(int tid, String recordType, int snapshotRound,
            Map<Integer, TeamPlayerRecord> records) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveRelationalWithinTransaction(c, tid, recordType, snapshotRound, records);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void saveRelationalWithinTransaction(Connection c, int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records) throws SQLException {
        saveRelationalWithinTransaction(c, tid, recordType, 0, records);
    }

    public void saveRelationalWithinTransaction(Connection c, int tid, String recordType,
            int snapshotRound, Map<Integer, TeamPlayerRecord> records) throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (records == null) throw new IllegalArgumentException("Player records are required");
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_relational WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            d.setInt(1, tid);
            d.setString(2, recordType);
            d.setInt(3, snapshotRound);
            d.executeUpdate();
        }
        insertRelationalRecords(c, tid, recordType, snapshotRound, records);
        upsertTeamPlayerDocument(c, tid, recordType, snapshotRound);
    }


    /**
     * Replaces one live dataset with typed rows and removes its transitional
     * serialized payload in the same transaction. Document-level extensions
     * are deliberately retained.
     */
    public void saveRelationalAndClearLegacy(int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records, Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> sellerTids) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveRelationalAndClearLegacyWithinTransaction(c, tid, recordType, records,
                        transferRounds, sellerTids, false);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /**
     * Typed cutover for one dataset. The caller may defer provenance cleanup
     * until all four player/junior datasets have been replaced.
     */
    public void saveRelationalAndClearLegacyWithinTransaction(Connection c, int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records, Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> sellerTids, boolean deferTransferCleanup) throws SQLException {
        boolean playerDataset = "PLAYER".equals(recordType) || "PLAYER_HISTORY".equals(recordType);
        if (!playerDataset && (transferRounds != null || sellerTids != null)) {
            throw new IllegalArgumentException("Transfer provenance belongs to player datasets");
        }
        saveTransferProvenanceWithinTransaction(c, tid, transferRounds, sellerTids, true);
        saveRelationalWithinTransaction(c, tid, recordType, 0, records);
        if ("PLAYER".equals(recordType) && !deferTransferCleanup) {
            cleanupTransferProvenanceWithinTransaction(c, tid);
        }
    }


    /** Updates incoming-transfer episodes without touching player payload tables. */
    public void saveTransferProvenanceWithinTransaction(Connection c, int tid,
            Map<Integer, Integer> transferRounds, Map<Integer, Integer> sellerTids,
            boolean deferTransferCleanup) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        if (!deferTransferCleanup) cleanupTransferProvenanceWithinTransaction(c, tid);
        if (transferRounds != null) {
            try (PreparedStatement insert = c.prepareStatement(
                    "INSERT OR IGNORE INTO player_transfer_provenance(destination_tid,pid,transfer_round,updated_at) VALUES(?,?,?,?)");
                 PreparedStatement update = c.prepareStatement(
                    "UPDATE player_transfer_provenance SET updated_at=? WHERE destination_tid=? AND pid=? AND transfer_round=?")) {
                for (Map.Entry<Integer, Integer> transfer : transferRounds.entrySet()) {
                    if (transfer.getKey() == null || transfer.getKey().intValue() <= 0
                            || transfer.getValue() == null || transfer.getValue().intValue() < 0)
                        throw new IllegalArgumentException("Invalid player transfer provenance");
                    long now = System.currentTimeMillis();
                    insert.setInt(1, tid); insert.setInt(2, transfer.getKey().intValue());
                    insert.setInt(3, transfer.getValue().intValue()); insert.setLong(4, now); insert.addBatch();
                    update.setLong(1, now); update.setInt(2, tid);
                    update.setInt(3, transfer.getKey().intValue());
                    update.setInt(4, transfer.getValue().intValue()); update.addBatch();
                }
                insert.executeBatch();
                update.executeBatch();
            }
        }
        if (sellerTids != null) {
            try (PreparedStatement update = c.prepareStatement(
                    "UPDATE player_transfer_provenance SET seller_tid=?,updated_at=? " +
                    "WHERE destination_tid=? AND pid=? AND transfer_round=?")) {
                for (Map.Entry<Integer, Integer> seller : sellerTids.entrySet()) {
                    if (seller.getKey() == null || seller.getKey().intValue() <= 0
                            || seller.getValue() == null || seller.getValue().intValue() <= 0
                            || transferRounds == null || !transferRounds.containsKey(seller.getKey()))
                        throw new IllegalArgumentException("Invalid or incomplete seller team provenance");
                    update.setInt(1, seller.getValue().intValue());
                    update.setLong(2, System.currentTimeMillis());
                    update.setInt(3, tid); update.setInt(4, seller.getKey().intValue());
                    update.setInt(5, transferRounds.get(seller.getKey()).intValue());
                    update.addBatch();
                }
                int[] updated = update.executeBatch();
                for (int count : updated) if (count == 0)
                    throw new SQLException("Seller provenance has no matching transfer boundary");
            }
        }
    }

    /**
     * Backfills one imported legacy document without changing its original
     * document timestamp. The caller's transaction is verified by reading
     * the typed rows back before commit.
     */
    public void backfillRelationalSnapshot(int tid, String recordType, int snapshotRound,
            Map<Integer, TeamPlayerRecord> records) throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (records == null) throw new IllegalArgumentException("Player records are required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                try (PreparedStatement d = c.prepareStatement(
                        "DELETE FROM team_player_relational WHERE tid=? AND record_type=? AND snapshot_round=?")) {
                    d.setInt(1, tid); d.setString(2, recordType); d.setInt(3, snapshotRound);
                    d.executeUpdate();
                }
                insertRelationalRecords(c, tid, recordType, snapshotRound, records);
                try (PreparedStatement document = c.prepareStatement(
                        "INSERT OR IGNORE INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) " +
                        "VALUES(?,?,?,?,?)")) {
                    document.setString(1, canonicalPath(tid, recordType, snapshotRound));
                    document.setInt(2, tid);
                    document.setString(3, recordType);
                    document.setInt(4, snapshotRound);
                    document.setLong(5, System.currentTimeMillis());
                    document.executeUpdate();
                }
                Map<Integer, TeamPlayerRecord> verified = loadRelational(c, tid, recordType,
                        snapshotRound, null);
                if (!verified.equals(records)) {
                    throw new SQLException("Relational backfill verification failed for tid " + tid
                            + ", recordType " + recordType + ", snapshotRound " + snapshotRound);
                }
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    /** Upserts one player without replacing the rest of its team/record-type dataset. */
    public void upsertRelationalPlayer(int tid, String recordType, TeamPlayerRecord record)
            throws SQLException {
        upsertRelationalPlayer(tid, recordType, 0, record);
    }

    public void upsertRelationalPlayer(int tid, String recordType, int snapshotRound,
            TeamPlayerRecord record) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                upsertRelationalPlayerWithinTransaction(c, tid, recordType, snapshotRound, record);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public void upsertRelationalPlayerWithinTransaction(Connection c, int tid, String recordType,
            TeamPlayerRecord record) throws SQLException {
        upsertRelationalPlayerWithinTransaction(c, tid, recordType, 0, record);
    }

    public void upsertRelationalPlayerWithinTransaction(Connection c, int tid, String recordType,
            int snapshotRound, TeamPlayerRecord record) throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (record == null) throw new IllegalArgumentException("Player record is required");
        boolean juniorRecordType = "JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType);
        if (record.pid < 0 || record.tid != tid || record.snapshots.isEmpty()
                || record.junior != juniorRecordType) {
            throw new IllegalArgumentException("Invalid typed player record for TID " + tid
                    + " and record type " + recordType);
        }
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_snapshot_extension WHERE tid=? AND record_type=? AND snapshot_round=? AND pid=?")) {
            d.setInt(1, tid); d.setString(2, recordType); d.setInt(3, snapshotRound); d.setInt(4, record.pid); d.executeUpdate();
        }
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_snapshot WHERE tid=? AND record_type=? AND snapshot_round=? AND pid=?")) {
            d.setInt(1, tid); d.setString(2, recordType); d.setInt(3, snapshotRound); d.setInt(4, record.pid); d.executeUpdate();
        }
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_relational WHERE tid=? AND record_type=? AND snapshot_round=? AND pid=?")) {
            d.setInt(1, tid); d.setString(2, recordType); d.setInt(3, snapshotRound); d.setInt(4, record.pid); d.executeUpdate();
        }
        insertRelationalRecords(c, tid, recordType, snapshotRound,
                Collections.singletonMap(Integer.valueOf(record.pid), record));
        upsertTeamPlayerDocument(c, tid, recordType, snapshotRound);
    }

    private void upsertTeamPlayerDocument(Connection c, int tid, String recordType, int snapshotRound)
            throws SQLException {
        try (PreparedStatement document = c.prepareStatement(
                "INSERT OR REPLACE INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) " +
                "VALUES(?,?,?,?,?)")) {
            document.setString(1, canonicalPath(tid, recordType, snapshotRound));
            document.setInt(2, tid);
            document.setString(3, recordType);
            document.setInt(4, snapshotRound);
            document.setLong(5, System.currentTimeMillis());
            document.executeUpdate();
        }
    }

    private void insertRelationalRecords(Connection c, int tid, String recordType, int snapshotRound,
            Map<Integer, TeamPlayerRecord> records) throws SQLException {
        if (records == null) throw new IllegalArgumentException("Player records are required");
        String coreSql = "INSERT INTO team_player_relational(tid,pid,record_type,snapshot_round,is_junior,name," +
                "assistant_demarcation,country_id,updated_at,updated,cards,national_team,injury,sale_status," +
                "notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        String snapshotSql = "INSERT INTO team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index,round_no,age,value," +
                "condition_skill,speed,technique,passing,goalkeeping,defending,playmaking,scoring,injury,form," +
                "training_position,training_minutes,experience,tactical_discipline,teamwork,advanced_training," +
                "junior_level,junior_weeks) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        String extensionSql = "INSERT INTO team_player_snapshot_extension(tid,pid,record_type,snapshot_round,snapshot_index,ordinal,value) " +
                "VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement core = c.prepareStatement(coreSql);
             PreparedStatement snapshot = c.prepareStatement(snapshotSql);
             PreparedStatement extension = c.prepareStatement(extensionSql)) {
            for (Map.Entry<Integer, TeamPlayerRecord> entry : records.entrySet()) {
                TeamPlayerRecord record = entry.getValue();
                boolean juniorRecordType = "JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType);
                if (entry.getKey() == null || record == null || entry.getKey().intValue() != record.pid
                        || record.tid != tid || record.snapshots.isEmpty()
                        || record.junior != juniorRecordType) {
                    throw new IllegalArgumentException("Invalid typed player record for TID " + tid
                            + " and record type " + recordType);
                }
                core.setInt(1, tid);
                core.setInt(2, record.pid);
                core.setString(3, recordType);
                core.setInt(4, snapshotRound);
                core.setInt(5, record.junior ? 1 : 0);
                core.setString(6, record.name);
                core.setString(7, record.assistantDemarcation);
                setInteger(core, 8, record.countryId);
                if (record.updatedAt == null) core.setNull(9, java.sql.Types.BIGINT);
                else core.setLong(9, record.updatedAt.getTime());
                core.setInt(10, record.updated ? 1 : 0);
                setInteger(core, 11, record.cards);
                setInteger(core, 12, record.nationalTeam);
                setInteger(core, 13, record.injury);
                setInteger(core, 14, record.saleStatus);
                core.setString(15, record.notes);
                setInteger(core, 16, record.salary);
                setInteger(core, 17, record.height);
                setInteger(core, 18, record.weight);
                setInteger(core, 19, record.bmi);
                if (record.talent == null) core.setNull(20, java.sql.Types.REAL);
                else core.setDouble(20, record.talent.doubleValue());
                core.setInt(21, record.highlight ? 1 : 0);
                core.setString(22, record.color);
                core.setString(23, record.formerOwnerLogin);
                core.setInt(24, record.bot ? 1 : 0);
                setInteger(core, 25, record.edition);
                core.setInt(26, record.fieldPlayer ? 1 : 0);
                core.executeUpdate();

                for (int i = 0; i < record.snapshots.size(); i++) {
                    TeamPlayerRecord.Snapshot row = record.snapshots.get(i);
                    snapshot.setInt(1, tid);
                    snapshot.setInt(2, record.pid);
                    snapshot.setString(3, recordType);
                    snapshot.setInt(4, snapshotRound);
                    snapshot.setInt(5, i);
                    setInteger(snapshot, 6, row.round);
                    setInteger(snapshot, 7, row.age);
                    setInteger(snapshot, 8, row.value);
                    setInteger(snapshot, 9, row.condition);
                    setInteger(snapshot, 10, row.speed);
                    setInteger(snapshot, 11, row.technique);
                    setInteger(snapshot, 12, row.passing);
                    setInteger(snapshot, 13, row.goalkeeping);
                    setInteger(snapshot, 14, row.defending);
                    setInteger(snapshot, 15, row.playmaking);
                    setInteger(snapshot, 16, row.scoring);
                    setInteger(snapshot, 17, row.injury);
                    setInteger(snapshot, 18, row.form);
                    snapshot.setString(19, row.trainingPosition);
                    if (row.trainingMinutes == null) snapshot.setNull(20, java.sql.Types.REAL);
                    else snapshot.setFloat(20, row.trainingMinutes.floatValue());
                    setInteger(snapshot, 21, row.experience);
                    setInteger(snapshot, 22, row.tacticalDiscipline);
                    setInteger(snapshot, 23, row.teamwork);
                    snapshot.setInt(24, row.advancedTraining ? 1 : 0);
                    setInteger(snapshot, 25, row.juniorLevel);
                    setInteger(snapshot, 26, row.juniorWeeks);
                    snapshot.executeUpdate();
                    for (int ordinal = 0; ordinal < row.extensions.size(); ordinal++) {
                        extension.setInt(1, tid);
                        extension.setInt(2, record.pid);
                        extension.setString(3, recordType);
                        extension.setInt(4, snapshotRound);
                        extension.setInt(5, i);
                        extension.setInt(6, ordinal);
                        extension.setString(7, row.extensions.get(ordinal));
                        extension.addBatch();
                    }
                }
            }
            extension.executeBatch();
        }
    }

    /** Loads normalized records. An empty result means that this record set has not been backfilled yet. */
    public Map<Integer, TeamPlayerRecord> loadRelational(int tid, String recordType) throws SQLException {
        return loadRelational(tid, recordType, 0);
    }

    public Map<Integer, TeamPlayerRecord> loadRelational(int tid, String recordType, int snapshotRound)
            throws SQLException {
        try (Connection c = database.openConnection()) {
            return loadRelational(c, tid, recordType, snapshotRound, null);
        }
    }

    /** Reads the current roster using the caller's active update transaction. */
    public Map<Integer, TeamPlayerRecord> loadRelationalWithinTransaction(
            Connection c, int tid, String recordType) throws SQLException {
        return loadRelationalWithinTransaction(c, tid, recordType, 0);
    }

    public Map<Integer, TeamPlayerRecord> loadRelationalWithinTransaction(
            Connection c, int tid, String recordType, int snapshotRound) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        return loadRelational(c, tid, recordType, snapshotRound, null);
    }

    /** Loads one normalized player without materializing the rest of the roster. */
    public TeamPlayerRecord loadRelationalPlayer(int tid, String recordType, int pid) throws SQLException {
        return loadRelationalPlayer(tid, recordType, 0, pid);
    }

    public TeamPlayerRecord loadRelationalPlayer(int tid, String recordType, int snapshotRound, int pid)
            throws SQLException {
        if (pid < 0) throw new IllegalArgumentException("pid must be non-negative");
        try (Connection c = database.openConnection()) {
            return loadRelational(c, tid, recordType, snapshotRound, Integer.valueOf(pid)).get(Integer.valueOf(pid));
        }
    }

    private Map<Integer, TeamPlayerRecord> loadRelational(
            Connection c, int tid, String recordType, int snapshotRound, Integer onlyPid) throws SQLException {
        validate(tid, recordType, snapshotRound);
        Map<Integer, List<TeamPlayerRecord.Snapshot>> snapshots =
                new TreeMap<Integer, List<TeamPlayerRecord.Snapshot>>();
        Map<String, TeamPlayerRecord.Snapshot> snapshotIndex =
                new HashMap<String, TeamPlayerRecord.Snapshot>();
        try (PreparedStatement snapshotQuery = c.prepareStatement(
                     "SELECT pid,snapshot_index,round_no,age,value,condition_skill,speed,technique,passing," +
                     "goalkeeping,defending,playmaking,scoring,injury,form,training_position,training_minutes," +
                     "experience,tactical_discipline,teamwork,advanced_training,junior_level,junior_weeks " +
                     "FROM team_player_snapshot WHERE tid=? AND record_type=? AND snapshot_round=? " +
                     (onlyPid == null ? "" : "AND pid=? ") + "ORDER BY pid,snapshot_index")) {
            snapshotQuery.setInt(1, tid);
            snapshotQuery.setString(2, recordType);
            snapshotQuery.setInt(3, snapshotRound);
            if (onlyPid != null) snapshotQuery.setInt(4, onlyPid.intValue());
            try (ResultSet r = snapshotQuery.executeQuery()) {
                while (r.next()) {
                    int pid = r.getInt(1);
                    int index = r.getInt(2);
                    TeamPlayerRecord.Snapshot row = new TeamPlayerRecord.Snapshot();
                    row.round = getInteger(r, 3);
                    row.age = getInteger(r, 4);
                    row.value = getInteger(r, 5);
                    row.condition = getInteger(r, 6);
                    row.speed = getInteger(r, 7);
                    row.technique = getInteger(r, 8);
                    row.passing = getInteger(r, 9);
                    row.goalkeeping = getInteger(r, 10);
                    row.defending = getInteger(r, 11);
                    row.playmaking = getInteger(r, 12);
                    row.scoring = getInteger(r, 13);
                    row.injury = getInteger(r, 14);
                    row.form = getInteger(r, 15);
                    row.trainingPosition = r.getString(16);
                    float minutes = r.getFloat(17);
                    row.trainingMinutes = r.wasNull() ? null : Float.valueOf(minutes);
                    row.experience = getInteger(r, 18);
                    row.tacticalDiscipline = getInteger(r, 19);
                    row.teamwork = getInteger(r, 20);
                    row.advancedTraining = r.getInt(21) != 0;
                    row.juniorLevel = getInteger(r, 22);
                    row.juniorWeeks = getInteger(r, 23);
                    List<TeamPlayerRecord.Snapshot> list = snapshots.get(Integer.valueOf(pid));
                    if (list == null) {
                        list = new ArrayList<TeamPlayerRecord.Snapshot>();
                        snapshots.put(Integer.valueOf(pid), list);
                    }
                    if (index != list.size()) {
                        throw new SQLException("Non-contiguous player snapshot index for PID " + pid);
                    }
                    list.add(row);
                    snapshotIndex.put(pid + ":" + index, row);
                }
            }

            try (PreparedStatement extensionQuery = c.prepareStatement(
                    "SELECT pid,snapshot_index,value FROM team_player_snapshot_extension " +
                    "WHERE tid=? AND record_type=? AND snapshot_round=? " +
                    (onlyPid == null ? "" : "AND pid=? ") + "ORDER BY pid,snapshot_index,ordinal")) {
                extensionQuery.setInt(1, tid);
                extensionQuery.setString(2, recordType);
                extensionQuery.setInt(3, snapshotRound);
                if (onlyPid != null) extensionQuery.setInt(4, onlyPid.intValue());
                try (ResultSet r = extensionQuery.executeQuery()) {
                    while (r.next()) {
                        TeamPlayerRecord.Snapshot row = snapshotIndex.get(r.getInt(1) + ":" + r.getInt(2));
                        if (row != null) row.extensions.add(r.getString(3));
                    }
                }
            }

            Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
            try (PreparedStatement coreQuery = c.prepareStatement(
                    "SELECT pid,is_junior,name,assistant_demarcation,country_id,updated_at,updated,cards,national_team," +
                    "injury,sale_status,notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login," +
                    "bot,edition,field_player FROM team_player_relational WHERE tid=? AND record_type=? AND snapshot_round=? " +
                    (onlyPid == null ? "" : "AND pid=? ") + "ORDER BY pid")) {
                coreQuery.setInt(1, tid);
                coreQuery.setString(2, recordType);
                coreQuery.setInt(3, snapshotRound);
                if (onlyPid != null) coreQuery.setInt(4, onlyPid.intValue());
                try (ResultSet r = coreQuery.executeQuery()) {
                    while (r.next()) {
                        int pid = r.getInt(1);
                        List<TeamPlayerRecord.Snapshot> rows = snapshots.get(Integer.valueOf(pid));
                        if (rows == null || rows.isEmpty()) {
                            throw new SQLException("Typed player record has no snapshots for PID " + pid);
                        }
                        long updatedAt = r.getLong(6);
                        Date date = r.wasNull() ? null : new Date(updatedAt);
                        double talentValue = r.getDouble(17);
                        Double talent = r.wasNull() ? null : Double.valueOf(talentValue);
                        boolean juniorRecord = r.getInt(2) != 0;
                        boolean juniorRecordType = "JUVENILE".equals(recordType)
                                || "JUVENILE_HISTORY".equals(recordType);
                        if (juniorRecord != juniorRecordType)
                            throw new SQLException("Typed player record has the wrong model type for PID " + pid);
                        TeamPlayerRecord record = new TeamPlayerRecord(pid, tid, juniorRecord,
                                r.getString(3), r.getString(4), getInteger(r, 5), date, r.getInt(7) != 0,
                                getInteger(r, 8), getInteger(r, 9), getInteger(r, 10), getInteger(r, 11),
                                r.getString(12), getInteger(r, 13), getInteger(r, 14), getInteger(r, 15),
                                getInteger(r, 16), talent, r.getInt(18) != 0, r.getString(19),
                                r.getString(20), r.getInt(21) != 0, getInteger(r, 22),
                                r.getInt(23) != 0, rows);
                        records.put(Integer.valueOf(pid), record);
                    }
                }
            }
            return records;
        }
    }

    private static void setInteger(PreparedStatement statement, int index, Integer value) throws SQLException {
        if (value == null) statement.setNull(index, java.sql.Types.INTEGER);
        else statement.setInt(index, value.intValue());
    }

    private static Integer getInteger(ResultSet result, int index) throws SQLException {
        int value = result.getInt(index);
        return result.wasNull() ? null : Integer.valueOf(value);
    }

    public Map<Integer,String> load(int tid,String recordType,int snapshotRound) throws SQLException {
        try (Connection c = database.openConnection()) {
            return loadWithinTransaction(c, tid, recordType, snapshotRound);
        }
    }

    /** Reads one legacy compatibility row for lazy migration of a single player. */
    public String loadPlayer(int tid, String recordType, int pid) throws SQLException {
        validate(tid, recordType, 0);
        if (pid < 0) throw new IllegalArgumentException("pid must be non-negative");
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT serialized_data FROM team_player WHERE tid=? AND pid=? AND record_type=? AND snapshot_round=0")) {
            q.setInt(1, tid);
            q.setInt(2, pid);
            q.setString(3, recordType);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    /**
     * Loads only the current and immediately previous player snapshots.
     * Older training history is fetched separately when the user expands it.
     * The recursive query caps the returned serialized fields, avoiding the
     * transfer and parsing of the complete historical chain on the main page.
     */
    public Map<Integer,String> loadSummary(int tid,String recordType,int snapshotRound) throws SQLException {
        validate(tid,recordType,snapshotRound);
        Map<Integer,String> result=new LinkedHashMap<Integer,String>();
        final int maxFields=78;
        String sql =
            "WITH RECURSIVE fields(pid,rest,n,prefix) AS (" +
            " SELECT pid,serialized_data || ',',0,'' FROM team_player" +
            " WHERE tid=? AND record_type=? AND snapshot_round=?" +
            " UNION ALL" +
            " SELECT pid,substr(rest,instr(rest,',')+1),n+1," +
            " CASE WHEN n=0 THEN substr(rest,1,instr(rest,',')-1)" +
            " ELSE prefix || ',' || substr(rest,1,instr(rest,',')-1) END" +
            " FROM fields WHERE instr(rest,',')>0 AND n<" + maxFields +
            ") SELECT pid,prefix FROM fields" +
            " WHERE n=" + maxFields + " OR instr(rest,',')=0 ORDER BY pid";
        try(Connection c=database.openConnection();
            PreparedStatement q=c.prepareStatement(sql)) {
            q.setInt(1,tid); q.setString(2,recordType); q.setInt(3,snapshotRound);
            try(ResultSet r=q.executeQuery()) {
                while(r.next()) result.put(r.getInt(1),r.getString(2));
            }
        }
        return result;
    }

    public Map<Integer,String> loadWithinTransaction(Connection c,int tid,String recordType,int snapshotRound)
            throws SQLException {
        validate(tid,recordType,snapshotRound);
        Map<Integer,String> result=new LinkedHashMap<Integer,String>();
        try(PreparedStatement q=c.prepareStatement(
                "SELECT pid,serialized_data FROM team_player WHERE tid=? AND record_type=? AND snapshot_round=? ORDER BY pid")) {
            q.setInt(1,tid);q.setString(2,recordType);q.setInt(3,snapshotRound);
            try(ResultSet r=q.executeQuery()){while(r.next())result.put(r.getInt(1),r.getString(2));}
        }
        return result;
    }

    public boolean replacePlayersIfUnchanged(int tid,Map<Integer,String> expected,Map<Integer,String> updated)
            throws SQLException {
        if (expected == null || updated == null) throw new IllegalArgumentException("Player maps are required");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                Map<Integer,String> current = loadWithinTransaction(c, tid, "PLAYER", 0);
                if (!current.equals(expected)) {
                    c.rollback();
                    return false;
                }
                saveWithinTransaction(c, tid, "PLAYER", 0, updated);
                c.commit();
                return true;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot safely replace player data for tid " + tid, e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public List<String> listBackupFiles(int tid) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        List<String> paths = new ArrayList<String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT source_path FROM team_player_document WHERE tid=? AND snapshot_round>0 AND source_path LIKE 'backup/%' ORDER BY snapshot_round,source_path")) {
            q.setInt(1, tid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    String source = r.getString(1);
                    paths.add(source.substring("backup/".length()));
                }
            }
        }
        return Collections.unmodifiableList(paths);
    }

    public void deleteTestPlayer(int tid) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM team_player WHERE tid=? AND pid=0 AND record_type='PLAYER'")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM team_player_snapshot_extension WHERE tid=? AND pid=0 AND record_type='PLAYER'")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM team_player_snapshot WHERE tid=? AND pid=0 AND record_type='PLAYER'")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM team_player_relational WHERE tid=? AND pid=0 AND record_type='PLAYER'")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM player_group_assignment WHERE tid=? AND pid=0")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            try (PreparedStatement d = c.prepareStatement(
                    "DELETE FROM team_player_document WHERE tid=? AND source_path LIKE 'prueba/%'")) {
                d.setInt(1, tid);
                d.executeUpdate();
            }
            c.commit();
        } catch (SQLException e) {
            throw e;
        }
    }

    public void deleteTeam(int tid) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                String[] tables = {"team_player", "team_player_extension", "team_player_document", "team_player_snapshot_extension", "team_player_snapshot", "team_player_relational", "player_group_assignment"};
                for (String table : tables) {
                    try (PreparedStatement d = c.prepareStatement("DELETE FROM " + table + " WHERE tid=?")) {
                        d.setInt(1, tid);
                        d.executeUpdate();
                    }
                }
                try (PreparedStatement d = c.prepareStatement(
                        "DELETE FROM player_transfer_provenance WHERE destination_tid=?")) {
                    d.setInt(1, tid);
                    d.executeUpdate();
                }
                try (PreparedStatement d = c.prepareStatement(
                        "DELETE FROM player_transfer_lookup_pending WHERE destination_tid=?")) {
                    d.setInt(1, tid);
                    d.executeUpdate();
                }
                try (PreparedStatement d = c.prepareStatement(
                        "DELETE FROM player_transfer_lookup_none WHERE destination_tid=?")) {
                    d.setInt(1, tid);
                    d.executeUpdate();
                }
                c.commit();
            } catch (SQLException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
            }
        }
    }


    /**
     * Loads a player snapshot and transfer metadata in one statement.
     * Missing provenance remains null for records created before provenance tracking.
     */
    /**
     * Loads the player record and the latest incoming-transfer episode strictly
     * before the next club's transfer boundary. A null boundary selects the
     * latest episode and is used only for the current player detail.
     */
    public FormerClubPlayerRecord loadFormerClubPlayerRecord(int tid, int pid) throws SQLException {
        return loadFormerClubPlayerRecord(tid, pid, null);
    }

    public FormerClubPlayerRecord loadFormerClubPlayerRecord(int tid, int pid, Integer beforeRound) throws SQLException {
        if (tid <= 0 || pid <= 0) throw new IllegalArgumentException("tid and pid must be positive");
        String sql =
                "WITH selected_episode AS (" +
                " SELECT transfer_round,seller_tid FROM player_transfer_provenance" +
                " WHERE destination_tid=? AND pid=? AND (? IS NULL OR transfer_round<?)" +
                " ORDER BY transfer_round DESC LIMIT 1)," +
                " next_episode AS (" +
                " SELECT MIN(transfer_round) AS next_round FROM player_transfer_provenance" +
                " WHERE destination_tid=? AND pid=? AND ? IS NOT NULL AND transfer_round>=?)" +
                " SELECT (SELECT transfer_round FROM selected_episode)," +
                " (SELECT seller_tid FROM selected_episode)," +
                " (SELECT next_round FROM next_episode)";
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql)) {
            q.setInt(1, tid);
            q.setInt(2, pid);
            if (beforeRound == null) {
                q.setNull(3, java.sql.Types.INTEGER);
                q.setNull(4, java.sql.Types.INTEGER);
            } else {
                q.setInt(3, beforeRound.intValue());
                q.setInt(4, beforeRound.intValue());
            }
            q.setInt(5, tid);
            q.setInt(6, pid);
            if (beforeRound == null) {
                q.setNull(7, java.sql.Types.INTEGER);
                q.setNull(8, java.sql.Types.INTEGER);
            } else {
                q.setInt(7, beforeRound.intValue());
                q.setInt(8, beforeRound.intValue());
            }
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                int roundValue = r.getInt(1);
                Integer round = r.wasNull() ? null : Integer.valueOf(roundValue);
                int sellerValue = r.getInt(2);
                Integer seller = r.wasNull() ? null : Integer.valueOf(sellerValue);
                int nextValue = r.getInt(3);
                Integer nextRound = r.wasNull() ? null : Integer.valueOf(nextValue);
                TeamPlayerRecord currentRecord = loadRelational(c, tid, "PLAYER", 0,
                        Integer.valueOf(pid)).get(Integer.valueOf(pid));
                TeamPlayerRecord historicalRecord = loadRelational(c, tid, "PLAYER_HISTORY", 0,
                        Integer.valueOf(pid)).get(Integer.valueOf(pid));
                if (currentRecord != null && historicalRecord != null) {
                    throw new SQLException("Player exists in both current and historical records for tid " + tid + ", pid " + pid);
                }
                return currentRecord == null && historicalRecord == null ? null
                        : new FormerClubPlayerRecord(currentRecord, historicalRecord, round, seller, nextRound);
            }
        }
    }

    public String load(int tid,int pid,String recordType) throws SQLException {
        validate(tid,recordType,0);
        try(Connection c=database.openConnection();
            PreparedStatement q=c.prepareStatement(
                "SELECT serialized_data FROM team_player WHERE tid=? AND pid=? AND record_type=? AND snapshot_round=0")) {
            q.setInt(1,tid);q.setInt(2,pid);q.setString(3,recordType);
            try(ResultSet r=q.executeQuery()){return r.next()?r.getString(1):null;}
        }
    }

    /** Imports team and junior documents directly into their typed relational tables. */
    public void migrateLegacy(SqlitePropertiesStore legacy, File root) throws IOException, SQLException {
        if (root == null) throw new IllegalArgumentException("root is required");
        Map<String, File> sourceFiles = LegacyPropertiesFiles.list(root, null, true);
        List<String> documents = new ArrayList<String>();
        for (String path : sourceFiles.keySet()) if (isManagedPath(path)) documents.add(path);

        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                boolean done;
                boolean testPlayersDone;
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1, "team_players_legacy_imported");
                    try (ResultSet r = q.executeQuery()) { done = r.next(); }
                }
                try (PreparedStatement q = c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1, "test_players_legacy_imported");
                    try (ResultSet r = q.executeQuery()) { testPlayersDone = r.next(); }
                }
                for (String path : documents) {
                    boolean testPath = path.replace('\\', '/').startsWith("prueba/");
                    if (testPath ? !testPlayersDone : !done) {
                        File source = sourceFiles.get(path);
                        migrateDocument(c, path, LegacyPropertiesFiles.load(source), source);
                    }
                }
                if (!done) try (PreparedStatement i = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    i.setString(1, "team_players_legacy_imported");
                    i.setLong(2, System.currentTimeMillis());
                    i.executeUpdate();
                }
                if (!testPlayersDone) try (PreparedStatement i = c.prepareStatement(
                        "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    i.setString(1, "test_players_legacy_imported");
                    i.setLong(2, System.currentTimeMillis());
                    i.executeUpdate();
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof IOException) throw (IOException) e;
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("Team player relational import failed", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
        // Original files are read-only recovery copies and are never retired here.
    }

    static boolean isPlayerGroupAssignmentDocument(Properties properties) {
        if (properties == null || properties.isEmpty()) return false;
        for (String key : properties.stringPropertyNames()) {
            if (!PID.matcher(key).matches()) return false;
            String serialized = properties.getProperty(key);
            if (serialized == null) return false;
            String[] fields = serialized.split(",", -1);
            if (fields.length < 3 || fields.length > 6) return false;
            String group = fields[2];
            if (!"GK".equals(group) && !"DEF".equals(group) && !"MID".equals(group)
                    && !"ATT".equals(group) && !"BANQUILLO".equals(group) && !"OTRA".equals(group)) {
                return false;
            }
        }
        return true;
    }

    private void migrateDocument(Connection c, String path, Properties properties, File source)
            throws SQLException {
        if (properties == null) throw new SQLException("Missing team player source file: " + path);
        Matcher m = PATH.matcher(path.replace('\\', '/'));
        if (!m.matches()) return;
        // Numeric team files may instead contain group assignments.
        if (isPlayerGroupAssignmentDocument(properties)) return;

        final int tid;
        final int round;
        try {
            tid = Integer.parseInt(m.group(1));
            round = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        } catch (NumberFormatException invalidPath) {
            throw new SQLException("Invalid team or snapshot round in " + path, invalidPath);
        }
        boolean historical = m.group(3) != null || m.group(6) != null;
        boolean juvenile = m.group(4) != null || m.group(5) != null;
        String type = juvenile ? (historical ? "JUVENILE_HISTORY" : "JUVENILE")
                : (historical ? "PLAYER_HISTORY" : "PLAYER");

        Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
        com.formulamanager.sokker.entity.Usuario owner =
                new com.formulamanager.sokker.entity.Usuario(Integer.valueOf(tid), null);
        for (String key : properties.stringPropertyNames()) {
            if (!PID.matcher(key).matches()) continue;
            final int pid;
            try {
                pid = Integer.parseInt(key);
            } catch (NumberFormatException invalidPid) {
                throw new SQLException("Invalid player PID in " + path + ": " + key, invalidPid);
            }
            if (pid < 0) throw new SQLException("Negative player PID in " + path + ": " + key);
            String serialized = properties.getProperty(key);
            if (serialized == null) throw new SQLException("Null player payload in " + path + " for PID " + pid);
            try {
                java.util.List<String> fields = java.util.Arrays.asList(serialized.split(",", -1));
                com.formulamanager.sokker.entity.Jugador entity;
                if (juvenile) {
                    entity = new com.formulamanager.sokker.entity.Juvenil(Integer.valueOf(pid),
                            fields, true, null, owner);
                } else {
                    entity = new com.formulamanager.sokker.entity.Jugador(Integer.valueOf(pid),
                            fields, true, null, null, owner, null, null);
                }
                entity.setTid(Integer.valueOf(tid));
                TeamPlayerRecord record = TeamPlayerRecord.fromEntity(entity);
                if (record.pid != pid || record.tid != tid || record.junior != juvenile) {
                    throw new IllegalArgumentException("Parsed identity or model type does not match source key");
                }
                records.put(Integer.valueOf(pid), record);
            } catch (RuntimeException malformed) {
                throw new SQLException("Cannot parse " + type + " in " + path + " for PID " + pid, malformed);
            }
        }

        saveRelationalWithinTransaction(c, tid, type, round, records);
        // Preserve the actual source identity (including backup/ and prueba/ prefixes).
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_document WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            d.setInt(1, tid); d.setString(2, type); d.setInt(3, round); d.executeUpdate();
        }
        try (PreparedStatement document = c.prepareStatement(
                "INSERT INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) VALUES(?,?,?,?,?)")) {
            document.setString(1, path); document.setInt(2, tid); document.setString(3, type);
            document.setInt(4, round); document.setLong(5, source.lastModified()); document.executeUpdate();
        }

        Properties expectedExtensions = new Properties();
        try (PreparedStatement delete = c.prepareStatement(
                "DELETE FROM team_player_extension WHERE tid=? AND record_type=? AND snapshot_round=?");
             PreparedStatement insert = c.prepareStatement(
                "INSERT INTO team_player_extension(tid,record_type,snapshot_round,property_key,property_value) VALUES(?,?,?,?,?)")) {
            delete.setInt(1, tid); delete.setString(2, type); delete.setInt(3, round); delete.executeUpdate();
            boolean testUserDocument = path.replace('\\', '/').startsWith("prueba/");
            for (String key : properties.stringPropertyNames()) {
                // prueba/<tid>.properties is a shared legacy container: numeric
                // keys are team players, while every non-numeric key belongs
                // to the test Usuario and is normalized by UserDAO.
                if (PID.matcher(key).matches() || testUserDocument) continue;
                String value = properties.getProperty(key);
                expectedExtensions.setProperty(key, value);
                insert.setInt(1, tid); insert.setString(2, type); insert.setInt(3, round);
                insert.setString(4, key); insert.setString(5, value); insert.addBatch();
            }
            insert.executeBatch();
        }

        Map<Integer, TeamPlayerRecord> verified = loadRelational(c, tid, type, round, null);
        if (!verified.equals(records)) {
            throw new SQLException("Typed player round-trip mismatch in " + path
                    + " (TID " + tid + ", type " + type + ", snapshot " + round + ")");
        }
        Properties actualExtensions = new Properties();
        try (PreparedStatement query = c.prepareStatement(
                "SELECT property_key,property_value FROM team_player_extension " +
                "WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            query.setInt(1, tid); query.setString(2, type); query.setInt(3, round);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) actualExtensions.setProperty(result.getString(1), result.getString(2));
            }
        }
        if (!expectedExtensions.equals(actualExtensions)) {
            throw new SQLException("Document extension round-trip mismatch in " + path);
        }
        try {
            LegacyPropertiesFiles.recordImport(c, path, source, "TEAM_PLAYER");
        } catch (IOException changedSource) {
            throw new SQLException("Cannot checksum player source " + path, changedSource);
        }
    }


    /** All teams with any managed player/junior document, including backup-only teams. */
    public List<Integer> listManagedTeamIds() throws SQLException {
        List<Integer> tids = new ArrayList<Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT DISTINCT tid FROM team_player_document " +
                 "WHERE record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY') ORDER BY tid");
             ResultSet r = q.executeQuery()) {
            while (r.next()) tids.add(Integer.valueOf(r.getInt(1)));
        }
        return Collections.unmodifiableList(tids);
    }

    /** Distinct numbered backup rounds for every player/junior document of a team. */
    public List<Integer> listBackupRounds(int tid) throws SQLException {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        List<Integer> rounds = new ArrayList<Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT DISTINCT snapshot_round FROM team_player_document " +
                 "WHERE tid=? AND snapshot_round>0 AND source_path LIKE 'backup/%' ORDER BY snapshot_round")) {
            q.setInt(1, tid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) rounds.add(Integer.valueOf(r.getInt(1)));
            }
        }
        return Collections.unmodifiableList(rounds);
    }

    public List<Integer> listTeamIds() throws SQLException {
        List<Integer> tids = new ArrayList<Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT DISTINCT tid FROM team_player_document WHERE record_type='PLAYER' AND snapshot_round=0 ORDER BY tid");
             ResultSet r = q.executeQuery()) {
            while (r.next()) tids.add(Integer.valueOf(r.getInt(1)));
        }
        return Collections.unmodifiableList(tids);
    }

    public List<Integer> listRecentTeamIds(long since) throws SQLException {
        List<Integer> tids = new ArrayList<Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT DISTINCT tid FROM team_player_document WHERE record_type='PLAYER' AND snapshot_round=0 AND updated_at>? ORDER BY updated_at DESC,tid")) {
            q.setLong(1, since);
            try (ResultSet r = q.executeQuery()) { while (r.next()) tids.add(Integer.valueOf(r.getInt(1))); }
        }
        return Collections.unmodifiableList(tids);
    }

    private static String canonicalPath(int tid,String type,int round) {
        String prefix = round > 0 ? "backup/" : "";
        String number = String.valueOf(tid) + (round > 0 ? "_" + round : "");
        String suffix = "PLAYER".equals(type) ? ""
                : "PLAYER_HISTORY".equals(type) ? "_historico"
                : "JUVENILE".equals(type) ? "_juveniles" : "_historico_juveniles";
        return prefix + number + suffix + ".properties";
    }

    private static void validate(int tid,String type,int round) {
        if(tid<=0)throw new IllegalArgumentException("tid must be positive");
        if(!"PLAYER".equals(type)&&!"PLAYER_HISTORY".equals(type)&&!"JUVENILE".equals(type)&&!"JUVENILE_HISTORY".equals(type))
            throw new IllegalArgumentException("Invalid team player record type: "+type);
        if(round<0)throw new IllegalArgumentException("snapshot round cannot be negative");
    }
}
