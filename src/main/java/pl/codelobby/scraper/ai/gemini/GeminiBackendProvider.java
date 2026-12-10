package pl.codelobby.scraper.ai.gemini;

import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.ai.BackendSettings;
import pl.codelobby.scraper.ai.StagedProblemEnricher;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.util.Map;
import java.util.function.Function;

public final class GeminiBackendProvider implements AiBackendProvider {
    @Override public String id() { return "gemini"; }
    @Override public String defaultModel() { return "gemini-4-hydrogen"; }
    @Override public Backend configure(BackendSettings settings, JsonTransport transport, JsonFiles json,
                                       Function<String, String> environment) {
        String thinking = settings.thinkingLevel().equals("default") ? "high" : settings.thinkingLevel();
        var identity = new BackendIdentity(id(), "interactions-" + GeminiProblemEnricher.API_REVISION,
                GeminiProblemEnricher.ENDPOINT.toString(), Map.of("thinkingLevel", thinking, "rewriteCodec", "v2"));
        return new Backend(identity, new StagedProblemEnricher(
                new GeminiProblemEnricher(transport, json, environment.apply("GEMINI_API_KEY"), thinking), json,
                settings.caseRepairAttempts(), settings.reviewRepairAttempts()));
    }
}
