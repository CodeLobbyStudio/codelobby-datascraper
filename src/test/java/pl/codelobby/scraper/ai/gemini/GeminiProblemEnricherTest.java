package pl.codelobby.scraper.ai.gemini;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GeminiProblemEnricherTest {
    private final JsonFiles json = new JsonFiles();
    private final GenerationOptions options = new GenerationOptions("gemini-4-hydrogen", "pl", "JAVA", 1, 0, 4000);
    private static final String VALID = """
            {"title":"Nowy tytuł","statement":"Zsumuj liczby.",
            "examples":[{"arguments":{"nums":[2,3]},"expected":5,"explanation":"Suma."}],
            "tests":[{"id":"p1","visibility":"PUBLIC","arguments":{"nums":[]},"expected":0,"comparison":"EXACT","purpose":"Empty"}]}
            """;

    private JsonNode response(String text) {
        var response = json.mapper().createObjectNode().put("id", "interaction-fixture").put("status", "completed")
                .put("model", "gemini-4-hydrogen");
        var steps = response.putArray("steps");
        steps.addObject().put("type", "thought").put("signature", "opaque-test-signature");
        steps.addObject().put("type", "model_output").putArray("content").addObject().put("type", "text").put("text", text);
        response.putObject("usage").put("total_tokens", 1234);
        return response;
    }
    @Test void sendsNativeInteractionsRequestWithSchemaAndThinkingBudget() throws Exception {
        var adapter = new GeminiProblemEnricher((uri, headers, body) -> {
            assertEquals(GeminiProblemEnricher.ENDPOINT, uri);
            assertEquals("dummy", headers.get("x-goog-api-key"));
            assertEquals(GeminiProblemEnricher.API_REVISION, headers.get("Api-Revision"));
            assertNull(uri.getQuery());
            assertEquals("gemini-4-hydrogen", body.path("model").asText());
            assertEquals("preserve semantics", body.path("system_instruction").asText());
            assertEquals("high", body.path("generation_config").path("thinking_level").asText());
            assertEquals(4000, body.path("generation_config").path("max_output_tokens").asInt());
            assertEquals("application/json", body.path("response_format").path("mime_type").asText());
            assertFalse(body.path("response_format").path("schema").path("properties").has("contract"));
            assertFalse(body.has("agent")); assertFalse(body.has("tools"));
            assertFalse(body.toString().contains("dummy"));
            return response(VALID);
        }, json, "dummy", "high");
        var result = adapter.enrich(TestFixtures.problem(), options, "preserve semantics");
        assertEquals("Nowy tytuł", result.rewrite().title());
        assertEquals("interaction-fixture", result.responseId());
        assertEquals(1234, result.totalTokens());
    }
    @Test void rejectsIncompleteFailedAndInteractiveResponses() {
        for (String status : List.of("incomplete", "failed", "requires_action", "in_progress", "cancelled")) {
            var adapter = new GeminiProblemEnricher((u,h,b) -> json.mapper().createObjectNode().put("status", status), json, "dummy", "high");
            assertThrows(IOException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
        }
    }
    @Test void rejectsRefusalTextErrorResponsesAndMissingOutputs() {
        for (String wire : List.of("{\"status\":\"completed\",\"id\":\"id\",\"steps\":[]}",
                "{\"status\":\"completed\",\"id\":\"id\",\"error\":{\"message\":\"secret\"}}",
                "{\"status\":\"completed\",\"id\":\"id\",\"steps\":[{\"type\":\"model_output\",\"content\":[{\"type\":\"text\",\"text\":\"Cannot comply\"}]}]}")) {
            var adapter = new GeminiProblemEnricher((u,h,b) -> json.tree(wire), json, "dummy", "high");
            var failure = assertThrows(IOException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
            assertFalse(failure.getMessage().contains("secret"));
        }
    }
    @Test void rejectsContractInjectionUsingSharedDecoder() {
        var adapter = new GeminiProblemEnricher((u,h,b) -> response(VALID.replace("\"title\":", "\"contract\":{},\"title\":")), json, "dummy", "high");
        assertThrows(IOException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
    }
    @Test void missingApiKeyFailsBeforeNetworkAndDoesNotTriggerFallback() {
        var calls = new AtomicInteger();
        var adapter = new GeminiProblemEnricher((u,h,b) -> { calls.incrementAndGet(); return response(VALID); }, json, "", "high");
        assertThrows(IllegalArgumentException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
        assertEquals(0, calls.get());
    }
}
