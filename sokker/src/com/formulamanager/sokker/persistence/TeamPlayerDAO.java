package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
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
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;

/** Team-owned Asistente player and junior records. Identity is (tid,pid,snapshot_round); record_type is classification only. */
public final class TeamPlayerDAO {
    private static final Pattern PATH = Pattern.compile("^(?:backup/)?(?:prueba/)?([0-9]+)(?:_([0-9]+))?(?:(_historico)(_juveniles)?|(_juveniles)(_historico)?)?\\.properties$");
    private static final Pattern PID = Pattern.compile("[0-9]+");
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
        // LegacyPropertiesFiles normalizes relative paths to forward slashes.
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
     * Moves player identities between the current and historical typed datasets.
     * All rows that carry the discriminator are updated in place; deferred FK
     * checks allow the parent and its dependent snapshots to change their
     * composite keys within this transaction.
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

        boolean juniorSnapshotTable = tableExists(c, "team_junior_snapshot");
        boolean legacyVisibilityTable = tableExists(c, "team_player_record_visibility");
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
            // Older databases may predate this optional junior progression table.
            // Never create or migrate it during a roster update; reconcile it only
            // when it already exists in the current database.
            if (juniorSnapshotTable)
                updateRecordType(c, "team_junior_snapshot", tid, pid.intValue(), sourceType, targetType);
            // Existing installations may still have the retired visibility table.
            // It is no longer read or written as application state, but its FK
            // must follow the parent key until that legacy table is retired separately.
            if (legacyVisibilityTable)
                updateRecordType(c, "team_player_record_visibility", tid, pid.intValue(), sourceType, targetType);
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
                "assistant_demarcation,country_id,updated_at,updated,cards,national_team,injury,sale_status," +
                "notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player,player_tid) " +
                "VALUES(?,?,?,0,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) " +
                "ON CONFLICT(tid,pid,snapshot_round) DO UPDATE SET " +
                "is_junior=excluded.is_junior,name=excluded.name,assistant_demarcation=excluded.assistant_demarcation," +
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
                "ON CONFLICT(tid,pid,snapshot_round,snapshot_index) DO UPDATE SET " +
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
                core.setInt(1, tid); core.setInt(2, record.pid); core.setString(3, recordType);
                core.setInt(4, record.junior ? 1 : 0); core.setString(5, record.name); core.setString(6, record.assistantDemarcation);
                setInteger(core, 7, record.countryId);
                if (record.updatedAt == null) core.setNull(8, java.sql.Types.BIGINT);
                else core.setLong(8, record.updatedAt.getTime());
                core.setInt(9, record.updated ? 1 : 0);
                setInteger(core, 10, record.cards); setInteger(core, 11, record.nationalTeam);
                setInteger(core, 12, record.injury); setInteger(core, 13, record.saleStatus);
                core.setString(14, record.notes); setInteger(core, 15, record.salary);
                setInteger(core, 16, record.height); setInteger(core, 17, record.weight);
                setInteger(core, 18, record.bmi);
                if (record.talent == null) core.setNull(19, java.sql.Types.REAL);
                else core.setDouble(19, record.talent.doubleValue());
                core.setInt(20, record.highlight ? 1 : 0); core.setString(21, record.color);
                core.setString(22, record.formerOwnerLogin); core.setInt(23, record.bot ? 1 : 0);
                setInteger(core, 24, record.edition); core.setInt(25, record.fieldPlayer ? 1 : 0);
                core.setInt(26, record.tid); core.executeUpdate();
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
                "assistant_demarcation,country_id,updated_at,updated,cards,national_team,injury,sale_status," +
                "notes,salary,height,weight,bmi,talent,highlight,color,former_owner_login,bot,edition,field_player,player_tid) " +
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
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
                        || record.datasetTid != tid || record.snapshots.isEmpty()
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
     * Main-page read: current and immediately previous snapshots for
     * comparison indicators. The reduced near-POP window is loaded separately;
     * full training history remains lazy on the per-player detail endpoint.
     */
    public Map<Integer, TeamPlayerRecord> loadRelationalSummary(int tid, String recordType)
            throws SQLException {
        return loadRelationalSummary(tid, recordType, false);
    }

