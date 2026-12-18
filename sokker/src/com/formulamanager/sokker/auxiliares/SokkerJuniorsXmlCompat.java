package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.net.MalformedURLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.bo.AsistenteBO;
import com.gargoylesoftware.htmlunit.FailingHttpStatusCodeException;
import com.gargoylesoftware.htmlunit.WebClient;
import com.gargoylesoftware.htmlunit.xml.XmlPage;

/**
 * Adapts /api/junior to the minimal XML still consumed by
 * AsistenteBO.obtener_juveniles(). Junior position is intentionally ignored.
 */
public final class SokkerJuniorsXmlCompat {
    private SokkerJuniorsXmlCompat() {}

    public static XmlPage getXmlPage(WebClient navegador, String url)
            throws FailingHttpStatusCodeException, MalformedURLException, IOException {
        if (!(AsistenteBO.SOKKER_URL + "/xml/juniors.xml").equals(url)) {
            return null;
        }

        Object response = JSONUtil.getJson(navegador, AsistenteBO.SOKKER_URL + "/api/junior");
        Object juniorsValue = value(response, "juniors");
        if (!(juniorsValue instanceof List<?>)) {
            throw new IOException("Invalid /api/junior response: 'juniors' must be an array");
        }
        List<?> juniors = (List<?>) juniorsValue;

        // /api/junior returns the complete academy list (its default limit is
        // the maximum academy size). Juniors no longer present are departures;
        // the update pipeline archives them instead of requiring an XML check.

        final String xml;
        try {
            xml = buildJuniorsXml(juniors);
        } catch (IllegalStateException e) {
            throw new IOException("Invalid /api/junior data: " + e.getMessage(), e);
        }
        return SokkerXmlPageFactory.create(navegador, xml, url);
    }

    /**
     * The legacy consumer still requires a formation element to construct
     * Juvenil, but junior position has no business meaning in Sokker Asistente.
     * Emit a fixed compatibility value and never derive it from Sokker data.
     */
    public static String buildJuniorsXml(List<?> juniors) {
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

            xml.append("<junior><ID>").append(id).append("</ID>")
               .append("<name>").append(escape(name)).append("</name>")
               .append("<surname>").append(escape(surname)).append("</surname>")
               .append("<age>").append(age).append("</age>")
               .append("<skill>").append(skill).append("</skill>")
               .append("<weeks>").append(weeks).append("</weeks>")
               .append("<formation>true</formation></junior>");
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
