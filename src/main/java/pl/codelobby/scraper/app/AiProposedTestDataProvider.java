package pl.codelobby.scraper.app;

import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.util.List;

/** Keeps the model's candidate cases. It does not calculate or certify expected results. */
public final class AiProposedTestDataProvider implements TestDataProvider {
    @Override public String cacheIdentity() { return "ai-proposed-v1"; }
    @Override public List<ProblemDraft.TestCase> provide(Problem original, ProblemDraft.Rewrite proposed, GenerationOptions options) {
        return proposed.tests();
    }
}
