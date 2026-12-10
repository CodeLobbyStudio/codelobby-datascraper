package pl.codelobby.scraper.export;

import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.nio.file.Path;

/** Version-specific output strategy. Export is local and never publishes to a backend. */
public interface ProblemExporter {
    String profile();
    /** Deterministic checks available before generating any examples or tests. */
    default void validateSource(Problem problem) {}
    /** Target limitations supplied to every AI stage; included in the prompt fingerprint. */
    default String generationRequirements() { return ""; }
    Path export(ProblemDraft draft, Path destination) throws IOException;
}
