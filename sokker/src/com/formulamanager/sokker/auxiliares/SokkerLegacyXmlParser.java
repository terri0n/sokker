package com.formulamanager.sokker.auxiliares;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/**
 * Parser minimo para los XML legacy que aun se usan como fallback.
 * Evita XPath de HtmlUnit, que depende de objetos JavaScript y falla con
 * HtmlUnit 2.24 en runtimes Java modernos.
 */
public final class SokkerLegacyXmlParser {
    private SokkerLegacyXmlParser() {}

    public static List<Map<String, String>> parseElements(String xml, String elementName) throws IOException {
        if (xml == null) {
            throw new IOException("Missing XML response");
        }
        if (elementName == null || elementName.length() == 0) {
            throw new IOException("Missing XML element name");
        }

        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(false);
            // Sokker incluye DOCTYPE en algunos XML legacy. La declaración no aporta
            // datos usados por SA: se elimina antes del parseo para tolerar DOCTYPE
            // malformados del servidor y evitar cualquier resolución de DTD externa.
            factory.setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            // Estas propiedades JAXP no existen en algunas versiones de Xerces
            // incluidas por dependencias antiguas (xml-apis). Son defensa adicional:
            // las restricciones SAX y el EntityResolver de abajo son la protección
            // efectiva y deben seguir funcionando aunque el parser no las admita.
            setAttributeIfSupported(factory, "http://javax.xml.XMLConstants/property/accessExternalDTD", "");
            setAttributeIfSupported(factory, "http://javax.xml.XMLConstants/property/accessExternalSchema", "");
            factory.setXIncludeAware(false);
            factory.setExpandEntityReferences(false);

            javax.xml.parsers.DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
            NodeList nodes = builder.parse(new InputSource(new StringReader(withoutDoctype(xml))))
                    .getElementsByTagName(elementName);

            List<Map<String, String>> result = new ArrayList<Map<String, String>>(nodes.getLength());
            for (int i = 0; i < nodes.getLength(); i++) {
                Node node = nodes.item(i);
                Map<String, String> fields = new LinkedHashMap<String, String>();
                NodeList children = node.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child instanceof Element) {
                        fields.put(child.getNodeName(), child.getTextContent());
                    }
                }
                result.add(fields);
            }
            return result;
        } catch (ParserConfigurationException | SAXException e) {
            throw new IOException("Invalid Sokker XML", e);
        }
    }

    /**
     * Removes the complete DOCTYPE declaration without interpreting its
     * PUBLIC/SYSTEM identifiers or internal subset. Quotes and internal-subset
     * brackets are tracked so a '>' inside either cannot end the declaration.
     */
    private static String withoutDoctype(String xml) throws IOException {
        int start = -1;
        for (int i = 0; i <= xml.length() - 9; i++) {
            if (xml.regionMatches(true, i, "<!DOCTYPE", 0, 9)) {
                start = i;
                break;
            }
        }
        if (start < 0) return xml;

        char quote = 0;
        int subsetDepth = 0;
        for (int i = start + 9; i < xml.length(); i++) {
            char c = xml.charAt(i);
            if (quote != 0) {
                if (c == quote) quote = 0;
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
            } else if (c == '[') {
                subsetDepth++;
            } else if (c == ']') {
                if (subsetDepth > 0) subsetDepth--;
            } else if (c == '>' && subsetDepth == 0) {
                return xml.substring(0, start) + xml.substring(i + 1);
            }
        }
        throw new IOException("Unterminated Sokker DOCTYPE declaration");
    }

    private static void setAttributeIfSupported(DocumentBuilderFactory factory, String name, Object value) {
        try {
            factory.setAttribute(name, value);
        } catch (IllegalArgumentException e) {
            // Xerces anterior a JAXP 1.5 no reconoce accessExternalDTD/Schema.
            // No se relaja la seguridad: las features SAX y EntityResolver siguen activas.
        }
    }

    public static String required(Map<String, String> fields, String name) throws IOException {
        String value = fields.get(name);
        if (value == null) {
            throw new IOException("Missing XML field: " + name);
        }
        return value;
    }
}
