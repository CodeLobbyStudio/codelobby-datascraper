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
    private static final String EXAMPLE_SELECTION_POLICY = "novel-inputs-v1";
    private final StructuredModel model;
    private final JsonFiles json;
    private final Map<String, String> prompts;
    private final int caseRepairAttempts;
    private final int reviewRepairAttempts;

    public StagedProblemEnricher(StructuredModel model, JsonFiles json) {
        this(model, json, 0);
    }
    public StagedProblemEnricher(StructuredModel model, JsonFiles json, int caseRepairAttempts) {
        this(model, json, caseRepairAttempts, 0);
    }
    public StagedProblemEnricher(StructuredModel model, JsonFiles json, int caseRepairAttempts, int reviewRepairAttempts) {
        if (caseRepairAttempts < 0 || caseRepairAttempts > 1) throw new IllegalArgumentException("case-repair-attempts must be 0 or 1");
        if (reviewRepairAttempts < 0 || reviewRepairAttempts > 1) throw new IllegalArgumentException("review-repair-attempts must be 0 or 1");
        this.caseRepairAttempts = caseRepairAttempts;
        this.reviewRepairAttempts = reviewRepairAttempts;
        this.model = model; this.json = json;
        var loaded = new LinkedHashMap<String, String>();
        for (String stage : List.of("editorial", "coverage", "cases", "review", "test-repair")) {
            try (var stream = StagedProblemEnricher.class.getResourceAsStream("/prompts/" + VERSION + "/" + stage + ".txt")) {
                if (stream == null) throw new IllegalStateException("Bundled stage prompt missing: " + stage);
                loaded.put(stage, new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException failure) { throw new IllegalStateException("Cannot read stage prompt: " + stage); }
        }
        prompts = Map.copyOf(loaded);
    }

    @Override public String cacheIdentity(Problem problem) throws IOException {
        var assignment = List.of(new TestAssignment("test001", ProblemDraft.Visibility.PUBLIC, List.of("goal")));
        return json.hash(Map.ofEntries(Map.entry("version", VERSION), Map.entry("prompts", prompts),
                Map.entry("editorialSchema", QualitySchemas.editorial()), Map.entry("coverageSchema", QualitySchemas.coverage(50)),
                Map.entry("casesSchema", QualitySchemas.cases(problem, assignment)), Map.entry("reviewSchema", QualitySchemas.review()),
                Map.entry("exampleSelectionPolicy", EXAMPLE_SELECTION_POLICY), Map.entry("testAssignmentPolicy", TestAssignment.POLICY),
                Map.entry("caseDataLimits", CaseDataLimits.description()),
                Map.entry("caseRepairAttempts", caseRepairAttempts), Map.entry("reviewRepairAttempts", reviewRepairAttempts),
                Map.entry("testRepairSchema", QualitySchemas.testRepair(problem, assignment))));
    }

    @Override public Result enrich(Problem problem, GenerationOptions options, String instructions) throws IOException, InterruptedException {
        ObjectNode audit = json.mapper().createObjectNode().put("pipelineVersion", VERSION)
                .put("exampleSelectionPolicy", EXAMPLE_SELECTION_POLICY).put("testAssignmentPolicy", TestAssignment.POLICY)
                .put("caseDataPolicy", CaseDataLimits.POLICY)
                .put("caseRepairAttempts", caseRepairAttempts)
                .put("reviewRepairAttempts", reviewRepairAttempts).put("reviewRepairsUsed", 0);
        var stages = audit.putArray("stages");
        ObjectNode context = (ObjectNode) json.tree(new RewriteCodec(json).input(problem, options));
        context.set("exampleNovelty", sourceExampleNovelty(problem));
        String stage = "editorial";
        long tokens = 0;
        String responseId = "";
        String actualModel = options.model();
        List<TestAssignment> assignments = List.of();
        var sequence = new ArrayList<>(List.of("editorial", "coverage", "cases", "review"));
        var stageAttempts = new LinkedHashMap<String, Integer>();
        int reviewRepairsUsed = 0;
        try {
            for (int phase = 0; phase < sequence.size(); phase++) {
                String name = sequence.get(phase);
                stage = name;
                JsonNode schema = switch (name) {
                    case "editorial" -> QualitySchemas.editorial();
                    case "coverage" -> QualitySchemas.coverage(options.publicTests() + options.hiddenTests());
                    case "cases" -> QualitySchemas.cases(problem, assignments);
                    case "test-repair" -> QualitySchemas.testRepair(problem, assignments);
                    default -> QualitySchemas.review();
                };
                JsonNode repairFeedback = null;
                for (int attempt = 0; ; attempt++) {
                    var input = context.deepCopy().put("stage", name);
                    if (repairFeedback != null) input.set("caseRepair", repairFeedback);
                    String prompt = instructions + "\n\nCURRENT STAGE:\n" + prompts.get(name);
                    var entry = stages.addObject().put("stage", name).put("attempt", stageAttempts.merge(name, 1, Integer::sum));
                    entry.set("request", json.mapper().valueToTree(Map.of("model", options.model(), "instructions", prompt,
                            "input", input, "schema", schema, "maxOutputTokens", options.maxOutputTokens())));
                    StructuredModel.Reply reply;
                    try { reply = model.complete(options, prompt, input, schema); }
                    catch (AiResponseException rejected) {
                        entry.set("response", rejected.response());
                        entry.put("status", "PROVIDER_RESPONSE_REJECTED").put("errorCode", rejected.reason().name());
                        throw rejected;
                    }
                    entry.set("response", reply.rawResponse());
                    tokens = Math.addExact(tokens, reply.totalTokens()); responseId = reply.responseId(); actualModel = reply.model();
                    JsonNode value = parse(reply.text(), name);
                    try {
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
                            case "cases" -> validateCases(problem, context, value, options, assignments, entry);
                            case "test-repair" -> {
                                // This response cannot supply a title, statement, plan, assignments or examples.
                                json.mapper().treeToValue(value, TestRepair.class);
                                var candidate = json.mapper().createObjectNode();
                                candidate.set("examples", context.path("cases").path("examples").deepCopy());
                                candidate.set("tests", value.path("tests"));
                                validateCases(problem, context, candidate, options, assignments, entry);
                                // The next critic sees the corrected candidate, without the previous critic's opinion.
                                context.remove("testRepairFeedback");
                            }
                            default -> { audit.set("reviewOpinion", value); validateReview(value); }
                        }
                        break;
                    } catch (QualityFailure invalid) {
                        if (name.equals("review") && reviewRepairsUsed < reviewRepairAttempts && testsOnlyReviewFailure(value)) {
                            entry.put("status", "REJECTED_FOR_TEST_REPAIR");
                            context.set("testRepairFeedback", value.deepCopy());
                            sequence.add(phase + 1, "test-repair");
                            sequence.add(phase + 2, "review");
                            audit.put("reviewRepairsUsed", ++reviewRepairsUsed);
                            break;
                        }
                        if (!name.equals("cases") || invalid.code.isEmpty() || attempt >= caseRepairAttempts) throw invalid;
                        entry.put("status", "REJECTED_FOR_REPAIR").put("errorCode", invalid.code).put("error", invalid.getMessage());
                        repairFeedback = json.mapper().createObjectNode().put("code", invalid.code).put("message", invalid.getMessage());
                        ((ObjectNode) repairFeedback).set("details", invalid.details);
                        ((ObjectNode) repairFeedback).set("previousCandidate", value);
                        context.remove("cases");
                    }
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
                    : invalid instanceof pl.codelobby.scraper.http.HttpTransportException ? invalid.getMessage()
                    : invalid instanceof AiResponseException ? invalid.getMessage()
                    : "invalid or incomplete stage response; inspect the saved attempt";
            audit.put("errorType", invalid.getClass().getSimpleName()).put("error", message);
            if (invalid instanceof pl.codelobby.scraper.http.HttpTransportException transport)
                audit.put("errorCode", transport.reason().name());
            if (invalid instanceof QualityFailure quality && !quality.code.isEmpty()) audit.put("errorCode", quality.code);
            if (invalid instanceof AiResponseException response) audit.put("errorCode", response.reason().name());
            throw new GenerationRejectedException(stage, message, audit, invalid);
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
                               List<TestAssignment> assignments, ObjectNode auditEntry) throws IOException {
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
            if (!goals.containsAll(test.coverageIds())
                    || new HashSet<>(test.coverageIds()).size() != test.coverageIds().size())
                throw new QualityFailure("test references invalid coverage goals");
            covered.addAll(test.coverageIds());
        }
        if (publicCount != options.publicTests()) throw new QualityFailure("wrong public/hidden test split");
        if (!covered.equals(goals)) throw new QualityFailure("internal assignments do not cover the plan");
        context.set("cases", expanded);
        var rewrite = decodeRewrite(problem, context);
        for (int i = 0; i < rewrite.examples().size(); i++) {
            var example = rewrite.examples().get(i);
            validateValues(problem, example.arguments(), example.expected(), "example[" + i + "]");
        }
        for (var test : rewrite.tests()) {
            validateValues(problem, test.arguments(), test.expected(), "test:" + test.id());
            if (test.comparison() == ProblemDraft.Comparison.UNORDERED_ARRAY && !test.expected().isArray())
                throw new QualityFailure("INVALID_COMPARISON", "unordered comparison requires an array result",
                        json.mapper().createObjectNode().put("testId", test.id()).put("returnType", problem.contract().returnType()));
        }
        var sourceExamples = SourceExampleInputs.parse(problem, json);
        var uniqueExamples = new HashSet<List<JsonNode>>();
        var selection = auditEntry.putObject("exampleSelection").put("policy", EXAMPLE_SELECTION_POLICY)
                .put("sourceInputsParsed", sourceExamples.isPresent()).put("candidateCount", rewrite.examples().size());
        var omitted = selection.putArray("omitted");
        var selected = json.mapper().createArrayNode();
        for (int index = 0; index < rewrite.examples().size(); index++) {
            var example = rewrite.examples().get(index);
            String reason = sourceExamples.isPresent() && sourceExamples.get().contains(example.arguments())
                    ? "SOURCE_INPUT" : !uniqueExamples.add(example.arguments()) ? "DUPLICATE_GENERATED_INPUT" : "";
            if (!reason.isEmpty()) omitted.addObject().put("index", index).put("reason", reason);
            else selected.add(value.path("examples").get(index).deepCopy());
        }
        selection.put("selectedCount", selected.size());
        if (selected.isEmpty()) throw new QualityFailure("NO_NOVEL_EXAMPLES",
                "no novel examples remain after selecting distinct non-source inputs", selection.deepCopy());
        // Keep values and explanations intact. The reviewer receives only the selected presentation examples.
        expanded.set("examples", selected);
        var uniqueTests = new LinkedHashMap<List<JsonNode>, String>();
        var duplicates = json.mapper().createArrayNode();
        for (var test : rewrite.tests()) {
            String first = uniqueTests.putIfAbsent(test.arguments(), test.id());
            if (first != null) duplicates.addObject().put("firstId", first).put("duplicateId", test.id());
        }
        if (!duplicates.isEmpty()) throw new QualityFailure("DUPLICATE_TEST_INPUTS", "duplicate generated test inputs", duplicates);
    }

    private ObjectNode sourceExampleNovelty(Problem problem) {
        var original = SourceExampleInputs.parse(problem, json);
        var novelty = json.mapper().createObjectNode().put("sourceInputsParsed", original.isPresent());
        var forbidden = novelty.putArray("forbiddenExampleArguments");
        original.ifPresent(vectors -> vectors.forEach(vector -> {
            var arguments = forbidden.addObject();
            for (int i = 0; i < vector.size(); i++) arguments.set(problem.contract().parameters().get(i).name(), vector.get(i));
        }));
        return novelty;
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
        if (review.checks().values().stream().anyMatch(v -> !Set.of("PASS", "FAIL", "UNCERTAIN").contains(v)))
            throw new QualityFailure("invalid review verdict");
        if (!review.issues().isEmpty() || review.checks().values().stream().anyMatch(v -> !"PASS".equals(v)))
            throw new QualityFailure("the AI reviewer reported a failure or uncertainty; human review required");
    }
    private boolean testsOnlyReviewFailure(JsonNode value) throws IOException {
        var review = json.mapper().treeToValue(value, Review.class);
        if (!review.checks().keySet().equals(Set.copyOf(QualitySchemas.REVIEW_CHECKS))
                || review.checks().values().stream().anyMatch(v -> !Set.of("PASS", "FAIL", "UNCERTAIN").contains(v))) return false;
        for (String fixed : List.of("statementEquivalence", "constraintsPreserved", "exampleConsistency", "examplesNovel"))
            if (!"PASS".equals(review.checks().get(fixed))) return false;
        return !"PASS".equals(review.checks().get("testConsistency")) || !"PASS".equals(review.checks().get("coverageAdequate"));
    }
    private static List<String> goalIds(JsonNode plan) {
        var ids = new ArrayList<String>(); plan.path("goals").forEach(g -> ids.add(g.path("id").asText())); return ids;
    }
    private static boolean identifier(String value) { return value != null && value.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}"); }
    private void validateValues(Problem problem, List<JsonNode> arguments, JsonNode expected, String location) throws QualityFailure {
        if (arguments.size() != problem.contract().parameters().size()) throw new QualityFailure("wrong argument count");
        for (int i = 0; i < arguments.size(); i++) {
            if (!pl.codelobby.scraper.model.ValueTypes.matches(problem.contract().parameters().get(i).type(), arguments.get(i)))
                throw invalidValue(location, problem.contract().parameters().get(i).name(),
                        problem.contract().parameters().get(i).type(), arguments.get(i));
            validateSize(arguments.get(i), location + "." + problem.contract().parameters().get(i).name());
        }
        if (!pl.codelobby.scraper.model.ValueTypes.matches(problem.contract().returnType(), expected))
            throw invalidValue(location, "expected", problem.contract().returnType(), expected);
        validateSize(expected, location + ".expected");
    }
    private void validateSize(JsonNode value, String location) throws QualityFailure {
        if (!CaseDataLimits.accepts(value)) {
            var details = json.mapper().createObjectNode().put("location", location);
            details.set("caseDataLimits", json.mapper().valueToTree(CaseDataLimits.description()));
            throw new QualityFailure("CASE_DATA_LIMIT", "explicit test data exceeds generation limits at " + location, details);
        }
    }
    private QualityFailure invalidValue(String location, String field, String type, JsonNode value) {
        var details = json.mapper().createObjectNode().put("location", location).put("field", field).put("requiredType", type);
        details.set("requiredSchema", pl.codelobby.scraper.model.ValueTypes.schema(type)); details.set("received", value);
        return new QualityFailure("INVALID_VALUE_TYPE", "invalid value type or numeric range at " + location + "." + field, details);
    }
    private static void requireText(String value, int limit, String field) throws QualityFailure {
        if (value == null || value.isBlank() || value.length() > limit) throw new QualityFailure("invalid " + field);
    }
    private static final class QualityFailure extends IOException {
        private final String code;
        private final JsonNode details;
        QualityFailure(String message) { this("", message, com.fasterxml.jackson.databind.node.NullNode.instance); }
        QualityFailure(String code, String message, JsonNode details) { super(message); this.code = code; this.details = details; }
    }
    public record Editorial(String title, String statement) {}
    public record Goal(String id, String rule, String rationale) {}
    public record Coverage(List<Goal> goals) {}
    public record Cases(List<RewriteCodec.ModelExample> examples, List<CoveredTest> tests) {}
    public record AssignedCases(List<RewriteCodec.ModelExample> examples, Map<String, TestValues> tests) {}
    public record TestValues(Map<String, JsonNode> arguments, JsonNode expected, ProblemDraft.Comparison comparison, String purpose) {}
    public record TestRepair(Map<String, TestValues> tests) {}
    public record CoveredTest(String id, ProblemDraft.Visibility visibility, Map<String, JsonNode> arguments,
                              JsonNode expected, ProblemDraft.Comparison comparison, String purpose, List<String> coverageIds) {}
    public record Review(Map<String, String> checks, List<String> issues) {}
}
