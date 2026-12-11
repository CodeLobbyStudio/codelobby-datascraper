package pl.codelobby.scraper.batch;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.ai.*;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.config.PipelineConfiguration;
import pl.codelobby.scraper.export.*;
import pl.codelobby.scraper.http.HttpTransportException;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.source.*;
import pl.codelobby.scraper.validation.BasicProblemVerifier;
import java.io.IOException;
import java.net.URI;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static org.junit.jupiter.api.Assertions.*;
import static pl.codelobby.scraper.batch.BatchReport.Result;
import static pl.codelobby.scraper.batch.BatchReport.Status;

class BatchServiceTest {
    @TempDir Path root;
    final JsonFiles json = new JsonFiles();
    final BackendIdentity identity = new BackendIdentity("fixture", "v1", "test://local", Map.of());
    final PipelineConfiguration configuration = new PipelineConfiguration(1, "fixture", "model", "default",
            URI.create("http://127.0.0.1:11434"), "pl", "JAVA", 1, 1, 2000, 60, 500L, 0, 0);
    final List<String> fetched = new ArrayList<>();
    final List<String> generated = new ArrayList<>();
    boolean catalogOffline;
    int catalogCalls;
    ProblemSource.Selection selection;

    @Test void reachesExportGoalReplacingUnsupportedAndRejectedCandidatesAndDeduplicatingTheQueue() throws Exception {
        var plan = plan(2, 6);
        var result = service(List.of("unsupported", "unsupported", "rejected", "one", "two", "unused"), p -> {
            if (p.id().endsWith("rejected")) throw new GenerationRejectedException("review", "fixture rejection", json.tree("{}"));
        }).execute(root, plan, false);
        assertEquals(Status.COMPLETED, result.status()); assertEquals(2, result.exportedCount());
        assertEquals(List.of(Result.SKIPPED, Result.FAILED, Result.EXPORTED_NEEDS_REVIEW, Result.EXPORTED_NEEDS_REVIEW),
                result.attempts().stream().map(BatchReport.Attempt::result).toList());
        assertEquals(List.of("unsupported", "rejected", "one", "two"), fetched);
        assertEquals(3, generated.size()); assertEquals(1, catalogCalls);
        assertEquals(new ProblemSource.Selection(6, "EASY", "array"), selection);
        assertEquals(result, BatchService.read(root, json));
    }

    @Test void budgetExhaustionSurvivesResumeWithoutMoreAiCalls() throws Exception {
        var service = service(List.of("rejected", "extra"), p -> {
            throw new GenerationRejectedException("review", "fixture", json.tree("{}"));
        });
        assertEquals(Status.BUDGET_EXHAUSTED, service.execute(root, plan(1, 1), false).status());
        assertEquals(Status.BUDGET_EXHAUSTED, service.execute(root, plan(1, 1), true).status());
        assertEquals(1, generated.size()); assertEquals(1, catalogCalls);
    }

    @Test void reportsSourceExhaustionWhenTheCatalogHasTooFewCandidates() throws Exception {
        var result = service(List.of("one"), p -> {}).execute(root, plan(2, 4), false);
        assertEquals(Status.SOURCE_EXHAUSTED, result.status()); assertEquals(1, result.exportedCount());
    }

    @Test void outagePausesInsteadOfConsumingTheQueueAndResumePreservesTheFirstExport() throws Exception {
        var offline = new AtomicBoolean(true);
        var service = service(List.of("one", "two", "three"), p -> {
            if (p.id().endsWith("two") && offline.get()) throw new GenerationRejectedException("editorial", "offline", json.tree("{}"),
                    new HttpTransportException(HttpTransportException.Reason.CONNECTION_FAILED, URI.create("http://127.0.0.1:11434"), null));
        });
        var paused = service.execute(root, plan(2, 4), false);
        assertEquals(Status.PAUSED, paused.status()); assertEquals(2, fetched.size());
        var firstExport = root.resolve(paused.attempts().getFirst().exportPath());
        byte[] before = Files.readAllBytes(firstExport.resolve("create-task.json"));
        offline.set(false);
        var resumed = service.execute(root, plan(2, 4), true);
        assertEquals(Status.COMPLETED, resumed.status()); assertEquals(3, resumed.attempts().size());
        assertEquals(List.of("one", "two", "two"), fetched);
        assertEquals(1, catalogCalls); assertArrayEquals(before, Files.readAllBytes(firstExport.resolve("create-task.json")));
        assertTrue(Files.isRegularFile(root.resolve(paused.attempts().getLast().directory()).resolve("pipeline-report.json")));
    }

    @Test void discoveryFailureCanBeResumedWithoutUsingTheAttemptBudget() throws Exception {
        var service = service(List.of("one"), p -> {}); catalogOffline = true;
        var paused = service.execute(root, plan(1, 2), false);
        assertEquals(Status.PAUSED, paused.status()); assertFalse(paused.discovered()); assertTrue(paused.attempts().isEmpty());
        catalogOffline = false;
        assertEquals(Status.COMPLETED, service.execute(root, plan(1, 2), true).status());
        assertEquals(2, catalogCalls); assertEquals(1, fetched.size());
    }

