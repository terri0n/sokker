package com.formulamanager.sokker.persistence;

import java.io.File;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;

/** Verifies relational player identity and NTDB dataset ownership without file imports. */
public final class TeamPlayerRelationalHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("sokker-team-player-").toFile();
        SqliteDatabase database = new SqliteDatabase(new File(root, "asistente.db"), true);
        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        int otherGroupId = defaultGroupId(database);

        Jugador current = player(9201, 12345, "Current NTDB player", 20, 1500, user(12345, "club"), otherGroupId);
        dao.saveRelational(14, "PLAYER", singleton(TeamPlayerRecord.fromEntity(current, 14, false)));
        Jugador history = player(9202, 0, "Historical NTDB player", 19, 900, user(0, "unknown"), otherGroupId);
        dao.saveRelational(14, "PLAYER_HISTORY", singleton(TeamPlayerRecord.fromEntity(history, 14, true)));

        TeamPlayerRecord loaded = dao.loadRelational(14, "PLAYER").get(Integer.valueOf(9201));
        require(loaded != null && loaded.datasetTid == 14 && loaded.tid == 12345
                        && Integer.valueOf(12345).equals(loaded.toEntity(null, null).getTid()),
                "NTDB dataset ID overwrote the player's actual club TID");
        TeamPlayerRecord old = dao.loadRelational(14, "PLAYER_HISTORY").get(Integer.valueOf(9202));
        require(old != null && old.datasetTid == 14 && old.tid == 0
                        && Integer.valueOf(0).equals(old.toEntity(null, null).getTid()),
                "Unknown (zero) actual club TID was not preserved");

        TeamPlayerRecord beforeColorChange = loaded;
        dao.updatePlayerColors(14, "PLAYER", java.util.Collections.singletonList(Integer.valueOf(9201)), "#abcdef");
        TeamPlayerRecord colorChanged = dao.loadRelational(14, "PLAYER").get(Integer.valueOf(9201));
        require(colorChanged != null && "#abcdef".equals(colorChanged.color)
                        && beforeColorChange.snapshots.equals(colorChanged.snapshots),
                "A targeted color update must change only the selected player's color");
        dao.updatePlayerColors(14, "PLAYER", java.util.Collections.singletonList(Integer.valueOf(9201)), "#abcdef");
        boolean invalidColorRejected = false;
        try {
            dao.updatePlayerColors(14, "PLAYER", java.util.Collections.singletonList(Integer.valueOf(9201)), "red");
        } catch (IllegalArgumentException expected) {
            invalidColorRejected = true;
        }
        require(invalidColorRejected, "Invalid player colors must be rejected");

        Jugador missingClub = player(9207, 0, "Missing club TID", 20, 1000, user(0, "nt"), otherGroupId);
        missingClub.setTid(null);
        dao.saveRelationalPlayer(14, "PLAYER", TeamPlayerRecord.fromEntity(missingClub, 14), 1220);
        TeamPlayerRecord missingClubRecord = dao.loadRelational(14, "PLAYER").get(Integer.valueOf(9207));
        require(missingClubRecord != null && missingClubRecord.datasetTid == 14
                        && missingClubRecord.tid == 0
                        && Integer.valueOf(0).equals(missingClubRecord.toEntity(null, null).getTid()),
                "A player without a club TID must persist as unknown without changing dataset ownership");

        require(!dao.listTeamIds().contains(Integer.valueOf(14)),
                "An NTDB selection dataset was exposed as a club team ID");
        require(!dao.hasClubAccountForTid(14),
                "An NTDB dataset ID was mistaken for a club account");

        Jugador missingGroup = player(9204, 12345, "Missing group", 20, 1500, user(12345, "club"), otherGroupId);
        missingGroup.setGrupoId(null);
        boolean missingGroupRejected = false;
        try {
            dao.saveRelational(14, "PLAYER", singleton(TeamPlayerRecord.fromEntity(missingGroup, 14, false)));
        } catch (SQLException expected) {
            missingGroupRejected = true;
        }
        require(missingGroupRejected, "A player without an explicit assistant group was persisted");

        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO app_user(login) VALUES('club456')");
            long userId;
            try (ResultSet result = statement.executeQuery("SELECT last_insert_rowid()")) {
                require(result.next(), "Could not create low-ID club account fixture");
                userId = result.getLong(1);
            }
            try (PreparedStatement account = connection.prepareStatement(
                    "INSERT INTO app_user_account(user_id,field_count,sentinel_present,club_tid) VALUES(?,?,?,?)")) {
                account.setLong(1, userId);
                account.setInt(2, 70);
                account.setInt(3, 1);
                account.setString(4, "456");
                account.executeUpdate();
            }
        }
        Jugador lowIdClub = player(9203, 456, "Low-ID club account", 18, 700, user(456, "club456"), otherGroupId);
        dao.saveRelational(456, "PLAYER", singleton(TeamPlayerRecord.fromEntity(lowIdClub, 456, false)));
        require(dao.hasClubAccountForTid(456) && dao.listTeamIds().contains(Integer.valueOf(456)),
                "A real low-ID club account was misclassified as an NTDB selection");

        boolean duplicateRejected = false;
        try {
            dao.saveRelational(14, "PLAYER_HISTORY",
                    singleton(TeamPlayerRecord.fromEntity(current, 14, false)));
        } catch (SQLException expected) {
            duplicateRejected = true;
        }
        require(duplicateRejected,
                "The same PID was accepted in current and historical datasets for one team");

        verifyHistoryReactivation(dao, database, otherGroupId);
        verifyNameFilteredJuniorHistory(dao);

        require(TeamPlayerDAO.isNtdbDocumentPath("14.properties")
                        && TeamPlayerDAO.isNtdbDocumentPath("14_historico.properties")
                        && TeamPlayerDAO.isNtdbDocumentPath("414.properties")
                        && !TeamPlayerDAO.isNtdbDocumentPath("backup/14.properties")
                        && !TeamPlayerDAO.isNtdbDocumentPath("12345.properties"),
                "NTDB dataset path classification does not match country/U21 ID conventions");
        verifyIdentitySchema(database);
        try (Connection connection = database.openConnection();
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA integrity_check")) {
            require(result.next() && "ok".equalsIgnoreCase(result.getString(1)),
                    "Relational player database failed integrity_check");
        }
        System.out.println("TeamPlayerRelationalHarness: OK");
    }

    private static void verifyNameFilteredJuniorHistory(TeamPlayerDAO dao) throws Exception {
        Usuario owner = user(14, "junior-owner");
        Juvenil matching = new Juvenil(9210, "Relational Junior", 1090, 16, 6, 1, true, owner);
        Juvenil matchingPrevious = new Juvenil(9210, "Relational Junior", 1070, 16, 5, 0, true, owner);
        matching.setOriginal(matchingPrevious);
        Juvenil unrelated = new Juvenil(9211, "Unrelated Junior", 1090, 16, 5, 2, true, owner);
        Juvenil unrelatedPrevious = new Juvenil(9211, "Unrelated Junior", 1070, 16, 4, 1, true, owner);
        unrelated.setOriginal(unrelatedPrevious);
        Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
        records.put(Integer.valueOf(9210), TeamPlayerRecord.fromEntity(matching, 14));
        records.put(Integer.valueOf(9211), TeamPlayerRecord.fromEntity(unrelated, 14));
        dao.saveRelational(14, "JUVENILE_HISTORY", records);

        Map<Integer, TeamPlayerRecord> filtered = dao.loadRelationalByNames(14, "JUVENILE_HISTORY", 0,
                Collections.singleton("Relational Junior"));
        require(filtered.size() == 1 && filtered.containsKey(Integer.valueOf(9210))
                        && filtered.get(Integer.valueOf(9210)).snapshots.size() == 2,
                "Name-filtered junior history loaded unrelated records or lost the matching history chain");
        require(dao.loadRelationalByNames(14, "JUVENILE_HISTORY", 0, Collections.<String>emptySet()).isEmpty(),
                "An empty junior-name filter must not load any history");
    }

    private static void verifyHistoryReactivation(TeamPlayerDAO dao, SqliteDatabase database, int groupId) throws Exception {
        int pid = 9205;
        TeamPlayerRecord ntHistory = TeamPlayerRecord.fromEntity(
                player(pid, 0, "NT archived player", 19, 900, user(0, "nt"), groupId), 14, true);
        ntHistory.snapshots.get(0).extensions.add("nt-history-extension");
        dao.saveRelational(14, "PLAYER_HISTORY", singleton(ntHistory));

        // The same PID may independently exist in a club dataset.
        TeamPlayerRecord clubHistory = TeamPlayerRecord.fromEntity(
                player(pid, 456, "Club archived player", 20, 950, user(456, "club456"), groupId), 456, false);
        dao.saveRelational(456, "PLAYER_HISTORY", singleton(clubHistory));

        Jugador returningPlayer = player(pid, 0, "NT returning player", 19, 1000, user(0, "nt"), groupId);
        returningPlayer.setJornada(Integer.valueOf(1222));
        TeamPlayerRecord returning = TeamPlayerRecord.fromEntity(returningPlayer, 14, true);
        dao.saveRelationalPlayer(14, "PLAYER", returning, 1222);

        require(dao.loadRelationalPlayer(14, "PLAYER_HISTORY", pid) == null,
                "The reactivated NT player remained in PLAYER_HISTORY");
        TeamPlayerRecord currentNt = dao.loadRelationalPlayer(14, "PLAYER", pid);
        require(currentNt != null && currentNt.snapshots.size() == 2,
                "Reactivation did not retain the NT history snapshot and append the current snapshot");
        require(dao.loadRelationalPlayer(456, "PLAYER_HISTORY", pid) != null
                        && dao.loadRelationalPlayer(456, "PLAYER", pid) == null,
                "Reactivating an NT player changed the same PID in a different club dataset");
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT value FROM team_player_snapshot_extension " +
                     "WHERE tid=14 AND pid=? AND record_type='PLAYER'")) {
            query.setInt(1, pid);
            try (ResultSet result = query.executeQuery()) {
                require(result.next() && "nt-history-extension".equals(result.getString(1)),
                        "Reactivation did not move snapshot extensions with the player");
            }
        }

        int bulkPid = 9206;
        TeamPlayerRecord bulkHistory = TeamPlayerRecord.fromEntity(
                player(bulkPid, 0, "NT bulk archived player", 19, 910, user(0, "nt"), groupId), 14, true);
        bulkHistory.snapshots.get(0).extensions.add("bulk-history-extension");
        dao.saveRelational(14, "PLAYER_HISTORY", singleton(bulkHistory));
        Jugador incoming = player(bulkPid, 0, "NT bulk returning player", 19, 1010, user(0, "nt"), groupId);
        incoming.setJornada(Integer.valueOf(1221));
        incoming.fusionar_historial_sin_rellenar(bulkHistory.toEntity(user(0, "nt"), null));
        dao.saveRelationalSnapshot(14, "PLAYER",
                singleton(TeamPlayerRecord.fromEntity(incoming, 14, true)),
                java.util.Collections.<Integer, Integer>emptyMap(), null);
        TeamPlayerRecord bulkCurrent = dao.loadRelationalPlayer(14, "PLAYER", bulkPid);
        require(bulkCurrent != null && bulkCurrent.snapshots.size() == 2
                        && dao.loadRelationalPlayer(14, "PLAYER_HISTORY", bulkPid) == null,
                "Bulk reactivation did not preserve the archived snapshot chain");
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT value FROM team_player_snapshot_extension " +
                     "WHERE tid=14 AND pid=? AND record_type='PLAYER'")) {
            query.setInt(1, bulkPid);
            try (ResultSet result = query.executeQuery()) {
                require(result.next() && "bulk-history-extension".equals(result.getString(1)),
                        "Bulk reactivation lost historical snapshot extensions");
            }
        }
    }

    private static Map<Integer, TeamPlayerRecord> singleton(TeamPlayerRecord record) {
        Map<Integer, TeamPlayerRecord> result = new LinkedHashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(record.pid), record);
        return result;
    }

    private static int defaultGroupId(SqliteDatabase database) throws Exception {
        try (Connection connection = database.openConnection();
             PreparedStatement query = connection.prepareStatement(
                     "SELECT group_id FROM player_group WHERE tid IS NULL AND code='OTRA'");
             ResultSet result = query.executeQuery()) {
            if (!result.next()) throw new SQLException("Default OTRA player group is missing");
            return result.getInt(1);
        }
    }

    private static Usuario user(int tid, String login) {
        Usuario user = new Usuario(Integer.valueOf(tid), login);
        user.setLogin(login);
        return user;
    }

    private static Jugador player(int pid, int tid, String name, int age, int value, Usuario owner, int groupId) {
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre(name);
        player.setEdad(Integer.valueOf(age));
        player.setValor(Integer.valueOf(value));
        player.setJornada(Integer.valueOf(1220));
        player.setUsuario(owner);
        player.setGrupoId(Integer.valueOf(groupId));
        player.setActualizado(true);
        player.setPais(Integer.valueOf(56));
        player.setCondicion(Integer.valueOf(12));
        player.setRapidez(Integer.valueOf(16));
        player.setTecnica(Integer.valueOf(14));
        player.setPases(Integer.valueOf(13));
        player.setPorteria(Integer.valueOf(3));
        player.setDefensa(Integer.valueOf(11));
        player.setCreacion(Integer.valueOf(10));
        player.setAnotacion(Integer.valueOf(8));
        return player;
    }

    private static void verifyIdentitySchema(SqliteDatabase database) throws Exception {
        for (String table : new String[] {"team_player_relational", "team_player_snapshot",
                "team_player_snapshot_extension"}) {
            boolean roundColumn = false;
            boolean recordTypeInPrimaryKey = false;
            int primaryKeyColumns = 0;
            try (Connection connection = database.openConnection();
                 ResultSet columns = connection.createStatement().executeQuery("PRAGMA table_info(" + table + ")")) {
                while (columns.next()) {
                    if ("snapshot_round".equalsIgnoreCase(columns.getString("name"))) roundColumn = true;
                    if (columns.getInt("pk") > 0) {
                        primaryKeyColumns++;
                        if ("record_type".equalsIgnoreCase(columns.getString("name"))) recordTypeInPrimaryKey = true;
                    }
                }
            }
            require(roundColumn && primaryKeyColumns >= 2 && !recordTypeInPrimaryKey,
                    "Table " + table + " has an invalid fresh-schema identity key");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
