package com.formulamanager.sokker.bo;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.auxiliares.SystemUtil;
import com.formulamanager.sokker.auxiliares.Util;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.LegacyPropertiesImporter;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.UserDAO;
import com.formulamanager.sokker.persistence.UserScoutDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;

public final class AccountDeletionHarness {
    private AccountDeletionHarness() {}

    public static void main(String[] args) throws Exception {
        uniqueUserDeletesOwnedData();
        testUserPlayerMergesWithRealRoster();
        duplicateTeamDatasetSourcesAreRejected();
        testUserMigrationAllowsMultiplePrincipalAccounts();
        sharedTidPreservesTeamData();
        nationalTeamReferencePreservesTeamData();
        testPlayerMigrationRunsAfterPreviousImport();
        nationalTeamDataIsPreserved();
        configuredAdminCannotBeDeleted();
        accountDeletionIsBlockedDuringMigration();
        deletionIsIdempotent();
        accountFileSurvivesInjectedFailure();
    }

    private static void uniqueUserDeletesOwnedData() throws Exception {
        Path data = configure("sokker-delete-unique-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedUser(data, "owner", 800, null, false);
        seedUser(data, "owner2", 801, null, false);
        seedUser(data, "bob", 802, null, false);
        seedUser(data, "malice", 803, null, false);
        seedUser(data, "charlie", 804, null, false);
        seedTeamFiles(data, 123);
        touch(data.resolve("backup/999_1199.properties"));
        touch(data.getParent().resolve("asistente-logs/_alice.log"));
        HashMap<String, String> ntdb = new HashMap<String, String>();
        ntdb.put("alice", "bob,charlie");
        ntdb.put("owner", "alice,bob");
        ntdb.put("owner2", "malice,ALICE,charlie");
        Properties ntdbProperties = new Properties();
        for (java.util.Map.Entry<String, String> entry : ntdb.entrySet()) {
            ntdbProperties.setProperty(entry.getKey(), entry.getValue());
        }
        try (FileOutputStream output = new FileOutputStream(data.resolve("NTDB.properties").toFile())) {
            ntdbProperties.store(output, null);
        }
        byte[] originalNtdb = Files.readAllBytes(data.resolve("NTDB.properties"));
        initializeSqlite(data);
        require(hasTestUser(123, "alice"), "Test training user was not imported with its principal account");
        require(hasTestPlayer(123), "Test player PID 0 was not imported into relational player tables");
        Usuario owner = UsuarioBO.leer_usuario("alice", false);
        List<Jugador> loadedPlayers = AsistenteBO.leer_jugadores(123, null, false, owner);
        Jugador loadedTestPlayer = null;
        for (Jugador player : loadedPlayers) if (player.getPid() == 0) loadedTestPlayer = player;
        require(loadedTestPlayer != null, "Test player PID 0 could not be loaded");
        require(loadedTestPlayer.getUsuario2() != null, "Test player auxiliary user was not rebuilt in memory");
        require(("prueba/" + 123).equals(loadedTestPlayer.getUsuario2().getLogin()),
                "Test player auxiliary user has the wrong login");
        require(owner.getTid().equals(loadedTestPlayer.getUsuario2().getTid()),
                "Test player auxiliary user was not based on the owning user");
        require("alice".equals(loadedTestPlayer.getUsuario2().getUsuario_principal()),
                "Test user did not retain its principal login");
        require(loadedTestPlayer.getUsuario2().getTipo_entrenamiento(0).get(1)
                        == com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Rapidez,
                "Test user's independent training configuration was not restored");
        require(owner.getTipo_entrenamiento(0).get(1) == null,
                "Test training configuration leaked into the principal account");
        UsuarioBO.grabar_usuario(loadedTestPlayer.getUsuario2());
        Usuario savedTestUser = UsuarioBO.leer_usuario("prueba/123", false);
        require(savedTestUser != null && "alice".equals(savedTestUser.getUsuario_principal()),
                "Saving the test user lost its principal-account relationship");
        require(savedTestUser.getTipo_entrenamiento(0).get(1)
                        == com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO.Rapidez,
                "Saving the test user lost its independent training data");
        List<Jugador> playersWithoutSession = AsistenteBO.leer_jugadores(123, null, false, null);
        Jugador testPlayerWithoutSession = null;
        for (Jugador player : playersWithoutSession) if (player.getPid() == 0) testPlayerWithoutSession = player;
        require(testPlayerWithoutSession != null && testPlayerWithoutSession.getUsuario2() != null,
                "Test player auxiliary user was not rebuilt without a session user");
        AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        require(manifest.getScoutOwnersReferencingLogin().contains("owner")
                        && manifest.getScoutOwnersReferencingLogin().contains("owner2"),
                "Deletion manifest did not report relational scout owners");
        require(manifest.isDeleteTeamData(), "Unique TID was not classified as exclusive");
        require(Integer.valueOf(123).equals(manifest.getTid()), "Manifest used the wrong TID");
        AccountDeletionService.execute(manifest);

        require(UsuarioBO.leer_usuario("alice", false) == null, "Account row still exists in SQLite");
        require(Files.exists(data.resolve("_alice.properties")), "Deleted account source file was not retained as backup");
        require(!Files.exists(data.getParent().resolve("asistente-logs/_alice.log")), "Personal log still exists");
        require(!hasTeamData(123), "Team-owned SQLite data still exists");
        require(hasTestPlayerFile(data, 123), "Legacy test-player source was not retained as a backup");
        require(!hasTestPlayer(123), "Deleted team test player still exists in SQLite");
        require(!hasTestUser(123, "alice"), "Deleting the principal account retained its test training user");
        require(Files.exists(data.resolve("backup/123_1199.properties")), "Team backup source was not retained");
        require(Files.exists(data.resolve("backup/123_1199_historico.properties")), "Historical team backup source was not retained");
        require(hasTeamData(999), "Unrelated team backup data was deleted");

        UserScoutDAO scouts = UserScoutDAO.forApplication();
        require(scouts.loadOutgoing("alice") == null, "Deleted user's outgoing scout list remains");
        require("bob".equals(scouts.loadOutgoing("owner")), "Owner scout list was not cleaned exactly");
        require("malice,charlie".equals(scouts.loadOutgoing("owner2")),
                "Scout cleanup removed a partial login or missed case-insensitive exact token");
        require(java.util.Arrays.equals(originalNtdb, Files.readAllBytes(data.resolve("NTDB.properties"))),
                "Legacy NTDB source was modified during account deletion");
    }

    private static void testUserPlayerMergesWithRealRoster() throws Exception {
        Path data = configure("sokker-test-player-merge-", "admin");
        seedUser(data, "alice", 123, null, false);
        seedTeamFiles(data, 123);

        Usuario owner = new Usuario(Integer.valueOf(123), "Team 123");
        owner.setJornada(Integer.valueOf(0));
        Jugador realPlayer = new Jugador(42, "Real player", Integer.valueOf(20), 250000, 123, owner);
        realPlayer.setJornada(Integer.valueOf(1200));
        realPlayer.setPais(Integer.valueOf(0));
        realPlayer.setFecha(new java.util.Date(0L));
        Properties roster = new Properties();
        roster.setProperty("42", realPlayer.serializar(true));
        roster.setProperty("future_team_meta", "keep-me");
        try (FileOutputStream output = new FileOutputStream(data.resolve("123.properties").toFile())) {
            roster.store(output, null);
        }

        initializeSqlite(data);
        TeamPlayerDAO dao = new TeamPlayerDAO(
                new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true));
        Map<Integer, com.formulamanager.sokker.persistence.TeamPlayerRecord> players =
                dao.loadRelational(123, "PLAYER");
        require(players.containsKey(Integer.valueOf(42)) && players.containsKey(Integer.valueOf(0)),
                "Importing prueba/<tid>.properties replaced the real roster instead of merging PID 0");
        try (java.sql.Connection connection = new SqliteDatabase(
                SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT property_value FROM team_player_extension WHERE tid=123 AND record_type='PLAYER' " +
                "AND snapshot_round=0 AND property_key='future_team_meta'");
             java.sql.ResultSet result = query.executeQuery()) {
            require(result.next() && "keep-me".equals(result.getString(1)),
                    "Test-user import erased extensions from the principal roster document");
        }
        try (java.sql.Connection connection = new SqliteDatabase(
                SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT source_path FROM team_player_document WHERE tid=123 AND record_type='PLAYER' AND snapshot_round=0");
             java.sql.ResultSet result = query.executeQuery()) {
            require(result.next() && "123.properties".equals(result.getString(1)),
                    "Test-user import replaced the principal roster document identity");
        }
        SqlitePersistence.shutdown();
    }

    private static void duplicateTeamDatasetSourcesAreRejected() throws Exception {
        Path data = configure("sokker-team-source-collision-", "admin");
        seedUser(data, "alice", 123, null, false);
        touch(data.resolve("123.properties"));
        touch(data.resolve("00123.properties"));
        boolean rejected = false;
        try {
            initializeSqlite(data);
        } catch (java.sql.SQLException expected) {
            rejected = expected.getMessage().contains("same typed team dataset");
        }
        require(rejected, "Leading-zero team paths must not silently overwrite the same TID dataset");
        require(!SqlitePersistence.isMigrationCompleted(),
                "A colliding team source inventory must not activate SQLite");
        try (java.sql.Connection connection = new SqliteDatabase(
                SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                "SELECT COUNT(*) FROM team_player_relational");
             java.sql.ResultSet result = query.executeQuery()) {
            require(result.next() && result.getInt(1) == 0,
                    "A rejected duplicate team inventory wrote partial player rows");
        }
        SqlitePersistence.shutdown();
    }

    private static void testUserMigrationAllowsMultiplePrincipalAccounts() throws Exception {
        Path data = configure("sokker-test-user-multiple-owners-", "admin");
        seedUser(data, "alice", 456, null, false);
        seedUser(data, "bob", 456, null, false);
        seedTeamFiles(data, 456);
        initializeSqlite(data);
        require(hasTestUser(456, "alice"),
                "Test user migration should select a deterministic owner when accounts share a TID");
    }

    private static void sharedTidPreservesTeamData() throws Exception {
        Path data = configure("sokker-delete-shared-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedUser(data, "other", 123, null, false);
        seedTeamFiles(data, 123);
        touch(data.resolve("logs/_alice.log"));
        initializeSqlite(data);

        AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        require(!manifest.isDeleteTeamData(), "Shared TID was treated as exclusive");
        AccountDeletionService.execute(manifest);

        require(UsuarioBO.leer_usuario("alice", false) == null, "Deleted account remains in SQLite");
        require(UsuarioBO.leer_usuario("other", false) != null, "Other account was deleted");
        require(hasTeamData(123), "Shared team data or backup was deleted");
        require(!hasTestPlayer(123), "Private test player was retained after deleting its owner");
        require(!hasTestUser(123, "alice"), "Deleting the principal account retained its private test user");
    }

    private static void nationalTeamReferencePreservesTeamData() throws Exception {
        Path data = configure("sokker-delete-shared-nt-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedUser(data, "scout", 777, 123, false);
        seedTeamFiles(data, 123);
        initializeSqlite(data);

        AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        require(!manifest.isDeleteTeamData(),
                "A team referenced as another account's national team was treated as exclusive");
        AccountDeletionService.execute(manifest);
        require(hasTeamData(123), "Team data referenced through tid_nt was deleted");
        require(!hasTestPlayer(123), "Private test player was retained after deleting its owner");
        require(!hasTestUser(123, "alice"), "Deleting the principal account retained its test training user");
    }

    private static void testPlayerMigrationRunsAfterPreviousImport() throws Exception {
        Path data = configure("sokker-delete-test-player-upgrade-", "admin");
        seedUser(data, "alice", 123, null, false);
        seedTeamFiles(data, 123);
        Path factorx = Files.createTempDirectory("sokker-delete-test-player-factorx-");
        SqlitePersistence.initialize(data.toFile(), factorx.toFile());

        // Simulate an installation whose general, account and normal-player
        // imports completed before the dedicated test-user migration existed.
        SqliteDatabase assistantDatabase =
                new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true);
        assistantDatabase.initialize();
        new LegacyPropertiesImporter(assistantDatabase, data.toFile()).importAll();
        // Complete the normal account/player import first, but deliberately
        // leave the independent test-user and PID-zero documents pending.
        try (java.sql.Connection connection = assistantDatabase.openConnection();
             java.sql.PreparedStatement marker = connection.prepareStatement(
                 "INSERT INTO migration_marker(name,completed_at) VALUES(?,?)")) {
            for (String name : new String[] {"test_players_legacy_imported",
                    "test_users_legacy_imported", "legacy_properties_migrated"}) {
                marker.setString(1, name);
                marker.setLong(2, System.currentTimeMillis());
                marker.addBatch();
            }
            marker.executeBatch();
        }
        new TeamPlayerDAO(assistantDatabase).migrateLegacy(data.toFile());
        new UserDAO(assistantDatabase).migrateLegacy(data.toFile());

        try (java.sql.Connection connection = assistantDatabase.openConnection();
             java.sql.PreparedStatement marker = connection.prepareStatement(
                 "DELETE FROM migration_marker WHERE name IN ('test_players_legacy_imported','test_users_legacy_imported')")) {
            marker.executeUpdate();
        }

        SqlitePersistence.migrateLegacy();
        require(hasTestPlayer(123),
                "Test player was not imported when the previous player migration marker already existed");
        require(hasTestUser(123, "alice"), "Test-user import did not retain its principal account");
    }

    private static void nationalTeamDataIsPreserved() throws Exception {
        Path data = configure("sokker-delete-nt-", "admin");
        seedUser(data, "alice", 123, 34, true);
        seedTeamFiles(data, 123);
        touch(data.resolve("34.properties"));
        touch(data.resolve("34_historico.properties"));
        initializeSqlite(data);

        AccountDeletionService.execute(AccountDeletionService.buildManifest("alice"));

        require(hasTeamData(34), "National-team data was deleted");
        require(!hasTestPlayer(123), "Deleted team's test player was retained");
    }

    private static void configuredAdminCannotBeDeleted() throws Exception {
        Path data = configure("sokker-delete-admin-", "admin");
        seedUser(data, "admin", 777, null, true);
        initializeSqlite(data);
        boolean failed = false;
        try {
            AccountDeletionService.buildManifest("admin");
        } catch (IOException expected) {
            failed = true;
        }
        require(failed, "Configured admin account was deletable");
        require(UsuarioBO.leer_usuario("admin", false) != null, "Admin account changed during manifest build");
    }

    private static void accountDeletionIsBlockedDuringMigration() throws Exception {
        Path data = configure("sokker-delete-during-migration-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedTeamFiles(data, 123);
        initializeSqlite(data);
        AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        Field migrationFlag = SqlitePersistence.class.getDeclaredField("migrationInProgress");
        migrationFlag.setAccessible(true);
        migrationFlag.setBoolean(null, true);
        try {
            boolean buildRejected = false;
            try {
                AccountDeletionService.buildManifest("alice");
            } catch (IOException expected) {
                buildRejected = true;
            }
            require(buildRejected, "Deletion manifest must not be built while migration is in progress");

            boolean executeRejected = false;
            try {
                AccountDeletionService.execute(manifest);
            } catch (IOException expected) {
                executeRejected = true;
            }
            require(executeRejected, "Account deletion must be rejected before any mutation during migration");
            require(UsuarioBO.leer_usuario("alice", false) != null,
                    "Account was deleted despite the migration guard");
            require(hasTestPlayer(123), "Team test player was deleted despite the migration guard");
            require(UsuarioBO.obtener_fecha_solicitud_borrado("alice") != null,
                    "Account deletion metadata changed despite the migration guard");
        } finally {
            migrationFlag.setBoolean(null, false);
        }
    }

    private static void deletionIsIdempotent() throws Exception {
        Path data = configure("sokker-delete-idempotent-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedTeamFiles(data, 123);
        initializeSqlite(data);
        AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        AccountDeletionService.execute(manifest);
        AccountDeletionService.execute(manifest);
        require(UsuarioBO.leer_usuario("alice", false) == null, "Second execution recreated or retained the account");
    }

    private static void accountFileSurvivesInjectedFailure() throws Exception {
        Path data = configure("sokker-delete-failure-", "admin");
        seedUser(data, "alice", 123, null, true);
        seedTeamFiles(data, 123);
        initializeSqlite(data);
        final AccountDeletionService.DeletionManifest manifest = AccountDeletionService.buildManifest("alice");
        boolean failed = false;
        try {
            AccountDeletionService.execute(manifest, new AccountDeletionService.FileOperations() {
                @Override
                public void deleteIfExists(File file) throws IOException {
                    Files.deleteIfExists(file.toPath());
                }
                @Override
                public void deleteTeamData(int tid) throws IOException {
                    throw new IOException("injected deletion failure");
                }
            });
        } catch (IOException expected) {
            failed = true;
        }
        require(failed, "Injected deletion failure did not propagate");
        require(UsuarioBO.obtener_fecha_solicitud_borrado("alice") != null,
                "Pending deletion marker disappeared after a prior failure");
        require(hasTestPlayer(123), "Test player was deleted despite team-data deletion failure");
    }

    private static void initializeSqlite(Path data) throws Exception {
        Path factorx = Files.createTempDirectory("sokker-delete-factorx-");
        SqlitePersistence.initialize(data.toFile(), factorx.toFile());
        SqlitePersistence.migrateLegacy();
    }

    private static boolean hasTestPlayerFile(Path data, int tid) {
        return Files.isRegularFile(data.resolve("prueba").resolve(tid + ".properties"));
    }

    private static boolean hasTestUser(int tid, String parentLogin) throws Exception {
        try (java.sql.Connection connection = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                 "SELECT COUNT(*) FROM app_user test JOIN app_user parent ON parent.user_id=test.parent_user_id " +
                 "WHERE test.login=? AND test.user_type='TEST' AND parent.login=? AND parent.user_type='ACCOUNT'")) {
            query.setString(1, "prueba/" + tid);
            query.setString(2, parentLogin);
            try (java.sql.ResultSet result = query.executeQuery()) {
                return result.next() && result.getInt(1) == 1;
            }
        }
    }

    private static boolean hasTestPlayer(int tid) throws Exception {
        try (java.sql.Connection connection = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                 "SELECT COUNT(*) FROM team_player_relational WHERE tid=? AND pid=0 AND record_type='PLAYER' AND snapshot_round=0")) {
            query.setInt(1, tid);
            try (java.sql.ResultSet result = query.executeQuery()) {
                return result.next() && result.getInt(1) > 0;
            }
        }
    }

    private static boolean hasTeamData(int tid) throws Exception {
        try (java.sql.Connection connection = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
             java.sql.PreparedStatement query = connection.prepareStatement(
                 "SELECT (SELECT COUNT(*) FROM team_player_relational WHERE tid=?) + " +
                 "(SELECT COUNT(*) FROM team_player_snapshot WHERE tid=?) + " +
                 "(SELECT COUNT(*) FROM team_player_document WHERE tid=?) + " +
                 "(SELECT COUNT(*) FROM team_player_extension WHERE tid=?)")) {
            query.setInt(1, tid);
            query.setInt(2, tid);
            query.setInt(3, tid);
            query.setInt(4, tid);
            try (java.sql.ResultSet result = query.executeQuery()) {
                return result.next() && result.getInt(1) > 0;
            }
        }
    }

    private static void resetSqlitePersistenceForNextScenario() throws Exception {
        for (Field field : SqlitePersistence.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) && !Modifier.isFinal(field.getModifiers())) {
                field.setAccessible(true);
                if (field.getType() == boolean.class) field.setBoolean(null, false);
                else if (field.getType() == int.class) field.setInt(null, 0);
                else if (field.getType() == long.class) field.setLong(null, 0L);
                else if (field.getType() == double.class) field.setDouble(null, 0d);
                else if (field.getType() == float.class) field.setFloat(null, 0f);
                else if (field.getType() == short.class) field.setShort(null, (short) 0);
                else if (field.getType() == byte.class) field.setByte(null, (byte) 0);
                else if (field.getType() == char.class) field.setChar(null, (char) 0);
                else field.set(null, null);
            }
        }
    }