    /**
     * Main player-table projection. For club rosters, the optional LEFT JOIN
     * resolves only the former junior's talent regression summary; it does not
     * hydrate any junior snapshots.
     */
    public Map<Integer, TeamPlayerRecord> loadRelationalSummary(int tid, String recordType,
            boolean includeJuniorTalent) throws SQLException {
        if (includeJuniorTalent && !("PLAYER".equals(recordType) || "PLAYER_HISTORY".equals(recordType))) {
            throw new IllegalArgumentException("Junior talent can only be joined to player datasets");
        }
        long perfTotal = System.nanoTime();
        long perfOpen = System.nanoTime();
        try (Connection c = database.openConnection()) {
            System.out.printf("[PERF][sqlite] abrir conexión: %.1f ms%n", (System.nanoTime() - perfOpen) / 1_000_000.0);
            long perfQuery = System.nanoTime();
            Map<Integer, TeamPlayerRecord> result = loadRelational(c, tid, recordType, 0, null, 2, includeJuniorTalent);
            System.out.printf("[PERF][sqlite] SQL + materialización (%d jugadores): %.1f ms%n", result.size(), (System.nanoTime() - perfQuery) / 1_000_000.0);
            System.out.printf("[PERF][sqlite] loadRelationalSummary total: %.1f ms%n", (System.nanoTime() - perfTotal) / 1_000_000.0);
            return result;
        }
    }

