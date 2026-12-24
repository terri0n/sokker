import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.formulamanager.sokker.auxiliares.SokkerTrainerMapping;

public final class TrainerMappingHarness {
    private static final String[] SKILLS = {
        "stamina", "pace", "technique", "passing",
        "keeper", "defending", "playmaking", "striker"
    };

    private TrainerMappingHarness() {}

    public static void main(String[] args) throws Exception {
        String first = SokkerTrainerMapping.buildXml(response("first", 50, 9));
        require(first.contains("<job>1</job>") && first.contains("<skillCoach>8</skillCoach>"),
                "Known first-coach mapping failed");
        require(first.contains("<skillStamina>9</skillStamina>"),
                "API skill value 9 must retain legacy training level 9");

        Object minimumApiSkill = response("assistant", 44, 9);
        setSkill(minimumApiSkill, "stamina", 1, 0);
        require(SokkerTrainerMapping.buildXml(minimumApiSkill).contains("<skillStamina>1</skillStamina>"),
                "API skill value 1 must retain legacy training level 1");

        Object maximumApiSkill = response("assistant", 56, 9);
        setSkill(maximumApiSkill, "stamina", 17, 100);
        require(SokkerTrainerMapping.buildXml(maximumApiSkill).contains("<skillStamina>16</skillStamina>"),
                "API skill value 17 must map to the maximum legacy trainer level 16");

        Object independentMaximumPercent = response("assistant", 56, 9);
        setSkill(independentMaximumPercent, "stamina", 17, 99);
        require(SokkerTrainerMapping.buildXml(independentMaximumPercent)
                        .contains("<skillStamina>16</skillStamina>"),
                "API value 17 with percent 99 must be accepted");

        Object realTrainer = response("assistant", 90, 16);
        setSkills(realTrainer,
                new int[] {16, 16, 16, 14, 14, 16, 16, 15},
                new int[] {94, 94, 94, 82, 82, 94, 94, 88});
        String realXml = SokkerTrainerMapping.buildXml(realTrainer);
        require(realXml.contains("<skillStamina>16</skillStamina>"),
                "A real API trainer skill value=16 must remain 16");
        require(realXml.contains("<skillPassing>14</skillPassing>"),
                "A real API trainer skill value=14 must remain 14");
        require(realXml.contains("<skillCoach>15</skillCoach>"),
                "Legacy coach level must average coach.value and the skill percentage estimate");

        // Exact /api/trainer sample supplied from a live Sokker response.
        // It covers all five real trainers, including averagePercent rounding
        // at 92.5 and the different skill values seen in the response.
        List<String> liveXml = new ArrayList<String>();
        Map<String, Object> liveResponse = new LinkedHashMap<String, Object>();
        List<Object> liveTrainers = new ArrayList<Object>();
        liveTrainers.add(trainer("assistant", 90, 15,
                new int[] {16, 16, 16, 14, 14, 16, 16, 15},
                new int[] {94, 94, 94, 82, 82, 94, 94, 88}));
        liveTrainers.add(trainer("junior", 93, 15,
                new int[] {16, 15, 16, 16, 16, 16, 15, 16},
                new int[] {94, 88, 94, 94, 94, 94, 88, 94}));
        liveTrainers.add(trainer("assistant", 92, 15,
                new int[] {16, 16, 16, 15, 16, 16, 15, 15},
                new int[] {94, 94, 94, 88, 94, 94, 88, 88}));
        liveTrainers.add(trainer("assistant", 90, 15,
                new int[] {16, 16, 15, 16, 13, 16, 16, 15},
                new int[] {94, 94, 88, 94, 76, 94, 94, 88}));
        liveTrainers.add(trainer("first", 90, 15,
                new int[] {16, 16, 16, 16, 10, 16, 16, 16},
                new int[] {94, 94, 94, 94, 59, 94, 94, 94}));
        liveResponse.put("trainers", liveTrainers);
        String liveXmlResponse = SokkerTrainerMapping.buildXml(liveResponse);
        require(count(liveXmlResponse, "<trainer>") == 5,
                "All five trainers from the real Sokker response must be mapped");
        require(liveXmlResponse.contains("<job>2</job>")
                        && liveXmlResponse.contains("<job>3</job>")
                        && liveXmlResponse.contains("<job>1</job>"),
                "Real Sokker assignment codes must map to the legacy trainer roles");
        require(liveXmlResponse.contains("<skillKeeper>10</skillKeeper>")
                        && liveXmlResponse.contains("<skillPace>15</skillPace>"),
                "Real Sokker training skill values must be preserved on the legacy 0-16 scale");

        require(SokkerTrainerMapping.buildXml(response("assistant", 50, 9)).contains("<job>2</job>"),
                "Known assistant mapping failed");
        require(SokkerTrainerMapping.buildXml(response("junior", 50, 9)).contains("<job>3</job>"),
                "Known junior-coach mapping failed");
        require(SokkerTrainerMapping.buildXml(response("jobless", 50, 9)).contains("<job>4</job>"),
                "Known jobless-coach mapping failed");
        require(SokkerTrainerMapping.buildXml(response(null, 50, 9)).contains("<job>4</job>"),
                "Nullable trainer assignment must map to the ignored legacy role");

        // 56% corresponds to aggregate level 8.96, so the legacy
        // skillCoach field must contain the lower integer level 8.
        Object boundaryResponse = response("first", 56, 9);
        setAllSkillPercents(boundaryResponse, 56);
        String boundary = SokkerTrainerMapping.buildXml(boundaryResponse);
        require(boundary.contains("<skillCoach>8</skillCoach>"),
                "Overlapping rounding intervals must be accepted");

        Object independentAveragePercent = response("assistant", 10, 9);
        require(SokkerTrainerMapping.buildXml(independentAveragePercent)
                        .contains("<skillCoach>8</skillCoach>"),
                "An in-range averagePercent must not be rejected for differing from individual percentages");

        // The separate API coach skill can differ from the aggregate mean;
        // the legacy skillCoach field is reconstructed from averagePercent.
        Object differentCoachResponse = response("first", 56, 11);
        setAllSkillPercents(differentCoachResponse, 56);
        String differentCoachXml = SokkerTrainerMapping.buildXml(differentCoachResponse);
        require(differentCoachXml.contains("<skillCoach>9</skillCoach>"),
                "Legacy coach level must average the separate coach value and skill percentage estimate");

        // Reproduce the reported mismatch: API coach.value=10 maps to
        // legacy level 9, while the eight skill percentages average to 11.06.
        // Their midpoint is 10.03, which rounds to legacy level 10.
        Object reportedMismatch = response("assistant", 69, 10);
        setSkills(reportedMismatch,
                new int[] {12, 12, 12, 12, 12, 12, 12, 12},
                new int[] {69, 69, 69, 69, 69, 69, 69, 70});
        String reportedMismatchXml = SokkerTrainerMapping.buildXml(reportedMismatch);
        require(reportedMismatchXml.contains("<skillCoach>10</skillCoach>"),
                "Legacy coach level must average coach.value and the eight-skill percentage estimate");

        Object mixedZeroSkill = response("assistant", 44, 0);
        setSkill(mixedZeroSkill, "stamina", 0, 0);
        String mixedZeroXml = SokkerTrainerMapping.buildXml(mixedZeroSkill);
        require(mixedZeroXml.contains("<skillStamina>0</skillStamina>")
                        && mixedZeroXml.contains("<skillCoach>4</skillCoach>"),
                "A single zero-valued skill must be preserved without rejecting the trainer");

        Object zeroSkills = response("assistant", 0, 0);
        setSkills(zeroSkills, new int[] {0, 0, 0, 0, 0, 0, 0, 0},
                new int[] {0, 0, 0, 0, 0, 0, 0, 0});
        String zeroSkillsXml = SokkerTrainerMapping.buildXml(zeroSkills);
        require(zeroSkillsXml.contains("<skillStamina>0</skillStamina>")
                        && zeroSkillsXml.contains("<skillKeeper>0</skillKeeper>")
                        && zeroSkillsXml.contains("<skillCoach>0</skillCoach>"),
                "Explicit zero-valued trainer skills must map to legacy level zero");

        expectMappingFailure(response("unassigned", 50, 9),
                "Unknown assignment must fail explicitly");
        Object invalidApiValue = response("first", 56, 9);
        setSkill(invalidApiValue, "stamina", 18, 100);
        expectMappingFailure(invalidApiValue, "API trainer skill values above 17 must be rejected");

        Object independentPercent = response("first", 56, 9);
        setSkill(independentPercent, "stamina", 16, 100);
        require(SokkerTrainerMapping.buildXml(independentPercent)
                        .contains("<skillStamina>16</skillStamina>"),
                "API value 16 with percent 100 must remain level 16");

        Object zeroWithNonzeroPercent = response("first", 50, 9);
        setSkill(zeroWithNonzeroPercent, "stamina", 0, 50);
        require(SokkerTrainerMapping.buildXml(zeroWithNonzeroPercent)
                        .contains("<skillStamina>0</skillStamina>"),
                "Value and percent must be accepted independently within their ranges");

        Object invalidPercent = response("first", 50, 9);
        setSkill(invalidPercent, "stamina", 9, 101);
        expectMappingFailure(invalidPercent, "Percent values above 100 must be rejected");

        Object negativePercent = response("first", 50, 9);
        setSkill(negativePercent, "stamina", 9, -1);
        expectMappingFailure(negativePercent, "Negative percent values must be rejected");

        Object negativeApiValue = response("first", 50, 9);
        setSkill(negativeApiValue, "stamina", -1, 50);
        expectMappingFailure(negativeApiValue, "Negative API skill values must be rejected");

        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("trainers", new ArrayList<Object>());
        require("<trainers></trainers>".equals(SokkerTrainerMapping.buildXml(empty)),
                "An explicitly empty trainers array must be preserved");
    }

