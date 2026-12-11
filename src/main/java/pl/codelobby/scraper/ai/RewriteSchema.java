package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.model.Problem;
import java.util.LinkedHashMap;
import java.util.Map;

/** Schema tailored to the source signature; the AI cannot return a replacement contract. */
public final class RewriteSchema {
    private RewriteSchema() {}
    public static ObjectNode forProblem(Problem problem) {
        if (!"METHOD".equals(problem.contract().kind()))
            throw new IllegalArgumentException("Generation supports function tasks only; source snapshot remains available");
        Map<String, JsonNode> args = new LinkedHashMap<>();
        for (var parameter : problem.contract().parameters()) {
            if (args.put(parameter.name(), CaseDataLimits.schema(parameter.type())) != null)
                throw new IllegalArgumentException("Duplicate parameter name");
        }
        ObjectNode expected = CaseDataLimits.schema(problem.contract().returnType());
        ObjectNode example = object(Map.of("arguments", object(args), "expected", expected,
                "explanation", string()));
        var testFields = new LinkedHashMap<String, JsonNode>();
        testFields.put("id", string());
        testFields.put("visibility", enumeration("PUBLIC", "HIDDEN"));
        testFields.put("arguments", object(args));
        testFields.put("expected", expected);
        testFields.put("comparison", problem.contract().returnType().endsWith("[]")
                ? enumeration("EXACT", "UNORDERED_ARRAY") : enumeration("EXACT"));
        testFields.put("purpose", string());
        return object(Map.of("title", string(), "statement", string(), "examples", array(example),
                "tests", array(object(testFields))));
    }

    private static ObjectNode object(Map<String, ? extends JsonNode> fields) {
        ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", "object").put("additionalProperties", false);
        ObjectNode properties = node.putObject("properties");
        var required = node.putArray("required");
        // Stable key ordering makes request fingerprints independent of Map iteration order.
        fields.keySet().stream().sorted().forEach(key -> { properties.set(key, fields.get(key)); required.add(key); });
        return node;
    }
    private static ObjectNode string() { return JsonNodeFactory.instance.objectNode().put("type", "string"); }
    private static ObjectNode enumeration(String... values) {
        ObjectNode node = string(); var array = node.putArray("enum");
        for (String value : values) array.add(value);
        return node;
    }
    private static ObjectNode array(JsonNode items) {
        ObjectNode node = JsonNodeFactory.instance.objectNode().put("type", "array");
        node.set("items", items); return node;
    }
}
