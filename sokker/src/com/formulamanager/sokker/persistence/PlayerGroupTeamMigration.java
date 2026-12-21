package com.formulamanager.sokker.persistence;

import java.io.File;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Migrates player display groups from account ownership to team ownership.
 * For duplicate accounts, the winning account is selected by club round,
 * then calendar update date; exact ties are resolved randomly once here.
 */
final class PlayerGroupTeamMigration {
    private static final int OLD_VERSION = 4;
    private static final int NEW_VERSION = 5;
    private static final int CURRENT_VERSION = 6;
    private static final String CURRENT_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player";
    private static final String OLD_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair";
    private static final String NEW_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups";

    private PlayerGroupTeamMigration() {}

    static int migrateIfRequired(SqliteDatabase database) throws SQLException {
        File file = database.getDatabaseFile();
        if (!file.isFile()) return -1;

        try (Connection c = database.openConnection()) {
            if (!tableExists(c, "schema_version")) return -1;
            int version;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!r.next()) throw new SQLException("SQLite schema_version is empty");
                version = r.getInt(1);
            }
            String identity;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                identity = r.next() ? r.getString(1) : null;
            }
            if (version == CURRENT_VERSION) {
                if (!CURRENT_ID.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                requireTable(c, "player_group");
                if (tableExists(c, "player_group_assignment"))
                    throw new SQLException("SQLite schema 6 still contains player_group_assignment");
                return -1;
            }
            if (version == 7 || version == 8) {
                String expectedIdentity = version == 7
                        ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source"
                        : "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
                if (!expectedIdentity.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                requireTable(c, "player_group");
                requireColumn(c, "team_player_relational", "assistant_group_id");
                if (tableExists(c, "player_group_assignment"))
                    throw new SQLException("SQLite schema " + version + " still contains player_group_assignment");
                if (version == 8) {
                    requireColumn(c, "player_group", "sumskill_rapidez");
                    requireColumn(c, "player_group", "sumskill_tecnica");
                    requireColumn(c, "player_group", "sumskill_pases");
                    requireColumn(c, "player_group", "sumskill_porteria");
                    requireColumn(c, "player_group", "sumskill_defensa");
                    requireColumn(c, "player_group", "sumskill_creacion");
                    requireColumn(c, "player_group", "sumskill_anotacion");
                }
                return -1;
            }
            if (version == NEW_VERSION) {
                if (!NEW_ID.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                validateV5(c);
                return -1;
            }
            if (version != OLD_VERSION || !OLD_ID.equals(identity))
                throw new SQLException("Cannot migrate player groups from unsupported SQLite schema "
                        + version + " (" + identity + ")");
            validateV4(c);
        }

        return migrateV4(database);
    }

    private static int migrateV4(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=OFF");
                s.execute("PRAGMA temp_store=MEMORY");
            }
            c.setAutoCommit(false);
            try {
                Map<Integer, Integer> winningUserByTid = selectWinningAccounts(c);
                Map<Integer, GroupRow> oldGroups = readGroups(c);
                List<AssignmentRow> oldAssignments = readAssignments(c);

                dropV4GroupTriggersAndIndexes(c);
                try (Statement s = c.createStatement()) {
                    s.execute("ALTER TABLE player_group RENAME TO player_group_v4");
                    s.execute("ALTER TABLE player_group_assignment RENAME TO player_group_assignment_v4");
                }
                createV5GroupTables(c);
                copyDefaultGroups(c, oldGroups);
                Map<GroupKey, Integer> newGroupIds = copyWinningCustomGroups(
                        c, winningUserByTid, oldGroups, oldAssignments);
                int copiedAssignments = copyWinningAssignments(
                        c, winningUserByTid, oldGroups, oldAssignments, newGroupIds);

                try (Statement s = c.createStatement()) {
                    s.execute("DROP TABLE player_group_assignment_v4");
                    s.execute("DROP TABLE player_group_v4");
                }
                updateSchemaVersion(c);
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after player-group migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                validateV5(c);
                c.commit();
                return copiedAssignments;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Player-group team migration failed", e);
            } finally {
                c.setAutoCommit(true);
                try (Statement s = c.createStatement()) {
                    s.execute("PRAGMA foreign_keys=ON");
                }
            }
        }
    }

    private static Map<Integer, Integer> selectWinningAccounts(Connection c) throws SQLException {
        Map<Integer, List<AccountCandidate>> candidates = new LinkedHashMap<Integer, List<AccountCandidate>>();
        String sql = "SELECT target.tid,u.user_id," +
                "COALESCE(CAST(NULLIF(a.club_round,'') AS INTEGER),-1)," +
                "COALESCE(date(u.updated_at/1000,'unixepoch'),'1970-01-01') " +
                "FROM (SELECT CAST(club_tid AS INTEGER) AS tid,user_id FROM app_user_account " +
                "WHERE club_tid IS NOT NULL AND TRIM(club_tid)<>'' AND CAST(club_tid AS INTEGER)>0 " +
                "UNION SELECT tid,user_id FROM player_group_assignment WHERE user_id IS NOT NULL) target " +
                "JOIN app_user u ON u.user_id=target.user_id " +
                "JOIN app_user_account a ON a.user_id=u.user_id " +
                "WHERE u.user_type='ACCOUNT' " +
                "ORDER BY target.tid, COALESCE(CAST(NULLIF(a.club_round,'') AS INTEGER),-1) DESC, " +
                "COALESCE(date(u.updated_at/1000,'unixepoch'),'1970-01-01') DESC";
        try (Statement q = c.createStatement(); ResultSet r = q.executeQuery(sql)) {
            while (r.next()) {
                int tid = r.getInt(1);
                List<AccountCandidate> team = candidates.get(Integer.valueOf(tid));
                if (team == null) {
                    team = new ArrayList<AccountCandidate>();
                    candidates.put(Integer.valueOf(tid), team);
                }
                team.add(new AccountCandidate(r.getInt(2), r.getInt(3), r.getString(4)));
            }
        }

        Map<Integer, Integer> winners = new LinkedHashMap<Integer, Integer>();
        SecureRandom random = new SecureRandom();
        for (Map.Entry<Integer, List<AccountCandidate>> entry : candidates.entrySet()) {
            List<AccountCandidate> team = entry.getValue();
            AccountCandidate best = team.get(0);
            List<AccountCandidate> tied = new ArrayList<AccountCandidate>();
            for (AccountCandidate candidate : team) {
                if (candidate.round == best.round && candidate.updatedDate.equals(best.updatedDate)) {
                    tied.add(candidate);
                } else {
                    break;
                }
            }
            Collections.shuffle(tied, random);
            winners.put(entry.getKey(), Integer.valueOf(tied.get(0).userId));
            if (tied.size() > 1) {
                System.out.println("[SQLite] Player groups: random tie-break for team "
                        + entry.getKey() + " among " + tied.size() + " accounts.");
            }
        }
        return winners;
    }

    private static Map<Integer, GroupRow> readGroups(Connection c) throws SQLException {
        Map<Integer, GroupRow> groups = new LinkedHashMap<Integer, GroupRow>();
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("SELECT group_id,user_id,code,name,sort_order FROM player_group")) {
            while (r.next()) {
                int owner = r.getInt(2);
                Integer userId = r.wasNull() ? null : Integer.valueOf(owner);
                GroupRow group = new GroupRow(r.getInt(1), userId, r.getString(3),
                        r.getString(4), r.getInt(5));
                groups.put(Integer.valueOf(group.id), group);
            }
        }
        return groups;
    }

    private static List<AssignmentRow> readAssignments(Connection c) throws SQLException {
        List<AssignmentRow> assignments = new ArrayList<AssignmentRow>();
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery(
                     "SELECT user_id,tid,pid,group_id FROM player_group_assignment ORDER BY tid,pid")) {
            while (r.next()) {
                int owner = r.getInt(1);
                Integer userId = r.wasNull() ? null : Integer.valueOf(owner);
                assignments.add(new AssignmentRow(userId, r.getInt(2), r.getInt(3), r.getInt(4)));
            }
        }
        return assignments;
    }

    private static void copyDefaultGroups(Connection c, Map<Integer, GroupRow> groups) throws SQLException {
        try (PreparedStatement p = c.prepareStatement(
                "INSERT INTO player_group(group_id,tid,code,name,sort_order) VALUES(?,NULL,?,?,?)")) {
            for (GroupRow group : groups.values()) {
                if (group.userId != null) continue;
                p.setInt(1, group.id);
                p.setString(2, group.code);
                p.setString(3, group.name);
                p.setInt(4, group.sortOrder);
                p.addBatch();
            }
            p.executeBatch();
        }
    }

    private static Map<GroupKey, Integer> copyWinningCustomGroups(Connection c,
            Map<Integer, Integer> winners, Map<Integer, GroupRow> groups,
            List<AssignmentRow> assignments) throws SQLException {
        Map<GroupKey, Integer> ids = new HashMap<GroupKey, Integer>();
        Map<Integer, Set<Integer>> assignedGroupsByTid = new HashMap<Integer, Set<Integer>>();
        for (AssignmentRow assignment : assignments) {
            if (assignment.userId == null) continue;
            Integer winner = winners.get(Integer.valueOf(assignment.tid));
            if (winner == null || !winner.equals(assignment.userId)) continue;
            Set<Integer> groupIds = assignedGroupsByTid.get(Integer.valueOf(assignment.tid));
            if (groupIds == null) {
                groupIds = new HashSet<Integer>();
                assignedGroupsByTid.put(Integer.valueOf(assignment.tid), groupIds);
            }
            groupIds.add(Integer.valueOf(assignment.groupId));
        }

        Map<Integer, Integer> ownerTid = new HashMap<Integer, Integer>();
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("SELECT user_id,CAST(club_tid AS INTEGER) FROM app_user_account " +
                     "WHERE club_tid IS NOT NULL AND TRIM(club_tid)<>'' AND CAST(club_tid AS INTEGER)>0")) {
            while (r.next()) ownerTid.put(Integer.valueOf(r.getInt(1)), Integer.valueOf(r.getInt(2)));
        }

        try (PreparedStatement insert = c.prepareStatement(
                "INSERT INTO player_group(tid,code,name,sort_order) VALUES(?,NULL,?,?)");
             Statement lastId = c.createStatement()) {
            for (Map.Entry<Integer, Integer> winner : winners.entrySet()) {
                int tid = winner.getKey().intValue();
                int userId = winner.getValue().intValue();
                Set<Integer> assigned = assignedGroupsByTid.get(Integer.valueOf(tid));
                for (GroupRow group : groups.values()) {
                    if (group.userId == null || group.userId.intValue() != userId) continue;
                    boolean usedByTeam = assigned != null && assigned.contains(Integer.valueOf(group.id));
                    boolean ownedByTeam = ownerTid.containsKey(Integer.valueOf(userId))
                            && ownerTid.get(Integer.valueOf(userId)).intValue() == tid;
                    if (!usedByTeam && !ownedByTeam) continue;
                    insert.setInt(1, tid);
                    insert.setString(2, group.name);
                    insert.setInt(3, group.sortOrder);
                    insert.executeUpdate();
                    int newId;
                    try (ResultSet r = lastId.executeQuery("SELECT last_insert_rowid()")) {
                        if (!r.next()) throw new SQLException("Cannot resolve migrated player group id");
                        newId = r.getInt(1);
                    }
                    ids.put(new GroupKey(tid, group.id), Integer.valueOf(newId));
                }
            }
        }
        return ids;
    }

    private static int copyWinningAssignments(Connection c, Map<Integer, Integer> winners,
            Map<Integer, GroupRow> groups, List<AssignmentRow> assignments,
            Map<GroupKey, Integer> newGroupIds) throws SQLException {
        Map<AssignmentKey, AssignmentRow> shared = new HashMap<AssignmentKey, AssignmentRow>();
        Map<AssignmentKey, AssignmentRow> selected = new HashMap<AssignmentKey, AssignmentRow>();
        for (AssignmentRow assignment : assignments) {
            AssignmentKey key = new AssignmentKey(assignment.tid, assignment.pid);
            if (assignment.userId == null) {
                shared.put(key, assignment);
            } else {
                Integer winner = winners.get(Integer.valueOf(assignment.tid));
                if (winner != null && winner.equals(assignment.userId))
                    selected.put(key, assignment);
            }
        }

        Set<AssignmentKey> keys = new HashSet<AssignmentKey>();
        keys.addAll(shared.keySet());
        keys.addAll(selected.keySet());
        int copied = 0;
        try (PreparedStatement insert = c.prepareStatement(
                "INSERT INTO player_group_assignment(tid,pid,group_id) VALUES(?,?,?)")) {
            for (AssignmentKey key : keys) {
                AssignmentRow assignment = selected.containsKey(key)
                        ? selected.get(key) : shared.get(key);
                if (assignment == null) continue;
                GroupRow oldGroup = groups.get(Integer.valueOf(assignment.groupId));
                if (oldGroup == null) throw new SQLException("Assignment references missing player group "
                        + assignment.groupId);
                Integer newGroupId;
                if (oldGroup.userId == null) {
                    newGroupId = Integer.valueOf(oldGroup.id);
                } else {
                    newGroupId = newGroupIds.get(new GroupKey(assignment.tid, oldGroup.id));
                }
                if (newGroupId == null) {
                    throw new SQLException("Cannot preserve player group assignment for team "
                            + assignment.tid + ", player " + assignment.pid
                            + ": selected account does not own the referenced group");
                }
                insert.setInt(1, assignment.tid);
                insert.setInt(2, assignment.pid);
                insert.setInt(3, newGroupId.intValue());
                insert.executeUpdate();
                copied++;
            }
        }
        return copied;
    }

    private static void dropV4GroupTriggersAndIndexes(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DROP TRIGGER IF EXISTS trg_player_group_assignment_owner_insert");
            s.execute("DROP TRIGGER IF EXISTS trg_player_group_assignment_owner_update");
            s.execute("DROP INDEX IF EXISTS uq_player_group_default_code");
            s.execute("DROP INDEX IF EXISTS uq_player_group_user_name");
            s.execute("DROP INDEX IF EXISTS uq_player_group_assignment_default");
            s.execute("DROP INDEX IF EXISTS uq_player_group_assignment_user");
            s.execute("DROP INDEX IF EXISTS idx_player_group_assignment_group");
        }
    }

    private static void createV5GroupTables(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE player_group (" +
                    "group_id INTEGER PRIMARY KEY AUTOINCREMENT," +
                    "tid INTEGER CHECK(tid IS NULL OR tid>0)," +
                    "code TEXT,name TEXT NOT NULL,sort_order INTEGER NOT NULL," +
                    "CHECK ((tid IS NULL AND code IS NOT NULL) OR (tid IS NOT NULL AND code IS NULL)))");
            s.execute("CREATE UNIQUE INDEX uq_player_group_default_code ON player_group(code) WHERE tid IS NULL");
            s.execute("CREATE UNIQUE INDEX uq_player_group_team_name ON player_group(tid,lower(name)) WHERE tid IS NOT NULL");
            s.execute("CREATE TABLE player_group_assignment (" +
                    "tid INTEGER NOT NULL CHECK(tid>0),pid INTEGER NOT NULL CHECK(pid>0)," +
                    "group_id INTEGER NOT NULL REFERENCES player_group(group_id) ON DELETE CASCADE," +
                    "PRIMARY KEY(tid,pid))");
            s.execute("CREATE INDEX idx_player_group_assignment_group ON player_group_assignment(group_id)");
            s.execute("CREATE TRIGGER trg_player_group_assignment_team_insert " +
                    "BEFORE INSERT ON player_group_assignment " +
                    "WHEN NOT EXISTS (SELECT 1 FROM player_group g WHERE g.group_id=NEW.group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT,'player group team mismatch'); END");
            s.execute("CREATE TRIGGER trg_player_group_assignment_team_update " +
                    "BEFORE UPDATE OF tid,group_id ON player_group_assignment " +
                    "WHEN NOT EXISTS (SELECT 1 FROM player_group g WHERE g.group_id=NEW.group_id " +
                    "AND (g.tid IS NULL OR g.tid=NEW.tid)) " +
                    "BEGIN SELECT RAISE(ABORT,'player group team mismatch'); END");
        }
    }

    private static void updateSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v5 (version INTEGER NOT NULL CHECK(version=5))");
            s.execute("INSERT INTO schema_version_v5(version) VALUES(5)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v5 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            if (p.executeUpdate() != 1)
                throw new SQLException("SQLite schema_identity must contain exactly one row");
        }
    }

    private static void validateV4(Connection c) throws SQLException {
        requireTable(c, "player_group");
        requireTable(c, "player_group_assignment");
        requireColumn(c, "player_group", "user_id");
        requireColumn(c, "player_group_assignment", "user_id");
        requireColumn(c, "app_user_account", "club_tid");
        requireColumn(c, "app_user_account", "club_round");
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("SELECT g.group_id,u.login FROM player_group g " +
                     "JOIN app_user u ON u.user_id=g.user_id " +
                     "LEFT JOIN app_user_account a ON a.user_id=u.user_id " +
                     "WHERE g.user_id IS NOT NULL AND (u.user_type<>'ACCOUNT' OR " +
                     "(a.user_id IS NULL OR (NOT (a.club_tid IS NOT NULL AND TRIM(a.club_tid)<>'' " +
                     "AND CAST(a.club_tid AS INTEGER)>0) AND NOT EXISTS " +
                     "(SELECT 1 FROM player_group_assignment pa WHERE pa.group_id=g.group_id)))) LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot migrate player group " + r.getInt(1)
                    + " owned by " + r.getString(2) + ": it has no resolvable team");
        }
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("SELECT u.login FROM player_group_assignment pa " +
                     "JOIN app_user u ON u.user_id=pa.user_id " +
                     "LEFT JOIN app_user_account a ON a.user_id=u.user_id " +
                     "WHERE pa.user_id IS NOT NULL AND (u.user_type<>'ACCOUNT' OR a.user_id IS NULL) LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot migrate player-group assignments without a real account record for "
                    + r.getString(1));
        }
    }

    private static void validateV5(Connection c) throws SQLException {
        requireTable(c, "player_group");
        requireTable(c, "player_group_assignment");
        requireColumn(c, "player_group", "tid");
        requireColumn(c, "player_group_assignment", "tid");
        if (columnExists(c, "player_group", "user_id")
                || columnExists(c, "player_group_assignment", "user_id"))
            throw new SQLException("SQLite v5 player-group schema still contains user ownership columns");
    }

    private static void requireTable(Connection c, String name) throws SQLException {
        if (!tableExists(c, name)) throw new SQLException("SQLite player-group migration is missing " + name);
    }

    private static void requireColumn(Connection c, String table, String column) throws SQLException {
        if (!columnExists(c, table, column))
            throw new SQLException("SQLite player-group migration is missing " + table + "." + column);
    }

    private static boolean columnExists(Connection c, String table, String column) throws SQLException {
        try (Statement q = c.createStatement();
             ResultSet r = q.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (r.next()) if (column.equalsIgnoreCase(r.getString("name"))) return true;
        }
        return false;
    }

    private static boolean tableExists(Connection c, String name) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, name);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }

    private static final class AccountCandidate {
        final int userId;
        final int round;
        final String updatedDate;
        AccountCandidate(int userId, int round, String updatedDate) {
            this.userId = userId;
            this.round = round;
            this.updatedDate = updatedDate == null ? "1970-01-01" : updatedDate;
        }
    }

    private static final class GroupRow {
        final int id;
        final Integer userId;
        final String code;
        final String name;
        final int sortOrder;
        GroupRow(int id, Integer userId, String code, String name, int sortOrder) {
            this.id = id; this.userId = userId; this.code = code; this.name = name; this.sortOrder = sortOrder;
        }
    }

    private static final class AssignmentRow {
        final Integer userId;
        final int tid, pid, groupId;
        AssignmentRow(Integer userId, int tid, int pid, int groupId) {
            this.userId = userId; this.tid = tid; this.pid = pid; this.groupId = groupId;
        }
    }

    private static final class GroupKey {
        final int tid, groupId;
        GroupKey(int tid, int groupId) { this.tid = tid; this.groupId = groupId; }
        @Override public int hashCode() { return 31 * tid + groupId; }
        @Override public boolean equals(Object value) {
            if (!(value instanceof GroupKey)) return false;
            GroupKey other = (GroupKey)value;
            return tid == other.tid && groupId == other.groupId;
        }
    }

    private static final class AssignmentKey {
        final int tid, pid;
        AssignmentKey(int tid, int pid) { this.tid = tid; this.pid = pid; }
        @Override public int hashCode() { return 31 * tid + pid; }
        @Override public boolean equals(Object value) {
            if (!(value instanceof AssignmentKey)) return false;
            AssignmentKey other = (AssignmentKey)value;
            return tid == other.tid && pid == other.pid;
        }
    }
}
