import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Verifies normalized player/junior rows round-trip without serialized payloads. */
public final class TeamPlayerRelationalHarness {
    public static void main(String[] args) throws Exception {
        File file = File.createTempFile("team-player-relational", ".sqlite");
        file.deleteOnExit();
        SqliteDatabase database = new SqliteDatabase(file, true);
        database.initialize();
        verifySnapshotRoundSchema(database);
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        Usuario owner = user(123, "owner");
        Usuario former = user(456, "former");

        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(9001));
        player.setTid(Integer.valueOf(123));
        player.setNombre("Relational Player");
        player.setUsuario(owner);
        player.setUsuario2(former);
        player.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
        player.setPais(Integer.valueOf(34));
        player.setFecha(new Date(1700000000123L));
        player.setActualizado(true);
        player.setTarjetas(Integer.valueOf(2));
        player.setNt(Integer.valueOf(4));
        player.setLesion(Integer.valueOf(1));
        player.setEn_venta(Integer.valueOf(2));
        player.setNotas("player notes");
        player.setSalario(Integer.valueOf(123456));
        player.setAltura(Integer.valueOf(181));
        player.setPeso(Integer.valueOf(752));
        player.setIMC(Integer.valueOf(2290));
        player.setTalento(Double.valueOf(1.2345d));
        player.setDestacar(true);
        player.setColor("#123456");
        player.setEdicion(Integer.valueOf(7));
        fillSnapshot(player, 1100, 20, 1500);
        player.setCamposExtraSerializacion(Arrays.asList("future-player-field"));

        Jugador previous = new Jugador();
        previous.setPid(Integer.valueOf(9001));
        previous.setTid(Integer.valueOf(123));
        previous.setNombre("Relational Player");
        previous.setUsuario(owner);
        previous.setUsuario2(former);
        fillSnapshot(previous, 1087, 19, 1200);
        previous.setCamposExtraSerializacion(Arrays.asList("future-history-field"));
        player.setOriginal(previous);