    private static Path configure(String prefix, String adminLogin) throws Exception {
        resetSqlitePersistenceForNextScenario();
        Path tomcat = Files.createTempDirectory(prefix);
        Path webapp = tomcat.resolve("webapps/sokker");
        Path data = tomcat.resolve("data");
        Files.createDirectories(webapp);
        Files.createDirectories(data);
        Files.createDirectories(data.resolve("backup"));
        Files.createDirectories(data.getParent().resolve("asistente-logs"));
        Files.createDirectories(data.resolve("prueba"));
        Files.createDirectories(tomcat.resolve("conf"));
        String dataPath = data.toAbsolutePath().toString() + File.separator;
        String serverXml = "<Server><GlobalNamingResources>"
                + "<Environment name=\"path\" value=\"" + xml(dataPath) + "\" type=\"java.lang.String\"/>"
                + "<Environment name=\"login\" value=\"" + xml(adminLogin) + "\" type=\"java.lang.String\"/>"
                + "</GlobalNamingResources></Server>";
        Files.write(tomcat.resolve("conf/server.xml"), serverXml.getBytes(StandardCharsets.UTF_8));
        SystemUtil.REAL_PATH = webapp.toAbsolutePath().toString() + File.separator;
        return data;
    }

    private static void seedUser(Path data, String login, int tid, Integer tidNt, boolean pending) throws Exception {
        Properties prop = new Properties();
        prop.setProperty("usuario", login + ",pw,sokker-" + login + "," + tid + ","
                + (tidNt == null ? "" : tidNt.toString()) + "," + tid + ",Team " + tid + ",,1200,,0,*");
        prop.setProperty("notas", "");
        if (pending) prop.setProperty(UsuarioBO.ACCOUNT_DELETION_REQUESTED_AT, "1727186400000");
        try (FileOutputStream output = new FileOutputStream(data.resolve("_" + login + ".properties").toFile())) {
            prop.store(output, null);
        }
    }

