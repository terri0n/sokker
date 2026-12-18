package com.formulamanager.sokker.auxiliares;

import java.io.File;
import java.io.IOException;
import java.net.MalformedURLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.formulamanager.sokker.persistence.SqliteDatabase;
import com.formulamanager.sokker.persistence.SqlitePersistence;
import com.formulamanager.sokker.persistence.TeamPlayerDAO;
import com.formulamanager.sokker.persistence.TeamPlayerRecord;
import com.formulamanager.sokker.entity.Juvenil;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

/**
 * Adaptador de /api/junior al XML mínimo que todavía consume
 * AsistenteBO.obtener_juveniles(). Conserva la posición guardada de los
 * juveniles ya conocidos y solo consulta las noticias para juveniles nuevos.
 */
public final class SokkerJuniorsXmlCompat {
    private SokkerJuniorsXmlCompat() {}

    public static XmlPage getXmlPage(WebClient navegador, String url)
            throws FailingHttpStatusCodeException, MalformedURLException, IOException {
        if (!(AsistenteBO.SOKKER_URL + "/xml/juniors.xml").equals(url)) {
            return null;
        }

        Object current = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/current");
        Integer tid = integer(current, "team.id");
        if (tid == null) {
            throw new IOException("Invalid /api/current response: missing team.id while loading juniors");
        }

        Object response = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/junior");
        Object juniorsValue = value(response, "juniors");
        if (!(juniorsValue instanceof List<?>)) {
            throw new IOException("Invalid /api/junior response: 'juniors' must be an array");
        }
        List<?> juniors = (List<?>) juniorsValue;
        Map<Integer, Boolean> savedPositions = loadSavedPositions(tid);

        Set<Integer> pending = new HashSet<Integer>();
        for (Object junior : juniors) {
            Integer id = integer(junior, "id");
            if (id == null) {
                throw new IOException("Invalid /api/junior response: a junior is missing its id");
            }
            if (!savedPositions.containsKey(id) || savedPositions.get(id) == null) {
                String formation = string(junior, "formation");
                if (!"field".equals(formation) && !"gk".equals(formation)) {
                    pending.add(id);
                }
            }
        }

        // /api/junior returns the complete academy list (its default limit is
        // the maximum academy size). Juniors no longer present are departures;
        // the update pipeline archives them instead of requiring an XML check.

        Map<Integer, String> newsPositions = pending.isEmpty()
                ? Collections.<Integer, String>emptyMap()
                : loadNewsPositions(navegador, pending);
        if (!newsPositions.keySet().containsAll(pending)) {
            Set<Integer> unresolved = new HashSet<Integer>(pending);
            unresolved.removeAll(newsPositions.keySet());
            throw new IOException("Unable to resolve positions for new juniors from /api/news: " + unresolved);
        }

        final String xml;
        try {
            xml = buildJuniorsXml(juniors, savedPositions, newsPositions);
        } catch (IllegalStateException e) {
            throw new IOException("Invalid /api/junior data: " + e.getMessage(), e);
        }
        return SokkerXmlPageFactory.create(navegador, xml, url);
    }

    private static Map<Integer, Boolean> loadSavedPositions(int tid) throws IOException {
        File database = SqlitePersistence.getAsistenteDatabaseFile();
        if (database == null) throw new IOException("Asistente SQLite database is not initialized");
        try {
            Map<Integer, TeamPlayerRecord> juniors = new TeamPlayerDAO(new SqliteDatabase(database, true))
                    .loadRelational(tid, "JUVENILE", 0);
            return readSavedPositions(juniors);
        } catch (java.sql.SQLException e) {
            throw new IOException("Error loading saved junior positions for team " + tid, e);
        }
    }

    public static Map<Integer, Boolean> readSavedPositions(Map<Integer, TeamPlayerRecord> juniors) {
        Map<Integer, Boolean> result = new HashMap<Integer, Boolean>();
        for (Map.Entry<Integer, TeamPlayerRecord> entry : juniors.entrySet()) {
            if (entry.getValue() == null || !entry.getValue().junior) continue;
            Juvenil junior = (Juvenil) entry.getValue().toEntity(null, null);
            result.put(entry.getKey(), Boolean.valueOf(junior.isJugador_campo()));
        }
        return result;
    }

