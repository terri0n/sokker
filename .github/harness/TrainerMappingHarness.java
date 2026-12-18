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
        String first = SokkerTrainerMapping.buildXml(response("first", 50));
        require(first != null && first.contains("<job>1</job>") && first.contains("<skillCoach>8</skillCoach>"),
                "Known first-coach mapping failed");

        // Real /api/trainer values: level and percentage are independent.
        Object realTrainer = response("assistant", 90);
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

        String assistant = SokkerTrainerMapping.buildXml(response("assistant", 50));
        require(assistant != null && assistant.contains("<job>2</job>"),
                "Known assistant mapping failed");

        String junior = SokkerTrainerMapping.buildXml(response("junior", 50));
        require(junior != null && junior.contains("<job>3</job>"),
                "Known junior-coach mapping failed");

        String jobless = SokkerTrainerMapping.buildXml(response("jobless", 50));
        require(jobless != null && jobless.contains("<job>4</job>"),
                "Known jobless-coach mapping failed");

        String noAssignment = SokkerTrainerMapping.buildXml(response(null, 50));
        require(noAssignment != null && noAssignment.contains("<job>4</job>"),
                "Nullable trainer assignment must map to the ignored legacy role");

        expectMappingFailure(response("unassigned", 50), "Unknown assignment must fail without XML fallback");
        expectMappingFailure(response("first", 60), "Incoherent averagePercent must fail without XML fallback");

        Map<String, Object> empty = new LinkedHashMap<String, Object>();
        empty.put("trainers", new ArrayList<Object>());
        require("<trainers></trainers>".equals(SokkerTrainerMapping.buildXml(empty)),
                "An explicitly empty trainers array must be interpreted as an empty list");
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

    private static Map<String, Object> response(String assignment, int averagePercent) {
        Map<String, Object> response = new LinkedHashMap<String, Object>();
        List<Object> trainers = new ArrayList<Object>();
        trainers.add(trainer(assignment, averagePercent));
        response.put("trainers", trainers);
        return response;
    }

    private static Map<String, Object> trainer(String assignment, int averagePercent) {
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
        skills.put("averagePercent", Integer.valueOf(averagePercent));
        info.put("skills", skills);
        trainer.put("info", info);
        return trainer;
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
