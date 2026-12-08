package pl.codelobby.scraper.ai.gemini;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class GeminiConnectionCheckTest {
    private final JsonFiles json = new JsonFiles();
    private ObjectNode response(String text) {
        var response = json.mapper().createObjectNode().put("status", "completed").put("id", "probe-fixture");
        response.putArray("steps").addObject().put("type", "model_output").putArray("content")
                .addObject().put("type", "text").put("text", text);
        return response;
    }

    @Test void plainProbeUsesTheSameProtocolWithoutSourceOrSchema() throws Exception {
        var calls = new AtomicInteger();
        var client = new GeminiClient((uri, headers, body) -> {
            calls.incrementAndGet();
            assertEquals(GeminiProblemEnricher.ENDPOINT, uri);
            assertEquals("test-key", headers.get("x-goog-api-key"));
            assertEquals(GeminiProblemEnricher.API_REVISION, headers.get("Api-Revision"));
            assertEquals("gemini-4-hydrogen", body.path("model").asText());
            assertEquals("low", body.path("generation_config").path("thinking_level").asText());
            assertEquals(1024, body.path("generation_config").path("max_output_tokens").asInt());
            assertFalse(body.has("response_format"));
            assertEquals(3, body.size());
            return response("OK\n");
        }, "test-key", GeminiClient.ENDPOINT);
        new GeminiConnectionCheck(client, json).check("gemini-4-hydrogen", false);
        assertEquals(1, calls.get());
    }

    @Test void explicitStableApiProbeChecksJsonSchema() throws Exception {
        var client = new GeminiClient((uri, headers, body) -> {
            assertEquals("/v1/interactions", uri.getPath());
            assertEquals("application/json", body.path("response_format").path("mime_type").asText());
            assertEquals("boolean", body.path("response_format").path("schema").path("properties").path("ok").path("type").asText());
            return response("{\"ok\":true}");
        }, "test-key", GeminiClient.endpoint("v1"));
        new GeminiConnectionCheck(client, json).check("gemini-4-hydrogen", true);
        assertThrows(IllegalArgumentException.class, () -> GeminiClient.endpoint("other"));
    }

    @Test void rejectsInvalidAnswersAndUnfinishedInteractions() {
        for (String text : List.of("null", "{\"ok\":false}", "{\"ok\":true,\"unexpected\":1}", "not JSON")) {
            var client = new GeminiClient((u,h,b) -> response(text), "test-key", GeminiClient.ENDPOINT);
            assertThrows(IOException.class, () -> new GeminiConnectionCheck(client, json).check("gemini-4-hydrogen", true));
        }
        var client = new GeminiClient((u,h,b) -> response("OK").deepCopy().put("status", "incomplete"), "test-key", GeminiClient.ENDPOINT);
        assertThrows(IOException.class, () -> new GeminiConnectionCheck(client, json).check("gemini-4-hydrogen", false));
    }

    @Test void missingKeyDoesNotCallNetworkAndFailuresDoNotTriggerFallback() {
        var noKey = new GeminiClient((u,h,b) -> { fail("Network must not be used"); return null; }, "", GeminiClient.ENDPOINT);
        assertThrows(IllegalArgumentException.class, () -> new GeminiConnectionCheck(noKey, json).check("gemini-4-hydrogen", false));
        var calls = new AtomicInteger();
        var failure = new IOException("HTTP 503 fixture");
        var failed = new GeminiClient((u,h,b) -> { calls.incrementAndGet(); throw failure; }, "test-key", GeminiClient.ENDPOINT);
        assertSame(failure, assertThrows(IOException.class,
                () -> new GeminiConnectionCheck(failed, json).check("gemini-4-hydrogen", false)));
        assertEquals(1, calls.get());
    }
}
