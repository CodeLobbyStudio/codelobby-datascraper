package pl.codelobby.scraper.export;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.tools.ToolProvider;
import static org.junit.jupiter.api.Assertions.*;

class CodeLobbyJavaExporterTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    @Test void exportsBackendPayloadAndReviewSidecarAndCompilesJava() throws Exception {
        var draft = TestFixtures.draft(json);
        Path folder = new CodeLobbyJavaExporter(json).export(draft, root);
        var payload = json.read(folder.resolve("create-task.json"), CodeLobbyJavaExporter.Task.class);
        var files = payload.languages().getFirst().files();
        assertEquals(3, files.size());
        assertTrue(payload.description().contains(draft.original().contract().constraintsText()));
        assertTrue(files.getFirst().content().contains("public static int sumNumbers"));
        assertEquals("NEEDS_REVIEW", json.read(folder.resolve("manifest.json"), CodeLobbyJavaExporter.Manifest.class).reviewStatus());
        compileFixtureFiles(files);
        assertThrows(IOException.class, () -> new CodeLobbyJavaExporter(json).export(draft, root));
    }
    @Test void refusesUnorderedComparisonInsteadOfChangingSemantics() throws Exception {
        var draft = TestFixtures.draft(json);
        var test = new ProblemDraft.TestCase("unordered", ProblemDraft.Visibility.PUBLIC, List.of(json.tree("[1,2]")),
                json.tree("[0,1]"), ProblemDraft.Comparison.UNORDERED_ARRAY, "order");
        var rewrite = new ProblemDraft.Rewrite("Title", "Statement", draft.rewrite().examples(), List.of(test));
        assertThrows(IllegalArgumentException.class, () -> new CodeLobbyJavaExporter(json)
                .export(TestFixtures.draft(json, draft.original(), rewrite), root));
        try (var entries = Files.list(root)) { assertEquals(0, entries.count()); }
    }
    @Test void stringArrayArgumentIsNotExpandedAsVarargs() throws Exception {
        var base = TestFixtures.problem();
        var p = new Problem(base.schemaVersion(), base.id(), base.provenance(), base.title(), base.difficulty(), base.tags(),
                base.statementHtml(), base.statementText(), new Problem.Contract("METHOD", "count", List.of(new Problem.Parameter("values", "string[]")),
                "integer", "At most 10 strings", "{}"), Map.of(), "");
        var args = List.of(json.tree("[\"quote\\\"\\n\",\"\\\\u000a\"]"));
        var rewrite = new ProblemDraft.Rewrite("Title", "Statement",
                List.of(new ProblemDraft.Example(args, json.tree("2"), "")),
                List.of(new ProblemDraft.TestCase("p1", ProblemDraft.Visibility.PUBLIC, args, json.tree("2"), ProblemDraft.Comparison.EXACT, "")));
        Path folder = new CodeLobbyJavaExporter(json).export(TestFixtures.draft(json, p, rewrite), root);
        // Backend DTO intentionally permits an omitted optional hidden suite; domain snapshots do not.
        CodeLobbyJavaExporter.Task payload = json.mapper().readerFor(CodeLobbyJavaExporter.Task.class)
                .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .without(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                .readValue(folder.resolve("create-task.json").toFile());
        assertNull(payload.languages().getFirst().javaHiddenTests());
        var tests = payload.languages().getFirst().files().getLast().content();
        assertTrue(tests.contains("(Object) (new String[]"));
        compileFixtureFiles(payload.languages().getFirst().files());
    }
    @Test void rejectsCodeInjectionThroughSourceIdentifiersAndUnsupportedTypes() {
        assertThrows(IllegalArgumentException.class, () -> JavaValues.identifier("f() { throw new Error(); }"));
        assertThrows(IllegalArgumentException.class, () -> JavaValues.identifier("class"));
        assertThrows(IllegalArgumentException.class, () -> JavaValues.type("integer[][]"));
        assertThrows(IllegalArgumentException.class, () -> JavaValues.type("ListNode"));
    }

    @Test void negativeScalarArgumentsIncludingMinimumIntegersCompile() throws Exception {
        var base = TestFixtures.problem();
        var problem = new Problem(base.schemaVersion(), base.id(), base.provenance(), base.title(), base.difficulty(), base.tags(),
                base.statementHtml(), base.statementText(), new Problem.Contract("METHOD", "classify", List.of(
                new Problem.Parameter("value", "integer"), new Problem.Parameter("distance", "long"),
                new Problem.Parameter("temperature", "double")), "boolean", "Synthetic scalar boundaries", "{}"), Map.of(), "");
        var args = List.of(json.tree("-2147483648"), json.tree("-9223372036854775808"), json.tree("-0.5"));
        var rewrite = new ProblemDraft.Rewrite("Scalar arguments", "Synthetic fixture",
                List.of(new ProblemDraft.Example(args, json.tree("true"), "Boundary values")),
                List.of(new ProblemDraft.TestCase("p1", ProblemDraft.Visibility.PUBLIC, args, json.tree("true"), ProblemDraft.Comparison.EXACT, "Boundary"),
                        new ProblemDraft.TestCase("h1", ProblemDraft.Visibility.HIDDEN,
                                List.of(json.tree("-1"), json.tree("-2"), json.tree("-0.0")), json.tree("true"), ProblemDraft.Comparison.EXACT, "Negative scalars")));
        Path folder = new CodeLobbyJavaExporter(json).export(TestFixtures.draft(json, problem, rewrite), root);
        var payload = json.read(folder.resolve("create-task.json"), CodeLobbyJavaExporter.Task.class);
        compileFixtureFiles(payload.languages().getFirst().files());
    }

    @Test void rejectsExplicitCustomJudgeAndAlternativeOrderEvenWhenGeneratedTestsUseExactComparison() throws Exception {
        var base = TestFixtures.problem();
        for (String html : List.of("<p>Modify the input, then return its length.</p><h3>Custom <b>Judge</b>:</h3><p>Check modified input too.</p>",
                "<p>You can return the answer in any order.</p>")) {
            var p = new Problem(base.schemaVersion(), base.id(), base.provenance(), base.title(), base.difficulty(), base.tags(), html,
                    "ignored stale text", base.contract(), base.starterCode(), base.exampleInputsRaw());
            var exporter = new CodeLobbyJavaExporter(json);
            assertThrows(IllegalArgumentException.class, () -> exporter.validateSource(p));
            assertThrows(IllegalArgumentException.class, () -> exporter.export(TestFixtures.draft(json, p, TestFixtures.rewrite(json)), root));
        }
        try (var files = Files.list(root)) { assertEquals(0, files.count()); }
    }
    @Test void inputOrderOrOptionalInPlaceOptimizationDoesNotImplyUnsupportedEvaluation() {
        var base = TestFixtures.problem();
        String html = "<p>Return the sum.</p><p>The inputs may be in any order.</p><p>Follow-up: can you do it in-place?</p>";
        var p = new Problem(base.schemaVersion(), base.id(), base.provenance(), base.title(), base.difficulty(), base.tags(), html,
                base.statementText(), base.contract(), base.starterCode(), base.exampleInputsRaw());
        assertDoesNotThrow(() -> new CodeLobbyJavaExporter(json).validateSource(p));
    }

    private void compileFixtureFiles(List<CodeLobbyJavaExporter.TaskFile> files) throws IOException {
        Path compile = Files.createTempDirectory(root, "compile-");
        Path stub = compile.resolve("codelobby/testing/Cases.java");
        Files.createDirectories(stub.getParent());
        // Test-only compile stub. Production Cases belongs to Runner; it is not shipped with the scraper.
        Files.writeString(stub, "package codelobby.testing; public class Cases implements AutoCloseable { public void equal(String id, Object expected, Object... args) {} public void close() {} }");
        var arguments = new ArrayList<String>(List.of("--release", "21", "-d", compile.resolve("classes").toString(), stub.toString()));
        for (var file : files) {
            Path path = compile.resolve(file.path()); Files.createDirectories(path.getParent());
            Files.writeString(path, file.content()); arguments.add(path.toString());
        }
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)));
    }
}
