package pl.codelobby.scraper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.ai.BackendRegistry;
import pl.codelobby.scraper.ai.BackendSettings;
import pl.codelobby.scraper.ai.ProblemEnricher;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ProblemDraft;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class BackendCliTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    @Test void cliSelectsRegisteredBackendAndDefaultsWithoutEditingThePipeline() throws Exception {
        var selectedModel = new AtomicReference<String>();
        AiBackendProvider custom = fake("alternative", "default-alternative-model", selectedModel);
        var registry = new BackendRegistry(List.of(custom));
        Path input = root.resolve("input.json"); json.write(input, TestFixtures.problem());
        var environment = Map.of("SCRAPER_AI_BACKEND", "alternative");
        assertEquals(0, Main.commandLine(registry, environment::get).execute("generate", "--input", input.toString(),
                "--output", root.toString(), "--public-tests", "1", "--hidden-tests", "1"));
        assertEquals("default-alternative-model", selectedModel.get());
        try (var files = Files.list(root.resolve("drafts"))) {
            var draft = json.read(files.findFirst().orElseThrow(), ProblemDraft.class);
            assertEquals("alternative", draft.generation().provider());
        }
    }
    @Test void commandLineOverridesEnvironmentBackendAndModel() throws Exception {
        var selected = new AtomicReference<String>();
        var registry = new BackendRegistry(List.of(fake("first", "first-model", selected), fake("second", "second-model", selected)));
        Path input = root.resolve("input.json"); json.write(input, TestFixtures.problem());
        var environment = Map.of("SCRAPER_AI_BACKEND", "first", "SCRAPER_AI_MODEL", "environment-model");
        assertEquals(0, Main.commandLine(registry, environment::get).execute("generate", "--input", input.toString(),
                "--output", root.toString(), "--backend", "second", "--model", "explicit-model", "--public-tests", "1", "--hidden-tests", "1"));
        assertEquals("explicit-model", selected.get());
    }
    @Test void defaultIsHydrogenAndMissingKeyDoesNotFallBackToOpenAi() throws Exception {
        Path input = root.resolve("input.json"); json.write(input, TestFixtures.problem());
        // Even a configured old OpenAI key must not select or call that service.
        var cli = Main.commandLine(BackendRegistry.discover(), name -> "OPENAI_API_KEY".equals(name) ? "not-used" : null);
        var errors = new java.io.StringWriter(); cli.setErr(new java.io.PrintWriter(errors));
        assertEquals(1, cli.execute("generate", "--input", input.toString(), "--output", root.toString()));
        assertTrue(errors.toString().contains("Set GEMINI_API_KEY"));
        try (var files = Files.list(root.resolve("generation-requests"))) {
            var request = json.read(files.findFirst().orElseThrow(), com.fasterxml.jackson.databind.JsonNode.class);
            assertEquals("gemini", request.path("backend").path("provider").asText());
            assertEquals("gemini-4-hydrogen", request.path("options").path("model").asText());
            assertFalse(request.toString().contains("not-used"));
        }
    }
    @Test void cacheCanBeReadWithoutGeminiCredentials() throws Exception {
        Path input = root.resolve("input.json"); json.write(input, TestFixtures.problem());
        // A fixture uses the exact Gemini identity to simulate an already completed generation.
        var provider = new pl.codelobby.scraper.ai.gemini.GeminiBackendProvider();
        var configured = provider.configure(new BackendSettings("default", java.net.URI.create("http://localhost:11434")),
                (u,h,b) -> { fail(); return null; }, json, name -> null);
        ProblemEnricher fake = new ProblemEnricher() {
            public String cacheIdentity(pl.codelobby.scraper.model.Problem p) throws java.io.IOException {
                return configured.enricher().cacheIdentity(p);
            }
            public Result enrich(pl.codelobby.scraper.model.Problem p, pl.codelobby.scraper.ai.GenerationOptions o, String i) throws java.io.IOException {
                return new Result(TestFixtures.rewrite(json), "fixture", "gemini-4-hydrogen", 0, json.tree("{}"));
            }
        };
        String prompt;
        try (var stream = Main.class.getResourceAsStream("/prompts/" + pl.codelobby.scraper.app.DraftService.PROMPT_VERSION + ".txt")) {
            prompt = new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
        new pl.codelobby.scraper.app.DraftService(new AiBackendProvider.Backend(configured.identity(), fake),
                new pl.codelobby.scraper.validation.BasicProblemVerifier(json), json, java.time.Clock.systemUTC())
                .generate(TestFixtures.problem(), new pl.codelobby.scraper.ai.GenerationOptions("gemini-4-hydrogen", "pl", "JAVA", 1, 1, 16000), prompt, root);
        assertEquals(0, Main.commandLine(BackendRegistry.discover(), name -> null).execute("generate", "--input", input.toString(),
                "--output", root.toString(), "--public-tests", "1", "--hidden-tests", "1"));
    }

    @Test void connectionCheckValidatesConfigurationWithoutReadingTaskFiles() throws Exception {
        var cli = Main.commandLine(BackendRegistry.discover(), name -> null);
        var output = new java.io.StringWriter();
        var errors = new java.io.StringWriter();
        cli.setOut(new java.io.PrintWriter(output)); cli.setErr(new java.io.PrintWriter(errors));
        assertEquals(1, cli.execute("check-gemini"));
        assertTrue(errors.toString().contains("GEMINI_API_KEY"));
        errors.getBuffer().setLength(0);
        assertEquals(1, cli.execute("check-gemini", "--api-version", "invalid"));
        assertTrue(errors.toString().contains("must be v1 or v1beta"));
        try (var files = Files.list(root)) { assertEquals(0, files.count()); }
    }

    private AiBackendProvider fake(String id, String model, AtomicReference<String> selected) {
        return new AiBackendProvider() {
            public String id() { return id; }
            public String defaultModel() { return model; }
            public Backend configure(BackendSettings settings, JsonTransport transport, JsonFiles files, Function<String, String> env) {
                return new Backend(new BackendIdentity(id, "fixture", "test://local", Map.of()), (p,o,i) -> {
                    selected.set(o.model());
                    return new ProblemEnricher.Result(TestFixtures.rewrite(files), "fixture", o.model(), 0, files.tree("{}"));
                });
            }
        };
    }
}
