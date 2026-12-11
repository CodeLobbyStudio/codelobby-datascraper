package pl.codelobby.scraper.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Set;

/** Supported portable value types. Adding a source does not require adding a new type system. */
public final class ValueTypes {
    private ValueTypes() {}
    public static boolean supported(String type) {
        if (type == null || type.length() > 80) return false;
        if (type.endsWith("[]")) return supported(type.substring(0, type.length() - 2));
        return Set.of("integer", "int", "long", "boolean", "double", "string", "String").contains(type);
    }
    public static boolean matches(String type, JsonNode value) {
        if (!supported(type) || value == null || value.isNull()) return false;
        if (type.endsWith("[]")) {
            if (!value.isArray()) return false;
            for (JsonNode element : value) if (!matches(type.substring(0, type.length() - 2), element)) return false;
            return true;
        }
        return switch (type) {
            case "integer", "int" -> value.isIntegralNumber() && value.canConvertToInt();
            case "long" -> value.isIntegralNumber() && value.canConvertToLong();
            case "boolean" -> value.isBoolean();
            case "double" -> value.isNumber() && Double.isFinite(value.doubleValue());
            case "string", "String" -> value.isTextual();
            default -> false;
        };
    }
    public static ObjectNode schema(String type) {
        if (!supported(type)) throw new IllegalArgumentException("Unsupported portable type: " + type);
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        if (type.endsWith("[]")) {
            node.put("type", "array").set("items", schema(type.substring(0, type.length() - 2)));
        } else node.put("type", switch (type) {
            case "integer", "int", "long" -> "integer";
            case "double" -> "number";
            case "boolean" -> "boolean";
            default -> "string";
        });
        if (type.equals("integer") || type.equals("int")) node.put("minimum", Integer.MIN_VALUE).put("maximum", Integer.MAX_VALUE);
        if (type.equals("long")) node.put("minimum", Long.MIN_VALUE).put("maximum", Long.MAX_VALUE);
        return node;
    }
}
