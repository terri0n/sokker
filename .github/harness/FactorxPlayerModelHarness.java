import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Collections;
import java.util.List;
import java.util.Properties;

import com.formulamanager.sokker.acciones.factorx.SERVLET_FACTORX.TIPO_FACTORX;
import com.formulamanager.sokker.bo.FactorxBO;
import com.formulamanager.sokker.bo.FactorxBO.FORMACIONES;
import com.formulamanager.sokker.bo.FactorxJugadorBO;
import com.formulamanager.sokker.entity.factorx.JugadorFactorX;
import com.formulamanager.sokker.entity.factorx.JugadorFactorX.DEMARCACION;
import com.formulamanager.sokker.persistence.SqlitePersistence;

public final class FactorxPlayerModelHarness {
    public static void main(String[] args) throws Exception {
        String previousRoot=FactorxJugadorBO.PATH_BASE;
        Path root=Files.createTempDirectory("factorx-player-model-");
        Path factorxDirectory=Files.createDirectories(root.resolve("factorx"));
        Path assistant=Files.createTempDirectory("asistente-player-model-");
        FactorxJugadorBO.setPathBase(root.toString()+File.separator);
        try {
            for(TIPO_FACTORX type:TIPO_FACTORX.values()) {
                int pid=7000+type.ordinal(), age=type==TIPO_FACTORX.senior?23:20;
                writeLegacyPlayerFile(factorxDirectory.resolve("config.properties"+type.getSufijo()),pid,age,1100);
                writeLegacyPlayerFile(factorxDirectory.resolve("historico.properties30"+type.getSufijo()),pid,age,1099);
                writeLegacyPlayerFile(factorxDirectory.resolve("config.properties1100"+type.getSufijo()),pid,age,1100);
                Properties formation=new Properties(); formation.setProperty("formacion","_541");
                try(FileOutputStream out=new FileOutputStream(factorxDirectory.resolve("factorx.properties"+type.getSufijo()).toFile())) {
                    formation.store(out,null);
                }
            }
            SqlitePersistence.initialize(assistant.toFile(),factorxDirectory.toFile());
            SqlitePersistence.migrateLegacy();
            for(TIPO_FACTORX type:TIPO_FACTORX.values()) {
                JugadorFactorX player=new JugadorFactorX();
                player.setPid(7000+type.ordinal()); player.setNombre("Player "+type.name());
                player.setEquipo("Team"); player.setTid(8000+type.ordinal());
                player.setEdad(type==TIPO_FACTORX.senior?23:20); player.setValor(250000);
                player.setJornada(1100); player.setDemarcacion(DEMARCACION.MID);
                player.setCondicion(2); player.setRapidez(3); player.setTecnica(2); player.setPases(2);
                player.setPorteria(1); player.setDefensa(2); player.setCreacion(3); player.setAnotacion(2);
                JugadorFactorX original=new JugadorFactorX();
                original.setJornada(1099); original.setValor(200000);
                original.setCondicion(1); original.setRapidez(1); original.setTecnica(1); original.setPases(1);
                original.setPorteria(1); original.setDefensa(1); original.setCreacion(1); original.setAnotacion(1);
                player.setOriginal(original);

                List<JugadorFactorX> importedCurrent=FactorxJugadorBO.leer_jugadores(type,FactorxBO.getEdicion(1100),true);
                require(importedCurrent.size()==1 && importedCurrent.get(0).getPid()==7000+type.ordinal(),"Legacy current players were not migrated for "+type);
                List<JugadorFactorX> importedHistory=FactorxJugadorBO.leer_jugadores(type,30,false);
                if (importedHistory.size() != 1) {
                    StringBuilder diagnostic = new StringBuilder();
                    try (Connection connection = DriverManager.getConnection("jdbc:sqlite:"
                            + SqlitePersistence.getFactorxDatabaseFile().getAbsolutePath());
                         PreparedStatement query = connection.prepareStatement(
                            "SELECT scope,record_type,edition,snapshot_round,age FROM factorx_player WHERE pid=?")) {
                        query.setInt(1, 7000 + type.ordinal());
                        try (ResultSet rows = query.executeQuery()) {
                            while (rows.next()) diagnostic.append(rows.getString(1)).append('/')
                                    .append(rows.getString(2)).append('/').append(rows.getInt(3)).append('/')
                                    .append(rows.getInt(4)).append('/').append(rows.getInt(5)).append(';');
                        }
                    }
                    throw new AssertionError("Legacy history was not migrated for " + type
                            + "; stored rows=" + diagnostic);
                }
                require(FactorxBO.leer_formacion(type)==FORMACIONES._541,"Legacy formation was not migrated for "+type);
                require(!Files.exists(factorxDirectory.resolve("config.properties"+type.getSufijo())),"Migrated Factor X current source was not retired for "+type);
                require(!Files.exists(factorxDirectory.resolve("historico.properties30"+type.getSufijo())),"Migrated Factor X history source was not retired for "+type);
                require(!Files.exists(factorxDirectory.resolve("config.properties1100"+type.getSufijo())),"Migrated Factor X snapshot source was not retired for "+type);
                require(!Files.exists(factorxDirectory.resolve("factorx.properties"+type.getSufijo())),"Migrated Factor X formation source was not retired for "+type);
                try (Connection connection = DriverManager.getConnection("jdbc:sqlite:"
                        + SqlitePersistence.getFactorxDatabaseFile().getAbsolutePath());
                     PreparedStatement snapshot = connection.prepareStatement(
                        "SELECT COUNT(*) FROM factorx_player WHERE scope=? AND record_type='SNAPSHOT' AND snapshot_round=1100")) {
                    snapshot.setString(1, type.name());
                    try (ResultSet result = snapshot.executeQuery()) {
                        require(result.next() && result.getInt(1) == 1,
                                "Legacy Factor X round snapshot was not migrated for " + type);
                    }
                }

                FactorxJugadorBO.grabar_jugadores(Collections.singletonList(player),type,1100,false);
                File database=SqlitePersistence.getFactorxDatabaseFile();
                require(database!=null && database.isFile(),"Missing Factor X SQLite database for "+type);
                List<JugadorFactorX> loaded=FactorxJugadorBO.leer_jugadores(type,FactorxBO.getEdicion(1100),true);
                require(loaded.size()==1,"Player was not loaded for "+type);
                JugadorFactorX copy=loaded.get(0);
                require(copy.getPid().equals(player.getPid()),"PID mismatch for "+type);
                require(copy.getDemarcacion()==DEMARCACION.MID,"Position mismatch for "+type);
                require(copy.getOriginal().getCondicion()==1,"Original skill mismatch for "+type);
                require(copy.getOriginal().getValor()==200000,"Original value mismatch for "+type);
                require(copy.getSubidas()==player.getSubidas(),"Skill rise mismatch for "+type);
            }
            require("_inter".equals(TIPO_FACTORX.Venezuela.getSufijo()),"Venezuela must retain its historical storage suffix");
            File database=SqlitePersistence.getFactorxDatabaseFile();
            try(Connection connection=DriverManager.getConnection("jdbc:sqlite:"+database.getAbsolutePath());
                PreparedStatement query=connection.prepareStatement("SELECT property_value FROM factorx_property_extension WHERE path=? AND property_key=?")) {
                query.setString(1,"config.properties"); query.setString(2,"0_future_field");
                try(ResultSet result=query.executeQuery()) {
                    require(result.next() && "preserve-me".equals(result.getString(1)),"Unknown legacy Factor X fields were lost");
                }
            }
            System.out.println("FactorxPlayerModelHarness: OK");
        } finally {
            SqlitePersistence.shutdown();
            FactorxJugadorBO.PATH_BASE=previousRoot;
        }
        rejectAliasedSources();
        allowEmptyAliasedSourcePlaceholder();
        preserveHistoricalEntriesWithoutPid();
        rejectNumericSnapshotAliases();
    }

