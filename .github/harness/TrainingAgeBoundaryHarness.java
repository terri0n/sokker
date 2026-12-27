import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.LinkedHashMap;

import com.formulamanager.sokker.auxiliares.Navegador;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

public final class TrainingAgeBoundaryHarness {
    private TrainingAgeBoundaryHarness() {}

    public static void main(String[] args) throws Exception {
        seasonBoundaryAdjustment();
        updateFlowKeepsCurrentPlayerAge();
        manualPlayerSaveKeepsCurrentPlayerAge();
        currentTrainingRowUsesCurrentSnapshot();
        trainingAgeUsesCompletedWeekBoundary();
        relationalSnapshotsRebuildEffectiveTrainingAgeWithoutChangingStoredAge();
        completedTrainingWeeksAdvanceOnlyFromUpdateMarker();
        newlyCreatedHistoricalSnapshotUsesItsOwnAge();
        newlyCreatedHistoricalSnapshotUsesTrainingAge();
        weeklyPersistenceDoesNotRewriteClosedRows();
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
        require(bo.contains("AsistenteDAO.obtener_jugador(j.getPid(), tid < NtdbBO.MAX_ID_SELECCION,")
                        && bo.contains("jornada_actual, incrementar_edad, _usuario, navegador,")
                        && bo.contains("tid > NtdbBO.MAX_ID_SELECCION ? Integer.valueOf(tid) : null, true)"),
                "Individually refreshed players must preserve the historical Thursday +1 path");
        require(!bo.contains("juvenil.setEdad(juvenil.getEdad() + ajuste_edad)"),
                "Current junior age must not be reduced to the previous training week's age");
        require(bo.contains("obtener_juveniles(jornada_actual, incrementar_edad, _usuario, navegadorXML)"),
                "Junior data must retain Sokker's current age and the historical Thursday +1 correction");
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
        require(source.contains("j_nuevo = AsistenteDAO.obtener_jugador(pid, tid < NtdbBO.MAX_ID_SELECCION,")
                        && source.contains("jornada_actual, ajuste_edad > 0, _usuario, navegador,")
                        && source.contains("tid > NtdbBO.MAX_ID_SELECCION ? tid : null"),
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


    private static void trainingAgeUsesCompletedWeekBoundary() {
        com.formulamanager.sokker.entity.Jugador player = new com.formulamanager.sokker.entity.Jugador();
        player.setEdad(Integer.valueOf(30));
        player.setJornada(Integer.valueOf(1001)); // jornada 12 de una temporada nueva
        require(player.getEdadEntrenamiento() == 29,
                "The final training week must use the age before the season birthday");
        player.setJornada(Integer.valueOf(1002));
        require(player.getEdadEntrenamiento() == 30,
                "The first training week of the new season must use the new age");
        player.setJornada(Integer.valueOf(975)); // jornada 15 del sistema antiguo
        require(player.getEdadEntrenamiento() == 29,
                "The legacy season boundary must keep its previous training age");
    }

    private static void relationalSnapshotsRebuildEffectiveTrainingAgeWithoutChangingStoredAge() {
        Jugador current = agePlayer(1222, 19);
        Jugador parent = current;
        for (int week = 1221; week >= 1218; week--) {
            Jugador previous = agePlayer(week, 19);
            parent.setOriginal(previous);
            parent = previous;
        }

        TeamPlayerRecord stored = TeamPlayerRecord.fromEntity(current, 39478, false);
        require(stored.snapshots.size() == 5, "All five source snapshots must be retained");

        Jugador loaded = stored.toEntity(null, null);
        require(loaded.getEdad() == 19, "The current player age must remain unchanged");
        require(loaded.getEdadEntrenamiento() == 18,
                "The last completed training week must use the pre-birthday age");
        require(loaded.getMin_edad() == 18,
                "Historical snapshots must use their effective training age when grouping rows");

        for (Jugador snapshot = loaded.getOriginal(); snapshot != null; snapshot = snapshot.getOriginal()) {
            require(snapshot.getEdad() == 18,
                    "Historical training age must be reconstructed from the current snapshot");
            require(snapshot.getEdadPersistida() == 19,
                    "The original SQLite age must remain available for persistence");
        }

        TeamPlayerRecord roundTrip = TeamPlayerRecord.fromEntity(loaded, 39478, false);
        require(roundTrip.snapshots.size() == 5, "Round-trip must retain every snapshot");
        for (TeamPlayerRecord.Snapshot snapshot : roundTrip.snapshots) {
            require(snapshot.age.intValue() == 19,
                    "Read/modify/write must preserve every original stored age");
        }

        Jugador legacy = agePlayer(975, 19);
        legacy.setOriginal(agePlayer(974, 19));
        Jugador legacyLoaded = TeamPlayerRecord.fromEntity(legacy, 39478, false).toEntity(null, null);
        require(legacyLoaded.getOriginal().getEdad() == 19,
                "Legacy-calendar snapshots must not be normalized by the modern age rule");
    }

    private static Jugador agePlayer(int week, int age) {
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(40158757));
        player.setTid(Integer.valueOf(39478));
        player.setNombre("Age boundary regression");
        player.setJornada(Integer.valueOf(week));
        player.setEdad(Integer.valueOf(age));
        return player;
    }

    private static void completedTrainingWeeksAdvanceOnlyFromUpdateMarker() throws Exception {
        String dao = read("sokker/src/com/formulamanager/sokker/dao/AsistenteDAO.java");
        require(dao.contains("int num_jornadas = jornada_actual - usuario.getDef_jornada() + 1;"),
                "Training report request must start at the last successfully updated round");
        require(dao.contains("if (week < usuario.getDef_jornada()) continue;"),
                "Training reports older than the update marker must never be applied again");
        require(dao.contains("for (int i = 0; i < entrenamientos.size() - 1; i++)"),
                "The unfinished current training week must not be treated as completed");
        String bo = read("sokker/src/com/formulamanager/sokker/bo/AsistenteBO.java");
        require(bo.contains("userData, expectedUserUpdatedAt"),
                "The update marker must remain part of the same atomic team update");
        String updateDao = read("sokker/src/com/formulamanager/sokker/persistence/AsistenteUpdateDAO.java");
        require(updateDao.contains("users.saveWithinTransaction(connection, user)"),
                "The update marker must be committed atomically with the player snapshots");
        require(updateDao.contains("lastUpdatedRound"),
                "The previous update marker must define the first mutable training round");
        require(updateDao.contains("preserveClosedPlayerSnapshots"),
                "Closed player snapshots must be restored from the persisted pre-update state");
        String records = read("sokker/src/com/formulamanager/sokker/persistence/TeamPlayerRecord.java");
        require(records.contains("snapshot.round.intValue() < lastUpdatedRound"),
                "Persisted snapshots before the update marker must remain unchanged");
    }

    private static void weeklyPersistenceDoesNotRewriteClosedRows() throws Exception {
        String dao = read("sokker/src/com/formulamanager/sokker/persistence/TeamPlayerDAO.java");
        int start = dao.indexOf("public void saveTrainingSnapshotsWithinTransaction");
        int end = dao.indexOf("public void saveRelationalSnapshot(", start);
        require(start >= 0 && end > start, "Weekly updates must use a dedicated incremental persistence path");
        String incremental = dao.substring(start, end);
        require(incremental.contains("\"ON CONFLICT DO UPDATE SET \"")
                        && incremental.contains("assistant_group_id=excluded.assistant_group_id")
                        && incremental.contains("player_tid=excluded.player_tid"),
                "Player metadata must be upserted without deleting its relational row");
        require(incremental.contains("AND round_no>=?"),
                "The database lookup must be restricted to snapshots at or after the update marker");
        require(incremental.contains("if (row.round.intValue() < lastUpdatedRound) continue;"),
                "Every incoming closed snapshot must be ignored before any database lookup");
        require(!incremental.contains("if (!isNew && row.round.intValue() < lastUpdatedRound)"),
                "Whether a closed snapshot exists must never affect the save decision");
        require(incremental.indexOf("if (row.round.intValue() < lastUpdatedRound) continue;")
                        < incremental.indexOf("Integer existingIndex = indexesByRound.get(roundKey);"),
                "Closed snapshots must be discarded before checking their persisted index");
        require(incremental.contains("SELECT COALESCE(MAX(snapshot_index),-1)"),
                "New mutable snapshots must receive an unused physical index without renumbering history");
        require(incremental.contains("SELECT snapshot_index,round_no FROM team_player_snapshot"),
                "Existing snapshot indices must be reused by their effective round");
        require(incremental.contains("DELETE FROM team_player_snapshot_extension"),
                "Only extensions belonging to the mutable snapshot may be replaced");
        int reclassStart = dao.indexOf("public void reconcileRecordTypeWithinTransaction");
        int reclassEnd = dao.indexOf("private static void updateRecordType", reclassStart);
        require(reclassStart >= 0 && reclassEnd > reclassStart,
                "Roster membership must be represented by in-place record-type reconciliation");
        String reclassification = dao.substring(reclassStart, reclassEnd);
        String quote = String.valueOf((char) 34);
        require(reclassification.contains("updateRecordType(c, " + quote + "team_player_relational" + quote)
                        && reclassification.contains("updateRecordType(c, " + quote + "team_player_snapshot" + quote)
                        && reclassification.contains("updateRecordType(c, " + quote + "team_player_snapshot_extension" + quote),
                "Changing roster membership must retain the player row, snapshots, and snapshot extensions");
        require(!incremental.contains("DELETE FROM team_player_relational"),
                "Incremental persistence must never delete the player dataset");
        require(!incremental.contains("DELETE FROM team_player_snapshot WHERE"),
                "Incremental persistence must never delete snapshot rows");
        require(dao.contains("ORDER BY pid,round_no DESC,snapshot_index"),
                "Snapshots must be loaded chronologically even when missing rounds are appended");
        require(!dao.contains("Non-contiguous player snapshot index"),
                "The loader must not require physical renumbering after inserting a missing historical round");
        String schema = read("sokker/src/com/formulamanager/sokker/persistence/SqliteDatabase.java");
        require(!schema.contains("CREATE TABLE IF NOT EXISTS team_player_record_visibility"),
                "The retired roster visibility table must not be recreated in the current schema");
        String update = read("sokker/src/com/formulamanager/sokker/persistence/AsistenteUpdateDAO.java");
        require(update.contains("saveTrainingSnapshotsWithinTransaction(connection, tid,"),
                "All four weekly datasets must use incremental persistence");
    }
    private static void newlyCreatedHistoricalSnapshotUsesTrainingAge() {
        com.formulamanager.sokker.entity.Jugador current = new com.formulamanager.sokker.entity.Jugador();
        current.setEdad(Integer.valueOf(28));
        current.setJornada(Integer.valueOf(1222));

        com.formulamanager.sokker.entity.Jugador previous = new com.formulamanager.sokker.entity.Jugador();
        previous.setEdad(Integer.valueOf(28));
        previous.setJornada(Integer.valueOf(1221));
        current.anyadir_original(previous);

        require(Integer.valueOf(27).equals(current.getOriginal().getEdad()),
                "The just-completed week must inherit getEdadEntrenamiento(), not the already-incremented current age");

        com.formulamanager.sokker.entity.Jugador inserted = new com.formulamanager.sokker.entity.Jugador();
        inserted.setEdad(Integer.valueOf(28));
        inserted.setJornada(Integer.valueOf(1222));
        com.formulamanager.sokker.entity.Jugador first = new com.formulamanager.sokker.entity.Jugador();
        first.setEdad(Integer.valueOf(28));
        inserted.insertar_inicio(first);
        require(Integer.valueOf(27).equals(inserted.getOriginal().getEdad()),
                "An inserted first historical snapshot must use the current player's training age");
    }

    private static void newlyCreatedHistoricalSnapshotUsesItsOwnAge() throws Exception {
        com.formulamanager.sokker.entity.Jugador current = new com.formulamanager.sokker.entity.Jugador();
        current.setEdad(Integer.valueOf(28));
        current.setJornada(Integer.valueOf(1222));
        Integer previousWeekAge = com.formulamanager.sokker.bo.AsistenteBO.calcular_edad_jornada(current, 1221);
        require(Integer.valueOf(27).equals(previousWeekAge),
                "A newly created snapshot for the previous season must use the previous age");
        Integer currentWeekAge = com.formulamanager.sokker.bo.AsistenteBO.calcular_edad_jornada(current, 1222);
        require(Integer.valueOf(28).equals(currentWeekAge),
                "The current open-week snapshot must keep the current age");
        String dao = read("sokker/src/com/formulamanager/sokker/dao/AsistenteDAO.java");
        require(dao.contains("week == j.getJornada().intValue() - 1")
                        && dao.contains("Integer.valueOf(j.getEdadEntrenamiento())"),
                "The just-completed training report week must use getEdadEntrenamiento()");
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
