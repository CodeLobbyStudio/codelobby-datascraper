package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.model.ValueTypes;
import java.util.Map;

/** Limits explicit AI-generated literals, never the source problem's admissible input domain. */
public final class CaseDataLimits {
    public static final String POLICY = "bounded-inline-v1";
    public static final int MAX_ARRAY_ITEMS = 128;
    public static final int MAX_STRING_CODE_POINTS = 1024;
    private CaseDataLimits() {}

    public static Map<String, Object> description() {
        return Map.of("policy", POLICY, "maxArrayItems", MAX_ARRAY_ITEMS, "maxStringCodePoints", MAX_STRING_CODE_POINTS,
                "scope", "Generated example/test arguments and expected values only. Original constraints remain unchanged; large-scale performance is not verified.");
    }
    public static ObjectNode schema(String type) {
        var schema = ValueTypes.schema(type);
        bound(schema); return schema;
    }
    private static void bound(ObjectNode schema) {
        if ("array".equals(schema.path("type").asText())) {
            schema.put("maxItems", MAX_ARRAY_ITEMS); bound((ObjectNode) schema.path("items"));
        } else if ("string".equals(schema.path("type").asText())) schema.put("maxLength", MAX_STRING_CODE_POINTS);
    }
    public static boolean accepts(JsonNode value) {
        if (value.isTextual()) {
            String text = value.textValue();
            return text.codePointCount(0, text.length()) <= MAX_STRING_CODE_POINTS;
        }
        if (value.isArray()) {
            if (value.size() > MAX_ARRAY_ITEMS) return false;
            for (var item : value) if (!accepts(item)) return false;
        }
        return true;
    }
}