    private static void setSkills(Object response, int[] levels, int[] percentages) {
        for (int i = 0; i < SKILLS.length; i++) {
            setSkill(response, SKILLS[i], levels[i], percentages[i]);
        }
    }

    private static void setAllSkillPercents(Object response, int percent) {
        int apiValue = (int) Math.floor(percent / 6.25d) + 1;
        for (String skill : SKILLS) setSkill(response, skill, apiValue, percent);
    }

    @SuppressWarnings("unchecked")
    private static void setSkill(Object response, String name, int level, int percent) {
        Map<?, ?> root = (Map<?, ?>) response;
        Map<?, ?> trainer = (Map<?, ?>) ((List<?>) root.get("trainers")).get(0);
        Map<?, ?> info = (Map<?, ?>) trainer.get("info");
        Map<String, Object> skills = (Map<String, Object>) info.get("skills");
        Map<String, Object> skill = (Map<String, Object>) skills.get(name);
        skill.put("value", Integer.valueOf(level));
        skill.put("percent", Integer.valueOf(percent));
    }

    private static void expectMappingFailure(Object response, String message) throws Exception {
        try {
            SokkerTrainerMapping.buildXml(response);
            throw new AssertionError(message);
        } catch (java.io.IOException expected) {
            require(expected.getMessage() != null && expected.getMessage().contains("/api/trainer"),
                    "Mapping failure must identify the JSON endpoint and cause");
        }
    }

