package pl.codelobby.scraper.ai;

import java.net.URI;

/** User-selectable settings; API keys are deliberately kept outside serializable configuration. */
public record BackendSettings(String thinkingLevel, URI ollamaBaseUrl) {
    public BackendSettings {
        if (thinkingLevel == null || !java.util.Set.of("default", "low", "medium", "high", "xhigh").contains(thinkingLevel))
            throw new IllegalArgumentException("thinking-level must be default, low, medium, high or xhigh");
        if (ollamaBaseUrl == null) throw new IllegalArgumentException("Ollama URL is required");
    }
}
