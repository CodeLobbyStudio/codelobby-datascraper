package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;

/** Strategy for editorial rewriting and candidate test generation. */
public interface ProblemEnricher {
    default String cacheIdentity(Problem problem) throws IOException { return "direct-rewrite-v1"; }
    Result enrich(Problem problem, GenerationOptions options, String instructions) throws IOException, InterruptedException;
    record Result(ProblemDraft.Rewrite rewrite, String responseId, String model, long totalTokens, JsonNode rawResponse) {}
}
