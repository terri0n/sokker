package com.formulamanager.sokker.persistence;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Upgrades the team-player identity key from (tid,pid,type,round) to
 * (tid,pid,round). The record type remains a mutable classification attribute.
 *
 * A verified online backup is retained beside the database before any write.
 * Duplicate historical rows are discarded only when the corresponding current
 * row exists; unrelated or cross-dataset collisions stop the migration.
 */
final class TeamPlayerIdentityMigration {
    private static final int OLD_VERSION = 2;
    private static final int NEW_VERSION = 3;
    private static final String OLD_ID = "sokker-native-relational-import-ntdb-aware";
    private static final String NEW_ID = "sokker-native-relational-import-ntdb-aware-player-identity";

    private TeamPlayerIdentityMigration() {}

    static void migrateIfRequired(SqliteDatabase database) throws SQLException, IOException {
        File file = database.getDatabaseFile();
        if (!file.isFile()) return;

        int version;
        String identity;
        try (Connection c = database.openConnection()) {
            if (!tableExists(c, "schema_version")) return;
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT version FROM schema_version LIMIT 1")) {
                if (!r.next()) throw new SQLException("SQLite schema_version is empty");
                version = r.getInt(1);
            }
            if (version == NEW_VERSION) {
                try (Statement q = c.createStatement();
                     ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                    identity = r.next() ? r.getString(1) : null;
                }
                if (!NEW_ID.equals(identity)) throw new SQLException("Incompatible SQLite schema identity: " + identity);
                return;
            }
            if (version != OLD_VERSION)
                throw new SQLException("Cannot migrate unsupported Asistente schema version " + version);
            try (Statement q = c.createStatement();
                 ResultSet r = q.executeQuery("SELECT schema_id FROM schema_identity LIMIT 1")) {
                identity = r.next() ? r.getString(1) : null;
            }
        }
        if (!OLD_ID.equals(identity))
            throw new SQLException("Refusing to migrate an unknown SQLite schema identity: " + identity);

