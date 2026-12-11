package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import java.io.IOException;

/** A received but rejected model response. Preserve evidence without parsing it as a valid completion. */
public final class AiResponseException extends IOException {
    public enum Reason { OUTPUT_LIMIT, INCOMPLETE_RESPONSE, INVALID_RESPONSE, EMPTY_TEXT, TOOL_CALLS, PROVIDER_ERROR }
    private final Reason reason;
    private final JsonNode response;
    public AiResponseException(Reason reason, JsonNode response) {
        super(switch (reason) {
            case OUTPUT_LIMIT -> "AI output token limit reached; partial response preserved in the audit";
            case INCOMPLETE_RESPONSE -> "AI response did not complete; response preserved in the audit";
            case EMPTY_TEXT -> "AI returned no structured text; response preserved in the audit";
            case TOOL_CALLS -> "AI returned unsupported tool calls; response preserved in the audit";
            case PROVIDER_ERROR -> "AI service rejected generation; response preserved in the audit";
            case INVALID_RESPONSE -> "AI response has an unsupported shape; response preserved in the audit";
        });
        this.reason = reason; this.response = response == null ? NullNode.instance : response.deepCopy();
    }
    public Reason reason() { return reason; }
    public JsonNode response() { return response.deepCopy(); }
}
