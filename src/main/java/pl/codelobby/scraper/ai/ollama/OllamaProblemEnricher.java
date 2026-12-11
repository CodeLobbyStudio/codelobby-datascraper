package pl.codelobby.scraper.ai.ollama;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.AiResponseException;
import pl.codelobby.scraper.ai.ProblemEnricher;
import pl.codelobby.scraper.ai.RewriteCodec;
import pl.codelobby.scraper.ai.RewriteSchema;
import pl.codelobby.scraper.ai.StructuredModel;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Optional local AI backend. No cloud model tags or paid fallback are selected by the application. */
public final class OllamaProblemEnricher implements ProblemEnricher, StructuredModel {
    private final JsonTransport transport;
    private final JsonFiles json;
    private final URI endpoint;
    private final OllamaSampling sampling;
    public OllamaProblemEnricher(JsonTransport transport, JsonFiles json, URI endpoint) {
        this(transport, json, endpoint, OllamaSampling.defaults());
    }
    public OllamaProblemEnricher(JsonTransport transport, JsonFiles json, URI endpoint, OllamaSampling sampling) {
        this.transport = transport; this.json = json; this.endpoint = endpoint; this.sampling = sampling;
    }
    @Override public Result enrich(Problem problem, GenerationOptions options, String instructions)
            throws IOException, InterruptedException {
        var codec = new RewriteCodec(json);
        var reply = complete(options, instructions, json.tree(codec.input(problem, options)), RewriteSchema.forProblem(problem));
        return new Result(codec.decode(problem, reply.text()), reply.responseId(), reply.model(), reply.totalTokens(), reply.rawResponse());
    }

    @Override public Reply complete(GenerationOptions options, String instructions, JsonNode input, JsonNode schema)
            throws IOException, InterruptedException {
        if (options.model().endsWith(":cloud") || options.model().contains("-cloud"))
            throw new IllegalArgumentException("Ollama backend requires a local model tag");
        var body = json.mapper().createObjectNode().put("model", options.model()).put("stream", false);
        var messages = body.putArray("messages");
        messages.addObject().put("role", "system").put("content", instructions);
        var userInput = input.deepCopy();
        if (userInput.isObject()) ((com.fasterxml.jackson.databind.node.ObjectNode) userInput).set("responseSchema", schema);
        messages.addObject().put("role", "user").put("content", json.compact(userInput));
        body.set("format", schema);
        var generation = body.putObject("options").put("num_predict", options.maxOutputTokens()).put("num_ctx", 16384);
        sampling.apply(generation);
        JsonNode response = transport.post(endpoint, Map.of(), body);
        if (response == null || !response.isObject()) throw new AiResponseException(AiResponseException.Reason.INVALID_RESPONSE, response);
        if (response.hasNonNull("error")) throw new AiResponseException(AiResponseException.Reason.PROVIDER_ERROR, response);
        if ("length".equals(response.path("done_reason").asText())) throw new AiResponseException(AiResponseException.Reason.OUTPUT_LIMIT, response);
        if (!response.path("done").isBoolean() || !response.path("done").asBoolean()
                || !"stop".equals(response.path("done_reason").asText()))
            throw new AiResponseException(AiResponseException.Reason.INCOMPLETE_RESPONSE, response);
        JsonNode message = response.path("message");
        JsonNode toolCalls = message.path("tool_calls");
        boolean hasToolCalls = !toolCalls.isMissingNode() && !toolCalls.isNull()
                && !(toolCalls.isArray() && toolCalls.isEmpty());
        if (hasToolCalls) throw new AiResponseException(AiResponseException.Reason.TOOL_CALLS, response);
        if (!"assistant".equals(message.path("role").asText())) throw new AiResponseException(AiResponseException.Reason.INVALID_RESPONSE, response);
        if (!message.path("content").isTextual() || message.path("content").asText().isBlank())
            throw new AiResponseException(AiResponseException.Reason.EMPTY_TEXT, response);
        String text = message.path("content").asText();
        String responseId = "local-" + JsonFiles.sha256(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        long tokens = Math.max(0, response.path("prompt_eval_count").asLong(0)) + Math.max(0, response.path("eval_count").asLong(0));
        return new Reply(text, responseId, response.path("model").asText(options.model()), tokens, response);
    }
}
