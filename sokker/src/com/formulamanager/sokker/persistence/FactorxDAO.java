package com.formulamanager.sokker.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.formulamanager.sokker.acciones.factorx.SERVLET_FACTORX.TIPO_FACTORX;
import com.formulamanager.sokker.bo.FactorxBO;
import com.formulamanager.sokker.entity.factorx.JugadorFactorX;
import com.formulamanager.sokker.entity.factorx.JugadorFactorX.DEMARCACION;

/** Normalized SQLite persistence for Factor X, isolated from Asistente. */
public final class FactorxDAO {
    private static final String[] SKILLS = {"condicion","rapidez","tecnica","pases","porteria","defensa","creacion","anotacion"};
    private static final String INSERT = "INSERT INTO factorx_player(scope,record_type,edition,snapshot_round,pid,name,team,tid,age,value,round_no,position,"+
            "condicion,rapidez,tecnica,pases,porteria,defensa,creacion,anotacion,original_value,original_round,"+
            "original_condicion,original_rapidez,original_tecnica,original_pases,original_porteria,original_defensa,original_creacion,original_anotacion)"+
            " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)";
    private final SqliteDatabase database;

    public FactorxDAO(SqliteDatabase database) {
        if (database == null || database.isPlayerGroupsEnabled()) throw new IllegalArgumentException("Factor X database required");
        this.database = database;
    }

    public void savePlayers(List<JugadorFactorX> players, TIPO_FACTORX scope, int round, boolean historical)
            throws SQLException {
        String recordType = historical ? "HISTORY" : "CURRENT";
        int edition = historical ? FactorxBO.getEdicion(round)-1 : 0;
        int snapshotRound = 0;
        try (Connection connection=database.openConnection()) {
            connection.setAutoCommit(false);
            try {
                try (PreparedStatement delete=connection.prepareStatement(
                        "DELETE FROM factorx_player WHERE scope=? AND record_type=? AND edition=? AND snapshot_round=?")) {
                    delete.setString(1,scope.name()); delete.setString(2,recordType);
                    delete.setInt(3,edition); delete.setInt(4,snapshotRound); delete.executeUpdate();
                }
                insertPlayers(connection,players,scope,recordType,edition,snapshotRound);
                if (historical || roundMod(round)==0) {
                    try (PreparedStatement delete=connection.prepareStatement(
                            "DELETE FROM factorx_player WHERE scope=? AND record_type='SNAPSHOT' AND snapshot_round=?")) {
                        delete.setString(1,scope.name()); delete.setInt(2,round); delete.executeUpdate();
                    }
                    insertPlayers(connection,players,scope,"SNAPSHOT",FactorxBO.getEdicion(round),round);
                }
                connection.commit();
            } catch(Exception e) {
                connection.rollback();
                if(e instanceof SQLException) throw (SQLException)e;
                throw new SQLException("Cannot save Factor X players",e);
            } finally { connection.setAutoCommit(true); }
        }
    }

    public List<JugadorFactorX> loadPlayers(TIPO_FACTORX scope,Integer edition,boolean current) throws SQLException {
        if (!current && edition == null) return new ArrayList<JugadorFactorX>();
        int effectiveEdition = current ? 0 : edition.intValue();
        String recordType=current?"CURRENT":"HISTORY";
        try(Connection connection=database.openConnection();
            PreparedStatement statement=connection.prepareStatement(
                "SELECT * FROM factorx_player WHERE scope=? AND record_type=? AND edition=? AND snapshot_round=0 " +
                "AND ((scope='senior' AND age>=21) OR (scope<>'senior' AND age<21)) ORDER BY pid")) {
            statement.setString(1,scope.name()); statement.setString(2,recordType); statement.setInt(3,effectiveEdition);
            List<JugadorFactorX> players=new ArrayList<JugadorFactorX>();
            try(ResultSet result=statement.executeQuery()) {
                while(result.next()) players.add(readPlayer(result,effectiveEdition));
            }
            return players;
        }
    }

    public void saveFormation(TIPO_FACTORX scope,String formation) throws SQLException {
        try(Connection connection=database.openConnection();
            PreparedStatement statement=connection.prepareStatement(
                "INSERT OR REPLACE INTO factorx_formation(scope,formation) VALUES(?,?)")) {
            statement.setString(1,scope.name()); statement.setString(2,formation); statement.executeUpdate();
        }
    }