    /**
     * Loads completed current-club snapshots relevant to near-POP indicators.
     * Per skill, the window starts at the latest snapshot and stops before the
     * nearest older snapshot whose value is below the current level. The latest
     * row itself is the current player state, not a completed training week.
     * This query is scoped to one TID and never reads former-club history.
     */
    public Map<Integer, Map<TIPO_ENTRENAMIENTO, List<TeamPlayerRecord.Snapshot>>> loadNearPopSnapshots(
            int tid, String recordType) throws SQLException {
        validate(tid, recordType, 0);
        if (!"PLAYER".equals(recordType) && !"PLAYER_HISTORY".equals(recordType)) {
            throw new IllegalArgumentException("Near-POP history is only available for player records");
        }
        // Keep this order aligned with TIPO_ENTRENAMIENTO.values().
        String[] skillColumns = {
                "condition_skill", "goalkeeping", "playmaking", "passing",
                "technique", "defending", "scoring", "speed"
        };
        StringBuilder sql = new StringBuilder();
        for (int skillOrdinal = 0; skillOrdinal < skillColumns.length; skillOrdinal++) {
            if (skillOrdinal > 0) sql.append(" UNION ALL ");
            String skillColumn = skillColumns[skillOrdinal];
            String currentRound = "(SELECT s0.round_no FROM team_player_snapshot s0 " +
                    "WHERE s0.tid=s.tid AND s0.pid=s.pid AND s0.record_type=s.record_type " +
                    "AND s0.snapshot_round=s.snapshot_round " +
                    "ORDER BY s0.round_no DESC,s0.snapshot_index ASC LIMIT 1)";
            String currentValue = "(SELECT s0." + skillColumn + " FROM team_player_snapshot s0 " +
                    "WHERE s0.tid=s.tid AND s0.pid=s.pid AND s0.record_type=s.record_type " +
                    "AND s0.snapshot_round=s.snapshot_round " +
                    "ORDER BY s0.round_no DESC,s0.snapshot_index ASC LIMIT 1)";
            sql.append("SELECT s.pid,").append(skillOrdinal).append(" AS skill_ordinal,")
                    .append("s.snapshot_index,s.round_no,s.age,s.value,s.condition_skill,s.speed,s.technique,s.passing,")
                    .append("s.goalkeeping,s.defending,s.playmaking,s.scoring,s.injury,s.form,s.training_position,")
                    .append("s.training_minutes,s.experience,s.tactical_discipline,s.teamwork,s.advanced_training,")
                    .append("s.junior_level,s.junior_weeks ")
                    .append("FROM team_player_snapshot s WHERE s.tid=? AND s.record_type=? AND s.snapshot_round=0 ")
                    .append("AND s.round_no<").append(currentRound).append(" ")
                    .append("AND s.").append(skillColumn).append(" IS NOT NULL ")
                    .append("AND s.").append(skillColumn).append(">=").append(currentValue).append(" ")
                    .append("AND s.round_no>COALESCE((SELECT MAX(s2.round_no) FROM team_player_snapshot s2 ")
                    .append("WHERE s2.tid=s.tid AND s2.pid=s.pid AND s2.record_type=s.record_type ")
                    .append("AND s2.snapshot_round=s.snapshot_round AND s2.round_no<").append(currentRound).append(" ")
                    .append("AND s2.").append(skillColumn).append("<").append(currentValue)
                    .append("),-2147483648)");
        }
        sql.append(" ORDER BY pid,skill_ordinal,round_no DESC,snapshot_index");
        Map<Integer, Map<TIPO_ENTRENAMIENTO, List<TeamPlayerRecord.Snapshot>>> result =
                new LinkedHashMap<Integer, Map<TIPO_ENTRENAMIENTO, List<TeamPlayerRecord.Snapshot>>>();
        try (Connection c = database.openConnection();
             PreparedStatement query = c.prepareStatement(sql.toString())) {
            int parameter = 1;
            for (int i = 0; i < skillColumns.length; i++) {
                query.setInt(parameter++, tid);
                query.setString(parameter++, recordType);
            }
            try (ResultSet r = query.executeQuery()) {
                while (r.next()) {
                    int pid = r.getInt(1);
                    int skillOrdinal = r.getInt(2);
                    if (skillOrdinal < 0 || skillOrdinal >= TIPO_ENTRENAMIENTO.values().length) {
                        throw new SQLException("Invalid near-POP skill ordinal " + skillOrdinal);
                    }
                    TIPO_ENTRENAMIENTO skill = TIPO_ENTRENAMIENTO.values()[skillOrdinal];
                    Map<TIPO_ENTRENAMIENTO, List<TeamPlayerRecord.Snapshot>> bySkill =
                            result.get(Integer.valueOf(pid));
                    if (bySkill == null) {
                        bySkill = new EnumMap<TIPO_ENTRENAMIENTO, List<TeamPlayerRecord.Snapshot>>(TIPO_ENTRENAMIENTO.class);
                        result.put(Integer.valueOf(pid), bySkill);
                    }
                    List<TeamPlayerRecord.Snapshot> snapshots = bySkill.get(skill);
                    if (snapshots == null) {
                        snapshots = new ArrayList<TeamPlayerRecord.Snapshot>();
                        bySkill.put(skill, snapshots);
                    }
                    TeamPlayerRecord.Snapshot row = new TeamPlayerRecord.Snapshot();
                    row.round = getInteger(r, 4);
                    row.age = getInteger(r, 5);
                    row.value = getInteger(r, 6);
                    row.condition = getInteger(r, 7);
                    row.speed = getInteger(r, 8);
                    row.technique = getInteger(r, 9);
                    row.passing = getInteger(r, 10);
                    row.goalkeeping = getInteger(r, 11);
                    row.defending = getInteger(r, 12);
                    row.playmaking = getInteger(r, 13);
                    row.scoring = getInteger(r, 14);
                    row.injury = getInteger(r, 15);
                    row.form = getInteger(r, 16);
                    row.trainingPosition = r.getString(17);
                    float minutes = r.getFloat(18);
                    row.trainingMinutes = r.wasNull() ? null : Float.valueOf(minutes);
                    row.experience = getInteger(r, 19);
                    row.tacticalDiscipline = getInteger(r, 20);
                    row.teamwork = getInteger(r, 21);
                    row.advancedTraining = r.getInt(22) != 0;
                    row.juniorLevel = getInteger(r, 23);
                    row.juniorWeeks = getInteger(r, 24);
                    snapshots.add(row);
                }
            }
        }
        return result;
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
        validate(tid, recordType, snapshotRound);
        if (maxSnapshotsPerPlayer < 0) throw new IllegalArgumentException("maxSnapshotsPerPlayer must be non-negative");
        Map<Integer, List<TeamPlayerRecord.Snapshot>> snapshots =
                new TreeMap<Integer, List<TeamPlayerRecord.Snapshot>>();
        Map<String, TeamPlayerRecord.Snapshot> snapshotIndex =
                new HashMap<String, TeamPlayerRecord.Snapshot>();
        try (PreparedStatement snapshotQuery = c.prepareStatement(
                     "SELECT pid,snapshot_index,round_no,age,value,condition_skill,speed,technique,passing," +
                     "goalkeeping,defending,playmaking,scoring,injury,form,training_position,training_minutes," +
                     "experience,tactical_discipline,teamwork,advanced_training,junior_level,junior_weeks " +
                     "FROM team_player_snapshot WHERE tid=? AND record_type=? AND snapshot_round=? " +
                     (onlyPid == null ? "" : "AND pid=? ") +
                     (maxSnapshotsPerPlayer == 0 ? "" : "AND snapshot_index IN (SELECT s2.snapshot_index FROM team_player_snapshot s2 WHERE s2.tid=team_player_snapshot.tid AND s2.pid=team_player_snapshot.pid AND s2.record_type=team_player_snapshot.record_type AND s2.snapshot_round=team_player_snapshot.snapshot_round ORDER BY s2.round_no DESC,s2.snapshot_index ASC LIMIT ?) ") +
                     "ORDER BY pid,round_no DESC,snapshot_index")) {
            snapshotQuery.setInt(1, tid);
            snapshotQuery.setString(2, recordType);
            snapshotQuery.setInt(3, snapshotRound);
            int parameterIndex = 4;
            if (onlyPid != null) snapshotQuery.setInt(parameterIndex++, onlyPid.intValue());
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
                    (onlyPid == null ? "" : "AND pid=? ") +
                    (maxSnapshotsPerPlayer == 0 ? "" : "AND snapshot_index IN (SELECT s2.snapshot_index FROM team_player_snapshot s2 WHERE s2.tid=team_player_snapshot_extension.tid AND s2.pid=team_player_snapshot_extension.pid AND s2.record_type=team_player_snapshot_extension.record_type AND s2.snapshot_round=team_player_snapshot_extension.snapshot_round ORDER BY s2.round_no DESC,s2.snapshot_index ASC LIMIT ?) ") +
                    "ORDER BY pid,snapshot_index,ordinal")) {
                extensionQuery.setInt(1, tid);
                extensionQuery.setString(2, recordType);
                extensionQuery.setInt(3, snapshotRound);
                int extensionParameterIndex = 4;
                if (onlyPid != null) extensionQuery.setInt(extensionParameterIndex++, onlyPid.intValue());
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
                    "SELECT p.pid,p.is_junior,p.name,p.assistant_demarcation,p.country_id,p.updated_at,p.updated,p.cards,p.national_team," +
                    "p.injury,p.sale_status,p.notes,p.salary,p.height,p.weight,p.bmi,p.talent,p.highlight,p.color,p.former_owner_login," +
                    "p.bot,p.edition,p.field_player,p.player_tid" +
                    (includeJuniorTalent ? ",j.pid,j.first_round,j.last_round,j.talent_slope " : " ") +
                    "FROM team_player_relational p " +
                    (includeJuniorTalent ? "LEFT JOIN junior_summary j ON j.tid=p.tid AND j.name=p.name " : "") +
                    "WHERE p.tid=? AND p.record_type=? AND p.snapshot_round=? " +
                    (onlyPid == null ? "" : "AND p.pid=? ") + "ORDER BY p.pid";
            try (PreparedStatement coreQuery = c.prepareStatement(coreSql)) {
                int coreParameterIndex = 1;
                if (includeJuniorTalent) {
                    coreQuery.setInt(coreParameterIndex++, tid);
                    coreQuery.setString(coreParameterIndex++, recordType);
                }
                coreQuery.setInt(coreParameterIndex++, tid);
                coreQuery.setString(coreParameterIndex++, recordType);
                coreQuery.setInt(coreParameterIndex++, snapshotRound);
                if (onlyPid != null) coreQuery.setInt(coreParameterIndex, onlyPid.intValue());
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
                        Integer playerTid = getInteger(r, 24);
                        TeamPlayerRecord record = new TeamPlayerRecord(pid,
                                playerTid == null ? tid : playerTid.intValue(), tid, juniorRecord,
                                r.getString(3), r.getString(4), getInteger(r, 5), date, r.getInt(7) != 0,
                                getInteger(r, 8), getInteger(r, 9), getInteger(r, 10), getInteger(r, 11),
                                r.getString(12), getInteger(r, 13), getInteger(r, 14), getInteger(r, 15),
                                getInteger(r, 16), talent, r.getInt(18) != 0, r.getString(19),
                                r.getString(20), r.getInt(21) != 0, getInteger(r, 22),
                                r.getInt(23) != 0, rows);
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
                String[] tables = {"team_player_extension", "team_player_document", "team_player_snapshot_extension", "team_player_snapshot", "team_player_relational", "player_group_assignment"};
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

    /** Imports team and junior documents directly into their typed relational tables. */
    public void migrateLegacy(File root) throws IOException, SQLException {
        if (root == null) throw new IllegalArgumentException("root is required");
        Map<String, File> sourceFiles = LegacyPropertiesFiles.list(root, null, true);
        List<String> documents = new ArrayList<String>();
        for (String path : sourceFiles.keySet()) if (isManagedPath(path)) documents.add(path);
        validateUniqueManagedDocuments(sourceFiles, documents);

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
        // The migration coordinator retires source files only after every domain
        // has completed its import and the full database verification succeeds.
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

    private static void validateUniqueManagedDocuments(Map<String, File> sourceFiles, List<String> documents)
            throws IOException, SQLException {
        Map<String, List<String>> byDataset = new HashMap<String, List<String>>();
        for (String path : documents) {
            File source = sourceFiles.get(path);
            Properties properties = LegacyPropertiesFiles.load(source);
            if (isPlayerGroupAssignmentDocument(properties)) continue;
            Matcher matcher = PATH.matcher(path.replace('\\', '/'));
            if (!matcher.matches()) continue;
            final int tid;
            final int round;
            try {
                tid = Integer.parseInt(matcher.group(1));
                round = matcher.group(2) == null ? 0 : Integer.parseInt(matcher.group(2));
            } catch (NumberFormatException invalid) {
                throw new SQLException("Invalid team or snapshot round in " + path, invalid);
            }
            boolean historical = matcher.group(3) != null || matcher.group(6) != null;
            boolean juvenile = matcher.group(4) != null || matcher.group(5) != null;
            String type = juvenile ? (historical ? "JUVENILE_HISTORY" : "JUVENILE")
                    : (historical ? "PLAYER_HISTORY" : "PLAYER");
            String key = tid + ":" + type + ":" + round;
            List<String> paths = byDataset.get(key);
            if (paths == null) {
                paths = new ArrayList<String>();
                byDataset.put(key, paths);
            }
            paths.add(path);
        }
        for (Map.Entry<String, List<String>> entry : byDataset.entrySet()) {
            List<String> paths = entry.getValue();
            if (paths.size() <= 1) continue;
            boolean hasPrincipal = false;
            boolean hasTestUser = false;
            boolean allowedTestMerge = paths.size() == 2 && entry.getKey().contains(":PLAYER:0");
            for (String path : paths) {
                String normalizedPath = path.replace('\\', '/');
                if (normalizedPath.matches("prueba/[0-9]+\\.properties")) hasTestUser = true;
                else if (normalizedPath.matches("[0-9]+\\.properties")) hasPrincipal = true;
            }
            if (!allowedTestMerge || !hasPrincipal || !hasTestUser) {
                throw new SQLException("Multiple legacy documents map to the same typed team dataset "
                        + entry.getKey() + ": " + paths);
            }
        }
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
                            fields, true, null, null, owner, null, null, false);
                }
                boolean ntdbDocument = isNtdbDocumentPath(path) && !hasAccountForTid(c, tid);
                if (!ntdbDocument) entity.setTid(Integer.valueOf(tid));
                TeamPlayerRecord record = ntdbDocument
                        ? TeamPlayerRecord.fromEntity(entity, tid, true)
                        : TeamPlayerRecord.fromEntity(entity);
                if (record.pid != pid || record.datasetTid != tid
                        || (!ntdbDocument && record.tid != tid) || record.junior != juvenile) {
                    throw new IllegalArgumentException("Parsed identity or model type does not match source key");
                }
                records.put(Integer.valueOf(pid), record);
            } catch (RuntimeException malformed) {
                throw new SQLException("Cannot parse " + type + " in " + path + " for PID " + pid, malformed);
            }
        }

