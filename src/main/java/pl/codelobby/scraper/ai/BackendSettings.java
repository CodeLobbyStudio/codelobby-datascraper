package pl.codelobby.scraper.ai;

import java.net.URI;

/** User-selectable settings; API keys are deliberately kept outside serializable configuration. */
public record BackendSettings(String thinkingLevel, URI ollamaBaseUrl, int caseRepairAttempts, int reviewRepairAttempts) {
    public BackendSettings(String thinkingLevel, URI ollamaBaseUrl) { this(thinkingLevel, ollamaBaseUrl, 0, 0); }
    public BackendSettings(String thinkingLevel, URI ollamaBaseUrl, int caseRepairAttempts) {
        this(thinkingLevel, ollamaBaseUrl, caseRepairAttempts, 0);
    }
    public BackendSettings {
        if (thinkingLevel == null || !java.util.Set.of("default", "low", "medium", "high", "xhigh").contains(thinkingLevel))
            throw new IllegalArgumentException("thinking-level must be default, low, medium, high or xhigh");
        if (ollamaBaseUrl == null) throw new IllegalArgumentException("Ollama URL is required");
        if (caseRepairAttempts < 0 || caseRepairAttempts > 1) throw new IllegalArgumentException("case-repair-attempts must be 0 or 1");
        if (reviewRepairAttempts < 0 || reviewRepairAttempts > 1) throw new IllegalArgumentException("review-repair-attempts must be 0 or 1");
    }
}
