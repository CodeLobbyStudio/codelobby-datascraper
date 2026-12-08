package pl.codelobby.scraper.ai.gemini;

import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;

/** Single small request, independent of LeetCode, prompts, draft files and the runner. */
public final class GeminiConnectionCheck {
    private final GeminiClient client;
    private final JsonFiles json;

    public GeminiConnectionCheck(GeminiClient client, JsonFiles json) { this.client = client; this.json = json; }

    public void check(String model, boolean structured) throws IOException, InterruptedException {
        if (model == null || model.isBlank()) throw new IllegalArgumentException("Model is required");
        var body = json.mapper().createObjectNode().put("model", model).put("input", structured
                ? "Return the JSON object {\"ok\":true}." : "Reply with exactly OK.");
        body.putObject("generation_config").put("thinking_level", "low").put("max_output_tokens", 1024);
        if (structured) {
            var schema = json.mapper().createObjectNode().put("type", "object").put("additionalProperties", false);
            schema.putObject("properties").putObject("ok").put("type", "boolean");
            schema.putArray("required").add("ok");
            body.putObject("response_format").put("type", "text").put("mime_type", "application/json").set("schema", schema);
        }
        String text = GeminiClient.completedText(client.create(body)).trim();
        if (structured) {
            com.fasterxml.jackson.databind.JsonNode value;
            try { value = json.tree(text); }
            catch (IOException invalid) { throw new IOException("Gemini connection responded, but returned invalid JSON"); }
            if (value == null || !value.isObject() || value.size() != 1 || !value.path("ok").isBoolean() || !value.path("ok").asBoolean())
                throw new IOException("Gemini connection responded, but the structured check did not pass");
        } else if (!"OK".equals(text)) {
            throw new IOException("Gemini connection responded, but the plain-text check did not pass");
        }
    }
}
