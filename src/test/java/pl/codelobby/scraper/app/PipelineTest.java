package pl.codelobby.scraper.app;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.ProblemEnricher;
import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import pl.codelobby.scraper.source.ProblemSource;
import pl.codelobby.scraper.source.leetcode.LeetCodeNormalizer;
import pl.codelobby.scraper.validation.BasicProblemVerifier;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class PipelineTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    @Test void resumesFetchAndPreservesCanonicalTimestamp() throws Exception {
        var calls = new AtomicInteger();
        ProblemSource source = new ProblemSource() {
            public String provider() { return "leetcode"; }
            public List<String> discover(Selection selection) { return List.of(); }
            public JsonNode fetch(String slug) throws IOException { calls.incrementAndGet(); return TestFixtures.leetcodeResponse(json); }
        };
        for (String date : List.of("2026-01-01T00:00:00Z", "2026-01-02T00:00:00Z")) {
            var service = new FetchService(source, new LeetCodeNormalizer(json, Clock.fixed(Instant.parse(date), ZoneOffset.UTC)), json);
            assertFalse(service.fetch(List.of("synthetic-sum"), root, false).hasFailures());
        }
        assertEquals(1, calls.get());
        assertEquals("2026-01-01T00:00:00Z", json.read(root.resolve("normalized/leetcode-123.json"), Problem.class).provenance().fetchedAt());
    }
    @Test void savesProgressAfterIndividualFailures() throws Exception {
        ProblemSource source = new ProblemSource() {
            public String provider() { return "leetcode"; }
            public List<String> discover(Selection selection) { return List.of(); }
            public JsonNode fetch(String slug) throws IOException {
                if (slug.equals("bad")) throw new IOException("Fixture missing");
                return TestFixtures.leetcodeResponse(json);
            }
        };
        var report = new FetchService(source, new LeetCodeNormalizer(json, Clock.systemUTC()), json)
                .fetch(List.of("bad", "synthetic-sum"), root, false);
        assertTrue(report.hasFailures());
        assertTrue(Files.exists(root.resolve("normalized/leetcode-123.json")));
        assertEquals(2, json.read(root.resolve("fetch-report.json"), FetchService.Report.class).entries().size());
    }
    @Test void generationCacheAvoidsRepeatedCallsAndDoesNotMutateSource() throws Exception {
        var calls = new AtomicInteger();
        ProblemEnricher fake = (problem, options, instructions) -> {
            calls.incrementAndGet();
            return new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", "test-model", 123, json.tree("{}"));
        };
        var service = new DraftService(backend("fixture", "test://local", "high", fake), new BasicProblemVerifier(json), json, Clock.systemUTC());
        var options = new GenerationOptions("test-model", "pl", "JAVA", 1, 1, 2000);
        var source = TestFixtures.problem();
        var first = service.generate(source, options, "prompt-v1", root);
        var second = service.generate(source, options, "prompt-v1", root);
        assertFalse(first.cached()); assertTrue(second.cached()); assertEquals(first.path(), second.path());
        assertEquals(1, calls.get());
        var draft = json.read(first.path(), ProblemDraft.class);
        assertEquals("fixture", draft.generation().provider());
        assertEquals(source, draft.original());
        assertEquals("NEEDS_REVIEW", draft.reviewStatus());
        assertTrue(draft.validation().checks().stream().filter(c -> c.name().equals("expectedResults"))
                .allMatch(c -> c.status() == ValidationReport.Status.NOT_RUN));
        service.generate(source, options, "prompt-v2", root);
        assertEquals(2, calls.get());
    }
    @Test void rejectedGenerationIsSavedButNeverCachedAsValid() throws Exception {
        ProblemEnricher fake = (p, o, i) -> new ProblemEnricher.Result(
                new ProblemDraft.Rewrite("Title", "Text", List.of(), List.of()), "id", "model", 0, json.tree("{}"));
        var service = new DraftService(backend("fixture", "test://local", "high", fake), new BasicProblemVerifier(json), json, Clock.systemUTC());
        assertThrows(IOException.class, () -> service.generate(TestFixtures.problem(),
                new GenerationOptions("model", "pl", "JAVA", 1, 0, 2000), "prompt", root));
        assertFalse(Files.exists(root.resolve("drafts")));
        try (var rejected = Files.list(root.resolve("rejected"))) { assertEquals(1, rejected.count()); }
    }

    @Test void cacheSeparatesBackendEndpointAndThinkingSettings() throws Exception {
        var calls = new AtomicInteger();
        ProblemEnricher fake = (p, o, i) -> {
            calls.incrementAndGet();
            return new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", "same-model", 0, json.tree("{}"));
        };
        var options = new GenerationOptions("same-model", "pl", "JAVA", 1, 1, 2000);
        var profiles = List.of(backend("gemini", "https://example.invalid/a", "high", fake),
                backend("ollama", "https://example.invalid/a", "high", fake),
                backend("gemini", "https://example.invalid/b", "high", fake),
                backend("gemini", "https://example.invalid/a", "low", fake));
        var paths = new java.util.HashSet<Path>();
        for (var profile : profiles) {
            var service = new DraftService(profile, new BasicProblemVerifier(json), json, Clock.systemUTC());
            paths.add(service.generate(TestFixtures.problem(), options, "prompt", root).path());
        }
        assertEquals(4, calls.get()); assertEquals(4, paths.size());
    }

    @Test void futureTestSourceIdentityInvalidatesCacheWithoutAddingAGenerator() throws Exception {
        ProblemEnricher fake = (p, o, i) -> new ProblemEnricher.Result(TestFixtures.rewrite(json), "id", "model", 0, json.tree("{}"));
        var selected = backend("fixture", "test://local", "high", fake);
        var options = new GenerationOptions("model", "pl", "JAVA", 1, 1, 2000);
        Path first = new DraftService(selected, new BasicProblemVerifier(json), json, Clock.systemUTC())
                .generate(TestFixtures.problem(), options, "prompt", root).path();
        TestDataProvider alternative = new TestDataProvider() {
            public String cacheIdentity() { return "ai-proposed-v2-fixture"; }
            public List<ProblemDraft.TestCase> provide(Problem p, ProblemDraft.Rewrite proposed, GenerationOptions o) { return proposed.tests(); }
        };
        Path second = new DraftService(selected, alternative, new BasicProblemVerifier(json), json, Clock.systemUTC())
                .generate(TestFixtures.problem(), options, "prompt", root).path();
        assertNotEquals(first, second);
    }

    private static AiBackendProvider.Backend backend(String id, String endpoint, String thinking, ProblemEnricher enricher) {
        return new AiBackendProvider.Backend(new BackendIdentity(id, "fixture-v1", endpoint, Map.of("thinking", thinking)), enricher);
    }
}