    @Test void outageOnTheLastAllowedAttemptReportsExhaustedBudgetAndCannotMakeMoreCallsOnResume() throws Exception {
        var service = service(List.of("one"), p -> {
            throw new GenerationRejectedException("editorial", "offline", json.tree("{}"),
                    new HttpTransportException(HttpTransportException.Reason.TIMEOUT, URI.create("http://127.0.0.1:11434"), null));
        });
        assertEquals(Status.BUDGET_EXHAUSTED, service.execute(root, plan(1, 1), false).status());
        assertEquals(Status.BUDGET_EXHAUSTED, service.execute(root, plan(1, 1), true).status());
        assertEquals(1, generated.size());
    }

    @Test void interruptionPreservesAuditAndConsumesABoundedAttemptOnRetry() throws Exception {
        var interrupt = new AtomicBoolean(true);
        var service = service(List.of("one"), p -> { if (interrupt.get()) throw new InterruptedException("fixture"); });
        assertThrows(InterruptedException.class, () -> service.execute(root, plan(1, 2), false));
        var interrupted = BatchService.read(root, json);
        assertEquals(Status.INTERRUPTED, interrupted.status());
        assertEquals(Result.INTERRUPTED, interrupted.attempts().getLast().result());
        interrupt.set(false);
        var resumed = service.execute(root, plan(1, 2), true);
        assertEquals(Status.COMPLETED, resumed.status()); assertEquals(2, resumed.attempts().size());
        assertNotEquals(resumed.attempts().getFirst().directory(), resumed.attempts().getLast().directory());
    }

    @Test void crashBeforePipelineStartsRetainsTheOriginalAttemptAndUsesANewDirectory() throws Exception {
        var plan = plan(1, 2);
        var crashed = service(List.of("one"), p -> {}, new CodeLobbyJavaExporter(json), report -> {
            if (!report.attempts().isEmpty() && report.attempts().getLast().result() == Result.RUNNING) throw new SimulatedCrash();
        });
        assertThrows(SimulatedCrash.class, () -> crashed.execute(root, plan, false));
        assertEquals(Result.RUNNING, BatchService.read(root, json).attempts().getFirst().result());
        var result = service(List.of("must-not-discover"), p -> {}).execute(root, plan, true);
        assertEquals(Status.COMPLETED, result.status()); assertEquals(2, result.attempts().size());
        assertEquals(Result.INTERRUPTED, result.attempts().getFirst().result());
        assertEquals(1, generated.size());
    }

    @Test void crashAfterPipelineExportRecoversItWithoutRegeneratingOrDuplicatingTheExport() throws Exception {
        var plan = plan(1, 2);
        var service = service(List.of("one"), p -> {});
        var completed = service.execute(root, plan, false);
        var a = completed.attempts().getFirst();
        // Model the crash window: pipeline finished, but its outcome was not checkpointed by batch.
        var pending = new BatchReport.Attempt(a.number(), a.reference(), Result.RUNNING, "", a.directory(), "", "", "");
        json.write(root.resolve(BatchService.REPORT), new BatchReport("1.0", plan, json.hash(plan), Status.RUNNING,
                true, completed.candidates(), List.of(pending), completed.createdAt(), completed.updatedAt(), ""));
        var recovered = service.execute(root, plan, true);
        assertEquals(Status.COMPLETED, recovered.status()); assertEquals(1, recovered.attempts().size());
        assertEquals(a.exportSha256(), recovered.attempts().getFirst().exportSha256());
        assertEquals(1, generated.size());
    }

    @Test void rejectsModifiedOrMissingCompletedExportsBeforeAnyNewRequests() throws Exception {
        var service = service(List.of("one"), p -> {});
        var result = service.execute(root, plan(1, 2), false);
        Path payload = root.resolve(result.attempts().getFirst().exportPath()).resolve("create-task.json");
        byte[] original = Files.readAllBytes(payload);
        Files.writeString(payload, "{}");
        assertThrows(IOException.class, () -> service.execute(root, plan(1, 2), true));
        Files.write(payload, original); Files.delete(payload);
        assertThrows(IOException.class, () -> service.execute(root, plan(1, 2), true));
        assertEquals(1, generated.size());
    }

    @Test void rejectsChangedPlansAndExistingOutputInsteadOfOverwritingIt() throws Exception {
        var service = service(List.of("one"), p -> {});
        service.execute(root, plan(1, 2), false);
        assertThrows(IOException.class, () -> service.execute(root, plan(2, 3), true));
        assertThrows(IOException.class, () -> service.execute(root, plan(1, 2), false));
        assertEquals(1, generated.size());
    }

