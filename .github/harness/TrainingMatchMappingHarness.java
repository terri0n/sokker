import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.formulamanager.sokker.auxiliares.SokkerXmlCompat;
import com.formulamanager.sokker.entity.Jugador;

public class TrainingMatchMappingHarness {
    public static void main(String[] args) throws Exception {
        rejectsMissingTiming();
        rejectsMissingFormation();
        rejectsMissingPlayerId();
        rejectsMissingLeagueId();
        rejectsMissingFinishedState();
        rejectsPageMatchMissingId();
        rejectsUnresolvableWeekDay();
        mapsDocumentedSokkerMatchDateStructure();
        mapsDocumentedMatchReportPlayerFields();
        recognizesInternationalCupAsOfficialTraining();
        mapsUnknownOfficialCompetitionToLegacyOfficialLeague();
        rejectsIncompleteLeagueJson();
        promotedJuniorTalentUsesHistoricalLookup();
        trainingPointsPopupUsesWholePercentage();
        advancedTrainingUsesNinetyThreeInternalPoints();
        trainingEffectivenessCapsAtHundred();
    }

    private static void rejectsMissingTiming() {
        Map<String, Object> player = completePlayer();
        player.remove("minuteIn");

        String xml = SokkerXmlCompat.buildMatchReportXml(report(player));
        if (xml != null) {
            throw new AssertionError("Incomplete player timing must reject the JSON compatibility mapping instead of silently omitting the player");
        }
    }

    private static void rejectsMissingFormation() {
        Map<String, Object> player = completePlayer();
        player.remove("formation");

        String xml = SokkerXmlCompat.buildMatchReportXml(report(player));
        if (xml != null) {
            throw new AssertionError("Missing player formation must reject the JSON compatibility mapping instead of silently omitting the player");
        }
    }

    private static void rejectsMissingPlayerId() {
        Map<String, Object> player = completePlayer();
        player.remove("playerId");

        String xml = SokkerXmlCompat.buildMatchReportXml(report(player));
        if (xml != null) {
            throw new AssertionError("Missing player id must reject the JSON compatibility mapping instead of silently omitting the player");
        }
    }

    private static void rejectsMissingLeagueId() {
        Map<String, Object> player = completePlayer();
        String xml = SokkerXmlCompat.buildMatchReportXml(reportWithoutCompetition(player));
        if (xml != null) {
            throw new AssertionError("Missing league id must reject the JSON compatibility mapping instead of inventing leagueID=0");
        }
    }

    private static void rejectsMissingFinishedState() {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("id", Integer.valueOf(987));
        Map<String, Object> gameDay = new LinkedHashMap<String, Object>();
        gameDay.put("week", Integer.valueOf(12));
        gameDay.put("day", Integer.valueOf(3));
        Map<String, Object> time = new LinkedHashMap<String, Object>();
        time.put("gameDay", gameDay);
        match.put("time", time);
        List<Object> matches = new ArrayList<Object>();
        matches.add(match);

        String xml = SokkerXmlCompat.buildMatchesXml(matches);
        if (xml != null) {
            throw new AssertionError("Missing match finished state must reject the JSON compatibility mapping instead of assuming isFinished=0");
        }
    }

    private static void rejectsPageMatchMissingId() throws Exception {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("week", Integer.valueOf(12));
        match.put("day", Integer.valueOf(3));
        match.put("wasPlayed", Boolean.TRUE);

        List<Object> pageMatches = new ArrayList<Object>();
        pageMatches.add(match);
        Map<String, Object> page = new LinkedHashMap<String, Object>();
        page.put("matches", pageMatches);

        List<Object> collected = new ArrayList<Object>();
        Set<Integer> ids = new HashSet<Integer>();
        Method agregarPartidos = SokkerXmlCompat.class.getDeclaredMethod("agregarPartidos", Object.class, List.class, Set.class);
        agregarPartidos.setAccessible(true);
        try {
            agregarPartidos.invoke(null, page, collected, ids);
            throw new AssertionError("A page match without id must fail immediately");
        } catch (java.lang.reflect.InvocationTargetException expected) {
            if (!(expected.getCause() instanceof java.io.IOException)) throw expected;
        }
    }

