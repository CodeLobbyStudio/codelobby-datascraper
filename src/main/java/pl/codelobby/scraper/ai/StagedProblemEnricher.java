package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Editorial, coverage, cases, then a separate model review. Review is an opinion, not proof. */
public final class StagedProblemEnricher implements ProblemEnricher {
    public static final String VERSION = "quality-v2";
    private final StructuredModel model;
    private final JsonFiles json;
    private final Map<String, String> prompts;

    public StagedProblemEnricher(StructuredModel model, JsonFiles json) {
        this.model = model; this.json = json;
        var loaded = new LinkedHashMap<String, String>();
        for (String stage : List.of("editorial", "coverage", "cases", "review")) {
            try (var stream = StagedProblemEnricher.class.getResourceAsStream("/prompts/" + VERSION + "/" + stage + ".txt")) {
                if (stream == null) throw new IllegalStateException("Bundled stage prompt missing: " + stage);
                loaded.put(stage, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException failure) { throw new IllegalStateException("Cannot read stage prompt: " + stage); }
        }
        prompts = Map.copyOf(loaded);
    }

    @Override public String cacheIdentity(Problem problem) throws IOException {
        return json.hash(Map.of("version", VERSION, "prompts", prompts, "editorialSchema", QualitySchemas.editorial(),
                "coverageSchema", QualitySchemas.coverage(50), "casesSchema", QualitySchemas.cases(problem,
                        List.of(new TestAssignment("test001", ProblemDraft.Visibility.PUBLIC, List.of("goal")))),
                "reviewSchema", QualitySchemas.review()));
    }

    @Override public Result enrich(Problem problem, GenerationOptions options, String instructions) throws IOException, InterruptedException {
        ObjectNode audit = json.mapper().createObjectNode().put("pipelineVersion", VERSION);
        var stages = audit.putArray("stages");
        ObjectNode context = (ObjectNode) json.tree(new RewriteCodec(json).input(problem, options));
        String stage = "editorial";
        long tokens = 0;
        String responseId = "";
        String actualModel = options.model();
        List<TestAssignment> assignments = List.of();
        try {
            for (String name : List.of("editorial", "coverage", "cases", "review")) {
                stage = name;
                JsonNode schema = switch (name) {
                    case "editorial" -> QualitySchemas.editorial();
                    case "coverage" -> QualitySchemas.coverage(options.publicTests() + options.hiddenTests());
                    case "cases" -> QualitySchemas.cases(problem, assignments);
                    default -> QualitySchemas.review();
                };
                var input = context.deepCopy().put("stage", name);
                String prompt = instructions + "\n\nCURRENT STAGE:\n" + prompts.get(name);
                var entry = stages.addObject().put("stage", name);
                entry.set("request", json.mapper().valueToTree(Map.of("model", options.model(), "instructions", prompt,
                        "input", input, "schema", schema, "maxOutputTokens", options.maxOutputTokens())));
                var reply = model.complete(options, prompt, input, schema);
                entry.set("response", reply.rawResponse());
                tokens = Math.addExact(tokens, reply.totalTokens()); responseId = reply.responseId(); actualModel = reply.model();
                JsonNode value = parse(reply.text(), name);
                switch (name) {
                    case "editorial" -> {
                        var editorial = json.mapper().treeToValue(value, Editorial.class);
                        requireText(editorial.title(), 200, "title"); requireText(editorial.statement(), 16000, "statement");
                        context.set("editorial", value);
                    }
                    case "coverage" -> {
                        validatePlan(value, options); context.set("coverage", value);
                        assignments = TestAssignment.forPlan(goalIds(value), options);
                        context.set("testAssignments", json.mapper().valueToTree(assignments));
                    }
                    case "cases" -> { validateCases(problem, context, value, options, assignments); }
                    default -> { audit.set("reviewOpinion", value); validateReview(value); }
                }
            }
            audit.put("status", "ACCEPTED_FOR_HUMAN_REVIEW");
            return new Result(decodeRewrite(problem, context), responseId, actualModel, tokens, audit);
        } catch (AiConfigurationException invalid) {
            throw invalid;
        } catch (IOException | RuntimeException invalid) {
            audit.put("status", "REJECTED").put("failedStage", stage);
            // JSON parser diagnostics may contain generated text; expose only controlled messages.
            String message = invalid instanceof QualityFailure ? invalid.getMessage()
                    : invalid instanceof pl.codelobby.scraper.http.HttpApiException ? invalid.getMessage()
                    : "invalid or incomplete stage response; inspect the saved attempt";
            audit.put("errorType", invalid.getClass().getSimpleName()).put("error", message);
            throw new GenerationRejectedException(stage, message, audit);
        }
    }

    private JsonNode parse(String text, String stage) throws IOException {
        JsonNode value = json.tree(text);
        if (value == null || !value.isObject()) throw new QualityFailure(stage + " must return an object");
        return value;
    }

    private void validatePlan(JsonNode value, GenerationOptions options) throws IOException {
        var plan = json.mapper().treeToValue(value, Coverage.class);
        if (plan.goals().isEmpty() || plan.goals().size() > Math.min(12, options.publicTests() + options.hiddenTests()))
            throw new QualityFailure("coverage goals must fit the requested number of tests (maximum 12)");
        var ids = new HashSet<String>();
        for (var goal : plan.goals()) {
            if (!identifier(goal.id()) || !ids.add(goal.id())) throw new QualityFailure("invalid or duplicate coverage ID");
            requireText(goal.rule(), 1000, "coverage rule"); requireText(goal.rationale(), 1000, "coverage rationale");
        }
    }

    private void validateCases(Problem problem, ObjectNode context, JsonNode value, GenerationOptions options,
                               List<TestAssignment> assignments) throws IOException {
        var wire = json.mapper().treeToValue(value, AssignedCases.class);
        var expectedIds = new HashSet<String>(); assignments.forEach(a -> expectedIds.add(a.id()));
        if (!wire.tests().keySet().equals(expectedIds))
            throw new QualityFailure("generated test IDs do not match the fixed assignments");
        var expanded = json.mapper().createObjectNode(); expanded.set("examples", value.path("examples"));
        var expandedTests = expanded.putArray("tests");
        for (var assignment : assignments) {
            ObjectNode test = json.mapper().valueToTree(wire.tests().get(assignment.id()));
            test.put("id", assignment.id()).put("visibility", assignment.visibility().name());
            test.set("coverageIds", json.mapper().valueToTree(assignment.coverageIds()));
            expandedTests.add(test);
        }
        var cases = json.mapper().treeToValue(expanded, Cases.class);
        if (cases.examples().isEmpty() || cases.examples().size() > 5 || cases.tests().size() != options.publicTests() + options.hiddenTests())
            throw new QualityFailure("wrong number of examples or tests");
        var goals = new HashSet<>(goalIds(context.path("coverage"))); var covered = new HashSet<String>();
        var testIds = new HashSet<String>();
        long publicCount = 0;
        for (var test : cases.tests()) {
            if (!identifier(test.id()) || !testIds.add(test.id())) throw new QualityFailure("invalid or duplicate test ID");
            if (test.visibility() == ProblemDraft.Visibility.PUBLIC) publicCount++;
            if (test.coverageIds().isEmpty() || !goals.containsAll(test.coverageIds())
                    || new HashSet<>(test.coverageIds()).size() != test.coverageIds().size())
                throw new QualityFailure("test references invalid coverage goals");
            covered.addAll(test.coverageIds());
        }
        if (publicCount != options.publicTests()) throw new QualityFailure("wrong public/hidden test split");
        if (!covered.equals(goals)) throw new QualityFailure("internal assignments do not cover the plan");
        context.set("cases", expanded);
        var rewrite = decodeRewrite(problem, context);
        for (var example : rewrite.examples()) validateValues(problem, example.arguments(), example.expected());
        for (var test : rewrite.tests()) {
            validateValues(problem, test.arguments(), test.expected());
            if (test.comparison() == ProblemDraft.Comparison.UNORDERED_ARRAY && !test.expected().isArray())
                throw new QualityFailure("unordered comparison requires an array result");
        }
        var sourceExamples = SourceExampleInputs.parse(problem, json);
        var uniqueExamples = new HashSet<List<JsonNode>>();
        for (var example : rewrite.examples()) {
            if (!uniqueExamples.add(example.arguments())) throw new QualityFailure("duplicate generated examples");
            if (sourceExamples.isPresent() && sourceExamples.get().contains(example.arguments()))
                throw new QualityFailure("a generated example repeats a source input");
        }
        var uniqueTests = new HashSet<List<JsonNode>>();
        for (var test : rewrite.tests()) {
            if (!uniqueTests.add(test.arguments())) throw new QualityFailure("duplicate generated test inputs");
        }
    }

    private ProblemDraft.Rewrite decodeRewrite(Problem problem, ObjectNode context) throws IOException {
        var result = json.mapper().createObjectNode();
        result.set("title", context.path("editorial").path("title"));
        result.set("statement", context.path("editorial").path("statement"));
        result.set("examples", context.path("cases").path("examples"));
        var tests = result.putArray("tests");
        for (JsonNode value : context.path("cases").path("tests")) {
            ObjectNode test = value.deepCopy(); test.remove("coverageIds"); tests.add(test);
        }
        return new RewriteCodec(json).decode(problem, json.compact(result));
    }

    private void validateReview(JsonNode value) throws IOException {
        var review = json.mapper().treeToValue(value, Review.class);
        if (!review.checks().keySet().equals(Set.copyOf(QualitySchemas.REVIEW_CHECKS))) throw new QualityFailure("missing review checks");
        if (!review.issues().isEmpty() || review.checks().values().stream().anyMatch(v -> !"PASS".equals(v)))
            throw new QualityFailure("the AI reviewer reported a failure or uncertainty; human review required");
    }
    private static List<String> goalIds(JsonNode plan) {
        var ids = new ArrayList<String>(); plan.path("goals").forEach(g -> ids.add(g.path("id").asText())); return ids;
    }
    private static boolean identifier(String value) { return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}"); }
    private static void validateValues(Problem problem, List<JsonNode> arguments, JsonNode expected) throws QualityFailure {
        if (arguments.size() != problem.contract().parameters().size()) throw new QualityFailure("wrong argument count");
        for (int i = 0; i < arguments.size(); i++) {
            if (!pl.codelobby.scraper.model.ValueTypes.matches(problem.contract().parameters().get(i).type(), arguments.get(i)))
                throw new QualityFailure("invalid argument type");
        }
        if (!pl.codelobby.scraper.model.ValueTypes.matches(problem.contract().returnType(), expected))
            throw new QualityFailure("invalid expected-result type");
    }
    private static void requireText(String value, int limit, String field) throws QualityFailure {
        if (value == null || value.isBlank() || value.length() > limit) throw new QualityFailure("invalid " + field);
    }
    private static final class QualityFailure extends IOException { QualityFailure(String message) { super(message); } }
    public record Editorial(String title, String statement) {}
    public record Goal(String id, String rule, String rationale) {}
    public record Coverage(List<Goal> goals) {}
    public record Cases(List<RewriteCodec.ModelExample> examples, List<CoveredTest> tests) {}
    public record AssignedCases(List<RewriteCodec.ModelExample> examples, Map<String, TestValues> tests) {}
    public record TestValues(Map<String, JsonNode> arguments, JsonNode expected, ProblemDraft.Comparison comparison, String purpose) {}
    public record CoveredTest(String id, ProblemDraft.Visibility visibility, Map<String, JsonNode> arguments,
                              JsonNode expected, ProblemDraft.Comparison comparison, String purpose, List<String> coverageIds) {}
    public record Review(Map<String, String> checks, List<String> issues) {}
}
