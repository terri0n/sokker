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
        require(first.contains("<skillStamina>7</skillStamina>"),
                "API skill value must be converted from 1-based to the legacy 0-based scale");

        Object realTrainer = response("assistant", 90, 16);
        setSkills(realTrainer,
                new int[] {16, 16, 16, 14, 14, 16, 16, 15},
                new int[] {94, 94, 94, 82, 82, 94, 94, 88});
        String realXml = SokkerTrainerMapping.buildXml(realTrainer);
        require(realXml.contains("<skillStamina>15</skillStamina>"),
                "A real trainer skill value=16 must be mapped to legacy value=15");
        require(realXml.contains("<skillPassing>13</skillPassing>"),
                "A real trainer skill value=14 must be mapped to legacy value=13");
        require(realXml.contains("<skillCoach>15</skillCoach>"),
                "The explicit coach skill must be mapped to the legacy zero-based scale");

        require(SokkerTrainerMapping.buildXml(response("assistant", 50, 9)).contains("<job>2</job>"),
                "Known assistant mapping failed");
        require(SokkerTrainerMapping.buildXml(response("junior", 50, 9)).contains("<job>3</job>"),
                "Known junior-coach mapping failed");
        require(SokkerTrainerMapping.buildXml(response("jobless", 50, 9)).contains("<job>4</job>"),
                "Known jobless-coach mapping failed");
        require(SokkerTrainerMapping.buildXml(response(null, 50, 9)).contains("<job>4</job>"),
                "Nullable trainer assignment must map to the ignored legacy role");

        // 56% corresponds to level 8.96. The displayed coach level is 8.
        // Their +/-0.5 ranges overlap narrowly; comparing integer buckets
        // independently would incorrectly reject this valid boundary case.
        Object boundaryResponse = response("first", 56, 9);
        setAllSkillPercents(boundaryResponse, 56);
        String boundary = SokkerTrainerMapping.buildXml(boundaryResponse);
        require(boundary.contains("<skillCoach>8</skillCoach>"),
                "Overlapping rounding intervals must be accepted");

        Object incompatibleResponse = response("first", 56, 11);
        setAllSkillPercents(incompatibleResponse, 56);
        expectMappingFailure(incompatibleResponse,
                "Non-overlapping coach and mean ranges must fail explicitly");

        expectMappingFailure(response("unassigned", 50, 9),
                "Unknown assignment must fail explicitly");
        expectMappingFailure(response("first", 50, 0),
                "Invalid explicit coach skill must fail explicitly");

        Object invalidSkill = response("first", 50, 9);
        setSkill(invalidSkill, "stamina", 0, 50);
        try {
            SokkerTrainerMapping.buildXml(invalidSkill);
            throw new AssertionError("Invalid trainer skill must fail explicitly");
        } catch (java.io.IOException expected) {
            require(expected.getMessage().contains("value='0'"),
                    "Invalid skill error must include the actual API value");
        }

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

        for (String skill : SKILLS) {
            Map<String, Object> value = new LinkedHashMap<String, Object>();
            value.put("value", Integer.valueOf(9));
            value.put("percent", Integer.valueOf(50));
            skills.put(skill, value);
        }
        Map<String, Object> coach = new LinkedHashMap<String, Object>();
        coach.put("value", Integer.valueOf(coachValue));
        coach.put("percent", Integer.valueOf(50));
        skills.put("coach", coach);
        skills.put("averagePercent", Integer.valueOf(averagePercent));
        info.put("skills", skills);
        trainer.put("info", info);
        return trainer;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
