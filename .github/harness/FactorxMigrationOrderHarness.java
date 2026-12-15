import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import com.formulamanager.sokker.acciones.factorx.SERVLET_FACTORX.TIPO_FACTORX;
import com.formulamanager.sokker.entity.factorx.JugadorFactorX;
import com.formulamanager.sokker.persistence.FactorxDAO;
import com.formulamanager.sokker.persistence.SqliteDatabase;

/** Regression test: legacy list indexes must not be confused with PID sort order. */
public class FactorxMigrationOrderHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("factorx-player-order").toFile();
        File source = new File(root, "config.properties");
        StringBuilder properties = new StringBuilder();
        appendPlayer(properties, 0, 900, "Source first", 190000, 8, 7);
        appendPlayer(properties, 1, 100, "Source second", 120000, 6, 5);
        Files.write(source.toPath(), properties.toString().getBytes(StandardCharsets.ISO_8859_1));

        SqliteDatabase database = new SqliteDatabase(new File(root, "factorx.db"), false);
        database.initialize();
        FactorxDAO dao = new FactorxDAO(database);
        dao.migrateLegacy(root);

        List<JugadorFactorX> imported = dao.loadPlayers(TIPO_FACTORX.junior, 0, true);
        require(imported.size() == 2, "Both source players must be imported");
        require(imported.get(0).getPid().intValue() == 100, "Rows must load in PID order");
        require(imported.get(1).getPid().intValue() == 900, "Second PID is incorrect");
        require("Source second".equals(imported.get(0).getNombre()), "PID 100 was associated with the wrong player");
        require(imported.get(0).getValor().intValue() == 120000, "PID 100 current value changed");
        require(imported.get(0).getOriginal().getValor().intValue() == 110000, "PID 100 original value changed");
        require(imported.get(0).getRapidez().intValue() == 6, "PID 100 current skill changed");
        require(imported.get(0).getOriginal().getRapidez().intValue() == 5, "PID 100 original skill changed");
        System.out.println("FactorxMigrationOrderHarness: OK");
    }

    private static void appendPlayer(StringBuilder out, int index, int pid, String name,
            int value, int skill, int originalSkill) {
        String prefix = index + "_";
        put(out, prefix + "pid", pid);
        put(out, prefix + "nombre", name);
        put(out, prefix + "equipo", "Test team " + pid);
        put(out, prefix + "tid", 42518);
        put(out, prefix + "edad", 18);
        put(out, prefix + "valor", value);
        put(out, prefix + "valor_orig", value - 10000);
        put(out, prefix + "jornada", 1219);
        put(out, prefix + "jornada_orig", 1218);
        put(out, prefix + "demarcacion", "MID");
        String[] skills = {"condicion", "rapidez", "tecnica", "pases",
                "porteria", "defensa", "creacion", "anotacion"};
        for (String key : skills) {
            put(out, prefix + key, skill);
            put(out, prefix + key + "_orig", originalSkill);
        }
    }

    private static void put(StringBuilder out, String key, Object value) {
        out.append(key).append('=').append(value).append('\n');
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
