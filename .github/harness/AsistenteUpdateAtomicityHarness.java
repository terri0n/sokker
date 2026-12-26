import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

import com.formulamanager.sokker.persistence.AsistenteUpdateDAO;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.UserDAO;

/** Proves that all typed team datasets, provenance and user jornada state are atomic. */
public final class AsistenteUpdateAtomicityHarness {
    // The test's incoming update starts at round 20; earlier snapshots must remain immutable.
    private static final int LAST_UPDATED_ROUND = 20;
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("asistente-atomic-");
        Path factorx = Files.createTempDirectory("factorx-atomic-");
        try {
            SqlitePersistence.initialize(root.toFile(), factorx.toFile());

            // New schemas do not create the obsolete visibility table.
            try (java.sql.Connection connection = java.sql.DriverManager.getConnection(
                    "jdbc:sqlite:" + SqlitePersistence.getAsistenteDatabaseFile().getAbsolutePath());
                 java.sql.PreparedStatement query = connection.prepareStatement(
                    "SELECT 1 FROM sqlite_master WHERE type='table' AND name='team_player_record_visibility'");
                 java.sql.ResultSet result = query.executeQuery()) {
                require(!result.next(), "New schema still creates the obsolete player visibility table");
            }

            SqliteDatabase database = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true);
            TeamPlayerDAO players = new TeamPlayerDAO(database);
            UserDAO users = new UserDAO(database);
            AsistenteUpdateDAO update = new AsistenteUpdateDAO(database);

            Map<Integer, Integer> noRounds = Collections.emptyMap();
            Map<Integer, Integer> noSellers = Collections.emptyMap();
            Map<Integer, Integer> newRounds = singletonTransfer(20, 1221);
            Map<Integer, Integer> newSellers = singletonTransfer(20, 5661);
            Map<Integer, TeamPlayerRecord> oldPlayers = typedPlayer(123, 10, 1000);
            Map<Integer, TeamPlayerRecord> oldHistory = typedPlayer(123, 11, 990);
            Map<Integer, TeamPlayerRecord> oldJuniors = typedJunior(123, 12, 1000);
            Map<Integer, TeamPlayerRecord> oldJuniorHistory = typedJunior(123, 13, 990);
            Map<Integer, TeamPlayerRecord> newPlayers = typedPlayer(123, 20, 1100);
            Map<Integer, TeamPlayerRecord> newHistory = typedPlayer(123, 21, 1090);
            Map<Integer, TeamPlayerRecord> newJuniors = typedJunior(123, 22, 1100);
            Map<Integer, TeamPlayerRecord> newJuniorHistory = typedJunior(123, 23, 1090);
            // The update moves prior current records into history and retains
            // records already in history; no persisted PID may disappear.
            newHistory.putAll(oldPlayers);
            newHistory.putAll(oldHistory);
            newJuniorHistory.putAll(oldJuniors);
            newJuniorHistory.putAll(oldJuniorHistory);

            players.saveRelational(123, "PLAYER", oldPlayers);
            players.saveRelational(123, "PLAYER_HISTORY", oldHistory);
            players.saveRelational(123, "JUVENILE", oldJuniors);
            players.saveRelational(123, "JUVENILE_HISTORY", oldJuniorHistory);
            users.save("atomic", "atomic,*", "old-notes", null,
                    Collections.<Integer, String>emptyMap(), new Properties());
            long userVersion = users.load("atomic").getUpdatedAt();

            boolean invalidUserRejected = false;
            try {
                update.saveTyped(123, noRounds, noSellers, newRounds, newSellers,
                        oldPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                        newPlayers, newHistory, newJuniors, newJuniorHistory,
                        LAST_UPDATED_ROUND,
                        new UserDAO.SaveData("different-login", "different-login,*", "must-rollback",
                                null, Collections.<Integer, String>emptyMap(), new Properties()), userVersion);
            } catch (SQLException expected) {
                invalidUserRejected = true;
            }
            require(invalidUserRejected, "Invalid user write did not fail the update");
            require(players.loadRelational(123, "PLAYER").equals(oldPlayers)
                            && players.loadRelational(123, "PLAYER_HISTORY").equals(oldHistory)
                            && players.loadRelational(123, "JUVENILE").equals(oldJuniors)
                            && players.loadRelational(123, "JUVENILE_HISTORY").equals(oldJuniorHistory),
                    "A failed user write partially committed one of the four team datasets");
            require("old-notes".equals(users.load("atomic").getNotes()),
                    "A failed team update changed the user record");

            Map<Integer, TeamPlayerRecord> concurrentPlayers = typedPlayer(123, 99, 1050);
            players.saveRelational(123, "PLAYER", concurrentPlayers);
            boolean teamConflictRejected = false;
            try {
                update.saveTyped(123, noRounds, noSellers, newRounds, newSellers,
                        oldPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                        newPlayers, newHistory, newJuniors, newJuniorHistory,
                        LAST_UPDATED_ROUND,
                        new UserDAO.SaveData("atomic", "atomic,*", "stale", null,
                                Collections.<Integer, String>emptyMap(), new Properties()), userVersion);
            } catch (SQLException expected) {
                teamConflictRejected = true;
                require(expected.getMessage().contains("during checking current player records"),
                        "A failed transaction must identify the operation phase");
                require(expected.getCause() instanceof SQLException,
                        "A failed transaction must preserve the original SQL cause");
            }
            require(teamConflictRejected, "A stale update overwrote concurrent team changes");
            require(players.loadRelational(123, "PLAYER").equals(concurrentPlayers),
                    "Concurrent typed player changes were lost after conflict detection");

