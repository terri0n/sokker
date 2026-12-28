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
        require(page.contains("name=" + '"' + "edad" + '"' + " required=" + '"' + "required" + '"')
                        && page.contains("'stamina', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 11, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'keeper', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'pace', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'defender', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'technique', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'playmaker', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'passing', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)")
                        && page.contains("'striker', sessionScope.usuario.def_tid > MAX_ID_SELECCION ? null : 0, sessionScope.usuario.numeros, 18, sessionScope.usuario.def_tid > MAX_ID_SELECCION)"),
                "Creating a test player must require age and all eight skills");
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
        require(editor.contains("'stamina', j.condicion, sessionScope.usuario.numeros, 11, j.pid <= 0)")
                        && editor.contains("'keeper', j.porteria, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'pace', j.rapidez, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'defender', j.defensa, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'technique', j.tecnica, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'playmaker', j.creacion, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'passing', j.pases, sessionScope.usuario.numeros, 18, j.pid <= 0)")
                        && editor.contains("'striker', j.anotacion, sessionScope.usuario.numeros, 18, j.pid <= 0)"),
                "Editing a test player must require all eight skills");
        String playerEntity = read("sokker/src/com/formulamanager/sokker/entity/Jugador.java");
        require(playerEntity.contains("if (required && indice == null)")
                        && playerEntity.contains("(i.equals(indice) ? " + '"' + "selected" + '"' + " : " + '"' + '"' + ")"),
                "Required skill selects must preserve existing values and use a blank placeholder only for new players");
        String save = read("sokker/src/com/formulamanager/sokker/acciones/asistente/Grabar.java");
        require(save.contains("final boolean jugadorPrueba = pid == null || pid.intValue() <= 0;")
                        && save.contains("(pid == null && edad == null)")
                        && save.contains("jugadorPrueba && (condicion == null")
                        && save.contains("else if (pid.intValue() <= 0)")
                        && save.contains("j_nuevo = j_anterior;")
                        && save.contains("|| jugadorPrueba)"),
                "Server validation and saving must cover both new and persisted PID 0 test players");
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