        Map<Integer, TeamPlayerRecord> players = new LinkedHashMap<Integer, TeamPlayerRecord>();
        players.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(player));
        dao.saveRelational(123, "PLAYER", players);
        TeamPlayerRecord loaded = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(9001));
        require(loaded != null && loaded.snapshots.size() == 2,
                "Current and previous player snapshots were not stored as separate rows");
        require(players.get(Integer.valueOf(9001)).equals(loaded)
                        && players.get(Integer.valueOf(9001)).hashCode() == loaded.hashCode(),
                "Typed player records are not value-comparable after a relational round trip");
        require(dao.listTeamIds().contains(Integer.valueOf(123))
                        && dao.listRecentTeamIds(System.currentTimeMillis() - 60000L).contains(Integer.valueOf(123)),
                "Typed-only writes did not maintain team document discovery metadata");
        Jugador restored = loaded.toEntity(owner, former);
        require("Relational Player".equals(restored.getNombre())
                        && Integer.valueOf(20).equals(restored.getEdad())
                        && Integer.valueOf(1500).equals(restored.getValor())
                        && Integer.valueOf(16).equals(restored.getRapidez())
                        && Integer.valueOf(1087).equals(restored.getOriginal().getJornada())
                        && Integer.valueOf(19).equals(restored.getOriginal().getEdad()),
                "Player snapshot values were not restored from relational columns");
        require("#123456".equals(restored.getColor())
                        && Double.valueOf(1.2345d).equals(restored.getTalento())
                        && "former".equals(restored.getUsuario2Login())
                        && restored.getFecha().getTime() == 1700000000123L,
                "Player metadata was not restored from relational columns");
        require(restored.getCamposExtraSerializacion().equals(Arrays.asList("future-player-field"))
                        && restored.getOriginal().getCamposExtraSerializacion()
                                .equals(Arrays.asList("future-history-field")),
                "Unknown snapshot fields were not preserved in the ordered extension relation");

        // Numbered backup rounds are independent typed datasets, not additional
        // snapshots inside the live roster's history chain.
        Jugador backup1200 = new Jugador();
        backup1200.setPid(Integer.valueOf(9001));
        backup1200.setTid(Integer.valueOf(123));
        backup1200.setNombre("Backup 1200");
        backup1200.setUsuario(owner);
        fillSnapshot(backup1200, 1200, 21, 1800);
        backup1200.setOriginal(previous);
        Map<Integer, TeamPlayerRecord> backup1200Records = new LinkedHashMap<Integer, TeamPlayerRecord>();
        backup1200Records.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(backup1200));
        dao.saveRelational(123, "PLAYER", 1200, backup1200Records);

        Jugador backup1201 = new Jugador();
        backup1201.setPid(Integer.valueOf(9001));
        backup1201.setTid(Integer.valueOf(123));
        backup1201.setNombre("Backup 1201");
        backup1201.setUsuario(owner);
        fillSnapshot(backup1201, 1201, 22, 1900);
        Map<Integer, TeamPlayerRecord> backup1201Records = new LinkedHashMap<Integer, TeamPlayerRecord>();
        backup1201Records.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(backup1201));
        dao.saveRelational(123, "PLAYER", 1201, backup1201Records);

        Jugador restored1200 = dao.loadRelational(123, "PLAYER", 1200)
                .get(Integer.valueOf(9001)).toEntity(owner, null);
        Jugador restored1201 = dao.loadRelational(123, "PLAYER", 1201)
                .get(Integer.valueOf(9001)).toEntity(owner, null);
        Jugador stillCurrent = dao.loadRelational(123, "PLAYER", 0)
                .get(Integer.valueOf(9001)).toEntity(owner, null);
        require("Backup 1200".equals(restored1200.getNombre())
                        && Integer.valueOf(1800).equals(restored1200.getValor())
                        && Integer.valueOf(1087).equals(restored1200.getOriginal().getJornada()),
                "Backup round 1200 did not retain its own player and historical snapshots");
        require("Backup 1201".equals(restored1201.getNombre())
                        && Integer.valueOf(1900).equals(restored1201.getValor()),
                "Backup round 1201 was mixed with another round");
        require("Relational Player".equals(stillCurrent.getNombre())
                        && Integer.valueOf(1500).equals(stillCurrent.getValor()),
                "Saving numbered backups changed the current roster");
        require(dao.listBackupFiles(123).contains("123_1200.properties")
                        && dao.listBackupFiles(123).contains("123_1201.properties"),
                "Relational backup documents are not discoverable");

        // A missing former account object must not erase the stored login.
        player.setUsuario2(null);
        player.setUsuario2Login("unavailable-former");
        players.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(player));
        dao.saveRelational(123, "PLAYER", players);
        loaded = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(9001));
        restored = loaded.toEntity(owner, null);
        require("unavailable-former".equals(restored.getUsuario2Login()),
                "Former-owner login was lost when no local Usuario object exists");

        // Shared seller history is read-only and must not be copied into this team's rows.
        Jugador shared = new Jugador();
        shared.setPid(Integer.valueOf(9002));
        shared.setTid(Integer.valueOf(123));
        shared.setNombre("Shared");
        shared.setUsuario(owner);
        Jugador sellerSnapshot = new Jugador();
        sellerSnapshot.setPid(Integer.valueOf(9002));
        sellerSnapshot.setTid(Integer.valueOf(456));
        sellerSnapshot.setJornada(Integer.valueOf(1000));
        shared.setOriginalCompartido(sellerSnapshot);
        require(TeamPlayerRecord.fromEntity(shared).snapshots.size() == 1,
                "External former-club history must not be copied into the destination record");
        Jugador localSnapshot = new Jugador();
        localSnapshot.setPid(Integer.valueOf(9002));
        localSnapshot.setTid(Integer.valueOf(123));
        localSnapshot.setJornada(Integer.valueOf(1050));
        shared.setOriginal(localSnapshot);
        localSnapshot.setOriginalCompartido(sellerSnapshot);
        require(TeamPlayerRecord.fromEntity(shared).snapshots.size() == 2,
                "The locally owned chain must stop exactly at the external seller-history boundary");

        Juvenil junior = new Juvenil(9100, "Relational Junior", 1100, 16, 8, 3, true, owner);
        junior.setTid(Integer.valueOf(123));
        junior.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.OTRA);
        junior.setCamposExtraSerializacion(Arrays.asList("future-junior-field"));
        Juvenil oldJunior = new Juvenil(9100, "Relational Junior", 1087, 16, 7, 2, true, owner);
        oldJunior.setTid(Integer.valueOf(123));
        oldJunior.setCamposExtraSerializacion(Arrays.asList("future-junior-history"));
        junior.setOriginal(oldJunior);
        Map<Integer, TeamPlayerRecord> juniors = new LinkedHashMap<Integer, TeamPlayerRecord>();
        juniors.put(Integer.valueOf(9100), TeamPlayerRecord.fromEntity(junior));
        dao.saveRelational(123, "JUVENILE", juniors);
        TeamPlayerRecord juniorRecord = dao.loadRelational(123, "JUVENILE").get(Integer.valueOf(9100));
        require(juniorRecord != null && juniorRecord.junior && juniorRecord.snapshots.size() == 2,
                "Junior snapshots were not stored relationally");
        Juvenil restoredJunior = (Juvenil) juniorRecord.toEntity(owner, null);
        require(restoredJunior.isJugador_campo() && restoredJunior.getNivel() == 8
                        && restoredJunior.getSemanas() == 3
                        && restoredJunior.getOriginal().getNivel() == 7
                        && restoredJunior.getOriginal().getSemanas() == 2
                        && restoredJunior.getCamposExtraSerializacion().contains("future-junior-field"),
                "Junior-specific fields or history were not restored");

        // Transfer provenance remains while either typed current or history
        // dataset contains the player, and is removed after both disappear.
        TeamPlayerRecord transferRecord = dao.loadRelational(123, "PLAYER").get(Integer.valueOf(9001));
        require(transferRecord != null, "The typed player fixture is missing");
        Map<Integer, TeamPlayerRecord> transferPlayer =
                java.util.Collections.singletonMap(Integer.valueOf(9001), transferRecord);
        dao.saveRelationalSnapshot(123, "PLAYER", transferPlayer,
                java.util.Collections.singletonMap(Integer.valueOf(9001), Integer.valueOf(1100)), null);
        // A PID has one row only. Move it from current to historical before
        // persisting the historical classification.
        try (java.sql.Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.saveRelationalWithinTransaction(connection, 123, "PLAYER",
                    java.util.Collections.<Integer, TeamPlayerRecord>emptyMap());
            dao.saveRelationalWithinTransaction(connection, 123, "PLAYER_HISTORY", transferPlayer);
            connection.commit();
        }
        boolean duplicateTypeRejected = false;
        try {
            dao.saveRelational(123, "PLAYER", transferPlayer);
        } catch (java.sql.SQLException expected) {
            duplicateTypeRejected = true;
        }
        require(duplicateTypeRejected,
                "The same PID was allowed in PLAYER and PLAYER_HISTORY at the same time");
        require(Integer.valueOf(1100).equals(dao.loadTransferRound(123, 9001)),
                "Transfer cleanup removed provenance while a typed history row still existed");
        dao.saveRelational(123, "PLAYER_HISTORY", java.util.Collections.<Integer, TeamPlayerRecord>emptyMap());
        try (java.sql.Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            dao.cleanupTransferProvenanceWithinTransaction(connection, 123);
            connection.commit();
        }
        require(dao.loadTransferRound(123, 9001) == null,
                "Typed cleanup left orphaned transfer provenance after both player rows were removed");

        verifyOwnerlessSelectionPersistence(dao);
        verifyNtdbLegacyImport();
        System.out.println("TeamPlayerRelationalHarness: OK");
    }


    private static void verifyOwnerlessSelectionPersistence(TeamPlayerDAO dao) throws Exception {
        Jugador selectionPlayer = new Jugador(Integer.valueOf(123459), "NTDB Player",
                Integer.valueOf(20), Integer.valueOf(100000), Integer.valueOf(0), null);
        fillSnapshot(selectionPlayer, 1200, 20, 1500);
        TeamPlayerRecord record = TeamPlayerRecord.fromEntity(selectionPlayer, 10, true);

        Map<Integer, TeamPlayerRecord> current = new LinkedHashMap<Integer, TeamPlayerRecord>();
        current.put(Integer.valueOf(selectionPlayer.getPid()), record);
        dao.saveRelationalSnapshot(10, "PLAYER", current, new LinkedHashMap<Integer, Integer>(), null);
        require(dao.loadRelational(10, "PLAYER").containsKey(Integer.valueOf(selectionPlayer.getPid())),
                "A player without an Asistente user must be insertable in a national selection");

        // The UI removes a current player by moving it into PLAYER_HISTORY.
        dao.saveRelationalSnapshot(10, "PLAYER", new LinkedHashMap<Integer, TeamPlayerRecord>(),
                new LinkedHashMap<Integer, Integer>(), null);
        Map<Integer, TeamPlayerRecord> historical = new LinkedHashMap<Integer, TeamPlayerRecord>();
        historical.put(Integer.valueOf(selectionPlayer.getPid()), record);
        dao.saveRelationalSnapshot(10, "PLAYER_HISTORY", historical,
                new LinkedHashMap<Integer, Integer>(), null);
        require(!dao.loadRelational(10, "PLAYER").containsKey(Integer.valueOf(selectionPlayer.getPid()))
                        && dao.loadRelational(10, "PLAYER_HISTORY").containsKey(Integer.valueOf(selectionPlayer.getPid())),
                "Removing a national-team player must move the record from current to history");
    }

    private static void verifyNtdbLegacyImport() throws Exception {
        File root = Files.createTempDirectory("ntdb-relational-import").toFile();
        root.deleteOnExit();
        File databaseFile = new File(root, "ntdb.sqlite");
        SqliteDatabase database = new SqliteDatabase(databaseFile, true);
        database.initialize();
        TeamPlayerDAO dao = new TeamPlayerDAO(database);

        Jugador current = new Jugador();
        current.setPid(Integer.valueOf(9201));
        current.setTid(Integer.valueOf(12345));
        current.setNombre("NTDB current player");
        current.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
        current.setPais(Integer.valueOf(14));
        current.setUsuario(user(14, "ntdb"));
        current.setActualizado(true);
        fillSnapshot(current, 1100, 20, 1500);

        Jugador historical = new Jugador();
        historical.setPid(Integer.valueOf(9202));
        historical.setTid(Integer.valueOf(0));
        historical.setNombre("NTDB player with unknown club");
        historical.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.MID);
        historical.setPais(Integer.valueOf(14));
        historical.setUsuario(user(14, "ntdb"));
        historical.setActualizado(true);
        fillSnapshot(historical, 1099, 21, 1400);

        Properties currentProperties = new Properties();
        currentProperties.setProperty("9201", current.serializar(true));
        File currentFile = new File(root, "14.properties");
        try (FileOutputStream output = new FileOutputStream(currentFile)) {
            currentProperties.store(output, null);
        }
        Properties historyProperties = new Properties();
        historyProperties.setProperty("9202", historical.serializar(true));
        File historyFile = new File(root, "14_historico.properties");
        try (FileOutputStream output = new FileOutputStream(historyFile)) {
            historyProperties.store(output, null);
        }

        Jugador lowIdClub = new Jugador();
        lowIdClub.setPid(Integer.valueOf(9203));
        lowIdClub.setTid(Integer.valueOf(9999));
        lowIdClub.setNombre("Low-ID club account");
        lowIdClub.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
        lowIdClub.setPais(Integer.valueOf(56));
        lowIdClub.setUsuario(user(456, "club456"));
        lowIdClub.setActualizado(true);
        fillSnapshot(lowIdClub, 1100, 20, 1500);
        Properties clubProperties = new Properties();
        clubProperties.setProperty("9203", lowIdClub.serializar(true));
        File clubFile = new File(root, "456.properties");
        try (FileOutputStream output = new FileOutputStream(clubFile)) {
            clubProperties.store(output, null);
        }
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

        require(TeamPlayerDAO.isNtdbDocumentPath("14.properties")
                        && TeamPlayerDAO.isNtdbDocumentPath("14_historico.properties")
                        && TeamPlayerDAO.isNtdbDocumentPath("414.properties")
                        && !TeamPlayerDAO.isNtdbDocumentPath("backup/14.properties")
                        && !TeamPlayerDAO.isNtdbDocumentPath("12345.properties"),
                "NTDB dataset path detection does not match the country and U21 file conventions");

        dao.migrateLegacy(root);
        TeamPlayerRecord loaded = dao.loadRelational(14, "PLAYER").get(Integer.valueOf(9201));
        require(loaded != null && loaded.datasetTid == 14 && loaded.tid == 12345
                        && Integer.valueOf(12345).equals(loaded.toEntity(null, null).getTid()),
                "NTDB migration overwrote the player's actual club TID with the country dataset ID");
        TeamPlayerRecord old = dao.loadRelational(14, "PLAYER_HISTORY").get(Integer.valueOf(9202));
        require(old != null && old.datasetTid == 14 && old.tid == 0
                        && Integer.valueOf(0).equals(old.toEntity(null, null).getTid()),
                "NTDB migration did not preserve an unknown (zero) club TID");
        require(!dao.listTeamIds().contains(Integer.valueOf(14)),
                "An NTDB selection dataset was exposed as a club team ID");
        require(!dao.hasClubAccountForTid(14) && dao.hasClubAccountForTid(456),
                "Club-account TID collision detection returned an incorrect result");
        TeamPlayerRecord lowIdClubRecord = dao.loadRelational(456, "PLAYER").get(Integer.valueOf(9203));
        require(lowIdClubRecord != null && lowIdClubRecord.datasetTid == 456 && lowIdClubRecord.tid == 456
                        && dao.listTeamIds().contains(Integer.valueOf(456)),
                "A real low-ID club account was misclassified as an NTDB selection dataset");
        require(currentFile.isFile() && historyFile.isFile() && clubFile.isFile(),
                "NTDB source documents must remain intact after relational import");
    }

    private static void verifySnapshotRoundSchema(SqliteDatabase database) throws Exception {
        for (String table : new String[] {"team_player_relational", "team_player_snapshot",
                "team_player_snapshot_extension"}) {
            boolean roundColumn = false;
            boolean playerTidColumn = false;
            boolean playerTidNotNull = false;
            boolean recordTypeInPrimaryKey = false;
            int primaryKeyColumns = 0;
            try (java.sql.Connection connection = database.openConnection();
                 java.sql.ResultSet columns = connection.createStatement().executeQuery("PRAGMA table_info(" + table + ")")) {
                while (columns.next()) {
                    if ("snapshot_round".equalsIgnoreCase(columns.getString("name"))) roundColumn = true;
                    if ("team_player_relational".equals(table)
                            && "player_tid".equalsIgnoreCase(columns.getString("name"))) {
                        playerTidColumn = true;
                        playerTidNotNull = columns.getInt("notnull") == 1;
                    }
                    if (columns.getInt("pk") > 0) {
                        primaryKeyColumns++;
                        if ("record_type".equalsIgnoreCase(columns.getString("name"))) recordTypeInPrimaryKey = true;
                    }
                }
            }
            if (!roundColumn || primaryKeyColumns < 2 || recordTypeInPrimaryKey
                    || ("team_player_relational".equals(table) && (!playerTidColumn || !playerTidNotNull)))
                throw new AssertionError("Table " + table + " is missing a required relational identity column");
        }
    }

    private static Usuario user(int tid, String login) {
        Usuario user = new Usuario(Integer.valueOf(tid), login);
        user.setLogin(login);
        return user;
    }

    private static void fillSnapshot(Jugador player, int round, int age, int value) {
        player.setJornada(Integer.valueOf(round));
        player.setEdad(Integer.valueOf(age));
        player.setValor(Integer.valueOf(value));
        player.setCondicion(Integer.valueOf(12));
        player.setRapidez(Integer.valueOf(16));
        player.setTecnica(Integer.valueOf(14));
        player.setPases(Integer.valueOf(13));
        player.setPorteria(Integer.valueOf(3));
        player.setDefensa(Integer.valueOf(11));
        player.setCreacion(Integer.valueOf(10));
        player.setAnotacion(Integer.valueOf(8));
        player.setLesion(Integer.valueOf(1));
        player.setForma(Integer.valueOf(9));
        player.setDemarcacion_entrenamiento(Jugador.DEMARCACION.MID);
        player.setMinutos(Float.valueOf(100f));
        player.setExperiencia(Integer.valueOf(5));
        player.setDisciplina_tactica(Integer.valueOf(4));
        player.setTrabajo_en_equipo(Integer.valueOf(3));
        player.setEntrenamiento_avanzado(true);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