    private static Map<Integer, String> loadNewsPositions(WebClient navegador, Set<Integer> pending)
            throws FailingHttpStatusCodeException, MalformedURLException, IOException {
        Map<Integer, String> result = new HashMap<Integer, String>();
        Set<Integer> remaining = new HashSet<Integer>(pending);
        int offset = 0;
        Integer total = null;

        while (!remaining.isEmpty() && (total == null || offset < total.intValue())) {
            Object response = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL
                    + "/api/news?filter[kind]=youth_school&filter[type]=2&filter[limit]=200"
                    + "&filter[offset]=" + offset + "&filter[save]=false");
            Integer pageTotal = integer(response, "total");
            Object newsValue = value(response, "news");
            if (pageTotal == null || pageTotal.intValue() < 0 || !(newsValue instanceof List<?>)) {
                throw new IOException("Invalid /api/news response: expected news array and total");
            }
            if (total != null && !total.equals(pageTotal)) {
                throw new IOException("Inconsistent /api/news pagination total");
            }
            total = pageTotal;
            List<?> news = (List<?>) newsValue;
            if (news.isEmpty() && offset < total.intValue()) {
                throw new IOException("Incomplete /api/news pagination at offset " + offset);
            }

            for (Object item : news) {
                if (!"youth_school".equals(string(item, "kind"))
                        || !Integer.valueOf(2).equals(integer(item, "type"))) {
                    continue;
                }

                Integer newsId = integer(item, "id");
                if (newsId == null) {
                    throw new IOException("Invalid /api/news response: a youth-school item is missing its id");
                }

                Object detail = JSONUtil.getJson(navegador,
                        AsistenteBO.SOKKER_URL + "/api/news/" + newsId);
                addNewsPositions(detail, remaining, result);
                if (remaining.isEmpty()) {
                    break;
                }
            }

            offset += news.size();
            if (offset > total.intValue()) {
                throw new IOException("Invalid /api/news pagination: received more items than total");
            }
        }
        return result;
    }

    public static Map<Integer, Boolean> readSavedPositions(Properties properties) {
        Map<Integer, Boolean> result = new HashMap<Integer, Boolean>();
        for (String key : properties.stringPropertyNames()) {
            String value = properties.getProperty(key);
            if (value == null) {
                continue;
            }
            String[] fields = value.split(",", 3);
            if (fields.length < 2) {
                continue;
            }
            try {
                Integer id = Integer.valueOf(key);
                String position = fields[1];
                if ("true".equalsIgnoreCase(position) || "false".equalsIgnoreCase(position)) {
                    result.put(id, Boolean.valueOf(position));
                } else {
                    // Conservamos el PID para que una respuesta JSON que lo omita
                    // no pueda convertir una posición corrupta/desconocida en una baja.
                    result.put(id, null);
                }
            } catch (NumberFormatException ignored) {
                // La lectura histórica de juveniles solo admite PID numérico.
            }
        }
        return result;
    }

    public static void addNewsPositions(Object detail, Set<Integer> pending,
            Map<Integer, String> result) {
        for (Object block : list(detail, "blocks")) {
            if (!"juniors".equals(string(block, "type"))) {
                continue;
            }
            for (Object junior : list(block, "data.juniors")) {
                Integer id = integer(junior, "id");
                if (id != null && pending.contains(id)) {
                    String position = string(junior, "position");
                    if (position != null) {
                        result.put(id, position);
                        pending.remove(id);
                    }
                }
            }
        }
    }

    public static String buildJuniorsXml(List<?> juniors,
            Map<Integer, Boolean> savedPositions, Map<Integer, String> newsPositions) {
        StringBuilder xml = new StringBuilder("<juniors>");
        for (Object junior : juniors) {
            Integer id = integer(junior, "id");
            String name = string(junior, "fullName.name");
            String surname = string(junior, "fullName.surname");
            Integer age = integer(junior, "age");
            Integer skill = integer(junior, "skill");
            Integer weeks = integer(junior, "weeksLeft");
            if (id == null || name == null || surname == null || age == null
                    || skill == null || weeks == null) {
                throw new IllegalStateException("Incomplete junior data: " + id);
            }

            Boolean outfield = savedPositions.get(id);
            if (outfield == null) {
                String formation = string(junior, "formation");
                if ("field".equals(formation)) {
                    outfield = Boolean.TRUE;
                } else if ("gk".equals(formation)) {
                    outfield = Boolean.FALSE;
                } else {
                    String position = newsPositions.get(id);
                    if ("outfield".equals(position)) {
                        outfield = Boolean.TRUE;
                    } else if ("goalkeeper".equals(position)) {
                        outfield = Boolean.FALSE;
                    } else {
                        throw new IllegalStateException(
                                "Unknown position for junior " + id + ": " + position);
                    }
                }
            }

            xml.append("<junior><ID>").append(id).append("</ID>")
               .append("<name>").append(escape(name)).append("</name>")
               .append("<surname>").append(escape(surname)).append("</surname>")
               .append("<age>").append(age).append("</age>")
               .append("<skill>").append(skill).append("</skill>")
               .append("<weeks>").append(weeks).append("</weeks>")
               .append("<formation>").append(outfield.booleanValue())
               .append("</formation></junior>");
        }
        return xml.append("</juniors>").toString();
    }

    private static List<?> list(Object root, String path) {
        Object value = value(root, path);
        return value instanceof List<?> ? (List<?>) value : Collections.emptyList();
    }

    private static Object value(Object root, String path) {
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

    private static Integer integer(Object root, String path) {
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
        return null;
    }

    private static String string(Object root, String path) {
        Object value = value(root, path);
        return value == null ? null : String.valueOf(value);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
