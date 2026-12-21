package com.formulamanager.sokker.persistence;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Applies the one-off round-1221 age correction as the v3-to-v4 migration.
 * The data repair and schema marker advance are committed atomically.
 */
final class TeamPlayerAgeRepairMigration {
    private static final int OLD_VERSION = 3;
    private static final int NEW_VERSION = 4;
    private static final String OLD_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity";
    private static final String NEW_ID =
            "sokker-native-relational-import-ntdb-aware-player-identity-age-repair";

    private TeamPlayerAgeRepairMigration() {}

    /**
     * @return number of corrected snapshots, or -1 when the database is already
     *         at v4 (or has not yet been initialized).
     */
    static int migrateIfRequired(SqliteDatabase database) throws SQLException {
        File file = database.getDatabaseFile();
        if (!file.isFile()) return -1;

        try (Connection connection = database.openConnection()) {
            if (!tableExists(connection, "schema_version")) return -1;

            int version;
            try (Statement query = connection.createStatement();
                 ResultSet result = query.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!result.next()) throw new SQLException("SQLite schema_version is empty");
                version = result.getInt(1);
            }
            String identity;
            try (Statement query = connection.createStatement();
                 ResultSet result = query.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                identity = result.next() ? result.getString(1) : null;
            }

            if (version == NEW_VERSION || version == 5 || version == 6 || version == 7 || version == 8) {
                String expectedIdentity = version == NEW_VERSION ? NEW_ID
                        : version == 5
                            ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups"
                            : version == 6
                            ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player"
                            : version == 7
                                ? "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source"
                                : "sokker-native-relational-import-ntdb-aware-player-identity-age-repair-team-player-groups-player-group-on-player-single-group-source-group-sumskills";
                if (!expectedIdentity.equals(identity))
                    throw new SQLException("Incompatible SQLite schema identity: " + identity);
                if (!TeamPlayerIdentityMigration.hasIdentityProtection(connection))
                    throw new SQLException("SQLite v" + version + " schema is missing the team-player identity constraint");
                return -1;
            }
            if (version != OLD_VERSION)
                throw new SQLException("Cannot apply age repair to unsupported Asistente schema version " + version);
            if (!OLD_ID.equals(identity))
                throw new SQLException("Refusing to repair an unknown SQLite schema identity: " + identity);
            if (!TeamPlayerIdentityMigration.hasIdentityProtection(connection))
                throw new SQLException("SQLite v3 schema is missing the team-player identity constraint");
            if (!tableExists(connection, "team_player_snapshot"))
                throw new SQLException("SQLite v3 schema is missing team_player_snapshot");

            connection.setAutoCommit(false);
            try {
                int corrected = TeamPlayerAgeRepair.repairPrematureAgeIncrease(connection);
                updateSchemaVersion(connection);
                connection.commit();
                return corrected;
            } catch (Exception e) {
                connection.rollback();
                if (e instanceof SQLException) throw (SQLException) e;
                throw new SQLException("Round-1221 age repair migration failed", e);
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    private static void updateSchemaVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE schema_version_v4 (version INTEGER NOT NULL CHECK(version=4))");
            statement.execute("INSERT INTO schema_version_v4(version) VALUES(4)");
            statement.execute("DROP TABLE schema_version");
            statement.execute("ALTER TABLE schema_version_v4 RENAME TO schema_version");
        }
        try (PreparedStatement update = connection.prepareStatement(
                "UPDATE schema_identity SET schema_id=?")) {
            update.setString(1, NEW_ID);
            if (update.executeUpdate() != 1)
                throw new SQLException("SQLite schema_identity must contain exactly one row");
        }
    }

    private static boolean tableExists(Connection connection, String name) throws SQLException {
        try (PreparedStatement query = connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            query.setString(1, name);
            try (ResultSet result = query.executeQuery()) {
                return result.next();
            }
        }
    }
}
