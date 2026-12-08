package pl.codelobby.scraper.export;

import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.nio.file.Path;

public final class UniversalJsonExporter implements ProblemExporter {
    private final JsonFiles json;
    public UniversalJsonExporter(JsonFiles json) { this.json = json; }
    @Override public String profile() { return "universal-v1"; }
    @Override public Path export(ProblemDraft draft, Path destination) throws IOException {
        Path path = destination.resolve(JsonFiles.safeId(draft.revisionId()) + ".json");
        json.write(path, draft); return path;
    }
}
