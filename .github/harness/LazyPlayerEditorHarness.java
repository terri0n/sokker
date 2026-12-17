import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class LazyPlayerEditorHarness {
    public static void main(String[] args) throws Exception {
        String tag = read("sokker/WebContent/WEB-INF/tags/jugadores.tag");
        String page = read("sokker/WebContent/jsp/asistente/asistente.jsp");
        String servlet = read("sokker/src/com/formulamanager/sokker/servlets/Servlet.java");
        String editor = read("sokker/WebContent/WEB-INF/jsp/asistente/editar_jugador.jsp");
        String saveServlet = read("sokker/src/com/formulamanager/sokker/acciones/asistente/Grabar.java");

        require(!tag.contains("<div id=" + '"' + "editar" + '$' + "{j.pid}" + '"'),
                "The main player table must not render one editor form per player");
        require(page.contains("/servlet/editar_jugador?pid="),
                "The editor must be requested only when the user opens it");
        require(servlet.contains("public String editar_jugador(")
                        && servlet.contains("AsistenteBO.leer_jugador_resumen("),
                "The endpoint must use the single-player summary read, not the training-history detail read");
        require(servlet.contains("GrupoJugadorDAO.obtenerAsignaciones"),
                "The editor endpoint must load the current player-group assignment");
        require(editor.contains("despDemarcacion_asistente(j.demarcacion")
                        && editor.contains("cambiar_grupo_jugador")
                        && editor.contains("name=" + '"' + "color" + '"'),
                "The lazy fragment must keep assistant demarcation, custom group and color as separate fields");
        require(saveServlet.contains("demarcacionParam == null")
                        && saveServlet.contains("if (demarcacion != null) j_nuevo.setDemarcacion(demarcacion)"),
                "Saving the editor must tolerate older forms without a demarcation parameter and preserve the stored value");
        System.out.println("LazyPlayerEditorHarness: OK");
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
