package pl.codelobby.scraper.ai.gemini;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.http.JsonTransport;
import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Shared Interactions protocol for generation and a small connection check. */
public final class GeminiClient {
    public static final String API_REVISION = "2026-05-20";
    public static final URI ENDPOINT = endpoint("v1beta");
    private final JsonTransport transport;
    private final String apiKey;
    private final URI endpoint;

    public GeminiClient(JsonTransport transport, String apiKey, URI endpoint) {
        this.transport = transport; this.apiKey = apiKey; this.endpoint = endpoint;
    }

    public static URI endpoint(String version) {
        if (!"v1".equals(version) && !"v1beta".equals(version))
            throw new IllegalArgumentException("Gemini API version must be v1 or v1beta");
        return URI.create("https://generativelanguage.googleapis.com/" + version + "/interactions");
    }

    public JsonNode create(JsonNode body) throws IOException, InterruptedException {
        // Check at request time, so cached drafts can be read without credentials.
        if (apiKey == null || apiKey.isBlank()) throw new pl.codelobby.scraper.ai.AiConfigurationException("Set GEMINI_API_KEY for Gemini generation");
        return transport.post(endpoint, Map.of("x-goog-api-key", apiKey, "Api-Revision", API_REVISION), body);
    }

    public static String completedText(JsonNode response) throws IOException {
        if (response == null || !"completed".equals(response.path("status").asText()) || response.hasNonNull("error"))
            throw new IOException("Gemini response failed or was incomplete");
        if (!response.path("id").isTextual() || response.path("id").asText().isBlank())
            throw new IOException("Gemini response has no interaction ID");
        if (!response.path("steps").isArray()) throw new IOException("Gemini returned no output steps");
        StringBuilder text = new StringBuilder();
        for (JsonNode step : response.path("steps")) {
            if ("thought".equals(step.path("type").asText())) continue;
            if (!"model_output".equals(step.path("type").asText()) || !step.path("content").isArray())
                throw new IOException("Gemini returned an unsupported output step");
            for (JsonNode content : step.path("content")) {
                if (!"text".equals(content.path("type").asText()) || !content.path("text").isTextual())
                    throw new IOException("Gemini returned non-text or blocked output");
                text.append(content.path("text").asText());
            }
        }
        if (text.isEmpty()) throw new IOException("Gemini returned no structured text");
        return text.toString();
    }
}
