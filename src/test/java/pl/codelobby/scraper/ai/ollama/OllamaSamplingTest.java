package pl.codelobby.scraper.ai.ollama;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class OllamaSamplingTest {
    @Test void validatesSettingsAndDoesNotExposeInvalidEnvironmentValues() {
        for (Map<String, String> values : java.util.List.of(Map.of("SCRAPER_OLLAMA_SEED", "secret"),
                Map.of("SCRAPER_OLLAMA_TEMPERATURE", "NaN"), Map.of("SCRAPER_OLLAMA_TOP_P", "0"),
                Map.of("SCRAPER_OLLAMA_TOP_K", "-1"))) {
            var error = assertThrows(IllegalArgumentException.class, () -> OllamaSampling.from(values::get));
            assertFalse(error.getMessage().contains("secret"));
        }
        assertEquals(OllamaSampling.defaults(), OllamaSampling.from(name -> null));
        assertEquals(7, OllamaSampling.from(name -> name.equals("SCRAPER_OLLAMA_SEED") ? "7" : null).seed());
    }
}
