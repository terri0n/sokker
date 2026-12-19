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

        // The level and percentage are separate parts of each API skill.
        // The mean of their combined values must agree with the displayed coach level.
        Object realTrainer = response("assistant", 90, 16);
        Map<?, ?> realRoot = (Map<?, ?>) realTrainer;
        List<?> realTrainers = (List<?>) realRoot.get("trainers");
        Map<?, ?> realTrainerMap = (Map<?, ?>) realTrainers.get(0);
        Map<?, ?> realInfo = (Map<?, ?>) realTrainerMap.get("info");
        Map<?, ?> realSkills = (Map<?, ?>) realInfo.get("skills");
        int[] realLevels = {16, 16, 16, 14, 14, 16, 16, 15};
        int[] realPercentages = {94, 94, 94, 82, 82, 94, 94, 88};
        for (int i = 0; i < SKILLS.length; i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> skill = (Map<String, Object>) realSkills.get(SKILLS[i]);
            skill.put("value", Integer.valueOf(realLevels[i]));
            skill.put("percent", Integer.valueOf(realPercentages[i]));
        }
        String realXml = SokkerTrainerMapping.buildXml(realTrainer);
        require(realXml.contains("<skillStamina>16</skillStamina>"),
                "A real trainer skill value=16, percent=94 must be accepted");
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

        // The exact mean is 7.565 while the displayed coach level is 8.
        // Their +/-0.5 ranges overlap, even though truncating independent
        // percentage-derived values can put them on opposite sides of a boundary.
        Object boundaryResponse = response("first", 56, 9);
        Map<?, ?> boundaryRoot = (Map<?, ?>) boundaryResponse;
        Map<?, ?> boundaryTrainer = (Map<?, ?>) ((List<?>) boundaryRoot.get("trainers")).get(0);
        Map<?, ?> boundaryInfo = (Map<?, ?>) boundaryTrainer.get("info");
        Map<?, ?> boundarySkills = (Map<?, ?>) boundaryInfo.get("skills");
        for (int i = 0; i < SKILLS.length; i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> skill = (Map<String, Object>) boundarySkills.get(SKILLS[i]);
            skill.put("value", Integer.valueOf(8));
            skill.put("percent", Integer.valueOf(i == 0 ? 60 : 56));
        }
        String boundary = SokkerTrainerMapping.buildXml(boundaryResponse);
        require(boundary.contains("<skillCoach>8</skillCoach>"),
                "Overlapping rounding intervals must be accepted");

        // Move the displayed coach level far enough away that the two
        // intervals no longer intersect: this is a genuinely inconsistent response.
        Object incompatibleResponse = response("first", 56, 11);
        Map<?, ?> incompatibleRoot = (Map<?, ?>) incompatibleResponse;
        Map<?, ?> incompatibleTrainer = (Map<?, ?>) ((List<?>) incompatibleRoot.get("trainers")).get(0);
        Map<?, ?> incompatibleInfo = (Map<?, ?>) incompatibleTrainer.get("info");
        Map<?, ?> incompatibleSkills = (Map<?, ?>) incompatibleInfo.get("skills");
        for (int i = 0; i < SKILLS.length; i++) {
            @SuppressWarnings("unchecked")
            Map<String, Object> skill = (Map<String, Object>) incompatibleSkills.get(SKILLS[i]);
            skill.put("value", Integer.valueOf(8));
            skill.put("percent", Integer.valueOf(56));
        }
        expectMappingFailure(incompatibleResponse,
                "Non-overlapping coach and mean ranges must fail explicitly");

        expectMappingFailure(response("unassigned", 50, 9),
                "Unknown assignment must fail explicitly");
        expectMappingFailure(response("first", 50, 0),
                "Invalid explicit coach skill must fail explicitly");

        Object invalidSkill = response("first", 50, 9);
        Map<?, ?> invalidRoot = (Map<?, ?>) invalidSkill;
        Map<?, ?> invalidTrainer = (Map<?, ?>) ((List<?>) invalidRoot.get("trainers")).get(0);
        Map<?, ?> invalidInfo = (Map<?, ?>) invalidTrainer.get("info");
        Map<?, ?> invalidSkills = (Map<?, ?>) invalidInfo.get("skills");
        @SuppressWarnings("unchecked")
        Map<String, Object> stamina = (Map<String, Object>) invalidSkills.get("stamina");
        stamina.put("value", Integer.valueOf(0));
        expectMappingFailure(invalidSkill, "Invalid trainer skill value must fail explicitly");

        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("trainers", new ArrayList<Object>());
        require("<trainers></trainers>".equals(SokkerTrainerMapping.buildXml(empty)),
                "An explicitly empty trainers array must be preserved");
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
            value.put("value", Integer.valueOf(8));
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