    private static void rejectsUnresolvableWeekDay() {
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("id", Integer.valueOf(988));
        Map<String, Object> time = new LinkedHashMap<String, Object>();
        time.put("wasPlayed", Boolean.TRUE);
        match.put("time", time);
        List<Object> matches = new ArrayList<Object>();
        matches.add(match);

        String xml = SokkerXmlCompat.buildMatchesXml(matches);
        if (xml != null) {
            throw new AssertionError("A match without resolvable week/day must reject the JSON compatibility mapping instead of disappearing from the match list");
        }
    }

    private static void mapsDocumentedMatchReportPlayerFields() {
        String xml = SokkerXmlCompat.buildMatchReportXml(report(completePlayer()));
        if (xml == null
                || !xml.contains("<leagueID>123</leagueID>")
                || !xml.contains("<playerID>456</playerID>")
                || !xml.contains("<number>8</number>")
                || !xml.contains("<timeIn>0</timeIn>")
                || !xml.contains("<timeOut>90</timeOut>")
                || !xml.contains("<formation>1</formation>")
                || !xml.contains("<rating>65</rating>")) {
            throw new AssertionError("Match report mapping must preserve the documented player slot, minutes, formation and rating");
        }
    }

    // Regression for /api/league payloads with type.code=13 (international cup).
    private static void recognizesInternationalCupAsOfficialTraining() throws Exception {
        String source = new String(Files.readAllBytes(Paths.get(
                "sokker/src/com/formulamanager/sokker/bo/AsistenteBO.java")), StandardCharsets.UTF_8);
        if (!source.contains("tipo == 13")) {
            throw new AssertionError("Sokker league type 13 (international cup) must use official training percentage");
        }
    }

    private static void mapsUnknownOfficialCompetitionToLegacyOfficialLeague() {
        Map<String, Object> type = new LinkedHashMap<String, Object>();
        type.put("code", Integer.valueOf(99));
        Map<String, Object> league = new LinkedHashMap<String, Object>();
        league.put("type", type);
        league.put("official", Boolean.TRUE);

        String xml = SokkerXmlCompat.buildLeagueXml(league);
        if (!xml.contains("<type>0</type><isOfficial>1</isOfficial>")) {
            throw new AssertionError("Unknown official Sokker competition types must map to the legacy official-league representation instead of breaking training calculation: " + xml);
        }
    }

    private static void rejectsIncompleteLeagueJson() {
        Map<String, Object> league = new LinkedHashMap<String, Object>();
        league.put("official", Boolean.TRUE);
        if (SokkerXmlCompat.buildLeagueXml(league) != null) {
            throw new AssertionError("A league without type.code must fail instead of silently inheriting the legacy default");
        }
    }

    private static void promotedJuniorTalentUsesHistoricalLookup() throws Exception {
        String tag = new String(Files.readAllBytes(Paths.get(
                "sokker/WebContent/WEB-INF/tags/jugadores.tag")), StandardCharsets.UTF_8);
        String servlet = new String(Files.readAllBytes(Paths.get(
                "sokker/src/com/formulamanager/sokker/servlets/Servlet.java")), StandardCharsets.UTF_8);

        if (!tag.contains("grafica_ajax($(this), 'talento', ${j.juvenil.pid}, 1);")) {
            throw new AssertionError("Promoted-junior talent graph must request historical junior data");
        }
        if (!servlet.contains("\"1\".equals(request.getParameter(\"historico\"))")) {
            throw new AssertionError("datos_grafica must honor the explicit historico=1 override used by first-team talent links");
        }
    }

    private static void trainingPointsPopupUsesWholePercentage() throws Exception {
        String jsp = new String(Files.readAllBytes(Paths.get(
                "sokker/WebContent/jsp/asistente/asistente.jsp")), StandardCharsets.UTF_8);

        if (!jsp.contains("$(\"input[name='puntos_entrenamiento']\").val(Math.min(100, Math.floor(puntos_entrenamiento)));")) {
            throw new AssertionError("Training points popup must display a whole percentage capped at 100");
        }
    }

    private static void advancedTrainingUsesNinetyThreeInternalPoints() {
        Jugador jugador = new Jugador(Integer.valueOf(1), "Test", Integer.valueOf(20), Integer.valueOf(0), Integer.valueOf(1), null);
        jugador.setEntrenamiento_avanzado(true);

        jugador.setMinutos(Float.valueOf(50f));
        assertClose(0f, jugador.getPuntos_entrenamiento(), "Advanced training baseline must equal zero internal match points");

        jugador.setMinutos(Float.valueOf(96.5f));
        assertClose(93f, jugador.getPuntos_entrenamiento(), "One full official match must equal 93 internal points at 96.5% effectiveness");

        jugador.setMinutos(Float.valueOf(100f));
        assertClose(186f, jugador.getPuntos_entrenamiento(), "100% advanced effectiveness must equal two full official matches");
    }

