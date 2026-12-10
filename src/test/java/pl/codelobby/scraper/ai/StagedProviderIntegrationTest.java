package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.app.DraftService;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.validation.BasicProblemVerifier;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class StagedProviderIntegrationTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    private final BackendSettings settings = new BackendSettings("default", URI.create("http://localhost:11434"));
    private final GenerationOptions options = new GenerationOptions("test-model", "pl", "JAVA", 1, 1, 2000);

    @Test void bothProvidersUseFourStagesAndCacheWithoutFurtherRequests() throws Exception {
        for (String id : List.of("gemini", "ollama")) {
            var seen = new ArrayList<String>();
            var backend = BackendRegistry.discover().require(id).configure(settings, transport(id, seen, false), json, name -> null);
            // Credentials only for the Gemini adapter; never part of body, audit or cache.
            if (id.equals("gemini")) backend = BackendRegistry.discover().require(id).configure(settings, transport(id, seen, false), json,
                    name -> "GEMINI_API_KEY".equals(name) ? "test-secret-key" : null);
            var service = new DraftService(backend, new BasicProblemVerifier(json), json, Clock.systemUTC());
            Path folder = root.resolve(id);
            var first = service.generate(TestFixtures.problem(), options, "preserve", folder);
            assertTrue(service.generate(TestFixtures.problem(), options, "preserve", folder).cached());
            assertEquals(List.of("editorial", "coverage", "cases", "review"), seen);
            var draft = json.read(first.path(), ProblemDraft.class);
            assertEquals("NEEDS_REVIEW", draft.reviewStatus());
            assertEquals(id, draft.generation().provider());
            assertTrue(draft.validation().checks().stream().anyMatch(c -> c.name().equals("expectedResults")
                    && c.status() == pl.codelobby.scraper.model.ValidationReport.Status.NOT_RUN));
            String audit = Files.readString(folder.resolve("ai-responses").resolve(draft.revisionId() + ".json"));
            assertFalse(audit.contains("test-secret-key"));
            assertEquals(4, json.tree(audit).path("stages").size());
        }
    }

    @Test void rejectedReviewCreatesSeparateAttemptFilesAndNeverACachedDraft() throws Exception {
        var seen = new ArrayList<String>();
        var backend = BackendRegistry.discover().require("ollama").configure(settings, transport("ollama", seen, true), json, name -> null);
        var service = new DraftService(backend, new BasicProblemVerifier(json), json, Clock.systemUTC());
        for (int i = 0; i < 2; i++) assertThrows(GenerationRejectedException.class,
                () -> service.generate(TestFixtures.problem(), options, "preserve", root));
        assertFalse(Files.exists(root.resolve("drafts")));
        try (var files = Files.walk(root.resolve("ai-attempts"))) { assertEquals(2, files.filter(Files::isRegularFile).count()); }
        try (var files = Files.list(root.resolve("rejected"))) {
            JsonNode failure = json.read(files.findFirst().orElseThrow(), JsonNode.class);
            assertEquals("review", failure.path("stage").asText());
        }
        assertEquals(8, seen.size());
    }

    @Test void samplingParametersAndPipelineContractSeparateCaches() throws Exception {
        var provider = BackendRegistry.discover().require("ollama"); var seen = new ArrayList<String>();
        var first = provider.configure(settings, transport("ollama", seen, false), json, name -> null);
        var second = provider.configure(settings, transport("ollama", seen, false), json,
                name -> "SCRAPER_OLLAMA_SEED".equals(name) ? "7" : null);
        assertNotEquals(first.identity(), second.identity());
        Path a = new DraftService(first, new BasicProblemVerifier(json), json, Clock.systemUTC())
                .generate(TestFixtures.problem(), options, "preserve", root).path();
        Path b = new DraftService(second, new BasicProblemVerifier(json), json, Clock.systemUTC())
                .generate(TestFixtures.problem(), options, "preserve", root).path();
        assertNotEquals(a, b); assertEquals(8, seen.size());
    }

    private JsonTransport transport(String provider, List<String> seen, boolean reject) {
        return transport(provider, seen, reject, false);
    }

    @Test void bothProvidersRepairTestsAndCacheOnlyTheRereviewedDraft() throws Exception {
        for (String id : List.of("gemini", "ollama")) {
            var seen = new ArrayList<String>();
            var configured = BackendRegistry.discover().require(id).configure(
                    new BackendSettings("default", URI.create("http://localhost:11434"), 0, 1),
                    transport(id, seen, false, true), json,
                    name -> "GEMINI_API_KEY".equals(name) ? "test-secret-key" : null);
            var service = new DraftService(configured, new BasicProblemVerifier(json), json, Clock.systemUTC());
            Path folder = root.resolve(id + "-repair");
            var result = service.generate(TestFixtures.problem(), options, "preserve", folder);
            assertEquals(List.of("editorial", "coverage", "cases", "review", "test-repair", "review"), seen);
            assertTrue(service.generate(TestFixtures.problem(), options, "preserve", folder).cached());
            assertEquals(6, seen.size());
            var draft = json.read(result.path(), ProblemDraft.class);
            assertEquals(1, draft.rewrite().tests().get(1).expected().asInt());
            assertEquals("NEEDS_REVIEW", draft.reviewStatus());
            String audit = Files.readString(folder.resolve("ai-responses").resolve(draft.revisionId() + ".json"));
            assertFalse(audit.contains("test-secret-key"));
            assertEquals(1, json.tree(audit).path("reviewRepairsUsed").asInt());
        }
    }

    private JsonTransport transport(String provider, List<String> seen, boolean reject, boolean repairTests) {
        return (uri, headers, body) -> {
            JsonNode input = provider.equals("gemini") ? json.tree(body.path("input").asText())
                    : json.tree(body.path("messages").get(1).path("content").asText());
            String stage = input.path("stage").asText(); seen.add(stage);
            if (provider.equals("ollama")) {
                assertEquals(body.path("format"), input.path("responseSchema"));
                assertTrue(body.path("options").has("temperature")); assertTrue(body.path("options").has("seed"));
            }
            ObjectNode answer = QualityFixtures.reply(stage, json);
            if (reject && stage.equals("review")) ((ObjectNode) answer.path("checks")).put("statementEquivalence", "FAIL");
            if (repairTests && stage.equals("cases")) ((ObjectNode) answer.path("tests").path("test002")).put("expected", 99);
            if (repairTests && stage.equals("review") && seen.stream().filter("review"::equals).count() == 1) {
                ((ObjectNode) answer.path("checks")).put("testConsistency", "FAIL");
                answer.withArray("issues").add("test002 has expected 99 instead of 1.");
            }
            var response = json.mapper().createObjectNode().put("model", "test-model");
            if (provider.equals("gemini")) {
                assertEquals("test-secret-key", headers.get("x-goog-api-key"));
                response.put("id", stage).put("status", "completed");
                response.putArray("steps").addObject().put("type", "model_output").putArray("content")
                        .addObject().put("type", "text").put("text", json.compact(answer));
                response.putObject("usage").put("total_tokens", 10);
            } else {
                assertTrue(headers.isEmpty());
                response.put("done", true).put("done_reason", "stop").put("prompt_eval_count", 10).put("eval_count", 10);
                response.putObject("message").put("role", "assistant").put("content", json.compact(answer));
            }
            return response;
        };
    }
}
