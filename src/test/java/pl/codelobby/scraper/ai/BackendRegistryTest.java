package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.ai.gemini.GeminiBackendProvider;
import pl.codelobby.scraper.ai.ollama.OllamaBackendProvider;
import pl.codelobby.scraper.io.JsonFiles;
import java.net.URI;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BackendRegistryTest {
    private final JsonFiles json = new JsonFiles();
    @Test void discoversPackagedBackendsWithExplicitDefaults() {
        var registry = BackendRegistry.discover();
        assertEquals(List.of("gemini", "ollama"), registry.providers().stream().map(AiBackendProvider::id).toList());
        assertEquals("gemini-4-hydrogen", registry.require("gemini").defaultModel());
        assertEquals("qwen3:14b", registry.require("ollama").defaultModel());
        assertThrows(IllegalArgumentException.class, () -> registry.require("openai"));
    }
    @Test void rejectsDuplicateProviders() {
        assertThrows(IllegalArgumentException.class, () -> new BackendRegistry(List.of(new GeminiBackendProvider(), new GeminiBackendProvider())));
    }
    @Test void credentialsAreNotIncludedInBackendIdentity() {
        var backend = new GeminiBackendProvider().configure(new BackendSettings("default", URI.create("http://localhost:11434")),
                (u,h,b) -> { fail(); return null; }, json, name -> "secret-key");
        assertEquals("high", backend.identity().settings().get("thinkingLevel"));
        assertFalse(backend.identity().toString().contains("secret-key"));
    }
    @Test void validatesOllamaOriginAndUnsupportedThinkingSetting() {
        var provider = new OllamaBackendProvider();
        for (String url : List.of("http://user:password@localhost:11434", "http://localhost:11434/api", "http://localhost:11434?key=secret")) {
            assertThrows(IllegalArgumentException.class, () -> provider.configure(new BackendSettings("default", URI.create(url)),
                    (u,h,b) -> null, json, name -> null));
        }
        assertThrows(IllegalArgumentException.class, () -> provider.configure(new BackendSettings("high", URI.create("http://localhost:11434")),
                (u,h,b) -> null, json, name -> null));
    }
}
