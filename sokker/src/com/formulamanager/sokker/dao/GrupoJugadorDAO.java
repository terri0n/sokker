package com.formulamanager.sokker.dao;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.formulamanager.sokker.entity.GrupoJugador;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;

/** Persistence operations for globally defined defaults and team-owned groups. */
public final class GrupoJugadorDAO {
    private GrupoJugadorDAO() {}

    private static SqliteDatabase database() throws IOException {
        File file = SqlitePersistence.getAsistenteDatabaseFile();
        if (file == null) throw new IllegalStateException("Asistente SQLite is not initialized");
        return new SqliteDatabase(file, true);
    }

    public static List<GrupoJugador> obtenerGrupos(int tid) throws IOException, SQLException {
        requireTid(tid);
        List<GrupoJugador> groups = new ArrayList<GrupoJugador>();
        try (Connection c = database().openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT group_id,tid,code,name,sort_order,sumskill_rapidez,sumskill_tecnica,sumskill_pases,sumskill_porteria,sumskill_defensa,sumskill_creacion,sumskill_anotacion FROM player_group " +
                     "WHERE tid IS NULL OR tid=? ORDER BY sort_order,group_id")) {
            q.setInt(1, tid);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) groups.add(readGroup(r));
            }
        }
        return groups;
    }

    public static GrupoJugador obtenerGrupo(int tid, int groupId) throws IOException, SQLException {
        requireTid(tid);
        try (Connection c = database().openConnection()) {
            return obtenerGrupo(c, tid, groupId);
        }
    }

    public static GrupoJugador obtenerGrupoPredeterminado(String code) throws IOException, SQLException {
        if (code == null || code.trim().isEmpty()) throw new IllegalArgumentException("Group code is required");
        try (Connection c = database().openConnection();
             PreparedStatement q = c.prepareStatement(
                     "SELECT group_id,tid,code,name,sort_order,sumskill_rapidez,sumskill_tecnica,sumskill_pases,sumskill_porteria,sumskill_defensa,sumskill_creacion,sumskill_anotacion FROM player_group WHERE tid IS NULL AND code=?")) {
            q.setString(1, code.trim().toUpperCase(Locale.ROOT));
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? readGroup(r) : null;
            }
        }
    }

    public static GrupoJugador crearGrupo(int tid, String name) throws IOException, SQLException {
        requireTid(tid);
        String cleanName = validateName(name);
        try (Connection c = database().openConnection()) {
            c.setAutoCommit(false);
            try {
                int sortOrder = 7;
                try (PreparedStatement q = c.prepareStatement(
                        "SELECT COALESCE(MAX(sort_order),6)+1 FROM player_group WHERE tid=?")) {
                    q.setInt(1, tid);
                    try (ResultSet r = q.executeQuery()) {
                        if (r.next()) sortOrder = r.getInt(1);
                    }
                }
                try (PreparedStatement insert = c.prepareStatement(
                        "INSERT INTO player_group(tid,code,name,sort_order,sumskill_rapidez,sumskill_tecnica,sumskill_pases,sumskill_porteria,sumskill_defensa,sumskill_creacion,sumskill_anotacion) VALUES(?,NULL,?,?,100,100,100,100,100,100,100)")) {
                    insert.setInt(1, tid);
                    insert.setString(2, cleanName);
                    insert.setInt(3, sortOrder);
                    insert.executeUpdate();
                }
                GrupoJugador group;
                try (PreparedStatement q = c.prepareStatement(
                        "SELECT group_id,tid,code,name,sort_order,sumskill_rapidez,sumskill_tecnica,sumskill_pases,sumskill_porteria,sumskill_defensa,sumskill_creacion,sumskill_anotacion FROM player_group " +
                        "WHERE tid=? AND name=? COLLATE NOCASE")) {
                    q.setInt(1, tid);
                    q.setString(2, cleanName);
                    try (ResultSet r = q.executeQuery()) {
                        if (!r.next()) throw new SQLException("Created group cannot be reloaded");
                        group = readGroup(r);
                    }
                }
                c.commit();
                return group;
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IOException) throw (IOException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot create player group", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public static void renombrarGrupo(int tid, int groupId, String name) throws IOException, SQLException {
        requireTid(tid);
        String cleanName = validateName(name);
        try (Connection c = database().openConnection();
             PreparedStatement q = c.prepareStatement(
                     "UPDATE player_group SET name=? WHERE group_id=? AND tid=?")) {
            q.setString(1, cleanName);
            q.setInt(2, groupId);
            q.setInt(3, tid);
            if (q.executeUpdate() != 1) throw new IllegalArgumentException("Custom group does not belong to this team");
        }
    }

    /** Updates the seven independent weights of a custom team group. */
    public static void actualizarSumskills(int tid, int groupId, int rapidez, int tecnica,
            int pases, int porteria, int defensa, int creacion, int anotacion)
            throws IOException, SQLException {
        requireTid(tid);
        int[] values = {rapidez, tecnica, pases, porteria, defensa, creacion, anotacion};
        for (int value : values) {
            if (value < 0 || value > 1000)
                throw new IllegalArgumentException("Sumskill weights must be between 0 and 1000");
        }
        try (Connection c = database().openConnection();
             PreparedStatement q = c.prepareStatement(
                     "UPDATE player_group SET sumskill_rapidez=?,sumskill_tecnica=?,sumskill_pases=?,"
                     + "sumskill_porteria=?,sumskill_defensa=?,sumskill_creacion=?,sumskill_anotacion=? "
                     + "WHERE group_id=? AND tid=?")) {
            for (int i = 0; i < values.length; i++) q.setInt(i + 1, values[i]);
            q.setInt(8, groupId);
            q.setInt(9, tid);
            if (q.executeUpdate() != 1)
                throw new IllegalArgumentException("Custom group does not belong to this team");
        }
    }

    public static void eliminarGrupo(int tid, int groupId) throws IOException, SQLException {
        requireTid(tid);
        try (Connection c = database().openConnection()) {
            c.setAutoCommit(false);
            try {
                GrupoJugador group = obtenerGrupo(c, tid, groupId);
                if (group == null || group.getTid() == null)
                    throw new IllegalArgumentException("Custom group does not belong to this team");
                try (PreparedStatement update = c.prepareStatement(
                        "UPDATE team_player_relational AS p SET assistant_group_id=" +
                        "(SELECT d.group_id FROM player_group d WHERE d.tid IS NULL AND d.code='OTRA') " +
                        "WHERE p.tid=? AND p.assistant_group_id=?")) {
                    update.setInt(1, tid);
                    update.setInt(2, groupId);
                    update.executeUpdate();
                }
                try (PreparedStatement delete = c.prepareStatement(
                        "DELETE FROM player_group WHERE group_id=? AND tid=?")) {
                    delete.setInt(1, groupId);
                    delete.setInt(2, tid);
                    if (delete.executeUpdate() != 1)
                        throw new IllegalArgumentException("Custom group does not belong to this team");
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot delete player group", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public static void asignarGrupo(int tid, int pid, int groupId) throws IOException, SQLException {
        List<Integer> pids = new ArrayList<Integer>();
        pids.add(Integer.valueOf(pid));
        asignarGrupo(tid, pids, groupId);
    }

    /** Assigns a display group to several players atomically within one team. */
    public static void asignarGrupo(int tid, List<Integer> pids, int groupId)
            throws IOException, SQLException {
        requireTid(tid);
        if (pids == null || pids.isEmpty()) throw new IllegalArgumentException("At least one player is required");
        for (Integer pid : pids) {
            if (pid == null || pid.intValue() <= 0)
                throw new IllegalArgumentException("Player ids must be positive");
        }
        try (Connection c = database().openConnection()) {
            c.setAutoCommit(false);
            try {
                GrupoJugador group = obtenerGrupo(c, tid, groupId);
                if (group == null) throw new IllegalArgumentException("Group does not belong to this team");
                try (PreparedStatement q = c.prepareStatement(
                        "UPDATE team_player_relational SET assistant_group_id=? WHERE tid=? AND pid=?")) {
                    for (Integer pid : pids) {
                        q.setInt(1, groupId);
                        q.setInt(2, tid);
                        q.setInt(3, pid.intValue());
                        if (q.executeUpdate() == 0)
                            throw new IllegalArgumentException("Player does not belong to this team");
                    }
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                if (e instanceof SQLException) throw (SQLException)e;
                if (e instanceof IllegalArgumentException) throw (IllegalArgumentException)e;
                throw new SQLException("Cannot assign player group", e);
            } finally {
                c.setAutoCommit(true);
            }
        }
    }

    public static Map<Integer, GrupoJugador> obtenerAsignaciones(int tid) throws IOException, SQLException {
        return obtenerAsignaciones(tid, false);
    }

    public static Map<Integer, GrupoJugador> obtenerAsignaciones(int tid, boolean historico)
            throws IOException, SQLException {
        requireTid(tid);
        String recordType = historico ? "PLAYER_HISTORY" : "PLAYER";
        Map<Integer, GrupoJugador> groups = new LinkedHashMap<Integer, GrupoJugador>();
        String sql = "SELECT p.pid,g.group_id,g.tid,g.code,g.name,g.sort_order,g.sumskill_rapidez,g.sumskill_tecnica,g.sumskill_pases,g.sumskill_porteria,g.sumskill_defensa,g.sumskill_creacion,g.sumskill_anotacion " +
                "FROM team_player_relational p " +
                "LEFT JOIN player_group g ON g.group_id=p.assistant_group_id AND (g.tid IS NULL OR g.tid=p.tid) " +
                "WHERE p.tid=? AND p.record_type=? AND p.snapshot_round=0 ORDER BY p.pid";
        try (Connection c = database().openConnection();
             PreparedStatement q = c.prepareStatement(sql)) {
            q.setInt(1, tid);
            q.setString(2, recordType);
            try (ResultSet r = q.executeQuery()) {
                while (r.next()) {
                    if (r.getObject(2) == null)
                        throw new SQLException("Missing or invalid assistant group for team " + tid
                                + " and PID " + r.getInt(1));
                    GrupoJugador group = readGroup(r, 2);
                    groups.put(Integer.valueOf(r.getInt(1)), group);
                }
            }
        }
        return groups;
    }

    private static GrupoJugador obtenerGrupo(Connection c, int tid, int groupId) throws SQLException {
        try (PreparedStatement q = c.prepareStatement(
                "SELECT group_id,tid,code,name,sort_order,sumskill_rapidez,sumskill_tecnica,sumskill_pases,sumskill_porteria,sumskill_defensa,sumskill_creacion,sumskill_anotacion FROM player_group " +
                "WHERE group_id=? AND (tid IS NULL OR tid=?)")) {
            q.setInt(1, groupId);
            q.setInt(2, tid);
            try (ResultSet r = q.executeQuery()) {
                return r.next() ? readGroup(r) : null;
            }
        }
    }

    private static GrupoJugador readGroup(ResultSet r) throws SQLException {
        return readGroup(r, 1);
    }

    private static GrupoJugador readGroup(ResultSet r, int firstColumn) throws SQLException {
        int tidValue = r.getInt(firstColumn + 1);
        Integer tid = r.wasNull() ? null : Integer.valueOf(tidValue);
        return new GrupoJugador(r.getInt(firstColumn), tid, r.getString(firstColumn + 2),
                r.getString(firstColumn + 3), r.getInt(firstColumn + 4),
                r.getInt(firstColumn + 5), r.getInt(firstColumn + 6), r.getInt(firstColumn + 7),
                r.getInt(firstColumn + 8), r.getInt(firstColumn + 9), r.getInt(firstColumn + 10),
                r.getInt(firstColumn + 11));
    }

    private static void requireTid(int tid) {
        if (tid <= 0) throw new IllegalArgumentException("tid must be positive");
    }

    private static String validateName(String name) {
        if (name == null) throw new IllegalArgumentException("Group name is required");
        String clean = name.trim();
        if (clean.isEmpty() || clean.length() > 50)
            throw new IllegalArgumentException("Group name must contain between 1 and 50 characters");
        return clean;
    }
}
