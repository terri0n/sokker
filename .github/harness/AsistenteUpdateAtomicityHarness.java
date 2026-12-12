import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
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
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Juvenil;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.UserDAO;

/** Proves that player, junior and user jornada state is one SQLite transaction. */
public final class AsistenteUpdateAtomicityHarness {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("asistente-atomic-");
        Path factorx = Files.createTempDirectory("factorx-atomic-");
        SqlitePersistence.initialize(root.toFile(), factorx.toFile());
        SqliteDatabase database = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true);
        TeamPlayerDAO players = new TeamPlayerDAO(database);
        UserDAO users = new UserDAO(database);

        Map<Integer, String> oldPlayers = singleton(10, "old-player");
        Map<Integer, String> oldHistory = singleton(11, "old-history");
        Map<Integer, String> oldJuniors = singleton(12, "old-junior");
        Map<Integer, String> oldJuniorHistory = singleton(13, "old-junior-history");
        Map<Integer, Integer> oldTransferRounds = Collections.emptyMap();
        Map<Integer, Integer> oldTransferSellerTids = Collections.emptyMap();
        Map<Integer, Integer> newTransferRounds = singletonTransfer(20, 1221);
        Map<Integer, Integer> newTransferSellerTids = singletonTransfer(20, 5661);
        Map<Integer, TeamPlayerRecord> oldTypedPlayers = typedPlayer(123, 10, 1000);
        Map<Integer, TeamPlayerRecord> oldTypedHistory = typedPlayer(123, 11, 990);
        Map<Integer, TeamPlayerRecord> oldTypedJuniors = typedJunior(123, 12, 1000);
        Map<Integer, TeamPlayerRecord> oldTypedJuniorHistory = typedJunior(123, 13, 990);
        Map<Integer, TeamPlayerRecord> newTypedPlayers = typedPlayer(123, 20, 1100);
        Map<Integer, TeamPlayerRecord> newTypedHistory = typedPlayer(123, 21, 1090);
        Map<Integer, TeamPlayerRecord> newTypedJuniors = typedJunior(123, 22, 1100);
        Map<Integer, TeamPlayerRecord> newTypedJuniorHistory = typedJunior(123, 23, 1090);
        players.saveRelational(123, "PLAYER", oldTypedPlayers);
        players.saveRelational(123, "PLAYER_HISTORY", oldTypedHistory);
        players.saveRelational(123, "JUVENILE", oldTypedJuniors);
        players.saveRelational(123, "JUVENILE_HISTORY", oldTypedJuniorHistory);
        players.save(123, "PLAYER", 0, oldPlayers);
        players.save(123, "PLAYER_HISTORY", 0, oldHistory);
        players.save(123, "JUVENILE", 0, oldJuniors);
        players.save(123, "JUVENILE_HISTORY", 0, oldJuniorHistory);
        users.save("atomic", "atomic,*", "old-notes", null, Collections.<Integer, String>emptyMap(), new Properties());
        long expectedUserUpdatedAt = users.load("atomic").getUpdatedAt();

        Map<Integer, String> newPlayers = singleton(20, "new-player");
        Map<Integer, String> newHistory = singleton(21, "new-history");
        Map<Integer, String> newJuniors = singleton(22, "new-junior");
        Map<Integer, String> newJuniorHistory = singleton(23, "new-junior-history");
        AsistenteUpdateDAO update = new AsistenteUpdateDAO(database);

        boolean failed = false;
        try {
            update.save(123, oldPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                    oldTransferRounds, oldTransferSellerTids, newTransferRounds, newTransferSellerTids,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    new UserDAO.SaveData("atomic", "different-login,*", "must-rollback", null,
                            Collections.<Integer, String>emptyMap(), new Properties()), expectedUserUpdatedAt,
                    newTypedPlayers, newTypedHistory, newTypedJuniors, newTypedJuniorHistory);
        } catch (SQLException expected) {
            failed = true;
        }
        require(failed, "Invalid user write did not fail the update");
        require("old-player".equals(players.load(123, "PLAYER", 0).get(10)), "Current players were partially committed");
        require("old-history".equals(players.load(123, "PLAYER_HISTORY", 0).get(11)), "Player history was partially committed");
        require("old-junior".equals(players.load(123, "JUVENILE", 0).get(12)), "Juniors were partially committed");
        require("old-junior-history".equals(players.load(123, "JUVENILE_HISTORY", 0).get(13)), "Junior history was partially committed");
        require(players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(10))
                        && !players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(20)),
                "Typed player rows were partially committed");
        require(players.loadRelational(123, "JUVENILE").containsKey(Integer.valueOf(12))
                        && !players.loadRelational(123, "JUVENILE").containsKey(Integer.valueOf(22)),
                "Typed junior rows were partially committed");
        require("atomic,*".equals(users.load("atomic").getSerialized()), "User jornada/settings were partially committed");

        players.save(123, "PLAYER", 0, singleton(99, "concurrent-player"));
        boolean teamConflictRejected = false;
        try {
            update.save(123, oldPlayers, oldHistory, oldJuniors, oldJuniorHistory,
                    oldTransferRounds, oldTransferSellerTids, newTransferRounds, newTransferSellerTids,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    new UserDAO.SaveData("atomic", "atomic,*", "stale", null,
                            Collections.<Integer, String>emptyMap(), new Properties()), expectedUserUpdatedAt);
        } catch (SQLException expected) {
            teamConflictRejected = true;
        }
        require(teamConflictRejected, "A stale update overwrote concurrent team changes");
        require("concurrent-player".equals(players.load(123, "PLAYER", 0).get(99)),
                "Concurrent player changes were lost after conflict detection");
        require("atomic,*".equals(users.load("atomic").getSerialized()),
                "Team conflict changed the user record");

        Map<Integer, String> expectedCurrentAfterConcurrent = players.load(123, "PLAYER", 0);
        long staleUserVersion = users.load("atomic").getUpdatedAt();
        users.setUpdatedAt("atomic", staleUserVersion - 1L);
        boolean userConflictRejected = false;
        try {
            update.save(123, expectedCurrentAfterConcurrent, oldHistory, oldJuniors, oldJuniorHistory,
                    oldTransferRounds, oldTransferSellerTids, newTransferRounds, newTransferSellerTids,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                    new UserDAO.SaveData("atomic", "atomic,*", "stale", null,
                            Collections.<Integer, String>emptyMap(), new Properties()), staleUserVersion);
        } catch (SQLException expected) {
            userConflictRejected = true;
        }
        require(userConflictRejected, "A stale update overwrote concurrent account changes");
        require("concurrent-player".equals(players.load(123, "PLAYER", 0).get(99)),
                "User conflict changed team data");

        long currentUserVersion = users.load("atomic").getUpdatedAt();
        Map<Integer, String> training = singleton(1200, "DEFENSA,,,,,*");
        Properties extensions = new Properties();
        extensions.setProperty("future-field", "preserved");
        update.save(123, expectedCurrentAfterConcurrent, oldHistory, oldJuniors, oldJuniorHistory,
                oldTransferRounds, oldTransferSellerTids, newTransferRounds, newTransferSellerTids,
                    newPlayers, newHistory, newJuniors, newJuniorHistory,
                new UserDAO.SaveData("atomic", "atomic,*", "new-notes", null, training, extensions),
                currentUserVersion, newTypedPlayers, newTypedHistory, newTypedJuniors, newTypedJuniorHistory);
        require("new-player".equals(players.load(123, "PLAYER", 0).get(20)), "Current players were not committed");
        require("new-history".equals(players.load(123, "PLAYER_HISTORY", 0).get(21)), "Player history was not committed");
        require("new-junior".equals(players.load(123, "JUVENILE", 0).get(22)), "Juniors were not committed");
        require("new-junior-history".equals(players.load(123, "JUVENILE_HISTORY", 0).get(23)), "Junior history was not committed");
        require(players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(20))
                        && players.loadRelational(123, "PLAYER_HISTORY").containsKey(Integer.valueOf(21))
                        && players.loadRelational(123, "JUVENILE").containsKey(Integer.valueOf(22))
                        && players.loadRelational(123, "JUVENILE_HISTORY").containsKey(Integer.valueOf(23)),
                "The four typed player/junior datasets were not committed atomically");
        require(Integer.valueOf(1221).equals(players.loadTransferRounds(123).get(20)),
                "Transfer round was not committed with the current roster");
        require(Integer.valueOf(5661).equals(players.loadTransferSellerTids(123).get(20)),
                "Seller TID was not committed with the transfer round");
        UserDAO.UserRecord saved = users.load("atomic");
        require("atomic,*".equals(saved.getSerialized()) && "new-notes".equals(saved.getNotes()),
                "User state was not committed with team data");
        require("DEFENSA,,,,,*".equals(saved.getTraining().get(1200)), "Training data was not committed");
        require("preserved".equals(saved.getExtensions().getProperty("future-field")),
                "Unknown user fields were not committed");

        // A returned player can have several episodes in the same club. Atomic
        // updates must compare and refresh only the latest one, preserving older
        // seller provenance for former-club history reconstruction.
        Map<Integer, Integer> earlierRound = singletonTransfer(20, 1200);
        Map<Integer, Integer> earlierSeller = singletonTransfer(20, 5000);
        try (Connection connection = database.openConnection()) {
            connection.setAutoCommit(false);
            players.saveWithinTransaction(connection, 123, "PLAYER", 0, newPlayers,
                    earlierRound, earlierSeller, true);
            connection.commit();
        }
        Map<Integer, Integer> latestRounds = players.loadTransferRounds(123);
        Map<Integer, Integer> latestSellers = players.loadTransferSellerTids(123);
        long versionAfterEpisodeSetup = users.load("atomic").getUpdatedAt();
        update.save(123, newPlayers, newHistory, newJuniors, newJuniorHistory,
                latestRounds, latestSellers, newTransferRounds, newTransferSellerTids,
                newPlayers, newHistory, newJuniors, newJuniorHistory,
                new UserDAO.SaveData("atomic", "atomic,*", "new-notes", null, training, extensions),
                versionAfterEpisodeSetup, newTypedPlayers, newTypedHistory, newTypedJuniors, newTypedJuniorHistory);
        TeamPlayerDAO.FormerClubPlayerRecord earlierEpisode =
                players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221));
        require(earlierEpisode != null
                        && Integer.valueOf(1200).equals(earlierEpisode.getTransferRound())
                        && Integer.valueOf(5000).equals(earlierEpisode.getSellerTid()),
                "Atomic team refresh overwrote the player's earlier club tenure");

        // The optimistic concurrency snapshot must compare the effective
        // current provenance, not historical episodes hidden by NONE/PENDING.
        players.markTransferLookupNone(123, 20);
        Map<Integer, Integer> noCurrentTransfer = players.loadTransferRounds(123);
        Map<Integer, Integer> noCurrentSeller = players.loadTransferSellerTids(123);
        require(noCurrentTransfer.isEmpty() && noCurrentSeller.isEmpty(),
                "NONE state did not suppress stale current transfer metadata");
        long versionWithNone = users.load("atomic").getUpdatedAt();
        update.save(123, newPlayers, newHistory, newJuniors, newJuniorHistory,
                noCurrentTransfer, noCurrentSeller, Collections.<Integer, Integer>emptyMap(),
                Collections.<Integer, Integer>emptyMap(), newPlayers, newHistory, newJuniors,
                newJuniorHistory,
                new UserDAO.SaveData("atomic", "atomic,*", "none-state-update", null,
                        training, extensions), versionWithNone,
                newTypedPlayers, newTypedHistory, newTypedJuniors, newTypedJuniorHistory);
        require(Integer.valueOf(1200).equals(
                        players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221)).getTransferRound()),
                "A successful update removed the historical episode hidden by NONE");

        players.clearTransferLookupNone(123, 20);
        players.markTransferLookupPending(123, 20, "temporary failure");
        Map<Integer, Integer> pendingRounds = players.loadTransferRounds(123);
        Map<Integer, Integer> pendingSellers = players.loadTransferSellerTids(123);
        require(pendingRounds.isEmpty() && pendingSellers.isEmpty(),
                "PENDING state did not suppress stale current transfer metadata");
        long versionWithPending = users.load("atomic").getUpdatedAt();
        update.save(123, newPlayers, newHistory, newJuniors, newJuniorHistory,
                pendingRounds, pendingSellers, Collections.<Integer, Integer>emptyMap(),
                Collections.<Integer, Integer>emptyMap(), newPlayers, newHistory, newJuniors,
                newJuniorHistory,
                new UserDAO.SaveData("atomic", "atomic,*", "pending-state-update", null,
                        training, extensions), versionWithPending,
                newTypedPlayers, newTypedHistory, newTypedJuniors, newTypedJuniorHistory);
        require(Integer.valueOf(1200).equals(
                        players.loadFormerClubPlayerRecord(123, 20, Integer.valueOf(1221)).getTransferRound()),
                "A pending lookup removed the historical episode");

        // Typed records now participate in optimistic concurrency independently
        // of the transitional CSV table. A concurrent typed-only change must
        // reject the entire update even when the legacy map is unchanged.
        Map<Integer, String> expectedLegacyCurrent = players.load(123, "PLAYER", 0);
        Map<Integer, String> expectedLegacyHistory = players.load(123, "PLAYER_HISTORY", 0);
        Map<Integer, String> expectedLegacyJuniors = players.load(123, "JUVENILE", 0);
        Map<Integer, String> expectedLegacyJuniorHistory = players.load(123, "JUVENILE_HISTORY", 0);
        Map<Integer, TeamPlayerRecord> expectedTypedCurrent = players.loadRelational(123, "PLAYER");
        Map<Integer, TeamPlayerRecord> expectedTypedHistory = players.loadRelational(123, "PLAYER_HISTORY");
        Map<Integer, TeamPlayerRecord> expectedTypedJuniors = players.loadRelational(123, "JUVENILE");
        Map<Integer, TeamPlayerRecord> expectedTypedJuniorHistory = players.loadRelational(123, "JUVENILE_HISTORY");
        Map<Integer, Integer> effectiveRounds = players.loadTransferRounds(123);
        Map<Integer, Integer> effectiveSellers = players.loadTransferSellerTids(123);
        long versionBeforeTypedConflict = users.load("atomic").getUpdatedAt();
        Map<Integer, TeamPlayerRecord> concurrentTyped = typedPlayer(123, 77, 1400);
        players.saveRelational(123, "PLAYER", concurrentTyped);
        boolean typedConflictRejected = false;
        try {
            update.save(123, expectedLegacyCurrent, expectedLegacyHistory, expectedLegacyJuniors,
                    expectedLegacyJuniorHistory, effectiveRounds, effectiveSellers,
                    effectiveRounds, effectiveSellers, expectedLegacyCurrent, expectedLegacyHistory,
                    expectedLegacyJuniors, expectedLegacyJuniorHistory,
                    new UserDAO.SaveData("atomic", "atomic,*", "stale typed update", null,
                            training, extensions), versionBeforeTypedConflict,
                    expectedTypedCurrent, expectedTypedHistory, expectedTypedJuniors, expectedTypedJuniorHistory,
                    expectedTypedCurrent, expectedTypedHistory, expectedTypedJuniors, expectedTypedJuniorHistory);
        } catch (SQLException expected) {
            typedConflictRejected = true;
        }
        require(typedConflictRejected, "A typed-only concurrent player update was overwritten");
        require(players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(77))
                        && !players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(20)),
                "Typed optimistic conflict detection did not preserve the concurrent record");

        // The typed-only update path atomically clears transitional payloads
        // after validating both legacy and normalized pre-update snapshots.
        Map<Integer, String> legacyCurrentForCutover = players.load(123, "PLAYER", 0);
        Map<Integer, String> legacyHistoryForCutover = players.load(123, "PLAYER_HISTORY", 0);
        Map<Integer, String> legacyJuniorsForCutover = players.load(123, "JUVENILE", 0);
        Map<Integer, String> legacyJuniorHistoryForCutover = players.load(123, "JUVENILE_HISTORY", 0);
        Map<Integer, TeamPlayerRecord> typedCurrentForCutover = players.loadRelational(123, "PLAYER");
        Map<Integer, TeamPlayerRecord> typedHistoryForCutover = players.loadRelational(123, "PLAYER_HISTORY");
        Map<Integer, TeamPlayerRecord> typedJuniorsForCutover = players.loadRelational(123, "JUVENILE");
        Map<Integer, TeamPlayerRecord> typedJuniorHistoryForCutover = players.loadRelational(123, "JUVENILE_HISTORY");
        Map<Integer, TeamPlayerRecord> cutoverPlayers = typedPlayer(123, 88, 1500);
        Map<Integer, Integer> cutoverRounds = players.loadTransferRounds(123);
        Map<Integer, Integer> cutoverSellers = players.loadTransferSellerTids(123);
        long cutoverUserVersion = users.load("atomic").getUpdatedAt();
        boolean typedCutoverRollback = false;
        try {
            update.saveTyped(123, legacyCurrentForCutover, legacyHistoryForCutover,
                    legacyJuniorsForCutover, legacyJuniorHistoryForCutover,
                    cutoverRounds, cutoverSellers, cutoverRounds, cutoverSellers,
                    typedCurrentForCutover, typedHistoryForCutover, typedJuniorsForCutover,
                    typedJuniorHistoryForCutover, cutoverPlayers, typedHistoryForCutover,
                    typedJuniorsForCutover, typedJuniorHistoryForCutover,
                    new UserDAO.SaveData("atomic", "different-login,*", "must-rollback", null, training, extensions),
                    cutoverUserVersion);
        } catch (SQLException expected) {
            typedCutoverRollback = true;
        }
        require(typedCutoverRollback, "Invalid user state did not abort the typed-only cutover");
        require(players.load(123, "PLAYER", 0).equals(legacyCurrentForCutover)
                        && players.loadRelational(123, "PLAYER").equals(typedCurrentForCutover),
                "Failed typed-only cutover did not roll back legacy deletion and typed writes");

        update.saveTyped(123, legacyCurrentForCutover, legacyHistoryForCutover,
                legacyJuniorsForCutover, legacyJuniorHistoryForCutover,
                cutoverRounds, cutoverSellers, cutoverRounds, cutoverSellers,
                typedCurrentForCutover, typedHistoryForCutover, typedJuniorsForCutover,
                typedJuniorHistoryForCutover, cutoverPlayers, typedHistoryForCutover,
                typedJuniorsForCutover, typedJuniorHistoryForCutover,
                new UserDAO.SaveData("atomic", "atomic,*", "typed-only", null, training, extensions),
                cutoverUserVersion);
        require(players.load(123, "PLAYER", 0).isEmpty()
                        && players.load(123, "PLAYER_HISTORY", 0).isEmpty()
                        && players.load(123, "JUVENILE", 0).isEmpty()
                        && players.load(123, "JUVENILE_HISTORY", 0).isEmpty(),
                "Typed-only update left serialized player/junior payloads in the runtime tables");
        require(players.loadRelational(123, "PLAYER").containsKey(Integer.valueOf(88))
                        && players.loadRelational(123, "PLAYER_HISTORY").equals(typedHistoryForCutover)
                        && players.loadRelational(123, "JUVENILE").equals(typedJuniorsForCutover)
                        && players.loadRelational(123, "JUVENILE_HISTORY").equals(typedJuniorHistoryForCutover),
                "Typed-only update did not preserve all four normalized datasets");
        require("typed-only".equals(users.load("atomic").getNotes()),
                "Typed-only update did not commit the user state with the four datasets");

        SqlitePersistence.shutdown();
        delete(root.toFile());
        delete(factorx.toFile());
    }

    private static Map<Integer, TeamPlayerRecord> typedPlayer(int tid, int pid, int round) {
        Usuario owner = new Usuario(Integer.valueOf(tid), "Owner");
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre("Player " + pid);
        player.setUsuario(owner);
        player.setJornada(Integer.valueOf(round));
        player.setEdad(Integer.valueOf(20));
        player.setValor(Integer.valueOf(1000 + pid));
        Map<Integer, TeamPlayerRecord> result = new HashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(pid), TeamPlayerRecord.fromEntity(player));
        return result;
    }

    private static Map<Integer, TeamPlayerRecord> typedJunior(int tid, int pid, int round) {
        Usuario owner = new Usuario(Integer.valueOf(tid), "Owner");
        Juvenil junior = new Juvenil(pid, "Junior " + pid, round, 16, 8, 2, true, owner);
        junior.setTid(Integer.valueOf(tid));
        Map<Integer, TeamPlayerRecord> result = new HashMap<Integer, TeamPlayerRecord>();
        result.put(Integer.valueOf(pid), TeamPlayerRecord.fromEntity(junior));
        return result;
    }

    private static Map<Integer, String> singleton(int pid, String value) {
        Map<Integer, String> result = new HashMap<Integer, String>();
        result.put(Integer.valueOf(pid), value);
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
