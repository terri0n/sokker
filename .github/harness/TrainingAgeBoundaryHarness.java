import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;

import com.formulamanager.sokker.auxiliares.Navegador;

public final class TrainingAgeBoundaryHarness {
    private TrainingAgeBoundaryHarness() {}

    public static void main(String[] args) throws Exception {
        seasonBoundaryAdjustment();
        updateFlowKeepsCurrentPlayerAge();
        manualPlayerSaveKeepsCurrentPlayerAge();
        currentTrainingRowUsesCurrentSnapshot();
        relationalSnapshotsPersistSeasonCorrectAges();
    }

    private static void seasonBoundaryAdjustment() throws Exception {
        Method adjust = Navegador.class.getMethod(
                "calcular_ajuste_edad", LinkedHashMap.class);

        require(invoke(adjust, current(1002, 0)) == -1,
                "Saturday after the birthday must keep the previous Thursday as the training boundary");
        require(invoke(adjust, current(1002, 1)) == -1,
                "Sunday after the birthday must keep the previous Thursday as the training boundary");
        require(invoke(adjust, current(1002, 4)) == -1,
                "Wednesday before the first new-season training must still keep the boundary signal");

        require(invoke(adjust, current(1001, 5)) == 1,
                "Keep the historical Thursday season-boundary signal unchanged");
        require(invoke(adjust, current(1001, 6)) == 0,
                "Friday before the birthday must not change the boundary");
        require(invoke(adjust, current(1002, 5)) == 0,
                "First Thursday of the new season must use the normal boundary");
        require(invoke(adjust, current(1001, 1)) == 0,
                "Ordinary weeks must not change the boundary");
    }

    private static void updateFlowKeepsCurrentPlayerAge() throws Exception {
        String bo = read("sokker/src/com/formulamanager/sokker/bo/AsistenteBO.java");
        require(bo.contains("int ajuste_edad, boolean registro"),
                "Team update must still receive the season-boundary signal for compatibility");
        require(bo.contains("boolean incrementar_edad = ajuste_edad > 0;"),
                "The historical Thursday +1 path must remain available");
        require(!bo.contains("jugador.setEdad(jugador.getEdad() + ajuste_edad)"),
                "The negative boundary signal must not rewrite the live player age");
        require(bo.contains("AsistenteDAO.obtener_entrenamiento(_usuario, jornada_actual, incrementar_edad, navegador)"),
                "Club training snapshots must preserve the historical Thursday +1 path");
        require(bo.contains("AsistenteDAO.obtener_jugadores(tid, jornada_actual, incrementar_edad, _usuario, navegador)"),
                "National-team snapshots must preserve the historical Thursday +1 path");
        require(bo.contains("AsistenteDAO.obtener_jugador(j.getPid(), tid < NtdbBO.MAX_ID_SELECCION, jornada_actual, incrementar_edad, _usuario, navegador)"),
                "Individually refreshed players must preserve the historical Thursday +1 path");
        require(bo.contains("juvenil.setEdad(juvenil.getEdad() + ajuste_edad)"),
                "Junior handling must remain unchanged by this player-only fix");
        require(bo.contains("ajuste_edad[0] = getAjuste_edad()"),
                "Automatic updates must preserve the boundary signal calculated from /api/current");

        assertCallerUsesAdjustment("sokker/src/com/formulamanager/sokker/acciones/asistente/Actualizar.java");
        assertCallerUsesAdjustment("sokker/src/com/formulamanager/sokker/acciones/asistente/Registro.java");
        assertCallerUsesAdjustment("sokker/src/com/formulamanager/sokker/acciones/asistente/CambiarPassword.java");
    }

    private static void manualPlayerSaveKeepsCurrentPlayerAge() throws Exception {
        String source = read("sokker/src/com/formulamanager/sokker/acciones/asistente/Grabar.java");
        require(source.contains("final int ajuste_edad = getAjuste_edad();"),
                "Manual player save must keep the season-boundary signal so Thursday +1 is not lost");
        require(source.contains("j_nuevo = AsistenteDAO.obtener_jugador(pid, tid < NtdbBO.MAX_ID_SELECCION, jornada_actual, ajuste_edad > 0, _usuario, navegador)"),
                "Manual player save must preserve the historical Thursday +1 path");
        require(!source.contains("j_nuevo.setEdad(j_nuevo.getEdad() + ajuste_edad)"),
                "Manual player save must not apply the negative signal to the live age");
    }