    private static void rejectNumericSnapshotAliases() throws Exception {
        Path root = Files.createTempDirectory("factorx-round-alias-collision-");
        Path factorx = Files.createDirectories(root.resolve("factorx"));
        Path assistant = Files.createTempDirectory("assistant-round-alias-collision-");
        String previousRoot = FactorxJugadorBO.PATH_BASE;
        FactorxJugadorBO.setPathBase(root.toString() + File.separator);
        try {
            Properties snapshot = new Properties();
            snapshot.setProperty("formation", "_541");
            for (String name : new String[] {"config.properties01", "config.properties1"}) {
                try (FileOutputStream output = new FileOutputStream(factorx.resolve(name).toFile())) {
                    snapshot.store(output, null);
                }
            }
            SqlitePersistence.initialize(assistant.toFile(), factorx.toFile());
            boolean rejected = false;
            try {
                SqlitePersistence.migrateLegacy();
            } catch (java.sql.SQLException expected) {
                rejected = expected.getMessage().contains("same dataset");
            }
            require(rejected, "Factor X rounds with leading zeroes must not overwrite the same snapshot");
            require(!SqlitePersistence.isMigrationCompleted(),
                    "A colliding Factor X snapshot inventory must not activate SQLite");
        } finally {
            SqlitePersistence.shutdown();
            FactorxJugadorBO.setPathBase(previousRoot);
            delete(root.toFile());
            delete(assistant.toFile());
        }
    }

