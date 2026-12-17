import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

public class ColorAssignmentHarness {
    public static void main(String[] args) throws Exception {
        Path servletPath = Paths.get("sokker/src/com/formulamanager/sokker/acciones/asistente/Cambiar_color.java");
        require(Files.exists(servletPath),
                "Color assignment endpoint source is missing: /asistente/cambiar_color would return 404 on a clean build");

        String servlet = new String(Files.readAllBytes(servletPath), StandardCharsets.UTF_8);
        String dao = read("sokker/src/com/formulamanager/sokker/persistence/TeamPlayerDAO.java");
        String bo = read("sokker/src/com/formulamanager/sokker/bo/AsistenteBO.java");
        String jsp = read("sokker/WebContent/jsp/asistente/asistente.jsp");
        String editor = read("sokker/WebContent/WEB-INF/jsp/asistente/editar_jugador.jsp");

        require(servlet.contains("@WebServlet(\"/asistente/cambiar_color\")"),
                "Color assignment servlet must expose /asistente/cambiar_color");
        require(servlet.contains("AsistenteBO.cambiar_color_jugadores"),
                "Color assignment must use the focused BO persistence operation");
        require(!servlet.contains("Navegador") && !servlet.contains("obtener_jornada"),
                "Changing local display colors must not require a Sokker login or API request");
        require(bo.contains("updatePlayerColors") && dao.contains("UPDATE team_player_relational SET color=?"),
                "Color assignment must update only the selected relational color fields");
        require(dao.contains("snapshot_round=0 AND pid=?"),
                "Color assignment must be scoped to the selected live player dataset");
        require(jsp.contains("/asistente/cambiar_color?color="),
                "Assistant UI must keep pointing to the color assignment endpoint");
        require(editor.contains("name=" + '"' + "color" + '"'),
                "The individual player editor must retain its color input");

        System.out.println("Color assignment harness OK");
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
