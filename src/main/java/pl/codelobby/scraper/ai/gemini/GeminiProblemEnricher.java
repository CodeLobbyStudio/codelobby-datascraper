package pl.codelobby.scraper.ai.gemini;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.ProblemEnricher;
import pl.codelobby.scraper.ai.RewriteCodec;
import pl.codelobby.scraper.ai.RewriteSchema;
import pl.codelobby.scraper.ai.StructuredModel;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.net.URI;
import java.util.Set;

/** Gemini Interactions adapter. Independent requests with no agent, tools or code execution. */
public final class GeminiProblemEnricher implements ProblemEnricher, StructuredModel {
    public static final URI ENDPOINT = GeminiClient.ENDPOINT;
    public static final String API_REVISION = GeminiClient.API_REVISION;
    private final GeminiClient client;
    private final JsonFiles json;
    private final String thinking;

    public GeminiProblemEnricher(JsonTransport transport, JsonFiles json, String apiKey, String thinking) {
        if (!Set.of("low", "medium", "high", "xhigh").contains(thinking)) throw new IllegalArgumentException("Invalid Gemini thinking level");
        this.client = new GeminiClient(transport, apiKey, ENDPOINT); this.json = json; this.thinking = thinking;
    }

    @Override public Result enrich(Problem problem, GenerationOptions options, String instructions)
            throws IOException, InterruptedException {
        var codec = new RewriteCodec(json);
        var reply = complete(options, instructions, json.tree(codec.input(problem, options)), RewriteSchema.forProblem(problem));
        return new Result(codec.decode(problem, reply.text()), reply.responseId(), reply.model(), reply.totalTokens(), reply.rawResponse());
    }

    @Override public Reply complete(GenerationOptions options, String instructions, JsonNode input, JsonNode schema)
            throws IOException, InterruptedException {
        var body = json.mapper().createObjectNode().put("model", options.model())
                .put("system_instruction", instructions).put("input", json.compact(input));
        body.putObject("generation_config").put("thinking_level", thinking).put("max_output_tokens", options.maxOutputTokens());
        body.putObject("response_format").put("type", "text").put("mime_type", "application/json")
                .set("schema", schema);
        JsonNode response = client.create(body);
        return new Reply(GeminiClient.completedText(response), response.path("id").asText(),
                response.path("model").asText(options.model()), Math.max(0, response.path("usage").path("total_tokens").asLong(0)), response);
    }
}