    private static void allowEmptyAliasedSourcePlaceholder() throws Exception {
        Path root = Files.createTempDirectory("factorx-empty-alias-placeholder-");
        Path factorx = Files.createDirectories(root.resolve("factorx"));
        Path assistant = Files.createTempDirectory("assistant-empty-alias-placeholder-");
        String previousRoot = FactorxJugadorBO.PATH_BASE;
        FactorxJugadorBO.setPathBase(root.toString() + File.separator);
        try {
            writeLegacyPlayerFile(factorx.resolve("config.properties_inter"), 99123, 19, 1133);
            try (FileOutputStream output = new FileOutputStream(
                    factorx.resolve("config.properties_venezuela").toFile())) {
                new Properties().store(output, null);
            }
            SqlitePersistence.initialize(assistant.toFile(), factorx.toFile());
            SqlitePersistence.migrateLegacy();
            List<JugadorFactorX> imported = FactorxJugadorBO.leer_jugadores(
                    TIPO_FACTORX.Venezuela, FactorxBO.getEdicion(1133), true);
            require(imported.size() == 1 && imported.get(0).getPid() == 99123,
                    "An empty Venezuela alias placeholder must not block the populated legacy _inter dataset");
            File database = SqlitePersistence.getFactorxDatabaseFile();
            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database.getAbsolutePath());
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT COUNT(*) FROM legacy_import_manifest WHERE domain='FACTOR_X' "
                                 + "AND path IN ('config.properties_inter','config.properties_venezuela')")) {
                try (ResultSet result = query.executeQuery()) {
                    require(result.next() && result.getInt(1) == 2,
                            "Both the populated source and empty alias placeholder must be accounted for in the import manifest");
                }
            }
            require(!Files.exists(factorx.resolve("config.properties_inter"))
                    && !Files.exists(factorx.resolve("config.properties_venezuela")),
                    "Both populated and empty alias source files must be retired after verified import");
        } finally {
            SqlitePersistence.shutdown();
            FactorxJugadorBO.setPathBase(previousRoot);
            delete(root.toFile());
            delete(assistant.toFile());
        }
    }

    private static void preserveHistoricalEntriesWithoutPid() throws Exception {
        Path root = Files.createTempDirectory("factorx-history-without-pid-");
        Path factorx = Files.createDirectories(root.resolve("factorx"));
        Path assistant = Files.createTempDirectory("assistant-history-without-pid-");
        String previousRoot = FactorxJugadorBO.PATH_BASE;
        FactorxJugadorBO.setPathBase(root.toString() + File.separator);
        try {
            Properties partial = new Properties();
            partial.setProperty("1_nombre", "Legacy player without PID");
            partial.setProperty("1_equipo", "Legacy team");
            partial.setProperty("1_edad", "19");
            partial.setProperty("1_demarcacion", "MID");
            partial.setProperty("1_valor", "461250");
            try (FileOutputStream output = new FileOutputStream(
                    factorx.resolve("historico.properties51").toFile())) {
                partial.store(output, null);
            }
            SqlitePersistence.initialize(assistant.toFile(), factorx.toFile());
            SqlitePersistence.migrateLegacy();
            File database = SqlitePersistence.getFactorxDatabaseFile();
            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database.getAbsolutePath());
                 PreparedStatement query = connection.prepareStatement(
                         "SELECT property_value FROM factorx_property_extension WHERE path=? AND property_key=?")) {
                query.setString(1, "historico.properties51");
                String[][] expected = {
                        {"1_nombre", "Legacy player without PID"},
                        {"1_equipo", "Legacy team"},
                        {"1_edad", "19"},
                        {"1_demarcacion", "MID"},
                        {"1_valor", "461250"}
                };
                for (String[] entry : expected) {
                    query.setString(2, entry[0]);
                    try (ResultSet result = query.executeQuery()) {
                        require(result.next() && entry[1].equals(result.getString(1)),
                                "Incomplete historical Factor X field was not preserved exactly: " + entry[0]);
                    }
                }
            }
            require(Files.exists(factorx.resolve("historico.properties51")),
                    "Historical Factor X source without PID must remain intact");
        } finally {
            SqlitePersistence.shutdown();
            FactorxJugadorBO.setPathBase(previousRoot);
            delete(root.toFile());
            delete(assistant.toFile());
        }
    }

    private static void rejectAliasedSources() throws Exception {
        Path root = Files.createTempDirectory("factorx-alias-collision-");
        Path factorx = Files.createDirectories(root.resolve("factorx"));
        Path assistant = Files.createTempDirectory("assistant-alias-collision-");
        String previousRoot = FactorxJugadorBO.PATH_BASE;
        FactorxJugadorBO.setPathBase(root.toString() + File.separator);
        Properties formation = new Properties();
        formation.setProperty("formacion", "_541");
        for (String suffix : new String[] {"_venezuela", "_inter"}) {
            try (FileOutputStream output = new FileOutputStream(
                    factorx.resolve("factorx.properties" + suffix).toFile())) {
                formation.store(output, null);
            }
        }
        try {
            SqlitePersistence.initialize(assistant.toFile(), factorx.toFile());
            boolean rejected = false;
            try {
                SqlitePersistence.migrateLegacy();
            } catch (java.sql.SQLException expected) {
                rejected = expected.getMessage().contains("same dataset");
            }
            require(rejected, "Legacy _inter and _venezuela files must not overwrite the same Factor X dataset");
            require(Files.exists(factorx.resolve("factorx.properties_inter"))
                    && Files.exists(factorx.resolve("factorx.properties_venezuela")),
                    "Ambiguous Factor X source files must remain untouched");
            require(!SqlitePersistence.isMigrationCompleted(),
                    "Ambiguous Factor X source files must not activate SQLite");
        } finally {
            SqlitePersistence.shutdown();
            FactorxJugadorBO.setPathBase(previousRoot);
            delete(root.toFile());
            delete(assistant.toFile());
        }
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }

    private static void writeLegacyPlayerFile(Path file,int pid,int age,int round) throws Exception {
        Properties p=new Properties();
        p.setProperty("0_nombre","Legacy player"); p.setProperty("0_pid",String.valueOf(pid));
        p.setProperty("0_equipo","Legacy team"); p.setProperty("0_tid","8000");
        p.setProperty("0_edad",String.valueOf(age)); p.setProperty("0_valor","250000");
        p.setProperty("0_jornada",String.valueOf(round)); p.setProperty("0_demarcacion","MID");
        String[] skills={"condicion","rapidez","tecnica","pases","porteria","defensa","creacion","anotacion"};
        for(String skill:skills) { p.setProperty("0_"+skill,"2"); p.setProperty("0_"+skill+"_orig","1"); }
        p.setProperty("0_jornada_orig",String.valueOf(round-1)); p.setProperty("0_valor_orig","200000");
        p.setProperty("0_future_field","preserve-me");
        try(FileOutputStream out=new FileOutputStream(file.toFile())) { p.store(out,null); }
    }

    private static void require(boolean condition,String message) {
        if(!condition)throw new AssertionError(message);
    }
}
