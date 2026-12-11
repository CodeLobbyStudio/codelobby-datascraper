package pl.codelobby.scraper.ai.ollama;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.AiResponseException;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.*;

class OllamaProblemEnricherTest {
    private final JsonFiles json = new JsonFiles();
    private final URI endpoint = URI.create("http://localhost:11434/api/chat");
    private final GenerationOptions options = new GenerationOptions("qwen3:14b", "pl", "JAVA", 1, 0, 4000);
    private static final String VALID = """
            {"title":"Title","statement":"Sum the values.",
            "examples":[{"arguments":{"nums":[2,3]},"expected":5,"explanation":"Sum."}],
            "tests":[{"id":"p1","visibility":"PUBLIC","arguments":{"nums":[]},"expected":0,"comparison":"EXACT","purpose":"Empty"}]}
            """;
    @Test void sendsLocalStructuredChatAndIgnoresSeparateThinkingText() throws Exception {
        var adapter = new OllamaProblemEnricher((uri, headers, body) -> {
            assertEquals(endpoint, uri); assertTrue(headers.isEmpty());
            assertFalse(body.path("stream").asBoolean(true));
            assertEquals("qwen3:14b", body.path("model").asText());
            assertEquals("object", body.path("format").path("type").asText());
            assertEquals(4000, body.path("options").path("num_predict").asInt());
            var response = json.mapper().createObjectNode().put("model", "qwen3:14b").put("done", true).put("done_reason", "stop")
                    .put("prompt_eval_count", 100).put("eval_count", 200);
            response.putObject("message").put("role", "assistant").put("thinking", "Do not parse me as JSON").put("content", VALID);
            return response;
        }, json, endpoint);
        var result = adapter.enrich(TestFixtures.problem(), options, "prompt");
        assertEquals(300, result.totalTokens()); assertEquals("Title", result.rewrite().title());
    }
    @Test void rejectsEvenSyntacticallyCompleteJsonWhenProviderReportsOutputLimitAndRetainsEvidence() throws Exception {
        var response = json.mapper().createObjectNode().put("done", true).put("done_reason", "length").put("eval_count", 4000);
        response.putObject("message").put("role", "assistant").put("content", VALID);
        var adapter = new OllamaProblemEnricher((u,h,b) -> response, json, endpoint);
        var rejected = assertThrows(AiResponseException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
        assertEquals(AiResponseException.Reason.OUTPUT_LIMIT, rejected.reason());
        assertEquals(4000, rejected.response().path("eval_count").asInt());
        assertEquals(VALID, rejected.response().path("message").path("content").asText());
        response.put("done_reason", "stop");
        assertEquals("length", rejected.response().path("done_reason").asText());
    }
    @Test void acceptsEmptyToolListButRejectsToolInvocations() throws Exception {
        var response = json.mapper().createObjectNode().put("done", true).put("done_reason", "stop");
        var message = response.putObject("message").put("role", "assistant").put("content", VALID);
        var toolCalls = message.putArray("tool_calls");
        var adapter = new OllamaProblemEnricher((u,h,b) -> response, json, endpoint);
        assertEquals("Title", adapter.enrich(TestFixtures.problem(), options, "prompt").rewrite().title());
        toolCalls.addObject().putObject("function").put("name", "unexpected");
        assertThrows(IOException.class, () -> adapter.enrich(TestFixtures.problem(), options, "prompt"));
    }
    @Test void refusesCloudTagsBeforeNetwork() {
        var adapter = new OllamaProblemEnricher((u,h,b) -> { fail("Must not contact server"); return null; }, json, endpoint);
        var cloud = new GenerationOptions("qwen3:cloud", "pl", "JAVA", 1, 0, 4000);
        assertThrows(IllegalArgumentException.class, () -> adapter.enrich(TestFixtures.problem(), cloud, "prompt"));
    }
}
