import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;
import com.formulamanager.sokker.persistence.UserDAO;

public final class SqlitePlayerGroupHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sokker-player-groups-");
        Path asistente = root.resolve("asistente");
        Path factorx = root.resolve("factorx");
        Files.createDirectories(asistente);
        Files.createDirectories(factorx);
        try {
            store(asistente.resolve("_alice.properties"), "usuario", "alice");
            store(asistente.resolve("_bob.properties"), "usuario", "bob");
            store(asistente.resolve("123.properties"), "10", "Test Player,123,GK,1,2026-01-01,true");

            Usuario migrationOwner = new Usuario(Integer.valueOf(124), "Migration Team");
            Jugador importedPlayer = new Jugador(Integer.valueOf(20), "Imported Player",
                    Integer.valueOf(19), Integer.valueOf(900), Integer.valueOf(124), migrationOwner);
            importedPlayer.setJornada(Integer.valueOf(1200));
            importedPlayer.setPais(Integer.valueOf(1));
            importedPlayer.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            importedPlayer.setCondicion(Integer.valueOf(12));
            importedPlayer.setRapidez(Integer.valueOf(13));
            importedPlayer.setTecnica(Integer.valueOf(14));
            importedPlayer.setPases(Integer.valueOf(15));
            Jugador importedPrevious = new Jugador(Integer.valueOf(20), "Imported Player",
                    Integer.valueOf(18), Integer.valueOf(800), Integer.valueOf(124), migrationOwner);
            importedPrevious.setJornada(Integer.valueOf(1187));
            importedPrevious.setPais(Integer.valueOf(1));
            importedPrevious.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.DEF);
            importedPrevious.setCondicion(Integer.valueOf(11));
            importedPlayer.setOriginal(importedPrevious);
            store(asistente.resolve("124.properties"), "20", importedPlayer.serializar(true));

            SqlitePersistence.initialize(asistente.toFile(), factorx.toFile());
            SqlitePersistence.migrateLegacy();
            TeamPlayerDAO teamPlayers = new TeamPlayerDAO(
                    new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true));
            require(teamPlayers.loadRelational(123, "PLAYER").isEmpty(),
                    "Group-only numeric properties were incorrectly imported as players");
            Map<Integer, TeamPlayerRecord> directlyImported = teamPlayers.loadRelational(124, "PLAYER");
            require(directlyImported.containsKey(Integer.valueOf(20)),
                    "Player properties were not imported directly into typed relational rows");
            require(Integer.valueOf(1187).equals(directlyImported.get(Integer.valueOf(20))
                            .toEntity(null, null).getOriginal().getJornada()),
                    "Direct player import lost the serialized historical snapshot chain");
            require(directlyImported.size() == 1,
                    "Direct player import did not retain exactly one typed player");

            List<GrupoJugador> aliceGroups = GrupoJugadorDAO.obtenerGrupos("alice");
            require(aliceGroups.size() == 6, "Expected six shared default groups");
            int goalkeeperId = findDefault(aliceGroups, "GK").getId();
            int customId = GrupoJugadorDAO.crearGrupo("alice", "Prospects").getId();
            require(GrupoJugadorDAO.obtenerGrupos("ALICE").size() == 7,
                    "Group ownership was case-sensitive for login names");
            GrupoJugadorDAO.renombrarGrupo("ALICE", customId, "Prospects");

            Map<Integer, GrupoJugador> initialAlice = GrupoJugadorDAO.obtenerAsignaciones("alice", 123);
            Map<Integer, GrupoJugador> initialBob = GrupoJugadorDAO.obtenerAsignaciones("bob", 123);
            require(initialAlice.get(10).getId() == goalkeeperId, "Legacy GK assignment was not migrated");
            require(initialBob.get(10).getId() == goalkeeperId, "Default assignment was not shared");

            Usuario owner = new Usuario(Integer.valueOf(123), "Team");
            Jugador historicalUnlabelled = new Jugador();
            historicalUnlabelled.setPid(Integer.valueOf(10));
            historicalUnlabelled.setTid(Integer.valueOf(123));
            historicalUnlabelled.setNombre("Test Player");
            historicalUnlabelled.setUsuario(owner);
            historicalUnlabelled.setJornada(Integer.valueOf(1200));
            Jugador typedPosition = new Jugador();
            typedPosition.setPid(Integer.valueOf(11));
            typedPosition.setTid(Integer.valueOf(123));
            typedPosition.setNombre("Historical Player");
            typedPosition.setUsuario(owner);
            typedPosition.setJornada(Integer.valueOf(1200));
            typedPosition.setDemarcacion(Jugador.DEMARCACION_ASISTENTE.GK);
            Jugador typedNullPosition = new Jugador();
            typedNullPosition.setPid(Integer.valueOf(12));
            typedNullPosition.setTid(Integer.valueOf(123));
            typedNullPosition.setNombre("Typed Null Position");
            typedNullPosition.setUsuario(owner);
            typedNullPosition.setJornada(Integer.valueOf(1200));
            Map<Integer, TeamPlayerRecord> typedHistory = new java.util.LinkedHashMap<Integer, TeamPlayerRecord>();
            typedHistory.put(Integer.valueOf(10), TeamPlayerRecord.fromEntity(historicalUnlabelled));
            typedHistory.put(Integer.valueOf(11), TeamPlayerRecord.fromEntity(typedPosition));
            typedHistory.put(Integer.valueOf(12), TeamPlayerRecord.fromEntity(typedNullPosition));
            teamPlayers.saveRelational(123, "PLAYER_HISTORY", typedHistory);
            Map<Integer, GrupoJugador> historicalAssignments = GrupoJugadorDAO.obtenerAsignaciones("bob", 123, true);
            require("GK".equals(historicalAssignments.get(11).getCode()),
                    "Typed assistant demarcation did not override the legacy positional CSV value");
            require(!historicalAssignments.containsKey(Integer.valueOf(12)),
                    "A typed NULL demarcation incorrectly fell back to stale legacy CSV position");
            require(historicalAssignments.get(10).getId() == goalkeeperId,
                    "An existing shared player label was incorrectly replaced by a historical positional default");
            require(GrupoJugadorDAO.obtenerAsignaciones("bob", 123).get(10).getId() == goalkeeperId,
                    "Loading historical group defaults changed the current roster");

            GrupoJugadorDAO.asignarGrupo("alice", 123, 10, customId);
            require(GrupoJugadorDAO.obtenerAsignaciones("alice", 123).get(10).getId() == customId,
                    "User custom group did not override the shared default");
            require(GrupoJugadorDAO.obtenerAsignaciones("bob", 123).get(10).getId() == goalkeeperId,
                    "Alice's custom group leaked to Bob");

            boolean rejected = false;
            try {
                GrupoJugadorDAO.asignarGrupo("bob", 123, 10, customId);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            require(rejected, "A user was allowed to assign another user's custom group");

            GrupoJugadorDAO.eliminarGrupo("alice", customId);
            require(GrupoJugadorDAO.obtenerAsignaciones("alice", 123).get(10).getId() == goalkeeperId,
                    "Deleting a custom group did not restore the shared default assignment");

            int midfieldId = findDefault(aliceGroups, "MID").getId();
            GrupoJugadorDAO.asignarGrupo("alice", 123, 10, midfieldId);
            require(GrupoJugadorDAO.obtenerAsignaciones("alice", 123).get(10).getId() == midfieldId,
                    "Account-specific built-in group did not override the positional default");
            require(GrupoJugadorDAO.obtenerAsignaciones("bob", 123).get(10).getId() == goalkeeperId,
                    "Alice's built-in group assignment changed Bob's default");

            int secondCustomId = GrupoJugadorDAO.crearGrupo("alice", "Private").getId();
            GrupoJugadorDAO.asignarGrupo("alice", 123,
                    java.util.Arrays.asList(Integer.valueOf(10), Integer.valueOf(11)), secondCustomId);
            Map<Integer, GrupoJugador> bulkAlice = GrupoJugadorDAO.obtenerAsignaciones("alice", 123);
            require(bulkAlice.get(10).getId() == secondCustomId && bulkAlice.get(11).getId() == secondCustomId,
                    "Bulk assignment did not update every selected player");
            require(GrupoJugadorDAO.obtenerAsignaciones("bob", 123).get(10).getId() == goalkeeperId,
                    "Bulk assignment leaked to another account");
            require(new UserDAO(new SqliteDatabase(
                            SqlitePersistence.getAsistenteDatabaseFile(), true)).delete("alice"),
                    "Account was not deleted through UserDAO");
            try (Connection connection = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT COUNT(*) FROM app_user WHERE login='alice'");
                 ResultSet result = statement.executeQuery()) {
                require(result.next() && result.getInt(1) == 0, "Deleting the account did not delete its user identity");
            }
            try (Connection connection = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
                 PreparedStatement statement = connection.prepareStatement(
                         "SELECT COUNT(*) FROM player_group WHERE user_id IS NOT NULL");
                 ResultSet result = statement.executeQuery()) {
                require(result.next() && result.getInt(1) == 0, "Deleting the account did not cascade its custom groups");
            }
            require(GrupoJugadorDAO.obtenerAsignaciones("bob", 123).get(10).getId() == goalkeeperId,
                    "Deleting Alice damaged the shared default assignment");
            System.out.println("SqlitePlayerGroupHarness: OK");
        } finally {
            SqlitePersistence.shutdown();
        }
        duplicateGroupAssignmentDocumentsRejected();
    }

    private static void duplicateGroupAssignmentDocumentsRejected() throws Exception {
        Path root = Files.createTempDirectory("sokker-group-source-collision-");
        Path asistente = Files.createDirectories(root.resolve("asistente"));
        Path factorx = Files.createDirectories(root.resolve("factorx"));
        store(asistente.resolve("123.properties"), "10", "Test Player,123,GK,1,2026-01-01,true");
        store(asistente.resolve("00123.properties"), "10", "Test Player,123,DEF,1,2026-01-01,true");
        try {
            SqlitePersistence.initialize(asistente.toFile(), factorx.toFile());
            boolean rejected = false;
            try {
                SqlitePersistence.migrateLegacy();
            } catch (java.sql.SQLException expected) {
                rejected = expected.getMessage().contains("Multiple group assignment documents");
            }
            require(rejected, "Conflicting leading-zero group documents must not silently select one assignment");
            require(!SqlitePersistence.isMigrationCompleted(),
                    "A colliding group assignment inventory must not activate SQLite");
            try (Connection connection = new SqliteDatabase(
                    SqlitePersistence.getAsistenteDatabaseFile(), true).openConnection();
                 PreparedStatement query = connection.prepareStatement("SELECT COUNT(*) FROM player_group_assignment");
                 ResultSet result = query.executeQuery()) {
                require(result.next() && result.getInt(1) == 0,
                        "A rejected group assignment inventory wrote partial assignments");
            }
        } finally {
            SqlitePersistence.shutdown();
            delete(root.toFile());
        }
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }

    private static GrupoJugador findDefault(List<GrupoJugador> groups, String code) {
        for (GrupoJugador group : groups) {
            if (code.equals(group.getCode()) && group.isDefault()) return group;
        }
        throw new AssertionError("Missing default group " + code);
    }

    private static void store(Path path, String key, String value) throws Exception {
        Properties properties = new Properties();
        properties.setProperty(key, value);
        try (FileOutputStream output = new FileOutputStream(path.toFile())) {
            properties.store(output, null);
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