        String normalizedSourcePath = path.replace('\\', '/');
        boolean testUserDocument = normalizedSourcePath.startsWith("prueba/");
        if (testUserDocument && (!normalizedSourcePath.matches("prueba/[0-9]+\\.properties")
                || !"PLAYER".equals(type) || round != 0)) {
            throw new SQLException("Unsupported test-user player document path: " + path);
        }
        String preservedDocumentPath = null;
        if (testUserDocument) {
            try (PreparedStatement query = c.prepareStatement(
                    "SELECT source_path FROM team_player_document WHERE tid=? AND record_type=? AND snapshot_round=?")) {
                query.setInt(1, tid); query.setString(2, type); query.setInt(3, round);
                try (ResultSet result = query.executeQuery()) {
                    if (result.next()) preservedDocumentPath = result.getString(1);
                }
            }
            for (Integer pid : records.keySet()) {
                if (pid.intValue() != 0)
                    throw new SQLException("Test-user document contains a non-synthetic player PID "
                            + pid + " in " + path);
            }
            Map<Integer, TeamPlayerRecord> existing = loadRelational(c, tid, type, round, null);
            TeamPlayerRecord existingSynthetic = existing.get(Integer.valueOf(0));
            TeamPlayerRecord importedSynthetic = records.get(Integer.valueOf(0));
            if (existingSynthetic != null && importedSynthetic != null
                    && !existingSynthetic.equals(importedSynthetic)) {
                throw new SQLException("Conflicting PID 0 records in team and test-user documents for TID " + tid);
            }
            if (importedSynthetic != null) existing.put(Integer.valueOf(0), importedSynthetic);
            records = existing;
        } else if ("PLAYER".equals(type) && round == 0) {
            // A test-user import may have completed before the principal roster
            // import was resumed. Never let the principal file erase PID 0.
            Map<Integer, TeamPlayerRecord> existing = loadRelational(c, tid, type, round, null);
            TeamPlayerRecord existingSynthetic = existing.get(Integer.valueOf(0));
            if (existingSynthetic != null) {
                TeamPlayerRecord importedSynthetic = records.get(Integer.valueOf(0));
                if (importedSynthetic != null && !existingSynthetic.equals(importedSynthetic))
                    throw new SQLException("Conflicting PID 0 records in team and test-user documents for TID " + tid);
                records.put(Integer.valueOf(0), existingSynthetic);
            }
        }

