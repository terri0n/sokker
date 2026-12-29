package com.formulamanager.sokker.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;

/** Team-owned Asistente player and junior records. Identity is (tid,pid,snapshot_round); record_type is classification only. */
public final class TeamPlayerDAO {
    private static final Pattern PATH = Pattern.compile("^(?:backup/)?(?:prueba/)?([0-9]+)(?:_([0-9]+))?(?:(_historico)(_juveniles)?|(_juveniles)(_historico)?)?\\.properties$");
    private static final Pattern NTDB_PATH = Pattern.compile("^([0-9]+)(?:_historico)?\\.properties$");
    private static final int NTDB_U21_OFFSET = 400; // NtdbBO.DIF_NT_U21
    private static final int NTDB_COUNTRY_COUNT = 106; // NtdbBO.paises.length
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

    /**
     * NTDB selection files share the numeric filename shape of club rosters,
     * but their dataset key is a country/selection ID, not a club TID.
     */
    public static boolean isNtdbSelectionId(int selectionId) {
        int countryId = selectionId >= NTDB_U21_OFFSET
                ? selectionId - NTDB_U21_OFFSET : selectionId;
        return countryId >= 1 && countryId <= NTDB_COUNTRY_COUNT
                && (selectionId <= NTDB_COUNTRY_COUNT
                        || (selectionId > NTDB_U21_OFFSET && selectionId <= NTDB_U21_OFFSET + NTDB_COUNTRY_COUNT));
    }

    public static boolean isNtdbDocumentPath(String path) {
        // Paths are normalized to forward slashes before reaching this helper.
        if (path == null || path.indexOf('/') >= 0) return false;
        Matcher matcher = NTDB_PATH.matcher(path);
        if (!matcher.matches()) return false;
        try { return isNtdbSelectionId(Integer.parseInt(matcher.group(1))); }
        catch (NumberFormatException invalid) { return false; }
    }

    private static boolean hasAccountForTid(Connection c, int tid) throws SQLException {
        try (PreparedStatement query = c.prepareStatement(
                "SELECT 1 FROM app_user u JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' AND CAST(a.club_tid AS INTEGER)=? LIMIT 1")) {
            query.setInt(1, tid);
            try (ResultSet result = query.executeQuery()) { return result.next(); }
        }
    }

    public boolean hasClubAccountForTid(int tid) throws SQLException {
        try (Connection c = database.openConnection()) {
            return hasAccountForTid(c, tid);
        }
    }

