package pl.codelobby.scraper.app;

import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.util.List;

/** Future test-source port. This release only uses cases proposed by the selected AI backend. */
public interface TestDataProvider {
    /** Versioned identity including any settings that change the resulting cases. */
    String cacheIdentity();
    List<ProblemDraft.TestCase> provide(Problem original, ProblemDraft.Rewrite proposed, GenerationOptions options)
            throws IOException, InterruptedException;
}