    private static void trainingEffectivenessCapsAtHundred() throws Exception {
        Method method;
        try {
            method = Jugador.class.getDeclaredMethod("getEfectividad_entrenamiento", float.class, boolean.class);
        } catch (NoSuchMethodException e) {
            throw new AssertionError("Training point conversion must have one shared inverse so match accumulation cannot diverge from getPuntos_entrenamiento", e);
        }
        method.setAccessible(true);

        assertClose(50f, invokeEffectiveness(method, 0f, true), "Advanced training without match points must retain the 50% baseline");
        assertClose(96.5f, invokeEffectiveness(method, 93f, true), "One full official match must produce 96.5% advanced effectiveness");
        assertClose(100f, invokeEffectiveness(method, 186f, true), "Two full official matches must produce 100% advanced effectiveness");
        assertClose(100f, invokeEffectiveness(method, 279f, true), "Extra official match points must never exceed 100% advanced effectiveness");
        assertClose(93f, invokeEffectiveness(method, 93f, false), "One full official match must retain 93% normal effectiveness");
        assertClose(100f, invokeEffectiveness(method, 186f, false), "Two full official matches must produce 100% normal effectiveness");
        assertClose(100f, invokeEffectiveness(method, 279f, false), "Extra official match points must never exceed 100% normal effectiveness");
    }

    private static float invokeEffectiveness(Method method, float points, boolean advanced) throws Exception {
        return ((Number) method.invoke(null, Float.valueOf(points), Boolean.valueOf(advanced))).floatValue();
    }

    private static void assertClose(float expected, float actual, String message) {
        if (Math.abs(expected - actual) > 0.0001f) {
            throw new AssertionError(message + ": expected " + expected + " but got " + actual);
        }
    }

    private static Map<String, Object> completePlayer() {
        Map<String, Object> player = playerWithId();
        player.put("number", Integer.valueOf(8));
        player.put("minuteIn", Integer.valueOf(0));
        player.put("minuteOut", Integer.valueOf(90));
        player.put("rating", Integer.valueOf(65));
        Map<String, Object> formation = new LinkedHashMap<String, Object>();
        formation.put("code", Integer.valueOf(1));
        player.put("formation", formation);
        return player;
    }

    private static Map<String, Object> playerWithId() {
        Map<String, Object> player = new LinkedHashMap<String, Object>();
        player.put("playerId", Integer.valueOf(456));
        return player;
    }

    private static Map<String, Object> report(Map<String, Object> player) {
        Map<String, Object> report = reportWithoutCompetition(player);
        Map<String, Object> competition = new LinkedHashMap<String, Object>();
        competition.put("leagueId", Integer.valueOf(123));
        report.put("competition", competition);
        return report;
    }

    private static Map<String, Object> reportWithoutCompetition(Map<String, Object> player) {
        Map<String, Object> home = new LinkedHashMap<String, Object>();
        List<Object> homePlayers = new ArrayList<Object>();
        homePlayers.add(player);
        home.put("players", homePlayers);
        Map<String, Object> away = new LinkedHashMap<String, Object>();
        away.put("players", new ArrayList<Object>());
        Map<String, Object> report = new LinkedHashMap<String, Object>();
        report.put("home", home);
        report.put("away", away);
        return report;
    }

    private static void mapsDocumentedSokkerMatchDateStructure() {
        Map<String, Object> gameDay = new LinkedHashMap<String, Object>();
        gameDay.put("week", Integer.valueOf(1200));
        gameDay.put("day", Integer.valueOf(5));
        Map<String, Object> time = new LinkedHashMap<String, Object>();
        time.put("gameDay", gameDay);
        time.put("wasPlayed", Boolean.TRUE);
        Map<String, Object> match = new LinkedHashMap<String, Object>();
        match.put("id", Integer.valueOf(987654));
        match.put("time", time);
        List<Object> matches = new ArrayList<Object>();
        matches.add(match);
        String xml = SokkerXmlCompat.buildMatchesXml(matches);
        if (xml == null || !xml.contains("<week>1200</week>") || !xml.contains("<day>5</day>")) {
            throw new AssertionError("Match mapping must read time.gameDay.week/day from the documented Sokker API schema");
        }
    }
}
