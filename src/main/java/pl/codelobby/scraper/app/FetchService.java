package pl.codelobby.scraper.app;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.source.ProblemNormalizer;
import pl.codelobby.scraper.source.ProblemSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class FetchService {
    private final ProblemSource source;
    private final ProblemNormalizer normalizer;
    private final JsonFiles json;

    public FetchService(ProblemSource source, ProblemNormalizer normalizer, JsonFiles json) {
        this.source = source; this.normalizer = normalizer; this.json = json;
    }

    public Report fetch(List<String> slugs, Path root, boolean refresh) throws IOException, InterruptedException {
        return fetch(slugs, root, refresh, ignored -> {});
    }

    // The pipeline retains typed causes for batch outage classification; reports remain data-only.
    Report fetch(List<String> slugs, Path root, boolean refresh, java.util.function.Consumer<Exception> onFailure)
            throws IOException, InterruptedException {
        var entries = new ArrayList<Entry>();
        for (String slug : slugs.stream().distinct().toList()) {
            // Source names and slugs become filenames only after validation.
            JsonFiles.safeId(source.provider()); JsonFiles.safeId(slug);
            Path raw = root.resolve("raw").resolve(source.provider()).resolve(slug + ".json");
            try {
                boolean cached = Files.exists(raw) && !refresh;
                JsonNode response = cached ? json.read(raw, JsonNode.class) : source.fetch(slug);
                if (!cached) json.write(raw, response); // Preserve even a response that later fails normalization.
                Problem problem = normalizer.normalize(response);
                Path target = root.resolve("normalized").resolve(JsonFiles.safeId(problem.id()) + ".json");
                if (cached && Files.exists(target)) {
                    Problem previous = json.read(target, Problem.class);
                    if (previous.provenance().contentSha256().equals(problem.provenance().contentSha256())) {
                        // Preserve the timestamp so a resumed fetch does not invalidate AI caches.
                        var p = problem.provenance();
                        problem = new Problem(problem.schemaVersion(), problem.id(),
                                new Problem.Provenance(p.provider(), p.sourceId(), p.displayId(), p.slug(), p.url(),
                                        previous.provenance().fetchedAt(), p.contentSha256(), p.usageRights()),
                                problem.title(), problem.difficulty(), problem.tags(), problem.statementHtml(),
                                problem.statementText(), problem.contract(), problem.starterCode(), problem.exampleInputsRaw());
                    }
                }
                json.write(target, problem);
                entries.add(new Entry(slug, "FETCHED", cached, root.relativize(target).toString(), ""));
            } catch (IOException | IllegalArgumentException failure) {
                onFailure.accept(failure);
                // Do not include remote response bodies or arbitrary exceptions in public reports.
                entries.add(new Entry(slug, "FAILED", false, "", safeMessage(failure)));
                System.err.println("Fetch failed for " + slug + ": " + safeMessage(failure));
            }
            json.write(root.resolve("fetch-report.json"), new Report(Problem.SCHEMA_VERSION, entries));
        }
        Report report = new Report(Problem.SCHEMA_VERSION, entries);
        json.write(root.resolve("fetch-report.json"), report);
        return report;
    }

    private static String safeMessage(Exception error) {
        return error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage().replaceAll("[\\r\\n]", " ");
    }
    public record Entry(String slug, String status, boolean cached, String normalizedPath, String error) {}
    public record Report(String schemaVersion, List<Entry> entries) {
        public Report { entries = List.copyOf(entries); }
        public boolean hasFailures() { return entries.stream().anyMatch(e -> e.status().equals("FAILED")); }
    }
}
