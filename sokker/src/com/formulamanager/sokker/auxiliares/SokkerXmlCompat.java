package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.net.MalformedURLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

/**
 * Adaptador de datos JSON modernos al XML mínimo que todavía consumen
 * algunos algoritmos históricos de Sokker Asistente.
 */
public final class SokkerXmlCompat {
	private static final Map<Integer, Object> ligasJson = new ConcurrentHashMap<Integer, Object>();

	private SokkerXmlCompat() {}

	/**
	 * Sustituye únicamente los XML de partidos y ligas que todavía usa el cálculo
	 * de entrenamiento. Para cualquier otra URL devuelve null; una operación
	 * reconocida nunca cae al endpoint XML legado si falla su reconstrucción.
	 */
	public static XmlPage getXmlPage(WebClient navegador, String url) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		String matchesPrefix = AsistenteBO.SOKKER_URL + "/xml/matches-team-";
		String matchPrefix = AsistenteBO.SOKKER_URL + "/xml/match-";
		String leaguePrefix = AsistenteBO.SOKKER_URL + "/xml/league-";
		String xml;

		if (url.startsWith(matchesPrefix)) {
			if (!url.endsWith(".xml")) throw new IOException("Invalid matches compatibility URL: " + url);
			Integer tid = extraerId(url, matchesPrefix);
			if (tid == null || tid.intValue() <= 0) {
				throw new IOException("Invalid team id in matches URL: " + url);
			}
			xml = obtenerPartidosXml(navegador, tid);
		} else if (url.startsWith(matchPrefix)) {
			if (!url.endsWith(".xml")) throw new IOException("Invalid match compatibility URL: " + url);
			Integer mid = extraerId(url, matchPrefix);
			if (mid == null || mid.intValue() <= 0) {
				throw new IOException("Invalid match id in URL: " + url);
			}
			xml = obtenerPartidoXml(navegador, mid);
		} else if (url.startsWith(leaguePrefix)) {
			if (!url.endsWith(".xml")) throw new IOException("Invalid league compatibility URL: " + url);
			String leagueKey = url.substring(leaguePrefix.length(), url.length() - 4);
			if (leagueKey.matches("[0-9]+-[0-9]+-[0-9]+")) {
				// LigaBO still uses Sokker's country-division-league lookup URL.
				// It has no JSON adapter in this change and must not be mistaken
				// for the numeric /api/league/{id} compatibility route.
				return null;
			}
			Integer leagueID = extraerId(url, leaguePrefix);
			if (leagueID == null || leagueID.intValue() <= 0) {
				throw new IOException("Invalid league id in URL: " + url);
			}
			xml = obtenerLigaXml(navegador, leagueID);
		} else {
			return null;
		}

		if (xml == null) {
			throw new IOException("Unable to reconstruct JSON data for legacy compatibility URL: " + url);
		}