        createVerifiedBackup(file);
        migrateVersionTwo(database);
    }

    private static void createVerifiedBackup(File database) throws SQLException, IOException {
        File parent = database.getAbsoluteFile().getParentFile();
        File backup = new File(parent, database.getName() + ".pre-player-identity-v3-" + System.currentTimeMillis() + ".bak");
        String target = backup.getAbsolutePath().replace("'", "''");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + database.getAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("PRAGMA busy_timeout=30000");
            s.execute("VACUUM INTO '" + target + "'");
        }
        boolean valid = false;
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + backup.getAbsolutePath());
             Statement s = c.createStatement();
             ResultSet r = s.executeQuery("PRAGMA integrity_check")) {
            valid = r.next() && "ok".equalsIgnoreCase(r.getString(1)) && !r.next();
        }
        if (!valid) {
            Files.deleteIfExists(backup.toPath());
            throw new SQLException("Pre-migration SQLite backup failed integrity_check");
        }
    }

    private static void migrateVersionTwo(SqliteDatabase database) throws SQLException {
        try (Connection c = database.openConnection()) {
            try (Statement s = c.createStatement()) {
                s.execute("PRAGMA foreign_keys=OFF");
            }
            c.setAutoCommit(false);
            try {
                if (tableExists(c, "team_player_record_visibility"))
                    throw new SQLException("Legacy team_player_record_visibility table requires a separately reviewed migration");
                createDuplicateHistorySet(c);
                removeDuplicateHistoryDependents(c);
                removeDuplicateHistoryParents(c);
                assertNoRemainingIdentityCollisions(c);
                rebuildIdentityTables(c);
                rebuildSchemaVersion(c);
                try (Statement s = c.createStatement();
                     ResultSet r = s.executeQuery("PRAGMA foreign_key_check")) {
                    if (r.next()) throw new SQLException("Foreign-key violation after player identity migration: table="
                            + r.getString(1) + ", rowid=" + r.getString(2) + ", parent=" + r.getString(3));
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Player identity migration failed", e);
            } finally {
                c.setAutoCommit(true);
                try (Statement s = c.createStatement()) {
                    s.execute("PRAGMA foreign_keys=ON");
                }
            }
        }
    }

    private static void createDuplicateHistorySet(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TEMP TABLE duplicate_player_history AS " +
                    "SELECT h.tid,h.pid,h.record_type,h.snapshot_round FROM team_player_relational h " +
                    "JOIN team_player_relational current ON current.tid=h.tid AND current.pid=h.pid " +
                    "AND current.snapshot_round=h.snapshot_round " +
                    "AND current.record_type=CASE h.record_type " +
                    "WHEN 'PLAYER_HISTORY' THEN 'PLAYER' WHEN 'JUVENILE_HISTORY' THEN 'JUVENILE' END " +
                    "WHERE h.record_type IN ('PLAYER_HISTORY','JUVENILE_HISTORY')");
        }
    }

    private static void removeDuplicateHistoryDependents(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DELETE FROM team_player_snapshot_extension WHERE EXISTS (" +
                    "SELECT 1 FROM team_player_snapshot snap JOIN duplicate_player_history d " +
                    "ON d.tid=snap.tid AND d.pid=snap.pid AND d.record_type=snap.record_type " +
                    "AND d.snapshot_round=snap.snapshot_round " +
                    "WHERE team_player_snapshot_extension.tid=snap.tid " +
                    "AND team_player_snapshot_extension.pid=snap.pid " +
                    "AND team_player_snapshot_extension.record_type=snap.record_type " +
                    "AND team_player_snapshot_extension.snapshot_round=snap.snapshot_round " +
                    "AND team_player_snapshot_extension.snapshot_index=snap.snapshot_index)");
            s.execute("DELETE FROM team_player_snapshot WHERE EXISTS (" +
                    "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_player_snapshot.tid " +
                    "AND d.pid=team_player_snapshot.pid AND d.record_type=team_player_snapshot.record_type " +
                    "AND d.snapshot_round=team_player_snapshot.snapshot_round)");
            if (tableExists(c, "team_junior_snapshot")) {
                s.execute("DELETE FROM team_junior_snapshot WHERE EXISTS (" +
                        "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_junior_snapshot.tid " +
                        "AND d.pid=team_junior_snapshot.pid AND d.record_type=team_junior_snapshot.record_type " +
                        "AND d.snapshot_round=team_junior_snapshot.snapshot_round)");
            }
        }
    }

    private static void removeDuplicateHistoryParents(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("DELETE FROM team_player_relational WHERE EXISTS (" +
                    "SELECT 1 FROM duplicate_player_history d WHERE d.tid=team_player_relational.tid " +
                    "AND d.pid=team_player_relational.pid AND d.record_type=team_player_relational.record_type " +
                    "AND d.snapshot_round=team_player_relational.snapshot_round)");
        }
    }

    private static void assertNoRemainingIdentityCollisions(Connection c) throws SQLException {
        try (Statement s = c.createStatement();
             ResultSet r = s.executeQuery("SELECT tid,pid,snapshot_round,COUNT(*) FROM team_player_relational " +
                     "GROUP BY tid,pid,snapshot_round HAVING COUNT(*)>1 LIMIT 1")) {
            if (r.next()) throw new SQLException("Cannot migrate: PID " + r.getInt(2) + " in team " + r.getInt(1)
                    + " remains in multiple datasets after current-over-history cleanup");
        }
    }

    private static void rebuildIdentityTables(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE team_player_relational_v3 (" +
                    "tid INTEGER NOT NULL CHECK(tid>0),pid INTEGER NOT NULL CHECK(pid>=0)," +
                    "record_type TEXT NOT NULL CHECK(record_type IN ('PLAYER','PLAYER_HISTORY','JUVENILE','JUVENILE_HISTORY'))," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0,is_junior INTEGER NOT NULL CHECK(is_junior IN (0,1))," +
                    "name TEXT,assistant_demarcation TEXT,country_id INTEGER,updated_at INTEGER," +
                    "updated INTEGER NOT NULL CHECK(updated IN (0,1)),cards INTEGER,national_team INTEGER," +
                    "injury INTEGER,sale_status INTEGER,notes TEXT,salary INTEGER,height INTEGER,weight INTEGER," +
                    "bmi INTEGER,talent REAL,highlight INTEGER NOT NULL CHECK(highlight IN (0,1))," +
                    "color TEXT,former_owner_login TEXT,bot INTEGER NOT NULL CHECK(bot IN (0,1))," +
                    "edition INTEGER,field_player INTEGER NOT NULL CHECK(field_player IN (0,1))," +
                    "player_tid INTEGER NOT NULL CHECK(player_tid>=0),PRIMARY KEY(tid,pid,snapshot_round))");
            s.execute("INSERT INTO team_player_relational_v3 SELECT * FROM team_player_relational");

            s.execute("CREATE TABLE team_player_snapshot_v3 (" +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0,snapshot_index INTEGER NOT NULL CHECK(snapshot_index>=0)," +
                    "round_no INTEGER,age INTEGER,value INTEGER,condition_skill INTEGER,speed INTEGER,technique INTEGER," +
                    "passing INTEGER,goalkeeping INTEGER,defending INTEGER,playmaking INTEGER,scoring INTEGER," +
                    "injury INTEGER,form INTEGER,training_position TEXT,training_minutes REAL,experience INTEGER," +
                    "tactical_discipline INTEGER,teamwork INTEGER,advanced_training INTEGER NOT NULL CHECK(advanced_training IN (0,1))," +
                    "junior_level INTEGER,junior_weeks INTEGER,PRIMARY KEY(tid,pid,snapshot_round,snapshot_index)," +
                    "FOREIGN KEY(tid,pid,snapshot_round) REFERENCES team_player_relational_v3(tid,pid,snapshot_round) ON DELETE CASCADE)");
            s.execute("INSERT INTO team_player_snapshot_v3 SELECT * FROM team_player_snapshot");

            s.execute("CREATE TABLE team_player_snapshot_extension_v3 (" +
                    "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL," +
                    "snapshot_round INTEGER NOT NULL DEFAULT 0,snapshot_index INTEGER NOT NULL," +
                    "ordinal INTEGER NOT NULL CHECK(ordinal>=0),value TEXT NOT NULL," +
                    "PRIMARY KEY(tid,pid,snapshot_round,snapshot_index,ordinal)," +
                    "FOREIGN KEY(tid,pid,snapshot_round,snapshot_index) " +
                    "REFERENCES team_player_snapshot_v3(tid,pid,snapshot_round,snapshot_index) ON DELETE CASCADE)");
            s.execute("INSERT INTO team_player_snapshot_extension_v3 SELECT * FROM team_player_snapshot_extension");

            boolean junior = tableExists(c, "team_junior_snapshot");
            if (junior) {
                s.execute("CREATE TABLE team_junior_snapshot_v3 (" +
                        "tid INTEGER NOT NULL,pid INTEGER NOT NULL,record_type TEXT NOT NULL " +
                        "CHECK(record_type IN ('JUVENILE','JUVENILE_HISTORY'))," +
                        "snapshot_round INTEGER NOT NULL DEFAULT 0,round_no INTEGER NOT NULL," +
                        "age INTEGER,junior_level INTEGER,junior_weeks INTEGER," +
                        "PRIMARY KEY(tid,pid,snapshot_round,round_no)," +
                        "FOREIGN KEY(tid,pid,snapshot_round) " +
                        "REFERENCES team_player_relational_v3(tid,pid,snapshot_round) ON DELETE CASCADE)");
                s.execute("INSERT INTO team_junior_snapshot_v3 SELECT * FROM team_junior_snapshot");
                s.execute("DROP TABLE team_junior_snapshot");
            }

            s.execute("DROP TABLE team_player_snapshot_extension");
            s.execute("DROP TABLE team_player_snapshot");
            s.execute("DROP TABLE team_player_relational");
            s.execute("ALTER TABLE team_player_relational_v3 RENAME TO team_player_relational");
            s.execute("ALTER TABLE team_player_snapshot_v3 RENAME TO team_player_snapshot");
            s.execute("ALTER TABLE team_player_snapshot_extension_v3 RENAME TO team_player_snapshot_extension");
            if (junior) s.execute("ALTER TABLE team_junior_snapshot_v3 RENAME TO team_junior_snapshot");

            s.execute("CREATE INDEX idx_team_player_relational_lookup ON team_player_relational(tid,record_type,pid)");
            s.execute("CREATE INDEX idx_team_player_snapshot_round ON team_player_snapshot(tid,record_type,pid,round_no)");
            if (junior) s.execute("CREATE INDEX idx_team_junior_snapshot_round ON team_junior_snapshot(tid,record_type,pid,round_no)");
        }
    }

    private static void rebuildSchemaVersion(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE schema_version_v3 (version INTEGER NOT NULL CHECK(version=3))");
            s.execute("INSERT INTO schema_version_v3(version) VALUES(3)");
            s.execute("DROP TABLE schema_version");
            s.execute("ALTER TABLE schema_version_v3 RENAME TO schema_version");
        }
        try (PreparedStatement p = c.prepareStatement("UPDATE schema_identity SET schema_id=?")) {
            p.setString(1, NEW_ID);
            p.executeUpdate();
        }
    }

    private static boolean tableExists(Connection c, String name) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")) {
            q.setString(1, name);
            try (ResultSet r = q.executeQuery()) { return r.next(); }
        }
    }
}
