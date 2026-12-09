package pl.codelobby.scraper.app;

import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.ai.GenerationRejectedException;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import pl.codelobby.scraper.validation.ProblemVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Application service: orchestrates ports; it knows neither GraphQL nor runner payload fields. */
public final class DraftService {
    public static final String PROMPT_VERSION = "rewrite-v2";
    private final AiBackendProvider.Backend backend;
    private final TestDataProvider testDataProvider;
    private final ProblemVerifier verifier;
    private final JsonFiles json;
    private final Clock clock;

    public DraftService(AiBackendProvider.Backend backend, ProblemVerifier verifier, JsonFiles json, Clock clock) {
        this(backend, new AiProposedTestDataProvider(), verifier, json, clock);
    }

    public DraftService(AiBackendProvider.Backend backend, TestDataProvider testDataProvider,
                        ProblemVerifier verifier, JsonFiles json, Clock clock) {
        this.backend = java.util.Objects.requireNonNull(backend);
        this.testDataProvider = java.util.Objects.requireNonNull(testDataProvider);
        if (testDataProvider.cacheIdentity() == null || testDataProvider.cacheIdentity().isBlank())
            throw new IllegalArgumentException("Test data provider needs a versioned cache identity");
        this.verifier = verifier; this.json = json; this.clock = clock;
    }

    public Outcome generate(Problem problem, GenerationOptions options, String instructions, Path root)
            throws IOException, InterruptedException {
        if (!Problem.SCHEMA_VERSION.equals(problem.schemaVersion())) throw new IllegalArgumentException("Unsupported source schema");
        String inputHash = json.hash(problem);
        String promptHash = JsonFiles.sha256(instructions.getBytes(StandardCharsets.UTF_8));
        String generationContract = backend.enricher().cacheIdentity(problem);
        String fingerprint = json.hash(new Fingerprint(backend.identity(), generationContract, testDataProvider.cacheIdentity(), inputHash, promptHash, options));
        String revisionId = JsonFiles.safeId(problem.id()) + "-" + fingerprint.substring(0, 16);
        Path target = root.resolve("drafts").resolve(revisionId + ".json");
        json.write(root.resolve("generation-requests").resolve(revisionId + ".json"),
                Map.of("promptVersion", PROMPT_VERSION, "instructions", instructions, "options", options,
                        "inputSha256", inputHash, "promptSha256", promptHash, "backend", backend.identity(),
                        "testDataProvider", testDataProvider.cacheIdentity(), "generationContract", generationContract));
        if (Files.exists(target)) {
            ProblemDraft cached = json.read(target, ProblemDraft.class);
            if (!cached.generation().inputSha256().equals(inputHash) || !cached.original().equals(problem)
                    || !cached.generation().promptSha256().equals(promptHash)
                    || !cached.generation().provider().equals(backend.identity().provider())
                    || cached.generation().publicTests() != options.publicTests()
                    || cached.generation().hiddenTests() != options.hiddenTests()
                    || !cached.generation().language().equals(options.language()))
                throw new IOException("Cached draft does not match the input; use a different output directory");
            if (verifier.verify(cached).hasFailures()) throw new IOException("Cached draft failed structural validation");
            return new Outcome(target, true);
        }
        Path attempt = root.resolve("ai-attempts").resolve(revisionId).resolve(java.util.UUID.randomUUID() + ".json");
        pl.codelobby.scraper.ai.ProblemEnricher.Result result;
        try {
            result = backend.enricher().enrich(problem, options, instructions);
        } catch (GenerationRejectedException rejected) {
            json.write(attempt, rejected.audit());
            json.write(root.resolve("rejected").resolve(revisionId + ".generation.json"),
                    Map.of("revisionId", revisionId, "inputSha256", inputHash, "stage", rejected.stage(),
                            "error", rejected.getMessage(), "attempt", root.relativize(attempt).toString()));
            throw rejected;
        }
        json.write(attempt, result.rawResponse());
        json.write(root.resolve("ai-responses").resolve(revisionId + ".json"), result.rawResponse());
        var rewrite = new ProblemDraft.Rewrite(result.rewrite().title(), result.rewrite().statement(), result.rewrite().examples(),
                testDataProvider.provide(problem, result.rewrite(), options));
        var generation = new ProblemDraft.Generation(backend.identity().provider(), result.model(), PROMPT_VERSION, promptHash, inputHash,
                Instant.now(clock).toString(), result.responseId(), options.language(), options.publicTests(),
                options.hiddenTests(), result.totalTokens());
        var pending = new ProblemDraft(Problem.SCHEMA_VERSION, revisionId, problem, rewrite, generation,
                new ValidationReport(List.of(), List.of()), "NEEDS_REVIEW");
        ValidationReport report = verifier.verify(pending);
        var draft = new ProblemDraft(pending.schemaVersion(), pending.revisionId(), problem, rewrite,
                generation, report, "NEEDS_REVIEW");
        if (report.hasFailures()) {
            json.write(root.resolve("rejected").resolve(revisionId + ".json"), draft);
            throw new IOException("AI draft failed structural validation; inspect rejected/" + revisionId + ".json");
        }
        json.write(target, draft);
        return new Outcome(target, false);
    }

    private record Fingerprint(BackendIdentity backend, String generationContract, String testDataProvider, String inputHash,
                               String promptHash, GenerationOptions options) {}
    public record Outcome(Path path, boolean cached) {}
}
