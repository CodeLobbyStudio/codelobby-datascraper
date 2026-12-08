package pl.codelobby.scraper.http;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.io.JsonFiles;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class HttpApiExceptionTest {
    private final JsonFiles json = new JsonFiles();
    private final URI endpoint = URI.create("https://example.test/api?key=not-for-logs");

    @Test void redactsBearerTokensAndTerminalControlsFromStructuredErrors() throws Exception {
        var body = json.mapper().createObjectNode();
        body.putObject("error").put("code", "service_unavailable")
                .put("message", "Token secret-token rejected\n\u001b[31m\u202e retry later");
        String message = HttpApiException.from(503, endpoint, Map.of("Authorization", "Bearer secret-token"),
                json.compact(body).getBytes(StandardCharsets.UTF_8), json).getMessage();
        assertTrue(message.contains("service_unavailable"));
        assertTrue(message.contains("[REDACTED]"));
        assertFalse(message.contains("secret-token"));
        assertFalse(message.contains("not-for-logs"));
        assertFalse(message.contains("\n"));
        assertFalse(message.contains("\u001b"));
        assertFalse(message.contains("\u202e"));
    }

    @Test void boundsProviderMessagesAndOmitsUnrelatedFields() throws Exception {
        var body = json.mapper().createObjectNode().put("private", "not-for-logs");
        body.putObject("error").put("code", "service_unavailable").put("message", "x".repeat(5000))
                .putObject("details").put("secret", "not-for-logs");
        String message = HttpApiException.from(503, endpoint, Map.of(), json.compact(body).getBytes(StandardCharsets.UTF_8), json).getMessage();
        assertTrue(message.length() < 1200);
        assertTrue(message.contains("..."));
        assertFalse(message.contains("not-for-logs"));
    }

    @Test void omitsMalformedNonstandardAndOversizedErrors() {
        for (String wire : new String[]{"not-for-logs", "null", "{\"private\":\"not-for-logs\"}", "x".repeat(65537)}) {
            var failure = HttpApiException.from(503, endpoint, Map.of(), wire.getBytes(StandardCharsets.UTF_8), json);
            assertEquals("HTTP 503 from example.test (error body omitted)", failure.getMessage());
        }
    }
}
