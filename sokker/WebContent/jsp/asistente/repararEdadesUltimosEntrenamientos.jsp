<%@ page import="java.io.File" %>
<%@ page import="java.io.IOException" %>
<%@ page import="java.util.ArrayList" %>
<%@ page import="java.util.Calendar" %>
<%@ page import="java.util.LinkedHashMap" %>
<%@ page import="java.util.List" %>
<%@ page import="java.util.Map" %>
<%@ page import="java.util.UUID" %>
<%@ page import="com.formulamanager.sokker.entity.Jugador" %>
<%@ page import="com.formulamanager.sokker.entity.Usuario" %>
<%@ page import="com.formulamanager.sokker.persistence.SqlitePersistence" %>
<%@ page import="com.formulamanager.sokker.persistence.SqliteDatabase" %>
<%@ page import="com.formulamanager.sokker.persistence.TeamPlayerDAO" %>
<%@ page import="com.formulamanager.sokker.persistence.TeamPlayerRecord" %>
<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>

<%!
    /*
     * Reparación puntual y manual para el cambio de temporada de septiembre
     * de 2026. Opera exclusivamente sobre TeamPlayerRecord y sus snapshots
     * relacionales; no reconstruye ni vuelve a escribir CSV/Properties.
     *
     * La edad de la semana de referencia pertenece a su propia temporada.
     * Desde ella se reconstruyen los snapshots existentes hasta la semana 976,
     * respetando el ciclo confirmado de temporadas de 13 semanas anclado en
     * 1209. No se inventan snapshots ausentes ni se toca ninguna semana
     * anterior a 976. La transformación es idempotente.
     */
    private static final int MIN_CLUB_TID_REPAIR = 801;

    private int seasonIndex(int week) {
        return Math.floorDiv(week - 1209, 13);
    }

    private Integer expectedAge(int latestWeek, int latestAge, int snapshotWeek) {
        if (latestWeek != 1210 && latestWeek != 1209 && latestWeek != 1208) return null;
        if (snapshotWeek < 976 || snapshotWeek > latestWeek) return null;
        return Integer.valueOf(latestAge + seasonIndex(snapshotWeek) - seasonIndex(latestWeek));
    }

    private long startOfTodayMillis() {
        Calendar today = Calendar.getInstance();
        today.set(Calendar.HOUR_OF_DAY, 0);
        today.set(Calendar.MINUTE, 0);
        today.set(Calendar.SECOND, 0);
        today.set(Calendar.MILLISECOND, 0);
        return today.getTimeInMillis();
    }

    private RepairSummary repairDatabase(File databaseFile) throws IOException {
        if (databaseFile == null || !databaseFile.isFile())
            throw new IOException("No existe la base de datos SQLite de Asistente");
        TeamPlayerDAO dao = new TeamPlayerDAO(new SqliteDatabase(databaseFile, true));
        List<Integer> tids;
        long startOfToday = startOfTodayMillis();
        long startOfTomorrow = startOfToday + 24L * 60L * 60L * 1000L;
        try {
            // team_player_document.updated_at is written when the current PLAYER
            // dataset is saved. Use the server's local day and exclude older
            // teams, backups, and national-team datasets.
            tids = dao.listTeamIdsUpdatedBetween(startOfToday, startOfTomorrow);
        } catch (java.sql.SQLException e) {
            throw new IOException("No se pueden listar los equipos actualizados hoy en SQLite", e);
        }

        RepairSummary summary = new RepairSummary();
        for (Integer tid : tids) {
            if (tid == null || tid.intValue() < MIN_CLUB_TID_REPAIR) continue;
            summary.scannedTeams++;
            FileRepairResult result = repairTeam(dao, tid.intValue());
            summary.modifiedFiles += result.modified ? 1 : 0;
            summary.modifiedPlayers += result.modifiedPlayers;
            summary.modifiedSnapshots += result.modifiedSnapshots;
            summary.concurrentSkips += result.concurrentSkip ? 1 : 0;
        }
        return summary;
    }

    private FileRepairResult repairTeam(TeamPlayerDAO dao, int tid) throws IOException {
        Map<Integer, TeamPlayerRecord> original;
        try {
            original = dao.loadRelational(tid, "PLAYER", 0);
        } catch (java.sql.SQLException e) {
            throw new IOException("No se pueden leer los jugadores del equipo " + tid, e);
        }
        if (original.isEmpty()) return new FileRepairResult(false, false, 0, 0);

        Map<Integer, TeamPlayerRecord> updated = new LinkedHashMap<Integer, TeamPlayerRecord>();
        int modifiedPlayers = 0;
        int modifiedSnapshots = 0;
        for (Map.Entry<Integer, TeamPlayerRecord> entry : original.entrySet()) {
            TeamPlayerRecord record = entry.getValue();
            Jugador player = record.toEntity(null, null);
            int changes = repairPlayer(player);
            if (changes > 0) {
                modifiedPlayers++;
                modifiedSnapshots += changes;
            }
            updated.put(entry.getKey(), changes > 0 ? TeamPlayerRecord.fromEntity(player, tid) : record);
        }
        if (modifiedSnapshots == 0) return new FileRepairResult(false, false, 0, 0);

        try {
            if (!dao.replaceRelationalSnapshotIfUnchanged(tid, "PLAYER", 0, original, updated))
                return new FileRepairResult(false, true, 0, 0);
        } catch (java.sql.SQLException e) {
            throw new IOException("No se pudo guardar la reparación relacional del equipo " + tid, e);
        }
        return new FileRepairResult(true, false, modifiedPlayers, modifiedSnapshots);
    }

    private int repairPlayer(Jugador player) {
        if (player == null || player.getJornada() == null || player.getEdad() == null) return 0;
        int latestWeek = player.getJornada().intValue();
        int latestAge = player.getEdad().intValue();
        if (latestWeek != 1210 && latestWeek != 1209 && latestWeek != 1208) return 0;

        List<Jugador> snapshots = new ArrayList<Jugador>();
        int previousWeek = Integer.MAX_VALUE;
        Jugador current = player;
        while (current != null) {
            if (current.getJornada() == null || current.getEdad() == null) return 0;
            int week = current.getJornada().intValue();
            if (week >= previousWeek) return 0;
            previousWeek = week;
            snapshots.add(current);
            current = current.getOriginal();
        }

        int modified = 0;
        for (Jugador snapshot : snapshots) {
            Integer expected = expectedAge(latestWeek, latestAge, snapshot.getJornada().intValue());
            if (expected != null && snapshot.getEdad().intValue() != expected.intValue()) {
                snapshot.setEdad(expected);
                modified++;
            }
        }
        return modified;
    }

    private void selfTestRepair() {
        int[][] weeks1210 = {{1210,25},{1209,24},{1208,25},{1196,23},{1195,24},{1183,21},
                {1182,23},{1170,20},{1169,19},{1001,15},{1000,14},{993,13},{992,12},
                {988,11},{987,10},{976,9},{975,19}};
        Jugador first = playerChain(77, weeks1210);
        requireRepair(repairPlayer(first) == 15, "La referencia 1210 debe reparar los 15 snapshots desde 976");
        requireRepair(first.getOriginal().getEdad().intValue() == 25
                && first.getOriginal().getOriginal().getEdad().intValue() == 24,
                "La reparación 1210 no reconstruyó las edades de las semanas anteriores");
        Jugador unchanged = playerChain(77, weeks1210);
        requireRepair(repairPlayer(unchanged) == 15, "El autotest debe repetir la misma transformación sobre una copia");
        requireRepair(repairPlayer(first) == 0, "La reparación debe ser idempotente");
        requireRepair(first.getOriginal().getOriginal().getOriginal().getOriginal().getOriginal()
                .getOriginal().getOriginal().getOriginal().getOriginal().getOriginal().getOriginal()
                .getOriginal().getOriginal().getOriginal().getOriginal().getEdad().intValue() == 7,
                "La semana 976 debe quedar reparada");
        requireRepair(first.getOriginal().getOriginal().getOriginal().getOriginal().getOriginal()
                .getOriginal().getOriginal().getOriginal().getOriginal().getOriginal().getOriginal()
                .getOriginal().getOriginal().getOriginal().getOriginal().getOriginal().getEdad().intValue() == 19,
                "La semana 975 no debe modificarse");

        Jugador latest1209 = playerChain(88, new int[][] {
                {1209,30},{1208,30},{1196,28},{1195,29},{1183,27},{1182,28},{1170,26},{1169,26}});
        requireRepair(repairPlayer(latest1209) == 6
                && latest1209.getOriginal().getEdad().intValue() == 29,
                "La referencia 1209 debe aplicar los límites de temporada correctos");
        Jugador latest1208 = playerChain(99, new int[][] {
                {1208,24},{1196,23},{1195,24},{1183,22},{1182,23},{1170,20},{1169,19},{976,12},{975,18}});
        requireRepair(repairPlayer(latest1208) == 7
                && latest1208.getOriginal().getEdad().intValue() == 24,
                "La referencia 1208 debe conservar su temporada y reparar hasta 976");
        Jugador unsupported = playerChain(100, new int[][] {{1211,31},{1210,30},{1208,29},{1195,28}});
        requireRepair(repairPlayer(unsupported) == 0 && unsupported.getOriginal().getEdad().intValue() == 30,
                "No se debe reparar un jugador cuya última semana no sea 1210, 1209 o 1208");
    }

    private Jugador playerChain(int pid, int[][] values) {
        Usuario owner = new Usuario(Integer.valueOf(999), "Repair test");
        Jugador root = null;
        Jugador previous = null;
        for (int[] value : values) {
            Jugador snapshot = new Jugador(Integer.valueOf(pid), "Repair " + pid,
                    Integer.valueOf(value[1]), Integer.valueOf(1000), Integer.valueOf(999), owner);
            snapshot.setJornada(Integer.valueOf(value[0]));
            snapshot.setEdad(Integer.valueOf(value[1]));
            if (root == null) root = snapshot;
            if (previous != null) previous.setOriginal(snapshot);
            previous = snapshot;
        }
        return root;
    }

    private void requireRepair(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private String escapeHtmlRepair(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static final class RepairSummary {
        int scannedTeams;
        int modifiedFiles;
        int modifiedPlayers;
        int modifiedSnapshots;
        int concurrentSkips;
    }

    private static final class FileRepairResult {
        final boolean modified;
        final boolean concurrentSkip;
        final int modifiedPlayers;
        final int modifiedSnapshots;
        FileRepairResult(boolean modified, boolean concurrentSkip, int modifiedPlayers, int modifiedSnapshots) {
            this.modified=modified; this.concurrentSkip=concurrentSkip;
            this.modifiedPlayers=modifiedPlayers; this.modifiedSnapshots=modifiedSnapshots;
        }
    }
%>

<%
    if (session.getAttribute("usuario") == null) {
        response.sendRedirect(request.getContextPath() + "/asistente");
        return;
    }
    if (session.getAttribute("admin") == null) {
        response.sendError(HttpServletResponse.SC_FORBIDDEN);
        return;
    }

    File database = SqlitePersistence.getAsistenteDatabaseFile();
    String result = null;
    String error = null;
    String csrf = (String) session.getAttribute("repairTrainingAgesCsrf20260924");

    try {
        selfTestRepair();
    } catch (Throwable e) {
        error = "El autotest de la reparación ha fallado: " + e.getClass().getName() + ": " + e.getMessage();
    }

    if (error == null && "POST".equalsIgnoreCase(request.getMethod())) {
        String supplied = request.getParameter("csrf");
        if (csrf == null || supplied == null || !csrf.equals(supplied)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        session.removeAttribute("repairTrainingAgesCsrf20260924");
        try {
            RepairSummary summary = repairDatabase(database);
            if (summary.concurrentSkips == 0) {
                result = "Reparación terminada. Equipos revisados: " + summary.scannedTeams
                        + ", equipos modificados: " + summary.modifiedFiles
                        + ", jugadores corregidos: " + summary.modifiedPlayers
                        + ", edades corregidas: " + summary.modifiedSnapshots + ".";
            } else {
                error = "Durante la reparación " + summary.concurrentSkips
                        + " equipo(s) cambiaron mientras se procesaban. Los equipos concurrentes se dejaron intactos."
                        + " Repite la ejecución cuando no haya actualizaciones en curso; los ya reparados no volverán a cambiar.";
            }
        } catch (Throwable e) {
            error = e.getClass().getName() + ": " + e.getMessage();
        }
    }

    csrf = UUID.randomUUID().toString();
    session.setAttribute("repairTrainingAgesCsrf20260924", csrf);
%>
<!DOCTYPE html>
<html>
<head>
    <meta charset="UTF-8">
    <title>Reparar edades de entrenamientos</title>
</head>
<body>
<% if (error != null) { %>
    <h2>Error</h2>
    <pre><%= escapeHtmlRepair(error) %></pre>
<% } else if (result != null) { %>
    <h2><%= escapeHtmlRepair(result) %></h2>
<% } %>

<h2>Reparar edades históricas de entrenamientos</h2>
<p>Herramienta puntual de administración. Está pensada para ejecutarse manualmente y retirarse después.</p>
<p>Solo procesa clubes cuya plantilla actual se haya guardado hoy, según la zona horaria local del servidor. Los equipos actualizados en otros días quedan intactos.</p>
<p>Para cada jugador toma como edad válida la de su última semana guardada, siempre que sea 1210, 1209 o 1208.</p>
<p>La semana de referencia conserva su edad en toda su temporada. A partir de ahí reconstruye hacia atrás todos los snapshots existentes hasta la semana 976, restando un año únicamente al cruzar cada límite de temporada de 13 semanas.</p>
<p>No modifica la semana 975 ni ninguna anterior, no inventa snapshots ausentes y no toca otros campos.</p>
<p>La operación es idempotente: si se ejecuta otra vez sobre los mismos datos, no vuelve a modificar las edades.</p>
<p>No utiliza backups como referencia ni crea copias auxiliares.</p>
<form method="post">
    <input type="hidden" name="csrf" value="<%= escapeHtmlRepair(csrf) %>">
    <button type="submit">Ejecutar reparación</button>
</form>
</body>
</html>
