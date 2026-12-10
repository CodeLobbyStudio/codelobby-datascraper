package pl.codelobby.scraper.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.ai.BackendRegistry;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class PipelineConfigurationTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    private final BackendRegistry backends = BackendRegistry.discover();

    @Test void defaultsUseLocalBackendAndAFullGenerationTimeout() {
        var defaults = PipelineConfiguration.empty().resolve(PipelineConfiguration.empty(), name -> null, backends);
        assertEquals("ollama", defaults.backend());
        assertEquals("qwen3:14b", defaults.generation().model());
        assertEquals(900, defaults.requestTimeout().toSeconds());
        assertEquals(3, defaults.generation().publicTests()); assertEquals(7, defaults.generation().hiddenTests());
        assertEquals(1, defaults.backendSettings().caseRepairAttempts());
        assertEquals(1, defaults.backendSettings().reviewRepairAttempts());
    }

    @Test void cliOverridesEnvironmentWhichOverridesPartialFile() throws Exception {
        Path file = write("{\"schemaVersion\":1,\"backend\":\"ollama\",\"model\":\"file-model\",\"publicTests\":2,\"hiddenTests\":4,\"locale\":\"en\"}");
        var config = PipelineConfiguration.load(file, json);
        var cli = new PipelineConfiguration(null, null, "cli-model", null, null, "pl", null, null, null, null, null, null);
        var resolved = config.resolve(cli, Map.of("SCRAPER_AI_MODEL", "env-model")::get, backends);
        assertEquals("cli-model", resolved.generation().model()); assertEquals("pl", resolved.generation().locale());
        assertEquals(2, resolved.generation().publicTests()); assertEquals(4, resolved.generation().hiddenTests());
        assertEquals("env-model", config.resolve(PipelineConfiguration.empty(), Map.of("SCRAPER_AI_MODEL", "env-model")::get, backends).generation().model());
        assertEquals("file-model", config.resolve(PipelineConfiguration.empty(), name -> null, backends).generation().model());
    }

    @Test void changingBackendDoesNotSendAFileModelToAnotherProvider() throws Exception {
        var config = PipelineConfiguration.load(write("{\"backend\":\"ollama\",\"model\":\"local-model\"}"), json);
        var resolved = config.resolve(PipelineConfiguration.empty(), Map.of("SCRAPER_AI_BACKEND", "gemini")::get, backends);
        assertEquals("gemini", resolved.backend()); assertEquals("gemini-4-hydrogen", resolved.generation().model());
    }

    @Test void rejectsMissingFilesMalformedJsonUnknownFieldsAndVersions() throws Exception {
        assertThrows(IOException.class, () -> PipelineConfiguration.load(root.resolve("missing.json"), json));
        for (String text : new String[]{"{\"apiKey\":\"secret\"}", "{\"publicTests\":1,\"publicTests\":2}", "{\"publicTests\":1.5}", "{} {}", "[]", "null"}) {
            Path file = write(text);
            assertThrows(Exception.class, () -> PipelineConfiguration.load(file, json), text);
        }
        assertThrows(IllegalArgumentException.class, () -> PipelineConfiguration.load(write("{\"schemaVersion\":2}"), json));
    }

    @Test void rejectsInvalidResolvedLimits() throws Exception {
        for (String text : new String[]{"{\"requestTimeoutSeconds\":0}", "{\"requestIntervalMs\":100}", "{\"publicTests\":0}", "{\"language\":\"PYTHON\"}", "{\"caseRepairAttempts\":2}", "{\"reviewRepairAttempts\":2}"}) {
            var config = PipelineConfiguration.load(write(text), json);
            assertThrows(IllegalArgumentException.class, () -> config.resolve(PipelineConfiguration.empty(), name -> null, backends), text);
        }
    }
    @Test void reviewRepairCanBeDisabledInFileAndOverriddenByCli() throws Exception {
        var config = PipelineConfiguration.load(write("{\"reviewRepairAttempts\":0}"), json);
        assertEquals(0, config.resolve(PipelineConfiguration.empty(), name -> null, backends).backendSettings().reviewRepairAttempts());
        var cli = new PipelineConfiguration(null, null, null, null, null, null, null, null, null, null, null, null, null, 1);
        assertEquals(1, config.resolve(cli, name -> null, backends).backendSettings().reviewRepairAttempts());
    }
    private Path write(String text) throws IOException {
        Path path = root.resolve("config.json"); Files.writeString(path, text); return path;
    }
}
