package pl.codelobby.scraper.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.ai.*;
import pl.codelobby.scraper.export.*;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.*;
import pl.codelobby.scraper.source.*;
import pl.codelobby.scraper.validation.BasicProblemVerifier;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class PipelineServiceTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    private final GenerationOptions options = new GenerationOptions("fixture", "pl", "JAVA", 1, 1, 2000);

    @Test void fullPipelineExportsACompatibleTaskAndSuppliesTargetRequirementsToAi() throws Exception {
        var calls = new AtomicInteger(); var prompt = new AtomicReference<String>();
        var pipeline = pipeline(TestFixtures.problem(), (p,o,i) -> {
            calls.incrementAndGet(); prompt.set(i);
            return new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", o.model(), 0, json.tree("{}"));
        });
        var result = pipeline.run("sum", options, "preserve", new CodeLobbyJavaExporter(json), root);
        assertEquals(1, calls.get()); assertTrue(prompt.get().startsWith("preserve"));
        assertTrue(prompt.get().contains("unsupported evaluation semantics"));
        assertTrue(Files.exists(result.exported().resolve("create-task.json")));
        var report = json.read(result.report(), com.fasterxml.jackson.databind.JsonNode.class);
        assertEquals("EXPORTED_NEEDS_REVIEW", report.path("status").asText());
        assertEquals("EXPORT", report.path("stage").asText());
        assertTrue(Files.exists(root.resolve(report.path("normalizedPath").asText())));
        assertTrue(Files.exists(root.resolve(report.path("draftPath").asText())));
        assertEquals("NEEDS_REVIEW", json.read(result.draft(), ProblemDraft.class).reviewStatus());
    }

    @Test void incompatibleSourceIsPreservedAndRejectedBeforeAiIsCalled() throws Exception {
        var base = TestFixtures.problem();
        var unsupported = new Problem(base.schemaVersion(), base.id(), base.provenance(), base.title(), base.difficulty(), base.tags(),
                base.statementHtml(), base.statementText(), new Problem.Contract("METHOD", "sumNumbers",
                List.of(new Problem.Parameter("nums", "integer[][]")), "integer", "constraints", "{}"), Map.of(), "");
        var pipeline = pipeline(unsupported, (p,o,i) -> { fail("Must not contact AI"); return null; });
        var failure = assertThrows(PipelineService.Failure.class,
                () -> pipeline.run("sum", options, "preserve", new CodeLobbyJavaExporter(json), root));
        assertEquals(PipelineService.Stage.COMPATIBILITY, failure.stage());
        assertTrue(Files.exists(root.resolve("normalized/local-sum.json")));
        assertFalse(Files.exists(root.resolve("generation-requests")));
        assertEquals("FAILED", json.read(failure.report(), com.fasterxml.jackson.databind.JsonNode.class).path("status").asText());
    }

    @Test void rejectionKeepsAiAuditAndDoesNotExport() throws Exception {
        var pipeline = pipeline(TestFixtures.problem(), (p,o,i) -> {
            throw new GenerationRejectedException("review", "fixture rejection", json.tree("{\"status\":\"REJECTED\"}"));
        });
        var failure = assertThrows(PipelineService.Failure.class,
                () -> pipeline.run("sum", options, "preserve", new CodeLobbyJavaExporter(json), root));
        assertEquals(PipelineService.Stage.GENERATE, failure.stage());
        try (var files = Files.walk(root.resolve("ai-attempts"))) { assertEquals(1, files.filter(Files::isRegularFile).count()); }
        assertFalse(Files.exists(root.resolve("export")));
    }

    @Test void exportFailureKeepsDraftAndValidationForManualRecovery() throws Exception {
        var pipeline = successfulPipeline();
        var exporter = new ProblemExporter() {
            public String profile() { return "broken-v1"; }
            public Path export(ProblemDraft d, Path output) throws IOException { throw new IOException("fixture export error"); }
        };
        var failure = assertThrows(PipelineService.Failure.class, () -> pipeline.run("sum", options, "preserve", exporter, root));
        assertEquals(PipelineService.Stage.EXPORT, failure.stage());
        assertTrue(Files.exists(root.resolve("validation.json")));
        try (var drafts = Files.list(root.resolve("drafts"))) { assertEquals(1, drafts.count()); }
    }

    @Test void interruptionPreservesItsMeaningAndReport() throws Exception {
        var pipeline = pipeline(TestFixtures.problem(), (p,o,i) -> { throw new InterruptedException("fixture"); });
        assertThrows(InterruptedException.class, () -> pipeline.run("sum", options, "preserve", new UniversalJsonExporter(json), root));
        assertEquals("INTERRUPTED", json.read(root.resolve("pipeline-report.json"), com.fasterxml.jackson.databind.JsonNode.class).path("status").asText());
    }

    @Test void refusesToOverwriteAnyExistingRunFiles() throws Exception {
        Files.writeString(root.resolve("keep.txt"), "user data");
        assertThrows(IOException.class, () -> successfulPipeline().run("sum", options, "preserve", new UniversalJsonExporter(json), root));
        assertEquals("user data", Files.readString(root.resolve("keep.txt")));
        assertFalse(Files.exists(root.resolve("pipeline-report.json")));
    }

    @Test void targetRequirementsChangeGenerationIdentityAndUniversalExportStillWorks() throws Exception {
        var pipeline = successfulPipeline();
        var codelobby = pipeline.run("sum", options, "preserve", new CodeLobbyJavaExporter(json), root.resolve("codelobby"));
        var universal = pipeline.run("sum", options, "preserve", new UniversalJsonExporter(json), root.resolve("universal"));
        assertTrue(Files.isRegularFile(universal.exported()));
        var first = json.read(codelobby.draft(), ProblemDraft.class);
        var second = json.read(universal.draft(), ProblemDraft.class);
        assertNotEquals(first.generation().promptSha256(), second.generation().promptSha256());
        assertNotEquals(first.revisionId(), second.revisionId());
    }

    @Test void fetchFailureStopsBeforeAiAndKeepsFetchReport() {
        ProblemSource failing = new ProblemSource() {
            public String provider() { return "fixture"; }
            public List<String> discover(Selection s) { return List.of(); }
            public com.fasterxml.jackson.databind.JsonNode fetch(String reference) throws IOException { throw new IOException("fixture unavailable"); }
        };
        var backend = new AiBackendProvider.Backend(new BackendIdentity("fixture", "v1", "test://local", Map.of()),
                (p,o,i) -> { fail("Must not contact AI"); return null; });
        var pipeline = new PipelineService(new ProblemSourceProvider.Adapter(failing, raw -> { fail("Must not normalize"); return null; }),
                backend, new BasicProblemVerifier(json), json, Clock.systemUTC());
        var error = assertThrows(PipelineService.Failure.class,
                () -> pipeline.run("sum", options, "preserve", new UniversalJsonExporter(json), root));
        assertEquals(PipelineService.Stage.FETCH, error.stage());
        assertTrue(Files.exists(root.resolve("fetch-report.json")));
        assertFalse(Files.exists(root.resolve("generation-requests")));
    }

    private PipelineService successfulPipeline() {
        return pipeline(TestFixtures.problem(), (p,o,i) -> new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", o.model(), 0, json.tree("{}")));
    }
    private PipelineService pipeline(Problem problem, ProblemEnricher enricher) {
        ProblemSource source = new ProblemSource() {
            public String provider() { return "fixture"; }
            public List<String> discover(Selection s) { throw new AssertionError("No discovery in a single-task run"); }
            public com.fasterxml.jackson.databind.JsonNode fetch(String reference) throws IOException { return json.tree("{}"); }
        };
        return new PipelineService(new ProblemSourceProvider.Adapter(source, raw -> problem),
                new AiBackendProvider.Backend(new BackendIdentity("fixture", "v1", "test://local", Map.of()), enricher),
                new BasicProblemVerifier(json), json, Clock.systemUTC());
    }
}
