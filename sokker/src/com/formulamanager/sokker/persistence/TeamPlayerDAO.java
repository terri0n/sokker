package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Team-owned Asistente player and junior records. Player identity is (tid,pid). */
public final class TeamPlayerDAO {
    private static final Pattern PATH = Pattern.compile("^(?:backup/)?(?:prueba/)?([0-9]+)(?:_([0-9]+))?(?:(_historico)(_juveniles)?|(_juveniles)(_historico)?)?\\.properties$");
    private static final Pattern PID = Pattern.compile("[0-9]+");
    private final SqliteDatabase database;

    /** A player snapshot and its transfer provenance read from one SQLite query. */
    public static final class PlayerTransferRecord {
        private final String serializedData;
        private final Integer transferRound;
        private final Integer sellerTid;
        private PlayerTransferRecord(String data, Integer round, Integer seller) {
            serializedData=data; transferRound=round; sellerTid=seller;
        }
        public String getSerializedData() { return serializedData; }
        public Integer getTransferRound() { return transferRound; }
        public Integer getSellerTid() { return sellerTid; }
    }

    /** Both possible seller snapshots plus the seller's incoming-transfer provenance. */
    public static final class FormerClubPlayerRecord {
        private final String current;
        private final String historical;
        private final Integer transferRound;
        private final Integer sellerTid;
        private FormerClubPlayerRecord(String current, String historical, Integer round, Integer seller) {
            this.current=current; this.historical=historical; transferRound=round; sellerTid=seller;
        }
        public String getCurrent() { return current; }
        public String getHistorical() { return historical; }
        public Integer getTransferRound() { return transferRound; }
        public Integer getSellerTid() { return sellerTid; }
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
        save(tid, recordType, snapshotRound, players, transferRounds, null, null);
    }