            long staleUserVersion = users.load("atomic").getUpdatedAt();
            users.setUpdatedAt("atomic", staleUserVersion - 1L);
            Map<Integer, TeamPlayerRecord> expectedConcurrentPlayers = players.loadRelational(123, "PLAYER");
            boolean userConflictRejected = false;
            try {
                update.saveTyped(123, noRounds, noSellers, newRounds, newSellers,
                        expectedConcurrentPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                        newPlayers, newHistory, newJuniors, newJuniorHistory,
                        LAST_UPDATED_ROUND,
                        new UserDAO.SaveData("atomic", "atomic,*", "stale user", null,
                                Collections.<Integer, String>emptyMap(), new Properties()), staleUserVersion);
            } catch (SQLException expected) {
                userConflictRejected = true;
            }
            require(userConflictRejected, "A stale user version overwrote concurrent account changes");
            require(players.loadRelational(123, "PLAYER").equals(expectedConcurrentPlayers),
                    "User conflict changed team data");

            users.setUpdatedAt("atomic", staleUserVersion);
            long currentUserVersion = users.load("atomic").getUpdatedAt();
            // The successful retry must carry forward players inserted concurrently;
            // the DAO deliberately rejects updates that would silently discard them.
            newPlayers.putAll(expectedConcurrentPlayers);
            Map<Integer, String> training = Collections.singletonMap(Integer.valueOf(1200), "DEFENSA,,,,,*");
            Properties extensions = new Properties();
            extensions.setProperty("future-field", "preserved");
            update.saveTyped(123, noRounds, noSellers, newRounds, newSellers,
                    expectedConcurrentPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    LAST_UPDATED_ROUND,
                    new UserDAO.SaveData("atomic", "atomic,*", "new-notes", null, training, extensions),
                    currentUserVersion);
            require(players.loadRelational(123, "PLAYER").equals(newPlayers)
                            && players.loadRelational(123, "PLAYER_HISTORY").equals(newHistory)
                            && players.loadRelational(123, "JUVENILE").equals(newJuniors)
                            && players.loadRelational(123, "JUVENILE_HISTORY").equals(newJuniorHistory),
                    "The four typed datasets were not committed atomically");
            require(Integer.valueOf(1221).equals(players.loadTransferRounds(123).get(20))
                            && Integer.valueOf(5661).equals(players.loadTransferSellerTids(123).get(20)),
                    "Transfer round and seller TID were not committed with the roster");
            UserDAO.UserRecord saved = users.load("atomic");
            require("new-notes".equals(saved.getNotes())
                            && "DEFENSA,,,,,*".equals(saved.getTraining().get(1200))
                            && "preserved".equals(saved.getExtensions().getProperty("future-field")),
                    "User, training or unknown extension state was not committed with the team");