    public void cleanupTransferProvenanceWithinTransaction(Connection c, int tid) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_provenance WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT p.pid FROM team_player_relational p WHERE p.tid=? AND p.snapshot_round=0 AND p.record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_lookup_pending WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT p.pid FROM team_player_relational p WHERE p.tid=? AND p.snapshot_round=0 AND p.record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.executeUpdate();
        }
        try (PreparedStatement p = c.prepareStatement(
                "DELETE FROM player_transfer_lookup_none WHERE destination_tid=? " +
                "AND pid NOT IN (SELECT p.pid FROM team_player_relational p WHERE p.tid=? AND p.snapshot_round=0 AND p.record_type IN ('PLAYER','PLAYER_HISTORY'))")) {
            p.setInt(1, tid);
            p.setInt(2, tid);
            p.executeUpdate();
        }
    }

    /**
     * Moves player identities between current and historical classifications.
     * The discriminator is updated in place on the parent and dependent snapshots;
     * it is no longer part of any identity key.
     */
    public void reconcileRecordTypeWithinTransaction(Connection c, int tid,
            String sourceType, String targetType,
            Map<Integer, TeamPlayerRecord> expectedSource,
            Map<Integer, TeamPlayerRecord> expectedTarget,
            Map<Integer, TeamPlayerRecord> updatedSource,
            Map<Integer, TeamPlayerRecord> updatedTarget) throws SQLException {
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (tid <= 0 || expectedSource == null || expectedTarget == null
                || updatedSource == null || updatedTarget == null)
            throw new IllegalArgumentException("Complete typed dataset state is required");
        boolean juniorPair = "JUVENILE".equals(sourceType) && "JUVENILE_HISTORY".equals(targetType)
                || "JUVENILE_HISTORY".equals(sourceType) && "JUVENILE".equals(targetType);
        boolean playerPair = "PLAYER".equals(sourceType) && "PLAYER_HISTORY".equals(targetType)
                || "PLAYER_HISTORY".equals(sourceType) && "PLAYER".equals(targetType);
        if (!juniorPair && !playerPair) throw new IllegalArgumentException("Incompatible record type pair");

        for (Integer pid : expectedSource.keySet()) {
            if (expectedTarget.containsKey(pid))
                throw new SQLException("PID " + pid + " exists in both " + sourceType + " and " + targetType
                        + " for TID " + tid);
        }
        for (Integer pid : updatedSource.keySet()) {
            if (updatedTarget.containsKey(pid))
                throw new SQLException("Updated PID " + pid + " exists in both " + sourceType + " and " + targetType
                        + " for TID " + tid);
        }

        try (java.sql.Statement pragma = c.createStatement()) {
            pragma.execute("PRAGMA defer_foreign_keys=ON");
        }
        for (Integer pid : expectedSource.keySet()) {
            if (updatedSource.containsKey(pid)) continue;
            if (!updatedTarget.containsKey(pid)) {
                throw new SQLException("PID " + pid + " disappeared from both " + sourceType + " and "
                        + targetType + " for TID " + tid + "; refusing to discard its persisted data");
            }
            try (PreparedStatement collision = c.prepareStatement(
                    "SELECT 1 FROM team_player_relational WHERE tid=? AND pid=? AND record_type=? LIMIT 1")) {
                collision.setInt(1, tid);
                collision.setInt(2, pid.intValue());
                collision.setString(3, targetType);
                try (ResultSet result = collision.executeQuery()) {
                    if (result.next())
                        throw new SQLException("Cannot move PID " + pid + " from " + sourceType + " to "
                                + targetType + ": destination record already exists");
                }
            }
            updateRecordType(c, "team_player_relational", tid, pid.intValue(), sourceType, targetType);
            updateRecordType(c, "team_player_snapshot", tid, pid.intValue(), sourceType, targetType);
            updateRecordType(c, "team_player_snapshot_extension", tid, pid.intValue(), sourceType, targetType);
        }
    }

    private static boolean tableExists(Connection c, String tableName) throws SQLException {
        try (PreparedStatement query = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            query.setString(1, tableName);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }

    private static void updateRecordType(Connection c, String table, int tid, int pid,
            String sourceType, String targetType) throws SQLException {
        String sql = "UPDATE " + table + " SET record_type=? WHERE tid=? AND pid=? AND record_type=?";
        try (PreparedStatement update = c.prepareStatement(sql)) {
            update.setString(1, targetType);
            update.setInt(2, tid);
            update.setInt(3, pid);
            update.setString(4, sourceType);
            update.executeUpdate();
        }
    }

    /**
     * Reclassifies a player only inside the same dataset. The three player-owned
     * tables move together so every snapshot and extension remains attached to
     * the same (tid,pid); club and NT records can never be combined by PID alone.
     */
    private static void reconcileIncomingPlayerRecordTypesWithinTransaction(Connection c, int tid,
            String targetType, Map<Integer, TeamPlayerRecord> records) throws SQLException {
        if (!"PLAYER".equals(targetType)) return;
        if (records == null) throw new IllegalArgumentException("Player records are required");
        for (Map.Entry<Integer, TeamPlayerRecord> entry : records.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null
                    || entry.getKey().intValue() != entry.getValue().pid
                    || entry.getValue().datasetTid != tid) {
                throw new IllegalArgumentException("Invalid player record for TID " + tid);
            }
            reconcileSinglePlayerRecordTypeWithinTransaction(c, tid, entry.getKey().intValue(), targetType);
        }
    }

    private static void reconcileSinglePlayerRecordTypeWithinTransaction(Connection c, int tid,
            int pid, String targetType) throws SQLException {
        if (!"PLAYER".equals(targetType)) return;
        String existingType = null;
        try (PreparedStatement query = c.prepareStatement(
                "SELECT record_type FROM team_player_relational " +
                "WHERE tid=? AND pid=? AND snapshot_round=0")) {
            query.setInt(1, tid);
            query.setInt(2, pid);
            try (ResultSet result = query.executeQuery()) {
                if (result.next()) existingType = result.getString(1);
            }
        }
        if (existingType == null || targetType.equals(existingType)) return;
        if (!"PLAYER_HISTORY".equals(existingType)) {
            throw new SQLException("PID " + pid + " already exists as " + existingType
                    + " for TID " + tid + "; player record types cannot be mixed");
        }
        try (PreparedStatement collision = c.prepareStatement(
                "SELECT 1 FROM team_player_relational WHERE tid=? AND pid=? " +
                "AND record_type=? LIMIT 1")) {
            collision.setInt(1, tid);
            collision.setInt(2, pid);
            collision.setString(3, targetType);
            try (ResultSet result = collision.executeQuery()) {
                if (result.next()) {
                    throw new SQLException("Cannot move PID " + pid + " from " + existingType
                            + " to " + targetType + " for TID " + tid
                            + ": destination record already exists");
                }
            }
        }
        // Older production schemas retain record_type in physical foreign keys.
        // Defer those checks until all three related tables have been reclassified.
        try (java.sql.Statement pragma = c.createStatement()) {
            pragma.execute("PRAGMA defer_foreign_keys=ON");
        }
        updateRecordType(c, "team_player_relational", tid, pid, existingType, targetType);
        updateRecordType(c, "team_player_snapshot", tid, pid, existingType, targetType);
        updateRecordType(c, "team_player_snapshot_extension", tid, pid, existingType, targetType);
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

    /**
     * Updates only the display color of selected live player records. It deliberately
     * leaves snapshots, training history, transfer provenance and other metadata untouched.
     */
    public void updatePlayerColors(int tid, String recordType, List<Integer> pids, String color)
            throws SQLException {
        validate(tid, recordType, 0);
        if (!"PLAYER".equals(recordType) && !"PLAYER_HISTORY".equals(recordType))
            throw new IllegalArgumentException("Colors can only be changed for player datasets");
        if (pids == null || pids.isEmpty())
            throw new IllegalArgumentException("At least one player is required");
        if (color == null || !color.matches("#[0-9a-fA-F]{6}"))
            throw new IllegalArgumentException("Invalid player color");

        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try (PreparedStatement update = c.prepareStatement(
                    "UPDATE team_player_relational SET color=? " +
                    "WHERE tid=? AND record_type=? AND snapshot_round=0 AND pid=?");
                 PreparedStatement exists = c.prepareStatement(
                    "SELECT 1 FROM team_player_relational " +
                    "WHERE tid=? AND record_type=? AND snapshot_round=0 AND pid=?")) {
                for (Integer pid : pids) {
                    if (pid == null || pid.intValue() < 0)
                        throw new IllegalArgumentException("Invalid player id");
                    update.setString(1, color);
                    update.setInt(2, tid);
                    update.setString(3, recordType);
                    update.setInt(4, pid.intValue());
                    int affected = update.executeUpdate();
                    if (affected > 1)
                        throw new SQLException("Multiple player rows updated for PID " + pid + " in team " + tid);
                    if (affected == 0) {
                        exists.setInt(1, tid);
                        exists.setString(2, recordType);
                        exists.setInt(3, pid.intValue());
                        try (ResultSet found = exists.executeQuery()) {
                            if (!found.next())
                                throw new SQLException("Player " + pid + " not found in " + recordType + " for team " + tid);
                        }
                    }
                }
                upsertTeamPlayerDocument(c, tid, recordType, 0);
                c.commit();
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            } finally {
                c.setAutoCommit(true);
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
     * Incremental team save. Existing snapshots before lastUpdatedRound are
     * immutable: neither their rows nor their extension rows are updated,
     * deleted, or reinserted. Missing historical rounds are appended with a
     * stable physical index; readers order by round_no, not by that index.
     */
    public void saveTrainingSnapshotsWithinTransaction(Connection c, int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records, int lastUpdatedRound) throws SQLException {
        validate(tid, recordType, 0);
        if (c == null || c.getAutoCommit()) throw new IllegalArgumentException("An active transaction is required");
        if (records == null) throw new IllegalArgumentException("Player records are required");
        if (!"PLAYER".equals(recordType) && !"PLAYER_HISTORY".equals(recordType)
                && !"JUVENILE".equals(recordType) && !"JUVENILE_HISTORY".equals(recordType))
            throw new IllegalArgumentException("Unsupported incremental team dataset");

        final String coreSql = "INSERT INTO team_player_relational(tid,pid,record_type,snapshot_round,is_junior,name," +
                "assistant_group_id,country_id,updated_at,updated,cards,national_team,injury,sale_status," +
                "notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player,player_tid) " +
                "VALUES(?,?,?,0,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                "ON CONFLICT DO UPDATE SET " +
                "is_junior=excluded.is_junior,name=excluded.name," +
                "assistant_group_id=excluded.assistant_group_id," +
                "country_id=excluded.country_id,updated_at=excluded.updated_at,updated=excluded.updated," +
                "cards=excluded.cards,national_team=excluded.national_team,injury=excluded.injury," +
                "sale_status=excluded.sale_status,notes=excluded.notes,salary=excluded.salary,height=excluded.height," +
                "weight=excluded.weight,bmi=excluded.bmi,talent=excluded.talent,highlight=excluded.highlight," +
                "color=excluded.color,former_owner_login=excluded.former_owner_login,bot=excluded.bot," +
                "edition=excluded.edition,field_player=excluded.field_player,player_tid=excluded.player_tid";
        final String snapshotSql = "INSERT INTO team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index,round_no,age,value," +
                "condition_skill,speed,technique,passing,goalkeeping,defending,playmaking,scoring,injury,form," +
                "training_position,training_minutes,experience,tactical_discipline,teamwork,advanced_training," +
                "junior_level,junior_weeks) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                "ON CONFLICT DO UPDATE SET " +
                "round_no=excluded.round_no,age=excluded.age,value=excluded.value,condition_skill=excluded.condition_skill," +
                "speed=excluded.speed,technique=excluded.technique,passing=excluded.passing,goalkeeping=excluded.goalkeeping," +
                "defending=excluded.defending,playmaking=excluded.playmaking,scoring=excluded.scoring,injury=excluded.injury," +
                "form=excluded.form,training_position=excluded.training_position,training_minutes=excluded.training_minutes," +
                "experience=excluded.experience,tactical_discipline=excluded.tactical_discipline,teamwork=excluded.teamwork," +
                "advanced_training=excluded.advanced_training,junior_level=excluded.junior_level,junior_weeks=excluded.junior_weeks";
        try (PreparedStatement core = c.prepareStatement(coreSql);
             PreparedStatement snapshot = c.prepareStatement(snapshotSql);
             PreparedStatement find = c.prepareStatement(
                     "SELECT snapshot_index,round_no FROM team_player_snapshot " +
                     "WHERE tid=? AND pid=? AND record_type=? AND snapshot_round=0 AND round_no>=?");
             PreparedStatement maxIndex = c.prepareStatement(
                     "SELECT COALESCE(MAX(snapshot_index),-1) FROM team_player_snapshot " +
                     "WHERE tid=? AND pid=? AND record_type=? AND snapshot_round=0");
             PreparedStatement deleteExtensions = c.prepareStatement(
                     "DELETE FROM team_player_snapshot_extension WHERE tid=? AND pid=? AND record_type=? " +
                     "AND snapshot_round=0 AND snapshot_index=?");
             PreparedStatement extension = c.prepareStatement(
                     "INSERT INTO team_player_snapshot_extension(tid,pid,record_type,snapshot_round,snapshot_index,ordinal,value) " +
                     "VALUES(?,?,?,0,?,?,?)")) {
            for (Map.Entry<Integer, TeamPlayerRecord> entry : records.entrySet()) {
                TeamPlayerRecord record = entry.getValue();
                if (entry.getKey() == null || record == null || entry.getKey().intValue() != record.pid
                        || record.datasetTid != tid || record.junior != ("JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType)) || record.snapshots.isEmpty()) {
                    throw new IllegalArgumentException("Invalid typed player record for TID " + tid
                            + " and record type " + recordType);
                }
                core.setInt(1, tid);
                core.setInt(2, record.pid);
                core.setString(3, recordType);
                core.setInt(4, record.junior ? 1 : 0);
                core.setString(5, record.name);
                if (!record.junior) validateAssistantGroupId(c, tid, record);
                setInteger(core, 6, record.assistantGroupId);
                setInteger(core, 7, record.countryId);
                if (record.updatedAt == null) core.setNull(8, java.sql.Types.BIGINT);
                else core.setLong(8, record.updatedAt.getTime());
                core.setInt(9, record.updated ? 1 : 0);
                setInteger(core, 10, record.cards);
                setInteger(core, 11, record.nationalTeam);
                setInteger(core, 12, record.injury);
                setInteger(core, 13, record.saleStatus);
                core.setString(14, record.notes);
                setInteger(core, 15, record.salary);
                setInteger(core, 16, record.height);
                setInteger(core, 17, record.weight);
                setInteger(core, 18, record.bmi);
                if (record.talent == null) core.setNull(19, java.sql.Types.REAL);
                else core.setDouble(19, record.talent.doubleValue());
                core.setInt(20, record.highlight ? 1 : 0);
                core.setString(21, record.color);
                core.setString(22, record.formerOwnerLogin);
                core.setInt(23, record.bot ? 1 : 0);
                setInteger(core, 24, record.edition);
                core.setInt(25, record.fieldPlayer ? 1 : 0);
                core.setInt(26, record.tid);
                core.executeUpdate();
                Map<Integer, Integer> indexesByRound = new HashMap<Integer, Integer>();
                find.setInt(1, tid); find.setInt(2, record.pid); find.setString(3, recordType);
                find.setInt(4, lastUpdatedRound);
                try (ResultSet rows = find.executeQuery()) {
                    while (rows.next()) {
                        int index = rows.getInt(1);
                        int round = rows.getInt(2);
                        if (rows.wasNull()) throw new SQLException("Snapshot without round for PID " + record.pid);
                        if (indexesByRound.put(Integer.valueOf(round), Integer.valueOf(index)) != null)
                            throw new SQLException("Duplicate snapshot round " + round + " for PID " + record.pid);
                    }
                }
                maxIndex.setInt(1, tid); maxIndex.setInt(2, record.pid); maxIndex.setString(3, recordType);
                int nextIndex;
                try (ResultSet row = maxIndex.executeQuery()) {
                    nextIndex = row.next() ? row.getInt(1) + 1 : 0;
                }
                java.util.Set<Integer> seenRounds = new java.util.HashSet<Integer>();
                for (TeamPlayerRecord.Snapshot row : record.snapshots) {
                    if (row == null || row.round == null)
                        throw new SQLException("Snapshot without round for PID " + record.pid);
                    // Ignore closed weeks before consulting the database or validating duplicate rounds.
                    if (row.round.intValue() < lastUpdatedRound) continue;
                    Integer roundKey = row.round;
                    if (!seenRounds.add(roundKey))
                        throw new SQLException("Duplicate incoming snapshot round " + row.round + " for PID " + record.pid);
                    Integer existingIndex = indexesByRound.get(roundKey);
                    boolean isNew = existingIndex == null;
                    int index = isNew ? nextIndex++ : existingIndex.intValue();

                    snapshot.setInt(1, tid); snapshot.setInt(2, record.pid); snapshot.setString(3, recordType);
                    snapshot.setInt(4, 0); snapshot.setInt(5, index); setInteger(snapshot, 6, row.round);
                    setInteger(snapshot, 7, row.age); setInteger(snapshot, 8, row.value);
                    setInteger(snapshot, 9, row.condition); setInteger(snapshot, 10, row.speed);
                    setInteger(snapshot, 11, row.technique); setInteger(snapshot, 12, row.passing);
                    setInteger(snapshot, 13, row.goalkeeping); setInteger(snapshot, 14, row.defending);
                    setInteger(snapshot, 15, row.playmaking); setInteger(snapshot, 16, row.scoring);
                    setInteger(snapshot, 17, row.injury); setInteger(snapshot, 18, row.form);
                    snapshot.setString(19, row.trainingPosition);
                    if (row.trainingMinutes == null) snapshot.setNull(20, java.sql.Types.REAL);
                    else snapshot.setFloat(20, row.trainingMinutes.floatValue());
                    setInteger(snapshot, 21, row.experience); setInteger(snapshot, 22, row.tacticalDiscipline);
                    setInteger(snapshot, 23, row.teamwork); snapshot.setInt(24, row.advancedTraining ? 1 : 0);
                    setInteger(snapshot, 25, row.juniorLevel); setInteger(snapshot, 26, row.juniorWeeks);
                    snapshot.executeUpdate();

                    if (!isNew) {
                        deleteExtensions.setInt(1, tid); deleteExtensions.setInt(2, record.pid);
                        deleteExtensions.setString(3, recordType); deleteExtensions.setInt(4, index);
                        deleteExtensions.executeUpdate();
                    }
                    for (int ordinal = 0; ordinal < row.extensions.size(); ordinal++) {
                        extension.setInt(1, tid); extension.setInt(2, record.pid);
                        extension.setString(3, recordType); extension.setInt(4, index);
                        extension.setInt(5, ordinal); extension.setString(6, row.extensions.get(ordinal));
                        extension.addBatch();
                    }
                }
                extension.executeBatch();
            }
        }
        upsertTeamPlayerDocument(c, tid, recordType, 0);
    }

    /**
     * Saves exactly one player's live record without replacing or validating
     * the rest of the dataset. Closed snapshots remain immutable.
     */
    public void saveRelationalPlayer(int tid, String recordType, TeamPlayerRecord record,
            int lastUpdatedRound) throws SQLException {
        validate(tid, recordType, 0);
        if (record == null || record.pid < 0 || record.datasetTid != tid
                || record.junior != ("JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType))) {
            throw new IllegalArgumentException("Invalid typed player record for TID " + tid);
        }
        Map<Integer, TeamPlayerRecord> single = new LinkedHashMap<Integer, TeamPlayerRecord>();
        single.put(Integer.valueOf(record.pid), record);
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                reconcileSinglePlayerRecordTypeWithinTransaction(c, tid, record.pid, recordType);
                saveTrainingSnapshotsWithinTransaction(c, tid, recordType, single, lastUpdatedRound);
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
     * Replaces one live dataset with typed rows and updates its document
     * metadata in the same transaction. Document-level extensions are retained.
     */
    public void saveRelationalSnapshot(int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records, Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> sellerTids) throws SQLException {
        try (Connection c = database.openConnection()) {
            c.setAutoCommit(false);
            try {
                saveRelationalSnapshotWithinTransaction(c, tid, recordType, records,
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
    /** Compare-and-swap for a complete typed snapshot dataset. */
    public boolean replaceRelationalSnapshotIfUnchanged(int tid, String recordType, int snapshotRound,
            Map<Integer, TeamPlayerRecord> expected, Map<Integer, TeamPlayerRecord> updated)
            throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (expected == null || updated == null)
            throw new IllegalArgumentException("Expected and updated typed player maps are required");
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                Map<Integer, TeamPlayerRecord> current =
                        loadRelational(connection, tid, recordType, snapshotRound, null);
                if (!current.equals(expected)) {
                    connection.rollback();
                    return false;
                }
                saveRelationalWithinTransaction(connection, tid, recordType, snapshotRound, updated);
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    public void saveRelationalSnapshotWithinTransaction(Connection c, int tid, String recordType,
            Map<Integer, TeamPlayerRecord> records, Map<Integer, Integer> transferRounds,
            Map<Integer, Integer> sellerTids, boolean deferTransferCleanup) throws SQLException {
        boolean playerDataset = "PLAYER".equals(recordType) || "PLAYER_HISTORY".equals(recordType);
        if (!playerDataset && (transferRounds != null || sellerTids != null)) {
            throw new IllegalArgumentException("Transfer provenance belongs to player datasets");
        }
        saveTransferProvenanceWithinTransaction(c, tid, transferRounds, sellerTids, true);
        reconcileIncomingPlayerRecordTypesWithinTransaction(c, tid, recordType, records);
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
                "assistant_group_id,country_id,updated_at,updated,cards,national_team,injury,sale_status," +
                "notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player,player_tid) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        String snapshotSql = "INSERT INTO team_player_snapshot(tid,pid,record_type,snapshot_round,snapshot_index,round_no,age,value," +
                "condition_skill,speed,technique,passing,goalkeeping,defending,playmaking,scoring,injury,form," +
                "training_position,training_minutes,experience,tactical_discipline,teamwork,advanced_training," +
                "junior_level,junior_weeks) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
        String extensionSql = "INSERT INTO team_player_snapshot_extension(tid,pid,record_type,snapshot_round,snapshot_index,ordinal,value) " +
                "VALUES(?,?,?,?,?,?,?)";
        try (PreparedStatement existingType = c.prepareStatement(
                    "SELECT record_type FROM team_player_relational WHERE tid=? AND pid=? LIMIT 1");
             PreparedStatement core = c.prepareStatement(coreSql);
             PreparedStatement snapshot = c.prepareStatement(snapshotSql);
             PreparedStatement extension = c.prepareStatement(extensionSql)) {
            for (Map.Entry<Integer, TeamPlayerRecord> entry : records.entrySet()) {
                TeamPlayerRecord record = entry.getValue();
                boolean juniorRecordType = "JUVENILE".equals(recordType) || "JUVENILE_HISTORY".equals(recordType);
                if (entry.getKey() == null || record == null || entry.getKey().intValue() != record.pid
                        || record.datasetTid != tid || record.snapshots.isEmpty()
                        || record.junior != juniorRecordType) {
                    throw new IllegalArgumentException("Invalid typed player record for TID " + tid
                            + " and record type " + recordType);
                }
                existingType.setInt(1, tid);
                existingType.setInt(2, record.pid);
                try (ResultSet existing = existingType.executeQuery()) {
                    if (existing.next() && !recordType.equals(existing.getString(1))) {
                        throw new SQLException("PID " + record.pid + " already exists in "
                                + existing.getString(1) + " for TID " + tid
                                + "; reconcile the record type before saving " + recordType);
                    }
                }
                core.setInt(1, tid);
                core.setInt(2, record.pid);
                core.setString(3, recordType);
                core.setInt(4, snapshotRound);
                core.setInt(5, record.junior ? 1 : 0);
                core.setString(6, record.name);
                if (!record.junior) validateAssistantGroupId(c, tid, record);
                setInteger(core, 7, record.assistantGroupId);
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
                core.setInt(27, record.tid);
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

    /**
     * Loads only junior histories whose names are present in the requested roster.
     * The filter is applied before snapshots and extensions are materialized.
     */
    public Map<Integer, TeamPlayerRecord> loadRelationalByNames(int tid, String recordType,
            int snapshotRound, Set<String> names) throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (names == null) return loadRelational(tid, recordType, snapshotRound);
        if (names.isEmpty()) return Collections.emptyMap();
        if (names.size() > 900) throw new IllegalArgumentException("Too many junior names for a filtered read");
        StringBuilder sql = new StringBuilder(
                "SELECT pid FROM team_player_relational WHERE tid=? AND record_type=? AND snapshot_round=? AND name IN (");
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append('?');
        }
        sql.append(')');
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql.toString())) {
            q.setInt(1, tid);
            q.setString(2, recordType);
            q.setInt(3, snapshotRound);
            int parameter = 4;
            for (String name : names) q.setString(parameter++, name);
            Set<Integer> pids = new LinkedHashSet<Integer>();
            try (ResultSet rows = q.executeQuery()) {
                while (rows.next()) pids.add(Integer.valueOf(rows.getInt(1)));
            }
            if (pids.isEmpty()) return Collections.emptyMap();
            if (pids.size() > 900) throw new IllegalArgumentException("Too many matching junior records for a filtered read");
            return loadRelational(c, tid, recordType, snapshotRound, null, pids, 0, false);
        }
    }

    /**
     * Main-page read: current and previous weekly snapshots only.
     */
    public Map<Integer, TeamPlayerRecord> loadRelationalSummary(int tid, String recordType)
            throws SQLException {
        return loadRelationalSummary(tid, recordType, false, false);
    }

    /**
     * Main player-table projection. Near-POP history is opt-in and loads only
     * snapshots at or above the current level of at least one skill. The
     * per-skill calculation then stops at that skill's last lower-level row.
     */
    public Map<Integer, TeamPlayerRecord> loadRelationalSummary(int tid, String recordType,
            boolean includeJuniorTalent) throws SQLException {
        return loadRelationalSummary(tid, recordType, includeJuniorTalent, false);
    }

    public Map<Integer, TeamPlayerRecord> loadRelationalSummary(int tid, String recordType,
            boolean includeJuniorTalent, boolean includeNearPopHistory) throws SQLException {
        if (includeJuniorTalent && !("PLAYER".equals(recordType) || "PLAYER_HISTORY".equals(recordType))) {
            throw new IllegalArgumentException("Junior talent can only be joined to player datasets");
        }
        if (includeNearPopHistory && !("PLAYER".equals(recordType) || "PLAYER_HISTORY".equals(recordType))) {
            throw new IllegalArgumentException("Near-POP history can only be loaded for player datasets");
        }
        try (Connection c = database.openConnection()) {
            return loadRelational(c, tid, recordType, 0, null, null,
                    includeNearPopHistory ? 0 : 2, includeJuniorTalent, includeNearPopHistory);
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

    /**
     * Selects the union of the per-skill windows needed by near-POP indicators.
     * Each skill contributes rows at or above its current level plus its first
     * lower-level boundary row. The entity calculation stops at that boundary,
     * so older rows cannot leak into the estimate. Null levels are skipped.
     */
    private static String buildNearPopSnapshotFilter(String snapshotAlias) {
        String[] columns = { "condition_skill", "speed", "technique", "passing",
                "goalkeeping", "defending", "playmaking", "scoring" };
        StringBuilder filter = new StringBuilder("AND (");
        for (int i = 0; i < columns.length; i++) {
            if (i > 0) filter.append(" OR ");
            String column = columns[i];
            String currentRow = " FROM team_player_snapshot cur WHERE cur.tid=" + snapshotAlias + ".tid"
                    + " AND cur.pid=" + snapshotAlias + ".pid"
                    + " AND cur.record_type=" + snapshotAlias + ".record_type"
                    + " AND cur.snapshot_round=" + snapshotAlias + ".snapshot_round"
                    + " ORDER BY cur.round_no DESC,cur.snapshot_index ASC LIMIT 1)";
            String currentValue = "(SELECT cur." + column + currentRow;
            String currentRound = "(SELECT cur.round_no" + currentRow;
            String boundaryRound = "(SELECT MAX(prev.round_no) FROM team_player_snapshot prev"
                    + " WHERE prev.tid=" + snapshotAlias + ".tid"
                    + " AND prev.pid=" + snapshotAlias + ".pid"
                    + " AND prev.record_type=" + snapshotAlias + ".record_type"
                    + " AND prev.snapshot_round=" + snapshotAlias + ".snapshot_round"
                    + " AND prev.round_no < " + currentRound
                    + " AND prev." + column + " IS NOT NULL"
                    + " AND prev." + column + " < " + currentValue + ")";
            filter.append("(").append(snapshotAlias).append(".").append(column)
                    .append(" IS NOT NULL AND (").append(snapshotAlias).append(".").append(column)
                    .append(" >= ").append(currentValue)
                    .append(" OR ").append(snapshotAlias).append(".round_no = ").append(boundaryRound)
                    .append("))");
        }
        return filter.append(") ").toString();
    }

    /** Restricts extension loading to exactly the snapshots selected above. */
    private static String buildNearPopExtensionFilter() {
        return "AND snapshot_index IN (SELECT s.snapshot_index FROM team_player_snapshot s " +
                "WHERE s.tid=team_player_snapshot_extension.tid " +
                "AND s.pid=team_player_snapshot_extension.pid " +
                "AND s.record_type=team_player_snapshot_extension.record_type " +
                "AND s.snapshot_round=team_player_snapshot_extension.snapshot_round " +
                buildNearPopSnapshotFilter("s").replaceFirst("^AND ", "") + ") ";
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
        return loadRelational(c, tid, recordType, snapshotRound, onlyPid, 0);
    }

    private Map<Integer, TeamPlayerRecord> loadRelational(
            Connection c, int tid, String recordType, int snapshotRound, Integer onlyPid,
            int maxSnapshotsPerPlayer) throws SQLException {
        return loadRelational(c, tid, recordType, snapshotRound, onlyPid, maxSnapshotsPerPlayer, false);
    }

    private Map<Integer, TeamPlayerRecord> loadRelational(
            Connection c, int tid, String recordType, int snapshotRound, Integer onlyPid,
            int maxSnapshotsPerPlayer, boolean includeJuniorTalent) throws SQLException {
        return loadRelational(c, tid, recordType, snapshotRound, onlyPid, null,
                maxSnapshotsPerPlayer, includeJuniorTalent);
    }

    private Map<Integer, TeamPlayerRecord> loadRelational(
            Connection c, int tid, String recordType, int snapshotRound, Integer onlyPid,
            Set<Integer> onlyPids, int maxSnapshotsPerPlayer, boolean includeJuniorTalent) throws SQLException {
        return loadRelational(c, tid, recordType, snapshotRound, onlyPid, onlyPids,
                maxSnapshotsPerPlayer, includeJuniorTalent, false);
    }

    private Map<Integer, TeamPlayerRecord> loadRelational(
            Connection c, int tid, String recordType, int snapshotRound, Integer onlyPid,
            Set<Integer> onlyPids, int maxSnapshotsPerPlayer, boolean includeJuniorTalent,
            boolean includeNearPopHistory) throws SQLException {
        validate(tid, recordType, snapshotRound);
        if (onlyPid != null && onlyPids != null)
            throw new IllegalArgumentException("Use either one PID or a PID set, not both");
        if (onlyPids != null && onlyPids.isEmpty()) return Collections.emptyMap();
        String snapshotPidFilter = onlyPid != null ? "AND pid=? " : buildPidFilter(onlyPids, "pid");
        String corePidFilter = onlyPid != null ? "AND p.pid=? " : buildPidFilter(onlyPids, "p.pid");
        if (maxSnapshotsPerPlayer < 0) throw new IllegalArgumentException("maxSnapshotsPerPlayer must be non-negative");
        String nearPopSnapshotFilter = includeNearPopHistory
                ? buildNearPopSnapshotFilter("team_player_snapshot") : "";
        String nearPopExtensionFilter = includeNearPopHistory
                ? buildNearPopExtensionFilter() : "";
        Map<Integer, List<TeamPlayerRecord.Snapshot>> snapshots =
                new TreeMap<Integer, List<TeamPlayerRecord.Snapshot>>();
        Map<String, TeamPlayerRecord.Snapshot> snapshotIndex =
                new HashMap<String, TeamPlayerRecord.Snapshot>();
        try (PreparedStatement snapshotQuery = c.prepareStatement(
                     "SELECT pid,snapshot_index,round_no,age,value,condition_skill,speed,technique,passing," +
                     "goalkeeping,defending,playmaking,scoring,injury,form,training_position,training_minutes," +
                     "experience,tactical_discipline,teamwork,advanced_training,junior_level,junior_weeks " +
                     "FROM team_player_snapshot WHERE tid=? AND record_type=? AND snapshot_round=? " +
                     snapshotPidFilter + nearPopSnapshotFilter +
                     (maxSnapshotsPerPlayer == 0 ? "" : "AND snapshot_index IN (SELECT s2.snapshot_index FROM team_player_snapshot s2 WHERE s2.tid=team_player_snapshot.tid AND s2.pid=team_player_snapshot.pid AND s2.record_type=team_player_snapshot.record_type AND s2.snapshot_round=team_player_snapshot.snapshot_round ORDER BY s2.round_no DESC,s2.snapshot_index ASC LIMIT ?) ") +
                     "ORDER BY pid,round_no DESC,snapshot_index")) {
            snapshotQuery.setInt(1, tid);
            snapshotQuery.setString(2, recordType);
            snapshotQuery.setInt(3, snapshotRound);
            int parameterIndex = 4;
            parameterIndex = bindPidFilter(snapshotQuery, parameterIndex, onlyPid, onlyPids);
            if (maxSnapshotsPerPlayer > 0) snapshotQuery.setInt(parameterIndex, maxSnapshotsPerPlayer);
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
                    list.add(row);
                    snapshotIndex.put(pid + ":" + index, row);
                }
            }

            try (PreparedStatement extensionQuery = c.prepareStatement(
                    "SELECT pid,snapshot_index,value FROM team_player_snapshot_extension " +
                    "WHERE tid=? AND record_type=? AND snapshot_round=? " +
                    snapshotPidFilter + nearPopExtensionFilter +
                    (maxSnapshotsPerPlayer == 0 ? "" : "AND snapshot_index IN (SELECT s2.snapshot_index FROM team_player_snapshot s2 WHERE s2.tid=team_player_snapshot_extension.tid AND s2.pid=team_player_snapshot_extension.pid AND s2.record_type=team_player_snapshot_extension.record_type AND s2.snapshot_round=team_player_snapshot_extension.snapshot_round ORDER BY s2.round_no DESC,s2.snapshot_index ASC LIMIT ?) ") +
                    "ORDER BY pid,snapshot_index,ordinal")) {
                extensionQuery.setInt(1, tid);
                extensionQuery.setString(2, recordType);
                extensionQuery.setInt(3, snapshotRound);
                int extensionParameterIndex = 4;
                extensionParameterIndex = bindPidFilter(extensionQuery, extensionParameterIndex, onlyPid, onlyPids);
                if (maxSnapshotsPerPlayer > 0) extensionQuery.setInt(extensionParameterIndex, maxSnapshotsPerPlayer);
                try (ResultSet r = extensionQuery.executeQuery()) {
                    while (r.next()) {
                        TeamPlayerRecord.Snapshot row = snapshotIndex.get(r.getInt(1) + ":" + r.getInt(2));
                        if (row != null) row.extensions.add(r.getString(3));
                    }
                }
            }

            Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
            String juniorCtes = includeJuniorTalent
                    ? "WITH junior_team AS (SELECT ? AS tid), " +
                      "player_names AS (" +
                      " SELECT DISTINCT p0.name FROM team_player_relational p0 " +
                      " WHERE p0.tid=(SELECT tid FROM junior_team) AND p0.record_type=? AND p0.snapshot_round=0), " +
                      "junior_candidates AS (" +
                      " SELECT jr.tid,jr.name,jr.pid FROM team_player_relational jr " +
                      " JOIN player_names pn ON pn.name=jr.name " +
                      " WHERE jr.tid=(SELECT tid FROM junior_team) AND jr.record_type='JUVENILE_HISTORY' " +
                      " AND jr.snapshot_round=0 AND jr.is_junior=1 " +
                      " AND jr.pid=(SELECT MAX(jr2.pid) FROM team_player_relational jr2 " +
                      " WHERE jr2.tid=jr.tid AND jr2.record_type='JUVENILE_HISTORY' " +
                      " AND jr2.snapshot_round=0 AND jr2.is_junior=1 AND jr2.name=jr.name)), " +
                      "junior_first AS (" +
                      " SELECT s.tid,s.pid,MIN(s.round_no) AS first_round " +
                      " FROM team_player_snapshot s JOIN junior_candidates jc ON jc.tid=s.tid AND jc.pid=s.pid " +
                      " WHERE s.record_type='JUVENILE_HISTORY' AND s.snapshot_round=0 AND s.round_no IS NOT NULL " +
                      " GROUP BY s.tid,s.pid), " +
                      "junior_stats AS (" +
                      " SELECT s.tid,s.pid,f.first_round,MAX(s.round_no) AS last_round,COUNT(*) AS n," +
                      " SUM(s.round_no-f.first_round) AS sx," +
                      " SUM(ABS(COALESCE(s.junior_level,0))) AS sy," +
                      " SUM((s.round_no-f.first_round)*ABS(COALESCE(s.junior_level,0))) AS sxy," +
                      " SUM((s.round_no-f.first_round)*(s.round_no-f.first_round)) AS sxx " +
                      " FROM team_player_snapshot s JOIN junior_first f ON f.tid=s.tid AND f.pid=s.pid " +
                      " WHERE s.record_type='JUVENILE_HISTORY' AND s.snapshot_round=0 AND s.round_no IS NOT NULL " +
                      " GROUP BY s.tid,s.pid,f.first_round), " +
                      "junior_summary AS (" +
                      " SELECT jr.tid,jr.name,jr.pid,js.first_round,js.last_round," +
                      " CASE WHEN (js.last_round-js.first_round+1)<5 THEN NULL " +
                      " WHEN (js.n*js.sxx-js.sx*js.sx)=0 THEN NULL " +
                      " ELSE (js.n*js.sxy-js.sx*js.sy)*1.0/(js.n*js.sxx-js.sx*js.sx) END AS talent_slope " +
                      " FROM junior_candidates jr JOIN junior_stats js ON js.tid=jr.tid AND js.pid=jr.pid) "
                    : "";
            String coreSql = juniorCtes +
                    "SELECT p.pid,p.is_junior,p.name,p.country_id,p.updated_at,p.updated,p.cards,p.national_team," +
                    "p.injury,p.sale_status,p.notes,p.salary,p.height,p.weight,p.bmi,p.talent,p.highlight,p.color,p.former_owner_login," +
                    "p.bot,p.edition,p.field_player,p.player_tid,p.assistant_group_id" +
                    (includeJuniorTalent ? ",j.pid,j.first_round,j.last_round,j.talent_slope " : " ") +
                    "FROM team_player_relational p " +
                    (includeJuniorTalent ? "LEFT JOIN junior_summary j ON j.tid=p.tid AND j.name=p.name " : "") +
                    "WHERE p.tid=? AND p.record_type=? AND p.snapshot_round=? " +
                    corePidFilter + "ORDER BY p.pid";
            try (PreparedStatement coreQuery = c.prepareStatement(coreSql)) {
                int coreParameterIndex = 1;
                if (includeJuniorTalent) {
                    coreQuery.setInt(coreParameterIndex++, tid);
                    coreQuery.setString(coreParameterIndex++, recordType);
                }
                coreQuery.setInt(coreParameterIndex++, tid);
                coreQuery.setString(coreParameterIndex++, recordType);
                coreQuery.setInt(coreParameterIndex++, snapshotRound);
                bindPidFilter(coreQuery, coreParameterIndex, onlyPid, onlyPids);
                try (ResultSet r = coreQuery.executeQuery()) {
                    while (r.next()) {
                        int pid = r.getInt(1);
                        List<TeamPlayerRecord.Snapshot> rows = snapshots.get(Integer.valueOf(pid));
                        if (rows == null || rows.isEmpty()) {
                            throw new SQLException("Typed player record has no snapshots for PID " + pid);
                        }
                        long updatedAt = r.getLong(5);
                        Date date = r.wasNull() ? null : new Date(updatedAt);
                        double talentValue = r.getDouble(16);
                        Double talent = r.wasNull() ? null : Double.valueOf(talentValue);
                        boolean juniorRecord = r.getInt(2) != 0;
                        boolean juniorRecordType = "JUVENILE".equals(recordType)
                                || "JUVENILE_HISTORY".equals(recordType);
                        if (juniorRecord != juniorRecordType)
                            throw new SQLException("Typed player record has the wrong model type for PID " + pid);
                        Integer playerTid = getInteger(r, 23);
                        TeamPlayerRecord record = new TeamPlayerRecord(pid,
                                playerTid == null ? 0 : playerTid.intValue(), tid, juniorRecord,
                                r.getString(3), getInteger(r, 24), getInteger(r, 4), date, r.getInt(6) != 0,
                                getInteger(r, 7), getInteger(r, 8), getInteger(r, 9), getInteger(r, 10),
                                r.getString(11), getInteger(r, 12), getInteger(r, 13), getInteger(r, 14),
                                getInteger(r, 15), talent, r.getInt(17) != 0, r.getString(18),
                                r.getString(19), r.getInt(20) != 0, getInteger(r, 21),
                                r.getInt(22) != 0, rows);
                        if (includeJuniorTalent) {
                            record.linkedJuniorPid = getInteger(r, 25);
                            record.linkedJuniorFirstRound = getInteger(r, 26);
                            record.linkedJuniorLastRound = getInteger(r, 27);
                            float slope = r.getFloat(28);
                            record.linkedJuniorTalentSlope = r.wasNull() ? null : Float.valueOf(slope);
                        }
                        records.put(Integer.valueOf(pid), record);
                    }
                }
            }
            return records;
        }
    }

    private static String buildPidFilter(Set<Integer> pids, String column) {
        if (pids == null) return "";
        StringBuilder filter = new StringBuilder("AND " + column + " IN (");
        for (int i = 0; i < pids.size(); i++) {
            if (i > 0) filter.append(',');
            filter.append('?');
        }
        return filter.append(") ").toString();
    }

    private static int bindPidFilter(PreparedStatement query, int parameter,
            Integer onlyPid, Set<Integer> onlyPids) throws SQLException {
        if (onlyPid != null) {
            query.setInt(parameter++, onlyPid.intValue());
        } else if (onlyPids != null) {
            for (Integer pid : onlyPids) query.setInt(parameter++, pid.intValue());
        }
        return parameter;
    }

    private static void validateAssistantGroupId(Connection c, int tid, TeamPlayerRecord record) throws SQLException {
        if (record.assistantGroupId == null)
            throw new SQLException("Player group is required for team " + tid + " and PID " + record.pid);
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM player_group WHERE group_id=? AND (tid IS NULL OR tid=?)")) {
            q.setInt(1, record.assistantGroupId.intValue());
            q.setInt(2, tid);
            try (ResultSet r = q.executeQuery()) {
                if (!r.next()) throw new SQLException("Player group does not belong to team " + tid
                        + " for PID " + record.pid);
            }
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
                String[] tables = {"team_player_extension", "team_player_document", "team_player_snapshot_extension", "team_player_snapshot", "team_player_relational"};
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
                    // A player may return to a club. In that case the current
                    // dataset belongs to the latest tenure and PLAYER_HISTORY
                    // contains the archived earlier tenure. The next incoming
                    // boundary tells us which side of that return was requested.
                    if (nextRound == null) historicalRecord = null;
                    else currentRecord = null;
                }
                return currentRecord == null && historicalRecord == null ? null
                        : new FormerClubPlayerRecord(currentRecord, historicalRecord, round, seller, nextRound);
            }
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
        String sql = "SELECT d.source_path,d.tid,EXISTS(SELECT 1 FROM app_user u " +
                "JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT' " +
                "AND CAST(a.club_tid AS INTEGER)=d.tid) FROM team_player_document d " +
                "WHERE d.record_type='PLAYER' AND d.snapshot_round=0 ORDER BY d.tid";
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql);
             ResultSet r = q.executeQuery()) {
            while (r.next()) if (!isNtdbDocumentPath(r.getString(1)) || r.getInt(3) != 0)
                tids.add(Integer.valueOf(r.getInt(2)));
        }
        return Collections.unmodifiableList(tids);
    }

    /**
     * Lists club datasets whose current PLAYER document was updated within
     * the supplied half-open time interval [fromInclusive, toExclusive).
     */
    public List<Integer> listTeamIdsUpdatedBetween(long fromInclusive, long toExclusive) throws SQLException {
        if (toExclusive < fromInclusive) throw new IllegalArgumentException("Invalid update time range");
        List<Integer> tids = new ArrayList<Integer>();
        String sql = "SELECT d.source_path,d.tid,EXISTS(SELECT 1 FROM app_user u " +
                "JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT' " +
                "AND CAST(a.club_tid AS INTEGER)=d.tid) FROM team_player_document d " +
                "WHERE d.record_type='PLAYER' AND d.snapshot_round=0 " +
                "AND d.updated_at>=? AND d.updated_at<? ORDER BY d.updated_at DESC,d.tid";
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql)) {
            q.setLong(1, fromInclusive);
            q.setLong(2, toExclusive);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) if (!isNtdbDocumentPath(r.getString(1)) || r.getInt(3) != 0)
                    tids.add(Integer.valueOf(r.getInt(2)));
            }
        }
        return Collections.unmodifiableList(tids);
    }

    public List<Integer> listRecentTeamIds(long since) throws SQLException {
        List<Integer> tids = new ArrayList<Integer>();
        String sql = "SELECT d.source_path,d.tid,EXISTS(SELECT 1 FROM app_user u " +
                "JOIN app_user_account a ON a.user_id=u.user_id WHERE u.user_type='ACCOUNT' " +
                "AND CAST(a.club_tid AS INTEGER)=d.tid) FROM team_player_document d " +
                "WHERE d.record_type='PLAYER' AND d.snapshot_round=0 AND d.updated_at>? " +
                "ORDER BY d.updated_at DESC,d.tid";
        try (Connection c = database.openConnection();
             PreparedStatement q = c.prepareStatement(sql)) {
            q.setLong(1, since);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) if (!isNtdbDocumentPath(r.getString(1)) || r.getInt(3) != 0)
                    tids.add(Integer.valueOf(r.getInt(2)));
            }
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
