package pl.codelobby.scraper.export;

import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.nio.file.Path;

/** Version-specific output strategy. Export is local and never publishes to a backend. */
public interface ProblemExporter {
    String profile();
    Path export(ProblemDraft draft, Path destination) throws IOException;
}
