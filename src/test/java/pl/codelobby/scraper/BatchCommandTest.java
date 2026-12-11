package pl.codelobby.scraper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.ai.*;
import pl.codelobby.scraper.batch.BatchService;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import static org.junit.jupiter.api.Assertions.*;

class BatchCommandTest {
    @TempDir Path root;
    final JsonFiles json = new JsonFiles();
    final Map<String,String> environment = new HashMap<>(Map.of("GEMINI_API_KEY", "never-persist-this-key"));
    final AtomicInteger discoveries = new AtomicInteger();
    final AtomicInteger aiCalls = new AtomicInteger();
    String sampling = "original";

    @Test void commandDiscoversExportsAndResumesWithSavedSettingsIgnoringCurrentDefaults() throws Exception {
        var cli = cli(); var console = new StringWriter(); cli.setOut(new PrintWriter(console));
        var output = root.resolve("batch");
        assertEquals(0, cli.execute("batch", "--source", "fixture", "--target", "codelobby-java-v1", "--count", "1",
                "--max-attempts", "2", "--backend", "fixture", "--model", "chosen-model", "--public-tests", "1", "--hidden-tests", "1",
                "--difficulty", "easy", "--tag", "array", "--output", output.toString()));
        var report = BatchService.read(output, json);
        assertEquals("EASY", report.plan().difficulty());
        assertEquals("chosen-model", report.plan().generation().model());
        assertEquals(1, report.exportedCount()); assertEquals(1, discoveries.get()); assertEquals(1, aiCalls.get());
        assertFalse(Files.readString(output.resolve(BatchService.REPORT)).contains("never-persist-this-key"));
        assertTrue(console.toString().contains("exports=1/1"));
        environment.put("SCRAPER_AI_BACKEND", "missing"); environment.put("SCRAPER_AI_MODEL", "wrong");
        assertEquals(0, cli.execute("batch", "--resume", output.toString()));
        assertEquals(1, discoveries.get()); assertEquals(1, aiCalls.get());
    }

    @Test void rejectsBadSelectorsBudgetsAndResumeOverridesBeforeDiscovery() {
        var cli = cli(); cli.setErr(new PrintWriter(new StringWriter()));
        assertEquals(1, cli.execute("batch", "--source", "fixture"));
        assertEquals(1, cli.execute("batch", "--source", "fixture", "--target", "missing"));
        assertEquals(1, cli.execute("batch", "--source", "fixture", "--target", "universal-v1", "--count", "5", "--max-attempts", "4"));
        assertEquals(1, cli.execute("batch", "--source", "fixture", "--target", "universal-v1", "--count", "0"));
        assertEquals(1, cli.execute("batch", "--source", "fixture", "--target", "universal-v1", "--difficulty", "other", "--backend", "fixture"));
        assertEquals(1, cli.execute("batch", "--resume", root.toString(), "--model", "different"));
        assertEquals(0, discoveries.get()); assertEquals(0, aiCalls.get());
        assertFalse(Files.exists(root.resolve(BatchService.REPORT)));
    }

    @Test void resumeRejectsChangedBackendIdentityBeforeAnyRequests() throws Exception {
        var cli = cli(); cli.setErr(new PrintWriter(new StringWriter()));
        var output = root.resolve("batch");
        assertEquals(0, cli.execute("batch", "--source", "fixture", "--target", "universal-v1", "--count", "1",
                "--backend", "fixture", "--public-tests", "1", "--hidden-tests", "1", "--output", output.toString()));
        sampling = "changed";
        assertEquals(1, cli.execute("batch", "--resume", output.toString()));
        assertEquals(1, discoveries.get()); assertEquals(1, aiCalls.get());
    }

    @Test void helpDoesNotRequireSourceConfigurationOrNetwork() {
        var cli = cli(); var out = new StringWriter(); cli.setOut(new PrintWriter(out));
        assertEquals(0, cli.execute("batch", "--help")); assertTrue(out.toString().contains("--max-attempts"));
        assertEquals(0, discoveries.get()); assertEquals(0, aiCalls.get());
    }

    @Test void incompleteBatchHasANonzeroExitCodeAndAUsableReport() throws Exception {
        var cli = cli(); var output = root.resolve("batch");
        assertEquals(3, cli.execute("batch", "--source", "fixture", "--target", "universal-v1", "--count", "2",
                "--backend", "fixture", "--public-tests", "1", "--hidden-tests", "1", "--output", output.toString()));
        assertEquals("SOURCE_EXHAUSTED", BatchService.read(output, json).status().name());
        assertEquals(1, aiCalls.get());
    }

    private picocli.CommandLine cli() {
        var backend = new AiBackendProvider() {
            public String id() { return "fixture"; }
            public String defaultModel() { return "fixture-model"; }
            public Backend configure(BackendSettings s, JsonTransport t, JsonFiles files, Function<String,String> env) {
                return new Backend(new BackendIdentity(id(), "v1", "test://local", Map.of("sampling", sampling)), (p,o,i) -> {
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
                    public List<String> discover(Selection s) { discoveries.incrementAndGet(); return List.of("sum"); }
                    public com.fasterxml.jackson.databind.JsonNode fetch(String reference) throws java.io.IOException { return json.tree("{}"); }
                }, raw -> TestFixtures.problem());
            }
        };
        return Main.commandLine(new BackendRegistry(List.of(backend)), new SourceRegistry(List.of(provider)), ExporterRegistry.standard(json), environment::get);
    }
}
