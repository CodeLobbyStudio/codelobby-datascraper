package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/** Provider-neutral structured completion, reused by independent generation stages. */
@FunctionalInterface
public interface StructuredModel {
    Reply complete(GenerationOptions options, String instructions, JsonNode input, JsonNode schema)
            throws IOException, InterruptedException;

    record Reply(String text, String responseId, String model, long totalTokens, JsonNode rawResponse) {}
}