    @Test void lockingPreventsConcurrentRunsAndDoesNotNeedManualRemovalAfterRelease() throws Exception {
        try (var channel = FileChannel.open(root.resolve(".batch.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            assertThrows(IOException.class, () -> service(List.of("one"), p -> {}).execute(root, plan(1, 2), false));
            assertFalse(Files.exists(root.resolve(BatchService.REPORT)));
        }
        assertEquals(Status.COMPLETED, service(List.of("one"), p -> {}).execute(root, plan(1, 2), false).status());
    }

    @Test void universalExportAlsoSupportsFingerprintAndResume() throws Exception {
        var exporter = new UniversalJsonExporter(json);
        var plan = new BatchPlan("fixture", exporter.profile(), 1, 2, "", "", configuration, identity, "preserve", exporter.generationRequirements());
        var service = service(List.of("one"), p -> {}, exporter, report -> {});
        assertEquals(Status.COMPLETED, service.execute(root, plan, false).status());
        assertEquals(Status.COMPLETED, service.execute(root, plan, true).status());
        assertEquals(1, generated.size());
    }

    @Test void exportStorageFailurePausesTheBatchWithTheDraftPreserved() throws Exception {
        var exporter = new ProblemExporter() {
            public String profile() { return "broken"; }
            public Path export(pl.codelobby.scraper.model.ProblemDraft draft, Path output) throws IOException { throw new IOException("disk fixture"); }
        };
        var plan = new BatchPlan("fixture", "broken", 1, 2, "", "", configuration, identity, "preserve", "");
        var result = service(List.of("one", "two"), p -> {}, exporter, report -> {}).execute(root, plan, false);
        assertEquals(Status.PAUSED, result.status()); assertEquals(1, fetched.size());
        assertEquals("EXPORT", result.attempts().getFirst().stage());
        assertTrue(Files.isDirectory(root.resolve(result.attempts().getFirst().directory()).resolve("drafts")));
    }

    @Test void sourceTransportFailureRetainsItsTypedCauseAndPausesInsteadOfSkippingEverything() throws Exception {
        var source = new ProblemSource() {
            public String provider() { return "fixture"; }
            public List<String> discover(Selection s) { return List.of("one", "two"); }
            public com.fasterxml.jackson.databind.JsonNode fetch(String reference) throws IOException {
                fetched.add(reference);
                throw new HttpTransportException(HttpTransportException.Reason.CONNECTION_FAILED, URI.create("https://example.invalid"), null);
            }
        };
        var backend = new AiBackendProvider.Backend(identity, (p,o,i) -> { fail("Must not contact AI"); return null; });
        var pipeline = new PipelineService(new ProblemSourceProvider.Adapter(source, raw -> TestFixtures.problem()), backend,
                new BasicProblemVerifier(json), json, Clock.systemUTC());
        var service = new BatchService(source, s -> s, pipeline, new CodeLobbyJavaExporter(json), json, Clock.systemUTC(), report -> {});
        var result = service.execute(root, plan(1, 2), false);
        assertEquals(Status.PAUSED, result.status()); assertEquals(List.of("one"), fetched);
    }

    private BatchPlan plan(int count, int budget) {
        return new BatchPlan("fixture", "codelobby-java-v1", count, budget, "EASY", "array", configuration, identity,
                "preserve", new CodeLobbyJavaExporter(json).generationRequirements());
    }
    private BatchService service(List<String> catalog, Behavior behavior) {
        return service(catalog, behavior, new CodeLobbyJavaExporter(json), report -> {});
    }
    private BatchService service(List<String> catalog, Behavior behavior, ProblemExporter exporter, Consumer<BatchReport> observer) {
        var source = new ProblemSource() {
            public String provider() { return "fixture"; }
            public List<String> discover(Selection s) throws IOException {
                catalogCalls++; selection = s;
                if (catalogOffline) throw new IOException("offline fixture");
                return catalog;
            }
            public com.fasterxml.jackson.databind.JsonNode fetch(String reference) {
                fetched.add(reference); return json.mapper().createObjectNode().put("reference", reference);
            }
        };
        var adapter = new ProblemSourceProvider.Adapter(source, raw -> {
            var p = TestFixtures.problem(); var contract = p.contract();
            if (raw.path("reference").asText().equals("unsupported")) contract = new Problem.Contract("METHOD", "sumNumbers",
                    List.of(new Problem.Parameter("root", "TreeNode")), "integer", "constraints", "{}");
            return new Problem(p.schemaVersion(), "fixture-" + raw.path("reference").asText(), p.provenance(), p.title(),
                    p.difficulty(), p.tags(), p.statementHtml(), p.statementText(), contract, p.starterCode(), p.exampleInputsRaw());
        });
        var backend = new AiBackendProvider.Backend(identity, (p,o,i) -> {
            generated.add(p.id()); behavior.run(p);
            return new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", o.model(), 0, json.tree("{}"));
        });
        var pipeline = new PipelineService(adapter, backend, new BasicProblemVerifier(json), json, Clock.systemUTC());
        return new BatchService(source, s -> s, pipeline, exporter, json, Clock.systemUTC(), observer);
    }
    @FunctionalInterface interface Behavior { void run(Problem problem) throws IOException, InterruptedException; }
    static final class SimulatedCrash extends Error {}
}
