package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.net.MalformedURLException;
import java.net.URL;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.StringWebResponse;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

/**
 * Adaptador de datos JSON modernos al XML mínimo que todavía consumen
 * algunos algoritmos históricos de Sokker Asistente.
 */
public final class SokkerXmlCompat {
	private static final Map<Integer, Object> partidosJson = new ConcurrentHashMap<Integer, Object>();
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

	private static String obtenerPartidosXml(WebClient navegador, int tid) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		Object actual = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/current");
		Integer temporada = integer(actual, "today.season");
		if (temporada == null || temporada.intValue() < 0) {
			throw new IOException("Invalid /api/current response: missing today.season");
		}
		List<Object> partidos = new ArrayList<Object>();
		Set<Integer> ids = new HashSet<Integer>();

		// En la primera jornada de temporada puede hacer falta el partido de la
		// semana anterior, que pertenece todavía a la temporada previa.
		for (int season = Math.max(0, temporada.intValue() - 1); season <= temporada.intValue(); season++) {
			Object pagina = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL
					+ "/api/team/" + tid + "/match?filter[season]=" + season + "&filter[limit]=200");
			agregarPartidos(pagina, partidos, ids);
		}

		String xml = buildMatchesXml(actual, partidos);
		if (xml == null) {
			throw new IOException("Invalid /api/team/{id}/match data: a match is missing its date, week, day or played status");
		}
		return xml;
	}

	private static void agregarPartidos(Object pagina, List<Object> partidos, Set<Integer> ids) throws IOException {
		Object matchesValue = value(pagina, "matches");
		if (!(matchesValue instanceof List<?>)) {
			throw new IOException("Invalid /api/team/{id}/match response: 'matches' must be an array");
		}
		for (Object partido : (List<?>) matchesValue) {
			Integer mid = integer(partido, "id", "matchID");
			if (mid == null) {
				throw new IOException("Invalid /api/team/{id}/match response: a match is missing its id");
			}
			if (ids.add(mid)) {
				partidos.add(partido);
				partidosJson.put(mid, partido);
				guardarLiga(partido);
			}
		}
	}

	private static String obtenerPartidoXml(WebClient navegador, int mid) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		Object detalle = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/match/" + mid);
		Object resumen = partidosJson.get(mid);
		detalle = completarLiga(detalle, resumen);
		guardarLiga(detalle);

		Object alineacion = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/match/" + mid + "/lineup");
		Object estadisticas = null;
		if (needsStats(alineacion)) {
			estadisticas = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/match/" + mid + "/stats");
		}

		String xml = buildMatchXml(detalle, alineacion, estadisticas);
		if (xml == null) {
			throw new IOException("Incomplete /api/match/" + mid
					+ " data: league, lineup, player formation or playing time could not be reconstructed");
		}
		return xml;
	}

	private static Object completarLiga(Object detalle, Object resumen) {
		if (integer(detalle, "league.id", "leagueID", "info.league.id", "info.leagueID", "match.league.id") != null
				|| !(detalle instanceof Map<?, ?>) || !(resumen instanceof Map<?, ?>)) {
			return detalle;
		}

		Object league = value(resumen, "league");
		if (league == null) {
			league = value(resumen, "match.league");
		}
		if (league == null) {
			return detalle;
		}

		Map<String, Object> combinado = new LinkedHashMap<String, Object>();
		for (Map.Entry<?, ?> entry : ((Map<?, ?>) detalle).entrySet()) {
			if (entry.getKey() instanceof String) {
				combinado.put((String) entry.getKey(), entry.getValue());
			}
		}
		combinado.put("league", league);
		return combinado;
	}

	private static String obtenerLigaXml(WebClient navegador, int leagueID) throws FailingHttpStatusCodeException, MalformedURLException, IOException {
		Object league = ligasJson.get(leagueID);
		if (league == null) {
			try {
				Object pagina = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/league/" + leagueID);
				Object nested = value(pagina, "league");
				league = nested == null ? pagina : nested;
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
		return buildLeagueXml(league);
	}

	private static Integer extraerId(String url, String prefix) throws IOException {
		try {
			return Integer.valueOf(url.substring(prefix.length(), url.length() - 4));
		} catch (RuntimeException e) {
			throw new IOException("Invalid numeric identifier in URL: " + url, e);
		}
	}

	private static void guardarLiga(Object pagina) {
		Integer leagueID = integer(pagina,
				"league.id", "leagueID", "info.league.id", "info.leagueID", "match.league.id");
		Object league = value(pagina, "league");
		if (league == null) {
			league = value(pagina, "match.league");
		}
		if (leagueID != null && league != null) {
			ligasJson.put(leagueID, league);
		}
	}

	public static String buildMatchesXml(Object current, List<?> matches) {
		Integer currentWeek = integer(current, "today.week");
		Integer currentDay = integer(current, "today.day");
		LocalDate currentDate = date(current, "today.date.value", "today.date");

		StringBuilder xml = new StringBuilder("<matches>");
		if (matches != null) {
			for (Object match : matches) {
				Integer id = integer(match, "id", "matchID");
				if (id == null) {
					return null;
				}

				Integer week = integer(match, "week", "time.week");
				Integer day = integer(match, "day", "time.day");
				if ((week == null || day == null) && currentWeek != null && currentDay != null && currentDate != null) {
					LocalDate matchDate = date(match,
							"time.time.dateTime", "time.dateTime", "time.time.date.value", "date.value", "date");
					if (matchDate != null) {
						long delta = ChronoUnit.DAYS.between(currentDate, matchDate);
						long serial = (long) currentWeek * 7L + currentDay + delta;
						week = (int) Math.floorDiv(serial, 7L);
						day = (int) Math.floorMod(serial, 7L);
					}
				}
				if (week == null || day == null) {
					return null;
				}

				Boolean finished = bool(match, "time.wasPlayed", "wasPlayed", "isFinished");
				if (finished == null) {
					return null;
				}
				xml.append("<match><matchID>").append(id).append("</matchID>")
					.append("<week>").append(week).append("</week>")
					.append("<day>").append(day).append("</day>")
					.append("<isFinished>").append(Boolean.TRUE.equals(finished) ? 1 : 0).append("</isFinished></match>");
			}
		}
		return xml.append("</matches>").toString();
	}

	public static String buildMatchXml(Object detail, Object lineup, Object stats) {
		Integer leagueId = integer(detail,
				"league.id", "leagueID", "info.league.id", "info.leagueID", "match.league.id");
		Object homeValue = value(lineup, "homePlayers");
		if (!(homeValue instanceof List<?>)) homeValue = value(lineup, "home.players");
		Object awayValue = value(lineup, "awayPlayers");
		if (!(awayValue instanceof List<?>)) awayValue = value(lineup, "away.players");
		if (leagueId == null || !(homeValue instanceof List<?>) || !(awayValue instanceof List<?>)) {
			return null;
		}
		StringBuilder xml = new StringBuilder("<match><info><leagueID>")
				.append(leagueId)
				.append("</leagueID></info><playerStatsList>");

		if (!appendPlayers(xml, (List<?>) homeValue, stats)
				|| !appendPlayers(xml, (List<?>) awayValue, stats)) {
			return null;
		}
		return xml.append("</playerStatsList></match>").toString();
	}

	private static boolean appendPlayers(StringBuilder xml, List<?> players, Object stats) {
		int starterNumber = 1;
		int benchNumber = 12;
		for (int i = 0; i < players.size(); i++) {
			Object player = players.get(i);
			Integer id = integer(player, "id", "player.id");
			if (id == null) {
				return false;
			}

			Object statsPlayer = findPlayer(stats, id);
			Boolean benchValue = bool(player, "bench", "isBench");
			boolean bench = benchValue != null ? benchValue.booleanValue() : i >= 11;
			int number = bench ? benchNumber++ : starterNumber++;

			Integer formation = integer(player,
					"formation.code", "formation", "player.formation.code");
			if (formation == null && statsPlayer != null) {
				formation = integer(statsPlayer, "formation.code", "formation", "player.formation.code");
			}
			if (formation == null) {
				// Sin formación no se puede reconstruir el entrenamiento con seguridad.
				return false;
			}

			Integer timeIn = integer(player, "timeIn", "time.in", "minuteIn", "substitution.in");
			Integer timeOut = integer(player, "timeOut", "time.out", "minuteOut", "substitution.out");
			Integer minutes = integer(player, "minutes", "timePlaying", "timePlayed", "stats.minutes");
			if (statsPlayer != null) {
				if (timeIn == null) {
					timeIn = integer(statsPlayer, "timeIn", "time.in", "minuteIn", "substitution.in");
				}
				if (timeOut == null) {
					timeOut = integer(statsPlayer, "timeOut", "time.out", "minuteOut", "substitution.out");
				}
				if (minutes == null) {
					minutes = integer(statsPlayer, "minutes", "timePlaying", "timePlayed", "stats.minutes");
				}
			}

			if (timeIn == null || timeOut == null) {
				if (minutes == null) {
					// Si no podemos reconstruir el tiempo jugado de un miembro de la alineación,
					// rechazamos todo el adaptador para que el llamador use el XML real.
					return false;
				}
				int played = Math.max(0, Math.min(90, minutes));
				if (bench) {
					timeIn = played == 0 ? 0 : 91 - played;
					timeOut = played == 0 ? 0 : 90;
				} else if (played == 0) {
					// El XML legado usa timeOut=0 para indicar que jugó hasta el final.
					timeIn = 91;
					timeOut = 90;
				} else {
					timeIn = 0;
					timeOut = played;
				}
			}

			xml.append("<playerStats><playerID>").append(id).append("</playerID>")
				.append("<number>").append(number).append("</number>")
				.append("<timeIn>").append(timeIn).append("</timeIn>")
				.append("<timeOut>").append(timeOut).append("</timeOut>")
				.append("<formation>").append(formation).append("</formation></playerStats>");
		}
		return true;
	}

	public static String buildLeagueXml(Object league) {
		Integer type = integer(league, "type.code", "type", "info.type.code", "info.type");
		Boolean official = bool(league, "isOfficial", "official", "info.isOfficial", "info.official");
		StringBuilder xml = new StringBuilder("<league><info>");
		// El código legado trata una liga sin type como oficial. Si la API no da
		// ambos campos, preservamos exactamente ese fallback en vez de inventar datos.
		if (type != null && official != null) {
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
		}
		return xml.append("</info></league>").toString();
	}

	public static boolean needsStats(Object lineup) {
		for (Object player : allPlayers(lineup)) {
			if (integer(player, "timeIn", "time.in", "minuteIn", "substitution.in") == null
					&& integer(player, "minutes", "timePlaying", "timePlayed", "stats.minutes") == null) {
				return true;
			}
		}
		return false;
	}

	public static List<?> list(Object root, String... paths) {
		for (String path : paths) {
			Object value = value(root, path);
			if (value instanceof List<?>) {
				return (List<?>) value;
			}
		}
		return Collections.emptyList();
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

	private static LocalDate date(Object root, String... paths) {
		for (String path : paths) {
			Object value = value(root, path);
			if (value instanceof String) {
				String text = (String) value;
				if (text.length() >= 10) {
					try {
						return LocalDate.parse(text.substring(0, 10));
					} catch (RuntimeException ignored) {
					}
				}
			}
		}
		return null;
	}

	private static List<Object> allPlayers(Object lineup) {
		List<Object> result = new ArrayList<Object>();
		result.addAll(cast(list(lineup, "homePlayers", "home.players", "lineup.homePlayers")));
		result.addAll(cast(list(lineup, "awayPlayers", "away.players", "lineup.awayPlayers")));
		return result;
	}

	private static List<Object> cast(List<?> values) {
		List<Object> result = new ArrayList<Object>();
		result.addAll(values);
		return result;
	}

	private static Object findPlayer(Object root, Integer id) {
		if (root instanceof Map<?, ?>) {
			Integer candidate = integer(root, "id", "player.id", "playerID");
			if (id.equals(candidate)) {
				return root;
			}
			for (Object child : ((Map<?, ?>) root).values()) {
				Object found = findPlayer(child, id);
				if (found != null) {
					return found;
				}
			}
		} else if (root instanceof List<?>) {
			for (Object child : (List<?>) root) {
				Object found = findPlayer(child, id);
				if (found != null) {
					return found;
				}
			}
		}
		return null;
	}
}