    public void save(int tid,String recordType,int snapshotRound,Map<Integer,String> players,
            Map<Integer,Integer> transferRounds, Map<Integer,Integer> sellerTids,
            Map<Integer,String> sellerLogins) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveWithinTransaction(c, tid, recordType, snapshotRound, players,
                        transferRounds, sellerTids, sellerLogins, false);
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
        saveWithinTransaction(c, tid, recordType, snapshotRound, players,
                transferRounds, sellerTids, null, deferTransferCleanup);
    }

    public void saveWithinTransaction(Connection c,int tid,String recordType,int snapshotRound,
            Map<Integer,String> players, Map<Integer,Integer> transferRounds,
            Map<Integer,Integer> sellerTids, Map<Integer,String> sellerLogins,
            boolean deferTransferCleanup) throws SQLException {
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
        if (sellerLogins != null && tid > 0) {
            try (PreparedStatement p = c.prepareStatement(
                    "UPDATE player_transfer_provenance SET seller_login=?,updated_at=? " +
                    "WHERE destination_tid=? AND pid=? AND transfer_round=?")) {
                for (Map.Entry<Integer,String> seller : sellerLogins.entrySet()) {
                    if (seller.getKey() == null || seller.getKey().intValue() <= 0
                            || seller.getValue() == null || seller.getValue().trim().length() == 0
                            || transferRounds == null || !transferRounds.containsKey(seller.getKey())) {
                        throw new IllegalArgumentException("Invalid or incomplete seller account provenance");
                    }
                    p.setString(1, seller.getValue());
                    p.setLong(2, System.currentTimeMillis());
                    p.setInt(3, tid);
                    p.setInt(4, seller.getKey().intValue());
                    p.setInt(5, transferRounds.get(seller.getKey()).intValue());
                    p.addBatch();
                }
                int[] updated = p.executeBatch();
                for (int count : updated) {
                    if (count == 0) throw new SQLException("Seller account provenance has no matching transfer boundary");
                }
            }
        }
    }

    public void cleanupTransferProvenanceWithinTransaction(Connection c, int tid) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_provenance WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT pid FROM team_player WHERE tid=? AND record_type IN ('PLAYER','PLAYER_HISTORY') AND snapshot_round=0)")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.executeUpdate();
        }
    }

    public Map<Integer,Integer> loadTransferRounds(int destinationTid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        Map<Integer,Integer> result = new LinkedHashMap<Integer,Integer>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT pid,MAX(transfer_round) FROM player_transfer_provenance WHERE destination_tid=? GROUP BY pid")) {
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
                     "WHERE p.destination_tid=? AND p.seller_tid IS NOT NULL")) {
            q.setInt(1, destinationTid);
            q.setInt(2, destinationTid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) result.put(Integer.valueOf(r.getInt(1)), Integer.valueOf(r.getInt(2)));
            }
        }
        return result;
    }

    public Map<Integer,String> loadTransferSellerLogins(int destinationTid) throws SQLException {
        if (destinationTid <= 0) throw new IllegalArgumentException("destination tid must be positive");
        Map<Integer,String> result = new LinkedHashMap<Integer,String>();
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT p.pid,p.seller_login FROM player_transfer_provenance p " +
                     "JOIN (SELECT pid,MAX(transfer_round) transfer_round FROM player_transfer_provenance " +
                     "WHERE destination_tid=? GROUP BY pid) latest " +
                     "ON latest.pid=p.pid AND latest.transfer_round=p.transfer_round " +
                     "WHERE p.destination_tid=? AND p.seller_login IS NOT NULL")) {
            q.setInt(1, destinationTid);
            q.setInt(2, destinationTid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) result.put(Integer.valueOf(r.getInt(1)), r.getString(2));
            }
        }
        return result;
    }

    public Integer loadTransferSellerTid(int destinationTid, int pid) throws SQLException {
        if (destinationTid <= 0 || pid <= 0) return null;
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT seller_tid FROM player_transfer_provenance WHERE destination_tid=? AND pid=? ORDER BY transfer_round DESC LIMIT 1")) {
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
                     "SELECT transfer_round FROM player_transfer_provenance WHERE destination_tid=? AND pid=? ORDER BY transfer_round DESC LIMIT 1")) {
            q.setInt(1, destinationTid);
            q.setInt(2, pid);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? Integer.valueOf(r.getInt(1)) : null;
            }
        }
    }

    public Map<Integer,String> load(int tid,String recordType,int snapshotRound) throws SQLException {
        try (Connection c = database.openConnection()) {
            return loadWithinTransaction(c, tid, recordType, snapshotRound);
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
                String[] tables = {"team_player", "team_player_extension", "team_player_document", "player_group_assignment"};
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
    public PlayerTransferRecord loadPlayerTransferRecord(int tid, int pid, String recordType) throws SQLException {
        validate(tid, recordType, 0);
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(
                 "SELECT tp.serialized_data,p.transfer_round,p.seller_tid,p.seller_login " +
                 "FROM team_player tp LEFT JOIN player_transfer_provenance p " +
                 "ON p.destination_tid=tp.tid AND p.pid=tp.pid " +
                 "AND p.transfer_round=(SELECT MAX(p2.transfer_round) FROM player_transfer_provenance p2 " +
                 "WHERE p2.destination_tid=tp.tid AND p2.pid=tp.pid) " +
                 "WHERE tp.tid=? AND tp.pid=? AND tp.record_type=? AND tp.snapshot_round=0")) {
            q.setInt(1, tid); q.setInt(2, pid); q.setString(3, recordType);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) return null;
                int roundValue = r.getInt(2);
                Integer round = r.wasNull() ? null : Integer.valueOf(roundValue);
                int sellerValue = r.getInt(3);
                Integer seller = r.wasNull() ? null : Integer.valueOf(sellerValue);
                return new PlayerTransferRecord(r.getString(1), round, seller, r.getString(4));
            }
        }
    }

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
        String current = null, historical = null;
        Integer round = null, seller = null;
        String episodeSellerLogin = null;
        String episodeSql = "SELECT transfer_round,seller_tid,seller_login FROM player_transfer_provenance " +
                "WHERE destination_tid=? AND pid=? " +
                (beforeRound == null ? "ORDER BY transfer_round DESC LIMIT 1" : "AND transfer_round<? ORDER BY transfer_round DESC LIMIT 1");
        try (Connection c = database.openConnection()) {
            try (PreparedStatement q = c.prepareStatement(episodeSql)) {
                q.setInt(1, tid); q.setInt(2, pid);
                if (beforeRound != null) q.setInt(3, beforeRound.intValue());
                try (ResultSet r = q.executeQuery()) {
                    if (r.next()) {
                        round = Integer.valueOf(r.getInt(1));
                        int sellerValue = r.getInt(2);
                        seller = r.wasNull() ? null : Integer.valueOf(sellerValue);
                        String sellerLogin = r.getString(3);
                        if (sellerLogin != null && sellerLogin.trim().length() > 0) {
                            episodeSellerLogin = sellerLogin;
                        }
                    }
                }
            }
            if (beforeRound != null && round == null) {
                try (PreparedStatement q = c.prepareStatement(
                        "SELECT 1 FROM player_transfer_provenance WHERE destination_tid=? AND pid=? LIMIT 1")) {
                    q.setInt(1, tid); q.setInt(2, pid);
                    try (ResultSet r = q.executeQuery()) {
                        if (r.next()) {
                            throw new SQLException("No se conserva la procedencia de una etapa anterior del jugador "
                                    + pid + " en el club " + tid + " antes de la jornada " + beforeRound);
                        }
                    }
                }
            }
            try (PreparedStatement q = c.prepareStatement(
                    "SELECT record_type,serialized_data FROM team_player " +
                    "WHERE tid=? AND pid=? AND snapshot_round=0 " +
                    "AND record_type IN ('PLAYER','PLAYER_HISTORY')")) {
                q.setInt(1, tid); q.setInt(2, pid);
                try (ResultSet r = q.executeQuery()) {
                    while (r.next()) {
                        String type = r.getString(1);
                        if ("PLAYER".equals(type)) {
                            if (current != null) throw new SQLException("Duplicate current player record for tid " + tid + ", pid " + pid);
                            current = r.getString(2);
                        } else if ("PLAYER_HISTORY".equals(type)) {
                            if (historical != null) throw new SQLException("Duplicate historical player record for tid " + tid + ", pid " + pid);
                            historical = r.getString(2);
                        } else throw new SQLException("Unexpected player record type: " + type);
                    }
                }
            }
        }
        if (current != null && historical != null) {
            throw new SQLException("Player exists in both current and historical records for tid " + tid + ", pid " + pid);
        }
        return current == null && historical == null ? null
                : new FormerClubPlayerRecord(current, historical, round, seller, episodeSellerLogin);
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

    /** Imports every existing team player/junior file while retaining the source files as backups. */
    public void migrateLegacy(SqlitePropertiesStore legacy,File root) throws IOException,SQLException {
        List<String> documents=new ArrayList<String>();
        for(String path:legacy.list(null,null))if(isManagedPath(path))documents.add(path);
        try(Connection c=database.openConnection()) {
            c.setAutoCommit(false);
            try {
                boolean done;
                boolean testPlayersDone;
                try(PreparedStatement q=c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1,"team_players_legacy_imported");
                    try(ResultSet r=q.executeQuery()){done=r.next();}
                }
                try(PreparedStatement q=c.prepareStatement("SELECT 1 FROM migration_marker WHERE name=?")) {
                    q.setString(1,"test_players_legacy_imported");
                    try(ResultSet r=q.executeQuery()){testPlayersDone=r.next();}
                }
                for(String path:documents) {
                    boolean testPlayerPath = path.replace('\\','/').startsWith("prueba/");
                    if(testPlayerPath ? !testPlayersDone : !done) {
                        migrateDocument(c,path,legacy.load(c,path),legacy.lastModified(c,path));
                    }
                }
                if(!done)try(PreparedStatement i=c.prepareStatement("INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    i.setString(1,"team_players_legacy_imported");i.setLong(2,System.currentTimeMillis());i.executeUpdate();
                }
                if(!testPlayersDone)try(PreparedStatement i=c.prepareStatement("INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
                    i.setString(1,"test_players_legacy_imported");i.setLong(2,System.currentTimeMillis());i.executeUpdate();
                }
                c.commit();
            } catch(Exception e) {
                c.rollback();
                if(e instanceof IOException)throw (IOException)e;
                if(e instanceof SQLException)throw (SQLException)e;
                throw new SQLException("Team player migration failed",e);
            } finally {c.setAutoCommit(true);}
        }
        // Keep original production files intact. Import completion is not
        // sufficient evidence to retire a source; retirement requires a
        // separate explicit approval after independent verification.

    }

    private void migrateDocument(Connection c,String path,Properties properties,long updatedAt) throws SQLException {
        if(properties==null)throw new SQLException("Missing imported team player file: "+path);
        Matcher m=PATH.matcher(path.replace('\\','/'));
        if(!m.matches())return;
        int tid=Integer.parseInt(m.group(1));
        int round=m.group(2)==null?0:Integer.parseInt(m.group(2));
        boolean historical=m.group(3)!=null||m.group(6)!=null,juvenile=m.group(4)!=null||m.group(5)!=null;
        String type=juvenile?(historical?"JUVENILE_HISTORY":"JUVENILE"):(historical?"PLAYER_HISTORY":"PLAYER");
        Map<Integer,String> players=new LinkedHashMap<Integer,String>();
        for(String key:properties.stringPropertyNames()) {
            if(PID.matcher(key).matches()) {
                int pid=Integer.parseInt(key);
                if(pid<0)throw new SQLException("Invalid player PID in "+path+": "+key);
                players.put(pid,properties.getProperty(key));
            } else if (!path.replace('\\','/').startsWith("prueba/")) {
                try(PreparedStatement extension=c.prepareStatement(
                        "INSERT OR REPLACE INTO team_player_extension(tid,record_type,snapshot_round,property_key,property_value) VALUES(?,?,?,?,?)")) {
                    extension.setInt(1,tid);extension.setString(2,type);extension.setInt(3,round);
                    extension.setString(4,key);extension.setString(5,properties.getProperty(key));extension.executeUpdate();
                }
            }
        }
        try(PreparedStatement document=c.prepareStatement(
                "INSERT OR REPLACE INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) VALUES(?,?,?,?,?)")) {
            document.setString(1,path); document.setInt(2,tid); document.setString(3,type);
            document.setInt(4,round); document.setLong(5,updatedAt); document.executeUpdate();
        }
        try(PreparedStatement insert=c.prepareStatement(
                "INSERT INTO team_player(tid,pid,record_type,snapshot_round,serialized_data) VALUES(?,?,?,?,?)")) {
            for(Map.Entry<Integer,String> player:players.entrySet()) {
                insert.setInt(1,tid);insert.setInt(2,player.getKey());insert.setString(3,type);
                insert.setInt(4,round);insert.setString(5,player.getValue());insert.addBatch();
            }
            insert.executeBatch();
        }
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
