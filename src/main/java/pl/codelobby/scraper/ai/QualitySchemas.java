package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.model.Problem;
import java.util.List;
import java.util.Map;

/** Small contracts isolate editorial text from case generation and test-only correction. */
public final class QualitySchemas {
    public static final List<String> REVIEW_CHECKS = List.of("statementEquivalence", "constraintsPreserved",
            "exampleConsistency", "testConsistency", "coverageAdequate", "examplesNovel");
    private QualitySchemas() {}

    public static ObjectNode editorial() { return object(Map.of("title", string(), "statement", string())); }
    public static ObjectNode coverage(int totalTests) {
        return object(Map.of("goals", array(object(Map.of("id", string(), "rule", string(), "rationale", string())))
                .put("minItems", 1).put("maxItems", Math.min(12, totalTests))));
    }
    public static ObjectNode cases(Problem problem, List<TestAssignment> assignments) {
        ObjectNode examples = RewriteSchema.forProblem(problem).path("properties").path("examples").deepCopy();
        examples.put("minItems", 1).put("maxItems", 5);
        return object(Map.of("examples", examples, "tests", assignedTests(problem, assignments)));
    }
    public static ObjectNode testRepair(Problem problem, List<TestAssignment> assignments) {
        return object(Map.of("tests", assignedTests(problem, assignments)));
    }
    private static ObjectNode assignedTests(Problem problem, List<TestAssignment> assignments) {
        JsonNode full = RewriteSchema.forProblem(problem);
        JsonNode properties = full.path("properties").path("tests").path("items").path("properties");
        ObjectNode value = object(Map.of("arguments", properties.path("arguments"), "expected", properties.path("expected"),
                "comparison", properties.path("comparison"), "purpose", properties.path("purpose")));
        var tests = new java.util.LinkedHashMap<String, JsonNode>();
        for (var assignment : assignments) tests.put(assignment.id(), value);
        return object(tests);
    }
    public static ObjectNode review() {
        var fields = new java.util.LinkedHashMap<String, JsonNode>();
        for (String name : REVIEW_CHECKS) {
            var verdict = string(); verdict.putArray("enum").add("PASS").add("FAIL").add("UNCERTAIN");
            fields.put(name, verdict);
        }
        return object(Map.of("checks", object(fields), "issues", array(string())));
    }
    private static ObjectNode object(Map<String, ? extends JsonNode> fields) {
        var node = JsonNodeFactory.instance.objectNode().put("type", "object").put("additionalProperties", false);
        var properties = node.putObject("properties"); var required = node.putArray("required");
        fields.keySet().stream().sorted().forEach(k -> { properties.set(k, fields.get(k)); required.add(k); });
        return node;
    }
    private static ObjectNode string() { return JsonNodeFactory.instance.objectNode().put("type", "string"); }
    private static ObjectNode array(JsonNode items) {
        var node = JsonNodeFactory.instance.objectNode().put("type", "array"); node.set("items", items); return node;
    }
}