    private static Map<String, Object> response(String assignment, int averagePercent, int coachValue) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        List<Object> trainers = new ArrayList<Object>();
        trainers.add(trainer(assignment, averagePercent, coachValue));
        response.put("trainers", trainers);
        return response;
    }

    private static Map<String, Object> trainer(String assignment, int averagePercent, int coachValue) {
        int[] levels = new int[SKILLS.length];
        int[] percentages = new int[SKILLS.length];
        for (int i = 0; i < SKILLS.length; i++) {
            levels[i] = 9;
            percentages[i] = 50;
        }
        return trainer(assignment, averagePercent, coachValue, levels, percentages);
    }

    private static Map<String, Object> trainer(String assignment, int averagePercent, int coachValue,
            int[] levels, int[] percentages) {
        Map<String, Object> trainer = new LinkedHashMap<String, Object>();
        Map<String, Object> info = new LinkedHashMap<String, Object>();
        Map<String, Object> assignmentMap = new LinkedHashMap<String, Object>();
        Map<String, Object> skills = new LinkedHashMap<String, Object>();

        if (assignment != null) {
            assignmentMap.put("name", assignment);
            info.put("assignment", assignmentMap);
        } else {
            info.put("assignment", null);
        }

        for (int i = 0; i < SKILLS.length; i++) {
            Map<String, Object> value = new LinkedHashMap<String, Object>();
            value.put("value", Integer.valueOf(levels[i]));
            value.put("percent", Integer.valueOf(percentages[i]));
            skills.put(SKILLS[i], value);
        }
        Map<String, Object> coach = new LinkedHashMap<String, Object>();
        coach.put("value", Integer.valueOf(coachValue));
        coach.put("percent", Integer.valueOf(88));
        skills.put("coach", coach);
        skills.put("averagePercent", Integer.valueOf(averagePercent));
        info.put("skills", skills);
        trainer.put("info", info);
        return trainer;
    }

    private static int count(String value, String token) {
        int result = 0;
        int index = 0;
        while ((index = value.indexOf(token, index)) >= 0) {
            result++;
            index += token.length();
        }
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
