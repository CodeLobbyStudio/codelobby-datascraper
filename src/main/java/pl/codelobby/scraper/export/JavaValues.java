package pl.codelobby.scraper.export;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ValueTypes;
import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.util.StringJoiner;

/** Deterministic literal generation; model text is never interpolated as Java code. */
final class JavaValues {
    private JavaValues() {}
    static String identifier(String name) {
        if (name == null || !name.matches("[A-Za-z_$][A-Za-z0-9_$]*")
                || !SourceVersion.isIdentifier(name) || SourceVersion.isKeyword(name, SourceVersion.RELEASE_21)
                || java.util.Set.of("var", "yield", "record", "sealed", "permits").contains(name))
            throw new IllegalArgumentException("Unsupported Java identifier: " + name);
        return name;
    }
    static String type(String sourceType) {
        if (!ValueTypes.supported(sourceType) || sourceType.contains("[][]"))
            throw new IllegalArgumentException("Runner supports primitive/String values and one-dimensional arrays only");
        if (sourceType.endsWith("[]")) return type(sourceType.substring(0, sourceType.length() - 2)) + "[]";
        return switch (sourceType) {
            case "integer", "int" -> "int";
            case "string", "String" -> "String";
            default -> sourceType;
        };
    }
    static String literal(String sourceType, JsonNode value, JsonFiles json) throws IOException {
        if (!ValueTypes.matches(sourceType, value)) throw new IllegalArgumentException("Value does not match " + sourceType);
        String javaType = type(sourceType);
        if (sourceType.endsWith("[]")) {
            String elementType = sourceType.substring(0, sourceType.length() - 2);
            var elements = new StringJoiner(", ");
            for (JsonNode element : value) elements.add(literal(elementType, element, json));
            return "new " + javaType + " {" + elements + "}";
        }
        return switch (javaType) {
            case "String" -> json.compact(value.asText());
            case "long" -> value.longValue() + "L";
            case "double" -> Double.toHexString(value.doubleValue());
            default -> value.toString();
        };
    }
}
