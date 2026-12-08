package pl.codelobby.scraper.model;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;

/** The model supplies presentation and candidate cases, never the source contract or review status. */
public record ProblemDraft(
        String schemaVersion, String revisionId, Problem original, Rewrite rewrite,
        Generation generation, ValidationReport validation, String reviewStatus) {
    public record Rewrite(String title, String statement, List<Example> examples, List<TestCase> tests) {
        public Rewrite { examples = List.copyOf(examples); tests = List.copyOf(tests); }
    }
    public record Example(List<JsonNode> arguments, JsonNode expected, String explanation) {
        public Example { arguments = arguments.stream().map(JsonNode::<JsonNode>deepCopy).toList(); expected = expected.deepCopy(); }
    }
    public enum Visibility { PUBLIC, HIDDEN }
    public enum Comparison { EXACT, UNORDERED_ARRAY }
    public record TestCase(String id, Visibility visibility, List<JsonNode> arguments,
                           JsonNode expected, Comparison comparison, String purpose) {
        public TestCase { arguments = arguments.stream().map(JsonNode::<JsonNode>deepCopy).toList(); expected = expected.deepCopy(); }
    }
    public record Generation(String provider, String model, String promptVersion, String promptSha256,
                             String inputSha256, String generatedAt, String responseId,
                             String language, int publicTests, int hiddenTests, long totalTokens) {}
}