		return SokkerXmlPageFactory.create(navegador, xml, url);
	}

	/**
	 * Loads only the matches that can affect the requested training update.
	 * The API's week filter is based on time.gameDay.week, before the legacy
	 * training-week adjustment for matches played early in the Sokker week.
	 */
	public static XmlPage getMatchesXmlPage(WebClient navegador, int tid, int lastUpdatedTrainingWeek,
			int currentTrainingWeek) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		if (lastUpdatedTrainingWeek < 0 || currentTrainingWeek < -1) {
			throw new IOException("Invalid training match week range: " + lastUpdatedTrainingWeek
					+ " to " + currentTrainingWeek);
		}
		String url = AsistenteBO.SOKKER_URL + "/xml/matches-team-" + tid + ".xml";
		if (currentTrainingWeek < lastUpdatedTrainingWeek) {
			return SokkerXmlPageFactory.create(navegador, "<matches></matches>", url);
		}
		String xml = obtenerPartidosXml(navegador, tid, Integer.valueOf(lastUpdatedTrainingWeek - 1),
				Integer.valueOf(currentTrainingWeek + 1));
		return SokkerXmlPageFactory.create(navegador, xml, url);
	}

	private static String obtenerPartidosXml(WebClient navegador, int tid)
			throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		return obtenerPartidosXml(navegador, tid, null, null);
	}

	private static String obtenerPartidosXml(WebClient navegador, int tid, Integer fromWeek, Integer toWeek)
			throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		String url = AsistenteBO.SOKKER_URL + "/api/team/" + tid + "/match?filter[past]=true&filter[limit]=100";
		if (fromWeek != null && toWeek != null) {
			url += "&filter[week]=from%20" + fromWeek + "%20to%20" + toWeek;
		}
		Object response = JSONUtil.getJson(navegador, url);
		Integer total = integer(response, "total");
		if (total == null || total.intValue() < 0) {
			throw new IOException("Invalid /api/team/" + tid + "/match response: missing total");
		}
		if (total.intValue() > 100) {
			throw new IOException("More than 100 matches returned for the requested training period: "
					+ total + " (maximum supported: 100)");
		}

		List<Object> partidos = new ArrayList<Object>();
		Set<Integer> ids = new HashSet<Integer>();
		agregarPartidos(response, partidos, ids);
		String xml = buildMatchesXml(partidos);
		if (xml == null) {
			throw new IOException("Invalid /api/team/{id}/match data: a match is missing its date, week, day or played status");
		}
		return xml;
	}

	private static int agregarPartidos(Object pagina, List<Object> partidos, Set<Integer> ids) throws IOException {
		Object matchesValue = value(pagina, "matches");
		if (!(matchesValue instanceof List<?>)) {
			throw new IOException("Invalid /api/team/{id}/match response: 'matches' must be an array");
		}
		for (Object partido : (List<?>) matchesValue) {
			Integer mid = integer(partido, "id");
			if (mid == null) {
				throw new IOException("Invalid /api/team/{id}/match response: a match is missing its id");
			}
			if (ids.add(mid)) {
				partidos.add(partido);
				guardarLiga(partido);
			}
		}
		return ((List<?>) matchesValue).size();
	}

	private static String obtenerPartidoXml(WebClient navegador, int mid) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		Object report = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/match/" + mid + "/report");
		String xml = buildMatchReportXml(report);
		if (xml == null) {
			throw new IOException("Incomplete /api/match/" + mid + "/report response: competition or player performance data is missing");
		}
		return xml;
	}


	private static String obtenerLigaXml(WebClient navegador, int leagueID) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		Object league = ligasJson.get(leagueID);
		if (league == null) {
			try {
				league = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/league/" + leagueID);
				if (league != null) {
					ligasJson.put(leagueID, league);
				}
			} catch (FailingHttpStatusCodeException e) {
				throw new IOException("Unable to read /api/league/" + leagueID
						+ " (HTTP " + e.getStatusCode() + ")", e);
			}
		}
		if (league == null) {
			throw new IOException("Missing league data for /api/league/" + leagueID);
		}
		String xml = buildLeagueXml(league);
		if (xml == null) {
			throw new IOException("Invalid /api/league/" + leagueID
					+ " response: missing type.code or official");
		}
		return xml;
	}

	private static Integer extraerId(String url, String prefix) throws IOException {
		try {
			return Integer.valueOf(url.substring(prefix.length(), url.length() - 4));
		} catch (RuntimeException e) {
			throw new IOException("Invalid numeric identifier in URL: " + url, e);
		}
	}

	private static void guardarLiga(Object pagina) {
		Integer leagueID = integer(pagina, "league.id");
		Object league = value(pagina, "league");
		if (leagueID != null && league != null) {
			ligasJson.put(leagueID, league);
		}
	}

	public static String buildMatchesXml(List<?> matches) {
		if (matches == null) {
			return null;
		}
		StringBuilder xml = new StringBuilder("<matches>");
		for (Object match : matches) {
			Integer id = integer(match, "id");
			Integer week = integer(match, "time.gameDay.week");
			Integer day = integer(match, "time.gameDay.day");
			Boolean finished = bool(match, "time.wasPlayed");
			if (id == null || week == null || day == null || finished == null) {
				return null;
			}
			xml.append("<match><matchID>").append(id).append("</matchID>")
				.append("<week>").append(week).append("</week>")
				.append("<day>").append(day).append("</day>")
				.append("<isFinished>").append(Boolean.TRUE.equals(finished) ? 1 : 0)
				.append("</isFinished></match>");
		}
		return xml.append("</matches>").toString();
	}

	/**
	 * Maps the documented /api/match/{id}/report contract. MatchReportPlayer
	 * supplies the exact slot, formation and minute boundaries needed by the
	 * historical training calculation; /lineup and /stats do not.
	 */
	public static String buildMatchReportXml(Object report) {
		Integer leagueId = integer(report, "competition.leagueId");
		Object homeValue = value(report, "home.players");
		Object awayValue = value(report, "away.players");
		if (leagueId == null || !(homeValue instanceof List<?>) || !(awayValue instanceof List<?>)) {
			return null;
		}
		StringBuilder xml = new StringBuilder("<match><info><leagueID>")
				.append(leagueId)
				.append("</leagueID></info><playerStatsList>");
		if (!appendReportPlayers(xml, (List<?>) homeValue)
				|| !appendReportPlayers(xml, (List<?>) awayValue)) {
			return null;
		}
		return xml.append("</playerStatsList></match>").toString();
	}

	private static boolean appendReportPlayers(StringBuilder xml, List<?> players) {
		for (Object player : players) {
			if (!(player instanceof Map<?, ?>)) {
				return false;
			}
			Map<?, ?> fields = (Map<?, ?>) player;
			if (fields.containsKey("playerId") && fields.get("playerId") == null) {
				// The API explicitly uses a null playerId for junior players, who
				// have no player page and cannot be part of the senior player history.
				continue;
			}
			Integer id = integer(player, "playerId");
			Integer number = integer(player, "number");
			Integer timeIn = integer(player, "minuteIn");
			Integer timeOut = integer(player, "minuteOut");
			Integer formation = integer(player, "formation.code");
			Integer rating = integer(player, "rating");
			if (id == null || number == null || timeIn == null || timeOut == null
					|| formation == null || rating == null) {
				return false;
			}
			xml.append("<playerStats><playerID>").append(id).append("</playerID>")
				.append("<number>").append(number).append("</number>")
				.append("<timeIn>").append(timeIn).append("</timeIn>")
				.append("<timeOut>").append(timeOut).append("</timeOut>")
				.append("<formation>").append(formation).append("</formation>")
				.append("<rating>").append(rating).append("</rating></playerStats>");
		}
		return true;
	}

	public static String buildLeagueXml(Object league) {
		Integer type = integer(league, "type.code");
		Boolean official = bool(league, "official");
		if (type == null || official == null) {
			return null;
		}
		StringBuilder xml = new StringBuilder("<league><info>");
		// La API moderna puede introducir nuevos códigos de competición. El
		// consumidor legado solo conoce unos pocos; si Sokker marca explícitamente
		// una competición nueva como oficial, la representamos como liga oficial
		// (type=0 + isOfficial=1) para conservar el significado sin depender del
		// número de type.code. Juniors (7) y los tipos ya conocidos se conservan.
		if (official.booleanValue()
				&& type.intValue() != 0
				&& type.intValue() != 1
				&& type.intValue() != 2
				&& type.intValue() != 7
				&& type.intValue() != 9
				&& type.intValue() != 13) {
			type = Integer.valueOf(0);
		}
		xml.append("<type>").append(type).append("</type><isOfficial>")
			.append(official.booleanValue() ? 1 : 0).append("</isOfficial>");
		return xml.append("</info></league>").toString();
	}


	public static Integer integer(Object root, String... paths) {
		for (String path : paths) {
			Object value = value(root, path);
			if (value instanceof Number) {
				return ((Number) value).intValue();
			}
			if (value instanceof String) {
				try {
					return Integer.valueOf((String) value);
				} catch (NumberFormatException ignored) {
				}
			}
		}
		return null;
	}

	public static Object value(Object root, String path) {
		Object current = root;
		for (String part : path.split("\\.")) {
			if (!(current instanceof Map<?, ?>)) {
				return null;
			}
			current = ((Map<?, ?>) current).get(part);
			if (current == null) {
				return null;
			}
		}
		return current;
	}

	private static Boolean bool(Object root, String... paths) {
		for (String path : paths) {
			Object value = value(root, path);
			if (value instanceof Boolean) {
				return (Boolean) value;
			}
			if (value instanceof Number) {
				return ((Number) value).intValue() != 0;
			}
			if (value instanceof String) {
				return Boolean.valueOf((String) value);
			}
		}
		return null;
	}


}
