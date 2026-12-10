package pl.codelobby.scraper.ai.ollama;

import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.ai.BackendSettings;
import pl.codelobby.scraper.ai.StagedProblemEnricher;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.net.URI;
import java.util.Map;
import java.util.function.Function;

public final class OllamaBackendProvider implements AiBackendProvider {
    @Override public String id() { return "ollama"; }
    @Override public String defaultModel() { return "qwen3:14b"; }
    @Override public Backend configure(BackendSettings settings, JsonTransport transport, JsonFiles json,
                                       Function<String, String> environment) {
        if (!"default".equals(settings.thinkingLevel()))
            throw new IllegalArgumentException("Ollama uses model defaults; omit --thinking-level or use default");
        URI base = settings.ollamaBaseUrl();
        if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !(base.getPath().isEmpty() || base.getPath().equals("/")))
            throw new IllegalArgumentException("Ollama URL must contain only scheme, host and optional port");
        URI endpoint = base.resolve("/api/chat");
        var sampling = OllamaSampling.from(environment);
        var settingsMap = new java.util.TreeMap<>(sampling.identity());
        settingsMap.putAll(Map.of("rewriteCodec", "v2", "numCtx", "16384", "thinking", "model-default"));
        var identity = new BackendIdentity(id(), "chat-v1", endpoint.toString(), settingsMap);
        return new Backend(identity, new StagedProblemEnricher(new OllamaProblemEnricher(transport, json, endpoint, sampling), json,
                settings.caseRepairAttempts(), settings.reviewRepairAttempts()));
    }
}
