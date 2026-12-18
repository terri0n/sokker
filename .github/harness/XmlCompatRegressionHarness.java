import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.auxiliares.SokkerJuniorsXmlCompat;


public final class XmlCompatRegressionHarness {
    private XmlCompatRegressionHarness() {}

    public static void main(String[] args) throws Exception {
        legacyTrainerXmlIsParsedWithoutHtmlUnitXPath();
        trainerXmlWithDoctypeIsParsedWithoutExternalResolution();
        malformedPublicDoctypeIsIgnoredSafely();
        legacyJuniorXmlIsParsedWithoutHtmlUnitXPath();
        matchXmlIsParsedWithoutHtmlUnitXPath();
        juniorFormationIsMappedToLegacyBoolean();
        incompleteJuniorJsonIsRejected();
    }

    @SuppressWarnings("unchecked")
    private static void legacyTrainerXmlIsParsedWithoutHtmlUnitXPath() throws Exception {
        Class<?> parser = Class.forName("com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser");
        Method parse = parser.getMethod("parseElements", String.class, String.class);
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<trainers teamID=\"143649\"><trainer><ID>10666010</ID>"
                + "<name>Fedor</name><surname>Filipčík</surname><job>3</job>"
                + "<skillStamina>12</skillStamina><skillCoach>14</skillCoach>"
                + "</trainer></trainers>";

        List<Map<String, String>> trainers = (List<Map<String, String>>) parse.invoke(null, xml, "trainer");
        require(trainers.size() == 1, "Real trainers XML must be parsed without HtmlUnit XPath");
        require("3".equals(trainers.get(0).get("job")), "Trainer job must be preserved");
        require("Filipčík".equals(trainers.get(0).get("surname")), "Trainer XML must preserve UTF-8 text");
    }

    @SuppressWarnings("unchecked")
    private static void trainerXmlWithDoctypeIsParsedWithoutExternalResolution() throws Exception {
        Class<?> parser = Class.forName("com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser");
        Method parse = parser.getMethod("parseElements", String.class, String.class);
        String xml = "<!DOCTYPE trainers SYSTEM \"file:///definitely-not-readable/sokker-trainers.dtd\">"
                + "<trainers><trainer><ID>10666010</ID><name>Fedor</name></trainer></trainers>";

        List<Map<String, String>> trainers = (List<Map<String, String>>) parse.invoke(null, xml, "trainer");
        require(trainers.size() == 1, "Sokker trainer XML with DOCTYPE must be accepted");
        require("10666010".equals(trainers.get(0).get("ID")),
                "DOCTYPE must not prevent trainer fields from being parsed");
    }


    @SuppressWarnings("unchecked")
    private static void malformedPublicDoctypeIsIgnoredSafely() throws Exception {
        Class<?> parser = Class.forName("com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser");
        Method parse = parser.getMethod("parseElements", String.class, String.class);
        // Sokker's broken declaration omits the separator between PUBLIC and SYSTEM identifiers.
        String xml = "<!DOCTYPE trainers PUBLIC \"-//Sokker//DTD Trainers//EN\"\"https://sokker.org/trainers.dtd\">"
                + "<trainers><trainer><ID>10666010</ID><job>1</job></trainer></trainers>";
        List<Map<String, String>> trainers = (List<Map<String, String>>) parse.invoke(null, xml, "trainer");
        require(trainers.size() == 1, "Malformed PUBLIC DOCTYPE must not block valid trainer data");
        require("1".equals(trainers.get(0).get("job")), "Trainer data after malformed DOCTYPE must be preserved");
    }

    @SuppressWarnings("unchecked")
    private static void legacyJuniorXmlIsParsedWithoutHtmlUnitXPath() throws Exception {
        Class<?> parser = Class.forName("com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser");
        Method parse = parser.getMethod("parseElements", String.class, String.class);
        String xml = "<juniors><junior><ID>31194458</ID><name>Bülent</name>"
                + "<surname>Dalmaz</surname><age>20</age><skill>11</skill>"
                + "<weeks>5</weeks><formation>true</formation></junior></juniors>";

        List<Map<String, String>> juniors = (List<Map<String, String>>) parse.invoke(null, xml, "junior");
        require(juniors.size() == 1, "Real juniors XML must be parsed without HtmlUnit XPath");
        require("31194458".equals(juniors.get(0).get("ID")), "Junior ID must be preserved");
        require("Bülent".equals(juniors.get(0).get("name")), "Junior XML must preserve UTF-8 text");
    }