            // A player can have several incoming-transfer episodes in one club.
            Map<Integer, Integer> earlierRound = singletonTransfer(20, 1200);
            Map<Integer, Integer> earlierSeller = singletonTransfer(20, 5000);
            try (java.sql.Connection connection = database.openConnection()) {
                connection.setAutoCommit(false);
                players.saveTransferProvenanceWithinTransaction(connection, 123,
                        earlierRound, earlierSeller, true);
                connection.commit();
            }
            Map<Integer, Integer> latestRounds = players.loadTransferRounds(123);
            Map<Integer, Integer> latestSellers = players.loadTransferSellerTids(123);
            long versionAfterEpisodeSetup = users.load("atomic").getUpdatedAt();
            update.saveTyped(123, latestRounds, latestSellers, latestRounds, latestSellers,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    LAST_UPDATED_ROUND,
                    new UserDAO.SaveData("atomic", "atomic,*", "episodes", null, training, extensions),
                    versionAfterEpisodeSetup);
            TeamPlayerDAO.FormerClubPlayerRecord earlierEpisode =
                    players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221));
            require(earlierEpisode != null && Integer.valueOf(1200).equals(earlierEpisode.getTransferRound())
                            && Integer.valueOf(5000).equals(earlierEpisode.getSellerTid()),
                    "Atomic team refresh overwrote the player's earlier club tenure");

            players.markTransferLookupNone(123, 20);
            Map<Integer, Integer> noCurrentRounds = players.loadTransferRounds(123);
            Map<Integer, Integer> noCurrentSellers = players.loadTransferSellerTids(123);
            require(noCurrentRounds.isEmpty() && noCurrentSellers.isEmpty(),
                    "NONE state did not suppress current transfer metadata");
            long versionWithNone = users.load("atomic").getUpdatedAt();
            update.saveTyped(123, noCurrentRounds, noCurrentSellers, noCurrentRounds, noCurrentSellers,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    LAST_UPDATED_ROUND,
                    new UserDAO.SaveData("atomic", "atomic,*", "none-state-update", null, training, extensions),
                    versionWithNone);
            require(Integer.valueOf(1200).equals(
                            players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221)).getTransferRound()),
                    "A successful update removed the historical episode hidden by NONE");

            players.clearTransferLookupNone(123, 20);
            players.markTransferLookupPending(123, 20, "temporary failure");
            Map<Integer, Integer> pendingRounds = players.loadTransferRounds(123);
            Map<Integer, Integer> pendingSellers = players.loadTransferSellerTids(123);
            long versionWithPending = users.load("atomic").getUpdatedAt();
            update.saveTyped(123, pendingRounds, pendingSellers, pendingRounds, pendingSellers,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    LAST_UPDATED_ROUND,
                    new UserDAO.SaveData("atomic", "atomic,*", "pending-state-update", null, training, extensions),
                    versionWithPending);
            require(Integer.valueOf(1200).equals(
                            players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221)).getTransferRound()),
                    "A pending lookup removed the historical episode");

            // Older production databases may not contain the optional junior
            // progression table. Reconciliation must still work without changing
            // that database's schema.
            try (java.sql.Connection connection = database.openConnection();
                 java.sql.Statement statement = connection.createStatement()) {
                statement.execute("DROP TABLE IF EXISTS team_junior_snapshot");
            }

            // Moving a player and a junior to their historical datasets changes
            // only record_type; snapshots remain attached to the same identities.
            Map<Integer, TeamPlayerRecord> movedPlayerHistory = new HashMap<Integer, TeamPlayerRecord>(newHistory);
            movedPlayerHistory.putAll(newPlayers);
            Map<Integer, TeamPlayerRecord> movedJuniorHistory = new HashMap<Integer, TeamPlayerRecord>(newJuniorHistory);
            movedJuniorHistory.putAll(newJuniors);
            long versionBeforeMoves = users.load("atomic").getUpdatedAt();
            update.saveTyped(123, pendingRounds, pendingSellers, pendingRounds, pendingSellers,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    Collections.<Integer, TeamPlayerRecord>emptyMap(), movedPlayerHistory,
                    Collections.<Integer, TeamPlayerRecord>emptyMap(), movedJuniorHistory,
                    LAST_UPDATED_ROUND,
                    new UserDAO.SaveData("atomic", "atomic,*", "typed-moves", null, training, extensions),
                    versionBeforeMoves);
            require(players.loadRelational(123, "PLAYER").isEmpty()
                            && players.loadRelational(123, "PLAYER_HISTORY").equals(movedPlayerHistory),
                    "Player record was not moved from PLAYER to PLAYER_HISTORY");
            require(players.loadRelational(123, "JUVENILE").isEmpty()
                            && players.loadRelational(123, "JUVENILE_HISTORY").equals(movedJuniorHistory),
                    "Junior record was not moved from JUVENILE to JUVENILE_HISTORY");

            SqlitePersistence.shutdown();
        } finally {
            delete(root.toFile());
            delete(factorx.toFile());
        }
        System.out.println("AsistenteUpdateAtomicityHarness: OK");
    }

    private static Map<Integer, TeamPlayerRecord> typedPlayer(int tid, int pid, int round) throws Exception {
        Usuario owner = new Usuario(Integer.valueOf(tid), "Owner");
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre("Player " + pid);
        player.setUsuario(owner);
        player.setGrupoId(Integer.valueOf(GrupoJugadorDAO.obtenerGrupoPredeterminado("OTRA").getId()));
        player.setJornada(Integer.valueOf(round));
        player.setEdad(Integer.valueOf(20));
        player.setValor(Integer.valueOf(1000 + pid));
        Map<Integer, TeamPlayerRecord> result = new HashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(pid), TeamPlayerRecord.fromEntity(player, tid));
        return result;
    }

    private static Map<Integer, TeamPlayerRecord> typedJunior(int tid, int pid, int round) throws Exception {
        Usuario owner = new Usuario(Integer.valueOf(tid), "Owner");
        Juvenil junior = new Juvenil(pid, "Junior " + pid, round, 16, 8, 2, true, owner);
        junior.setTid(Integer.valueOf(tid));
        junior.setGrupoId(Integer.valueOf(GrupoJugadorDAO.obtenerGrupoPredeterminado("OTRA").getId()));
        Map<Integer, TeamPlayerRecord> result = new HashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(pid), TeamPlayerRecord.fromEntity(junior, tid));
        return result;
    }

    private static Map<Integer, Integer> singletonTransfer(int pid, int round) {
        Map<Integer, Integer> result = new HashMap<Integer, Integer>();
        result.put(Integer.valueOf(pid), Integer.valueOf(round));
        return result;
    }

    private static void delete(java.io.File file) {
        if (file.isDirectory()) {
            java.io.File[] children = file.listFiles();
            if (children != null) for (java.io.File child : children) delete(child);
        }
        file.delete();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
