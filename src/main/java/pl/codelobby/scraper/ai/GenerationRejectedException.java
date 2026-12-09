package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;

/** Carries the completed stages for an unsuccessful attempt, without credentials. */
public final class GenerationRejectedException extends IOException {
    private final String stage;
    private final JsonNode audit;
    public GenerationRejectedException(String stage, String message, JsonNode audit) {
        super("AI stage '" + stage + "' rejected: " + message);
        this.stage = stage; this.audit = audit.deepCopy();
    }
    public String stage() { return stage; }
    public JsonNode audit() { return audit.deepCopy(); }
}
