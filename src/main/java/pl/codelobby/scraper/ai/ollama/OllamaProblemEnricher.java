package pl.codelobby.scraper.ai.ollama;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.ProblemEnricher;
import pl.codelobby.scraper.ai.RewriteCodec;
import pl.codelobby.scraper.ai.RewriteSchema;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Optional local AI backend. No cloud model tags or paid fallback are selected by the application. */
public final class OllamaProblemEnricher implements ProblemEnricher {
    private final JsonTransport transport;
    private final JsonFiles json;
    private final URI endpoint;
    public OllamaProblemEnricher(JsonTransport transport, JsonFiles json, URI endpoint) {
        this.transport = transport; this.json = json; this.endpoint = endpoint;
    }
    @Override public Result enrich(Problem problem, GenerationOptions options, String instructions)
            throws IOException, InterruptedException {
        if (options.model().endsWith(":cloud") || options.model().contains("-cloud"))
            throw new IllegalArgumentException("Ollama backend requires a local model tag");
        var codec = new RewriteCodec(json);
        var body = json.mapper().createObjectNode().put("model", options.model()).put("stream", false);
        var messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", instructions);
        messages.addObject().put("role", "user").put("content", codec.input(problem, options));
        body.set("format", RewriteSchema.forProblem(problem));
        body.putObject("options").put("num_predict", options.maxOutputTokens()).put("num_ctx", 16384);
        JsonNode response = transport.post(endpoint, Map.of(), body);
        if (response == null || response.hasNonNull("error") || !response.path("done").isBoolean()
                || !response.path("done").asBoolean() || !"stop".equals(response.path("done_reason").asText()))
            throw new IOException("Ollama response failed or was incomplete; no draft created");
        JsonNode message = response.path("message");
        JsonNode toolCalls = message.path("tool_calls");
        boolean hasToolCalls = !toolCalls.isMissingNode() && !toolCalls.isNull()
                && !(toolCalls.isArray() && toolCalls.isEmpty());
        if (!"assistant".equals(message.path("role").asText()) || !message.path("content").isTextual()
                || message.path("content").asText().isBlank() || hasToolCalls)
            throw new IOException("Ollama returned no supported structured text");
        String text = message.path("content").asText();
        String responseId = "local-" + JsonFiles.sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        long tokens = Math.max(0, response.path("prompt_eval_count").asLong(0)) + Math.max(0, response.path("eval_count").asLong(0));
        return new Result(codec.decode(problem, text), responseId, response.path("model").asText(options.model()), tokens, response);
    }
}