    public String loadFormation(TIPO_FACTORX scope) throws SQLException {
        try(Connection connection=database.openConnection();
            PreparedStatement statement=connection.prepareStatement("SELECT formation FROM factorx_formation WHERE scope=?")) {
            statement.setString(1,scope.name());
            try(ResultSet result=statement.executeQuery()) { return result.next()?result.getString(1):null; }
        }
    }

    private static void insertPlayers(Connection c,List<JugadorFactorX> players,TIPO_FACTORX scope,String kind,int edition,int snapshot)
            throws SQLException {
        try(PreparedStatement s=c.prepareStatement(INSERT)) {
            for(JugadorFactorX p:players) {
                JugadorFactorX o=p.getOriginal();
                int i=1;
                s.setString(i++,scope.name()); s.setString(i++,kind); s.setInt(i++,edition); s.setInt(i++,snapshot);
                s.setInt(i++,p.getPid()); s.setString(i++,p.getNombre()); s.setString(i++,p.getEquipo());
                setNullable(s,i++,p.getTid()); setNullable(s,i++,p.getEdad()); setNullable(s,i++,p.getValor());
                setNullable(s,i++,p.getJornada()); s.setString(i++,p.getDemarcacion()==null?null:p.getDemarcacion().name());
                for(String skill:SKILLS) setNullable(s,i++,getSkill(p,skill));
                setNullable(s,i++,o==null?null:o.getValor()); setNullable(s,i++,o==null?null:o.getJornada());
                for(String skill:SKILLS) setNullable(s,i++,o==null?null:getSkill(o,skill));
                s.addBatch();
            }
            s.executeBatch();
        }
    }

    private static JugadorFactorX readPlayer(ResultSet r,int edition) throws SQLException {
        JugadorFactorX p=new JugadorFactorX(),o=new JugadorFactorX();
        p.setPid(r.getInt("pid")); p.setNombre(r.getString("name")); p.setEquipo(r.getString("team"));
        p.setTid(nullableInt(r,"tid")); p.setEdad(nullableInt(r,"age")); p.setValor(nullableInt(r,"value"));
        p.setJornada(nullableInt(r,"round_no"));
        String position=r.getString("position"); if(position!=null)p.setDemarcacion(DEMARCACION.valueOf(position));
        for(String skill:SKILLS){setSkill(p,skill,nullableInt(r,skill));setSkill(o,skill,nullableInt(r,"original_"+skill));}
        o.setValor(nullableInt(r,"original_value")); o.setJornada(nullableInt(r,"original_round"));
        p.setOriginal(o); p.setEdicion(edition); p.calcular_puntos(); return p;
    }

    private static void setSkill(JugadorFactorX p,String key,Integer value) {
        if("condicion".equals(key))p.setCondicion(value); else if("rapidez".equals(key))p.setRapidez(value);
        else if("tecnica".equals(key))p.setTecnica(value); else if("pases".equals(key))p.setPases(value);
        else if("porteria".equals(key))p.setPorteria(value); else if("defensa".equals(key))p.setDefensa(value);
        else if("creacion".equals(key))p.setCreacion(value); else if("anotacion".equals(key))p.setAnotacion(value);
    }
    private static Integer getSkill(JugadorFactorX p,String key) {
        if("condicion".equals(key))return p.getCondicion(); if("rapidez".equals(key))return p.getRapidez();
        if("tecnica".equals(key))return p.getTecnica(); if("pases".equals(key))return p.getPases();
        if("porteria".equals(key))return p.getPorteria(); if("defensa".equals(key))return p.getDefensa();
        if("creacion".equals(key))return p.getCreacion(); return p.getAnotacion();
    }
    private static void setNullable(PreparedStatement s,int index,Integer value)throws SQLException {
        if(value==null)s.setNull(index,java.sql.Types.INTEGER);else s.setInt(index,value);
    }
    private static Integer nullableInt(ResultSet r,String column)throws SQLException {
        int value=r.getInt(column);return r.wasNull()?null:Integer.valueOf(value);
    }
    private static int roundMod(int round){return round<976?round%16:(round-976)%13;}
}
