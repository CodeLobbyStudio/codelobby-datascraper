package pl.codelobby.scraper.ai;

/** Safe, actionable configuration error; no remote response data belongs in its message. */
public final class AiConfigurationException extends IllegalArgumentException {
    public AiConfigurationException(String message) { super(message); }
}