    private static void seedTeamFiles(Path data, int tid) throws Exception {
        touch(data.resolve(tid + ".properties"));
        touch(data.resolve(tid + "_historico.properties"));
        touch(data.resolve(tid + "_juveniles.properties"));
        touch(data.resolve(tid + "_juveniles_historico.properties"));
        Properties testProperties = new Properties();
        Usuario owner = new Usuario(Integer.valueOf(tid), "Team " + tid);
        // The legacy Usuario serializer is positional and requires a real
        // round value; the minimal team constructor intentionally leaves it null.
        owner.setJornada(Integer.valueOf(0));
        Usuario testContext = new Usuario("prueba/" + tid, owner);
        Jugador testPlayer = new Jugador(0, "Test player", Integer.valueOf(20), 0, tid, owner);
        testPlayer.setJornada(Integer.valueOf(0));
        testPlayer.setPais(Integer.valueOf(0));
        testPlayer.setFecha(new java.util.Date(0L));
        testPlayer.setUsuario2(testContext);
        testProperties.setProperty("0", testPlayer.serializar(true));
        testProperties.setProperty("usuario", testContext.serializar());
        testProperties.setProperty("notas", "");
        testProperties.setProperty("entrenamiento1", "Rapidez,,1;2;3;4;5;6;7;8,90,70,*");
        File testPlayerFile = data.resolve("prueba/" + tid + ".properties").toFile();
        Files.createDirectories(testPlayerFile.toPath().getParent());
        try (FileOutputStream output = new FileOutputStream(testPlayerFile)) {
            testProperties.store(output, null);
        }
        touch(data.resolve("backup/" + tid + "_1199.properties"));
        touch(data.resolve("backup/" + tid + "_1199_historico.properties"));
    }

    private static void touch(Path path) throws Exception {
        Files.createDirectories(path.getParent());
        Files.write(path, "fixture".getBytes(StandardCharsets.UTF_8));
    }

    private static Properties load(File file) throws Exception {
        Properties prop = new Properties();
        try (FileInputStream input = new FileInputStream(file)) {
            prop.load(input);
        }
        return prop;
    }

    private static String xml(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
