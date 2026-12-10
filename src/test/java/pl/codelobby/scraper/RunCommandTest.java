package pl.codelobby.scraper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.ai.*;
import pl.codelobby.scraper.export.ExporterRegistry;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.source.*;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class RunCommandTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    private final AtomicInteger fetches = new AtomicInteger();
    private final AtomicInteger aiCalls = new AtomicInteger();

    @Test void oneCommandUsesConfigAndRegisteredAdaptersToCreateTheCodeLobbyPackage() throws Exception {
        Path config = root.resolve("settings.json");
        Files.writeString(config, "{\"backend\":\"fixture\",\"publicTests\":1,\"hiddenTests\":1}");
        var cli = cli(); var output = new StringWriter(); cli.setOut(new PrintWriter(output));
        Path destination = root.resolve("run");
        assertEquals(0, cli.execute("run", "--source", "fixture", "--slug", "sum", "--target", "codelobby-java-v1",
                "--config", config.toString(), "--output", destination.toString()));
        assertEquals(1, fetches.get()); assertEquals(1, aiCalls.get());
        assertTrue(output.toString().contains("Stage: COMPATIBILITY"));
        assertTrue(output.toString().contains("NEEDS_REVIEW"));
        var report = json.read(destination.resolve("pipeline-report.json"), com.fasterxml.jackson.databind.JsonNode.class);
        assertEquals("EXPORTED_NEEDS_REVIEW", report.path("status").asText());
        assertTrue(Files.exists(destination.resolve(report.path("exportPath").asText()).resolve("create-task.json")));
        String settings = Files.readString(destination.resolve("pipeline-settings.json"));
        assertFalse(settings.contains("never-persist-this-key"));
    }

    @Test void badSelectorsTargetsAndConfigurationFailBeforeFetching() throws Exception {
        Path config = root.resolve("settings.json"); Files.writeString(config, "{\"backend\":\"fixture\"}");
        var cli = cli(); var errors = new StringWriter(); cli.setErr(new PrintWriter(errors));
        assertEquals(1, cli.execute("run", "--source", "fixture", "--target", "codelobby-java-v1", "--config", config.toString()));
        assertEquals(1, cli.execute("run", "--source", "fixture", "--slug", "sum", "--target", "missing", "--config", config.toString()));
        assertEquals(1, cli.execute("run", "--source", "fixture", "--slug", "sum", "--target", "universal-v1", "--request-timeout-seconds", "0", "--config", config.toString()));
        assertEquals(0, fetches.get()); assertEquals(0, aiCalls.get());
        assertTrue(errors.toString().contains("Unknown export target"));
    }

    private picocli.CommandLine cli() {
        var backend = new AiBackendProvider() {
            public String id() { return "fixture"; }
            public String defaultModel() { return "fixture-model"; }
            public Backend configure(BackendSettings s, JsonTransport t, JsonFiles files, Function<String,String> env) {
                return new Backend(new BackendIdentity(id(), "v1", "test://local", Map.of()), (p,o,i) -> {
                    aiCalls.incrementAndGet();
                    return new ProblemEnricher.Result(TestFixtures.rewrite(json), "fixture", o.model(), 0, json.tree("{}"));
                });
            }
        };
        var provider = new ProblemSourceProvider() {
            public String id() { return "fixture"; }
            public boolean supports(URI url) { return false; }
            public String resolveReference(String reference) { return reference; }
            public Adapter configure(JsonTransport t, JsonFiles files, Clock clock) {
                return new Adapter(new ProblemSource() {
                    public String provider() { return "fixture"; }
                    public List<String> discover(Selection s) { fail("Single-task run cannot discover tasks"); return List.of(); }
                    public com.fasterxml.jackson.databind.JsonNode fetch(String reference) throws java.io.IOException {
                        fetches.incrementAndGet(); return json.tree("{}");
                    }
                }, raw -> TestFixtures.problem());
            }
        };
        return Main.commandLine(new BackendRegistry(List.of(backend)), new SourceRegistry(List.of(provider)),
                ExporterRegistry.standard(json), key -> "GEMINI_API_KEY".equals(key) ? "never-persist-this-key" : null);
    }
}
