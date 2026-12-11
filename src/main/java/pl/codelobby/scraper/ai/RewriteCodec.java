package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

/** Provider-independent wire contract. Model text is always parsed strictly, never repaired implicitly. */
public final class RewriteCodec {
    private final JsonFiles json;
    public RewriteCodec(JsonFiles json) { this.json = json; }

    public String input(Problem problem, GenerationOptions options) throws IOException {
        ObjectNode input = json.mapper().createObjectNode();
        // Keep full source semantics (including HTML formulas), but omit unrelated language snippets.
        input.set("source", json.mapper().valueToTree(new SourceContext(problem.title(), problem.difficulty(), problem.tags(),
                problem.statementHtml(), problem.contract(), problem.exampleInputsRaw())));
        input.set("requirements", json.mapper().valueToTree(options));
        input.set("caseDataLimits", json.mapper().valueToTree(CaseDataLimits.description()));
        return json.compact(input);
    }

    public ProblemDraft.Rewrite decode(Problem problem, String text) throws IOException {
        ModelRewrite generated;
        try { generated = json.mapper().readValue(text, ModelRewrite.class); }
        catch (IOException | RuntimeException invalid) { throw new IOException("Invalid structured rewrite; no draft created"); }
        try {
            var examples = new ArrayList<ProblemDraft.Example>();
            for (var e : generated.examples()) examples.add(new ProblemDraft.Example(
                    orderedArguments(problem, e.arguments()), e.expected(), e.explanation()));
            var tests = new ArrayList<ProblemDraft.TestCase>();
            for (var t : generated.tests()) tests.add(new ProblemDraft.TestCase(t.id(), t.visibility(),
                    orderedArguments(problem, t.arguments()), t.expected(), t.comparison(), t.purpose()));
            return new ProblemDraft.Rewrite(generated.title(), generated.statement(), examples, tests);
        } catch (RuntimeException invalid) { throw new IOException("Invalid structured rewrite values; no draft created"); }
    }

    private static List<JsonNode> orderedArguments(Problem problem, Map<String, JsonNode> arguments) throws IOException {
        var names = problem.contract().parameters().stream().map(Problem.Parameter::name).toList();
        if (arguments == null || !arguments.keySet().equals(new HashSet<>(names)))
            throw new IOException("Generated arguments do not match the fixed source signature");
        return names.stream().map(arguments::get).toList();
    }

    private record SourceContext(String title, String difficulty, List<String> tags, String statementHtml,
                                 Problem.Contract contract, String exampleInputsRaw) {}
    public record ModelRewrite(String title, String statement, List<ModelExample> examples, List<ModelTest> tests) {}
    public record ModelExample(Map<String, JsonNode> arguments, JsonNode expected, String explanation) {}
    public record ModelTest(String id, ProblemDraft.Visibility visibility, Map<String, JsonNode> arguments,
                            JsonNode expected, ProblemDraft.Comparison comparison, String purpose) {}
}
