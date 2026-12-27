import java.io.File;
import java.nio.file.Files;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.bo.EquipoBO.TIPO_ENTRENAMIENTO;
import com.formulamanager.sokker.dao.GrupoJugadorDAO;
import com.formulamanager.sokker.entity.Jugador;
import com.formulamanager.sokker.entity.Usuario;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;

/** Verifies the per-skill current-level window used by the roster near-POP indicators. */
public final class NearPopTrainingHistoryHarness {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("near-pop-training").toFile();
        File factorx = Files.createTempDirectory("near-pop-factorx").toFile();
        SqlitePersistence.initialize(root, factorx);
        SqliteDatabase database = new SqliteDatabase(SqlitePersistence.getAsistenteDatabaseFile(), true);
        TeamPlayerDAO dao = new TeamPlayerDAO(database);
        Usuario owner = new Usuario(Integer.valueOf(123), "Current Club");
        owner.setTid(Integer.valueOf(123));
        owner.setLogin("near-pop-current");

        Jugador current = snapshot(9001, 123, 1200, owner, 7, 8, 6);
        Jugador round1187 = snapshot(9001, 123, 1187, owner, 6, 8, 6);
        Jugador round1174 = snapshot(9001, 123, 1174, owner, 7, 9, 6);
        Jugador round1161 = snapshot(9001, 123, 1161, owner, 7, 7, 6);
        Jugador round1148 = snapshot(9001, 123, 1148, owner, 7, 9, 6);
        current.setOriginal(round1187);
        round1187.setOriginal(round1174);
        round1174.setOriginal(round1161);
        round1161.setOriginal(round1148);
        Map<Integer, TeamPlayerRecord> records = new LinkedHashMap<Integer, TeamPlayerRecord>();
        records.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(current, 123));
        dao.saveRelational(123, "PLAYER", records);

        Jugador seller = snapshot(9001, 456, 1300, owner, 18, 18, 18);
        Map<Integer, TeamPlayerRecord> sellerRecords = new LinkedHashMap<Integer, TeamPlayerRecord>();
        sellerRecords.put(Integer.valueOf(9001), TeamPlayerRecord.fromEntity(seller, 456));
        dao.saveRelational(456, "PLAYER", sellerRecords);

        Map<Integer, TeamPlayerRecord> roster = dao.loadRelationalSummary(123, "PLAYER");
        TeamPlayerRecord summary = roster.get(Integer.valueOf(9001));
        require(summary != null && summary.snapshots.size() == 2,
                "Roster summary must load only the current and previous weekly snapshots");
        require(summary.snapshots.get(0).round.intValue() == 1200
                        && summary.snapshots.get(1).round.intValue() == 1187,
                "Roster summary did not retain the latest two weekly snapshots in order");
        Jugador summaryPlayer = summary.toSummaryEntity(owner, null);
        require(summaryPlayer.getOriginal() != null
                        && Integer.valueOf(1187).equals(summaryPlayer.getOriginal().getJornada())
                        && summaryPlayer.getOriginal().getOriginal() == null,
                "Roster entity must expose the last week's skill values without older training history");
        SqlitePersistence.shutdown();
        delete(root);
        delete(factorx);
    }

    @SuppressWarnings("unchecked")
    private static void verifyFormerClubBoundary(Usuario owner) throws Exception {
        Jugador current = snapshot(9002, 123, 1200, owner, 7, 8, 6);
        Jugador local = snapshot(9002, 123, 1187, owner, 7, 8, 6);
        Jugador seller = snapshot(9002, 456, 1174, owner, 7, 18, 6);
        current.setMinutos(null);
        local.setMinutos(null);
        seller.setMinutos(null);
        current.setOriginal(local);
        local.setOriginalCompartido(seller);

        Method build = Jugador.class.getDeclaredMethod("calcular_entrenamiento_cerca2_desde_cadena");
        build.setAccessible(true);
        build.invoke(current);
        Field field = Jugador.class.getDeclaredField("total_entrenamientos_cerca2");
        field.setAccessible(true);
        HashMap<TIPO_ENTRENAMIENTO, List<Jugador.Entrenamiento>> groups =
                (HashMap<TIPO_ENTRENAMIENTO, List<Jugador.Entrenamiento>>) field.get(current);
        List<Jugador.Entrenamiento> speedGroups = groups.get(TIPO_ENTRENAMIENTO.Rapidez);
        boolean localIncluded = false;
        boolean sellerIncluded = false;
        if (speedGroups != null) {
            for (Jugador.Entrenamiento group : speedGroups) {
                for (Jugador snapshot : group.jornadas) {
                    if (Integer.valueOf(1187).equals(snapshot.getJornada())) localIncluded = true;
                    if (Integer.valueOf(1174).equals(snapshot.getJornada())) sellerIncluded = true;
                }
            }
        }
        require(localIncluded, "The current club's last completed training snapshot was excluded");
        require(!sellerIncluded, "Former-club training leaked through the in-memory history chain");
    }

    private static Jugador snapshot(int pid, int tid, int round, Usuario owner,
            int condition, int speed, int passing) throws Exception {
        Jugador player = new Jugador();
        player.setPid(Integer.valueOf(pid));
        player.setTid(Integer.valueOf(tid));
        player.setNombre("Near POP Test");
        player.setGrupoId(Integer.valueOf(GrupoJugadorDAO.obtenerGrupoPredeterminado("OTRA").getId()));
        player.setUsuario(owner);
        player.setJornada(Integer.valueOf(round));
        player.setEdad(Integer.valueOf(20));
        player.setValor(Integer.valueOf(1000));
        player.setCondicion(Integer.valueOf(condition));
        player.setRapidez(Integer.valueOf(speed));
        player.setPases(Integer.valueOf(passing));
        player.setPorteria(Integer.valueOf(5));
        player.setTecnica(Integer.valueOf(5));
        player.setDefensa(Integer.valueOf(5));
        player.setCreacion(Integer.valueOf(5));
        player.setAnotacion(Integer.valueOf(5));
        player.setLesion(Integer.valueOf(0));
        player.setMinutos(Float.valueOf(80f));
        player.setDemarcacion_entrenamiento(Jugador.DEMARCACION.MID);
        return player;
    }

    private static void assertRounds(List<TeamPlayerRecord.Snapshot> snapshots, int... expected) {
        if (expected.length == 0) {
            require(snapshots == null || snapshots.isEmpty(),
                    "A skill with a lower boundary returned old training rows");
            return;
        }
        require(snapshots != null && snapshots.size() == expected.length,
                "Unexpected number of snapshots for a skill: " + (snapshots == null ? 0 : snapshots.size()));
        for (int i = 0; i < expected.length; i++) {
            require(snapshots.get(i).round.intValue() == expected[i],
                    "Unexpected training round at index " + i + ": " + snapshots.get(i).round);
        }
    }

    private static void delete(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        file.delete();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
