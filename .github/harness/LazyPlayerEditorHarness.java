import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public final class LazyPlayerEditorHarness {
    public static void main(String[] args) throws Exception {
        String tag = read("sokker/WebContent/WEB-INF/tags/jugadores.tag");
        String page = read("sokker/WebContent/jsp/asistente/asistente.jsp");
        String servlet = read("sokker/src/com/formulamanager/sokker/servlets/Servlet.java");
        String editor = read("sokker/WebContent/WEB-INF/jsp/asistente/editar_jugador.jsp");

        require(!tag.contains("<div id=" + '"' + "editar" + '$' + "{j.pid}" + '"'),
                "The main player table must not render one editor form per player");
        require(page.contains("/servlet/editar_jugador?pid="),
                "The editor must be requested only when the user opens it");
        require(servlet.contains("public String editar_jugador(")
                        && servlet.contains("AsistenteBO.leer_jugador_resumen("),
                "The endpoint must use the single-player summary read, not the training-history detail read");
        require(servlet.contains("GrupoJugadorDAO.obtenerAsignaciones"),
                "The editor endpoint must load the current player-group assignment");
        require(editor.contains("name=" + '"' + "pid" + '"')
                        && editor.contains("name=" + '"' + "notas" + '"')
                        && editor.contains("name=" + '"' + "groupId" + '"')
                        && editor.contains("players.assistant_position")
                        && editor.contains("players.groups.label"),
                "The lazy fragment must retain player metadata and separate assistant position from group assignment");
        require(tag.contains("proyectar_jugador_click") && tag.contains("${j.pid})"),
                "The skills projection button must pass the selected player ID");
        require(page.contains("/servlet/proyeccion_jugador") && page.contains("$.getJSON"),
                "The projection dialog must load full training only after the user clicks its button");
        require(servlet.contains("public String proyeccion_jugador(")
                        && servlet.contains("jugador.calcular_entrenamiento2();")
                        && servlet.contains("jugador.calcular_talento2();"),
                "The on-demand projection endpoint must calculate talent from the full player history");
        System.out.println("LazyPlayerEditorHarness: OK");
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