    private static void currentTrainingRowUsesCurrentSnapshot() throws Exception {
        String jugador = read("sokker/src/com/formulamanager/sokker/entity/Jugador.java");
        require(jugador.contains("original.getEntrenamientosTemporada2(habilidad, entrenamiento_act)"),
                "Completed training history must continue to be calculated from original snapshots");
        require(jugador.contains("actual.jornadas.add(this);"),
                "The partial current training row must continue to use the current player snapshot");
    }

    private static void relationalSnapshotsPersistSeasonCorrectAges() throws Exception {
        Class<?> bo = Class.forName("com.formulamanager.sokker.bo.AsistenteBO");
        Method expected = bo.getMethod("calcular_edad_jornada",
                com.formulamanager.sokker.entity.Jugador.class, int.class);
        com.formulamanager.sokker.entity.Jugador current = new com.formulamanager.sokker.entity.Jugador();
        current.setJornada(Integer.valueOf(1222));
        current.setEdad(Integer.valueOf(28));

        Integer firstHistoricalAge = (Integer) expected.invoke(null, current, Integer.valueOf(1221));
        require(Integer.valueOf(27).equals(firstHistoricalAge),
                "The first snapshot created for week 1221 must use the previous season age");

        com.formulamanager.sokker.entity.Jugador previous = new com.formulamanager.sokker.entity.Jugador();
        previous.setJornada(Integer.valueOf(1221));
        previous.setEdad(firstHistoricalAge);
        com.formulamanager.sokker.entity.Jugador older = new com.formulamanager.sokker.entity.Jugador();
        older.setJornada(Integer.valueOf(1209));
        older.setEdad(Integer.valueOf(27));
        current.setOriginal(previous);
        previous.setOriginal(older);

        // A later update must not run any historical age-repair pass.
        require(!read("sokker/src/com/formulamanager/sokker/bo/AsistenteBO.java")
                        .contains("normalizar_edades_historial"),
                "Persisting a later roster update must not normalize already stored snapshots");
        String dao = read("sokker/src/com/formulamanager/sokker/dao/AsistenteDAO.java");
        require(dao.contains("calcular_edad_jornada(j, week)"),
                "The age calculation must happen when the missing training week is first created");
        require(dao.contains("Jugador jug_semana = j.buscar_jornada(week);")
                        && dao.contains("if (jug_semana == null)"),
                "Existing snapshots must be reused without recalculating their age");

        current.setPid(Integer.valueOf(39261032));
        current.setTid(Integer.valueOf(5661));
        com.formulamanager.sokker.persistence.TeamPlayerRecord persisted =
                com.formulamanager.sokker.persistence.TeamPlayerRecord.fromEntity(current);
        com.formulamanager.sokker.entity.Jugador restored = persisted.toEntity(null, null);
        require(Integer.valueOf(28).equals(restored.getEdad())
                        && Integer.valueOf(27).equals(restored.getOriginal().getEdad())
                        && Integer.valueOf(27).equals(restored.getOriginal().getOriginal().getEdad()),
                "First-created historical ages must survive the relational player-record round trip");
    }

    private static void assertCallerUsesAdjustment(String path) throws Exception {
        String source = read(path);
        require(source.contains("getAjuste_edad(),"),
                path + " must pass the season-boundary signal to actualizar_equipo");
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static int invoke(Method method, LinkedHashMap<String, Object> current) throws Exception {
        return ((Integer) method.invoke(null, current)).intValue();
    }

    private static LinkedHashMap<String, Object> current(int week, int day) {
        LinkedHashMap<String, Object> today = new LinkedHashMap<String, Object>();
        today.put("week", Integer.valueOf(week));
        today.put("day", Integer.valueOf(day));
        LinkedHashMap<String, Object> current = new LinkedHashMap<String, Object>();
        current.put("today", today);
        return current;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