    @SuppressWarnings("unchecked")
    private static void matchXmlIsParsedWithoutHtmlUnitXPath() throws Exception {
        Class<?> parser = Class.forName("com.formulamanager.sokker.auxiliares.SokkerLegacyXmlParser");
        Method parse = parser.getMethod("parseElements", String.class, String.class);
        String matchesXml = "<matches><match><matchID>987654</matchID><week>1200</week>"
                + "<day>5</day><isFinished>1</isFinished></match></matches>";
        List<Map<String, String>> matches = (List<Map<String, String>>) parse.invoke(null, matchesXml, "match");
        require(matches.size() == 1, "Team match XML must be parsed without HtmlUnit XPath");
        require("987654".equals(matches.get(0).get("matchID")), "Match ID must be preserved");
        require("1200".equals(matches.get(0).get("week")), "Match week must be preserved");
        require("1".equals(matches.get(0).get("isFinished")), "Match status must be preserved");

        String matchXml = "<match><info><leagueID>2</leagueID></info><playerStatsList>"
                + "<playerStats><playerID>123456</playerID><number>8</number><timeIn>0</timeIn>"
                + "<timeOut>90</timeOut><formation>2</formation></playerStats></playerStatsList></match>";
        List<Map<String, String>> info = (List<Map<String, String>>) parse.invoke(null, matchXml, "info");
        List<Map<String, String>> stats = (List<Map<String, String>>) parse.invoke(null, matchXml, "playerStats");
        require(info.size() == 1 && "2".equals(info.get(0).get("leagueID")),
                "Match league ID must be preserved");
        require(stats.size() == 1 && "123456".equals(stats.get(0).get("playerID")),
                "Player statistics must be parsed by PID");
        require("2".equals(stats.get(0).get("formation")),
                "Player formation must be preserved");
    }


    private static void juniorFormationIsMappedToLegacyBoolean() {
        List<Object> juniors = new ArrayList<Object>();
        juniors.add(junior(123, "field"));
        juniors.add(junior(124, "gk"));
        juniors.add(junior(125, null));

        String xml = SokkerJuniorsXmlCompat.buildJuniorsXml(juniors);
        require(xml.contains("<ID>123</ID><name>Jan</name><surname>Kowalski</surname>"
                + "<age>16</age><skill>7</skill><weeks>10</weeks><formation>true</formation>"),
                "Sokker field formation must map to jugador_campo=true");
        require(xml.contains("<ID>124</ID><name>Jan</name><surname>Kowalski</surname>"
                + "<age>16</age><skill>7</skill><weeks>10</weeks><formation>false</formation>"),
                "Sokker goalkeeper formation must map to jugador_campo=false");
        require(xml.contains("<ID>125</ID><name>Jan</name><surname>Kowalski</surname>"
                + "<age>16</age><skill>7</skill><weeks>10</weeks><formation>false</formation>"),
                "Null formation must not prevent importing the junior");
    }

    private static Map<String, Object> junior(int id, String formation) {
        Map<String, Object> fullName = new LinkedHashMap<String, Object>();
        fullName.put("name", "Jan");
        fullName.put("surname", "Kowalski");
        Map<String, Object> junior = new LinkedHashMap<String, Object>();
        junior.put("id", Integer.valueOf(id));
        junior.put("fullName", fullName);
        junior.put("age", Integer.valueOf(16));
        junior.put("skill", Integer.valueOf(7));
        junior.put("weeksLeft", Integer.valueOf(10));
        junior.put("formation", formation);
        return junior;
    }

    private static void incompleteJuniorJsonIsRejected() {
        Map<String, Object> junior = new LinkedHashMap<String, Object>();
        junior.put("id", Integer.valueOf(124));
        List<Object> juniors = new ArrayList<Object>();
        juniors.add(junior);
        try {
            SokkerJuniorsXmlCompat.buildJuniorsXml(juniors);
            throw new AssertionError("Incomplete junior JSON must be rejected instead of using the legacy XML endpoint");
        } catch (IllegalStateException expected) {
            require(expected.getMessage().contains("Incomplete junior data"),
                    "Junior mapping failure must expose the missing API data");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