        saveRelationalWithinTransaction(c, tid, type, round, records);
        // Keep the principal roster document as the dataset's identity when
        // the prueba file contributes only its synthetic PID 0.
        String documentPath = testUserDocument && preservedDocumentPath != null
                ? preservedDocumentPath : path;
        try (PreparedStatement d = c.prepareStatement(
                "DELETE FROM team_player_document WHERE tid=? AND record_type=? AND snapshot_round=?")) {
            d.setInt(1, tid); d.setString(2, type); d.setInt(3, round); d.executeUpdate();
        }
        try (PreparedStatement document = c.prepareStatement(
                "INSERT INTO team_player_document(source_path,tid,record_type,snapshot_round,updated_at) VALUES(?,?,?,?,?)")) {
            document.setString(1, documentPath); document.setInt(2, tid); document.setString(3, type);
            document.setInt(4, round); document.setLong(5, source.lastModified()); document.executeUpdate();
        }

        Properties expectedExtensions = new Properties();
        if (!testUserDocument) {
            try (PreparedStatement delete = c.prepareStatement(
                    "DELETE FROM team_player_extension WHERE tid=? AND record_type=? AND snapshot_round=?");
                 PreparedStatement insert = c.prepareStatement(
                    "INSERT INTO team_player_extension(tid,record_type,snapshot_round,property_key,property_value) VALUES(?,?,?,?,?)")) {
                delete.setInt(1, tid); delete.setString(2, type); delete.setInt(3, round); delete.executeUpdate();
                for (String key : properties.stringPropertyNames()) {
                    if (PID.matcher(key).matches()) continue;
                    String value = properties.getProperty(key);
                    expectedExtensions.setProperty(key, value);
                    insert.setInt(1, tid); insert.setString(2, type); insert.setInt(3, round);
                    insert.setString(4, key); insert.setString(5, value); insert.addBatch();
                }
                insert.executeBatch();
            }
        }

        Map<Integer, TeamPlayerRecord> verified = loadRelational(c, tid, type, round, null);
        if (!verified.equals(records)) {
            throw new SQLException("Typed player round-trip mismatch in " + path
                    + " (TID " + tid + ", type " + type + ", snapshot " + round + ")");
        }
        if (!testUserDocument) {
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
