package pl.codelobby.scraper.app;

import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.ai.AiBackendProvider;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.RewriteSchema;
import pl.codelobby.scraper.export.ProblemExporter;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.source.ProblemSourceProvider;
import pl.codelobby.scraper.validation.ProblemVerifier;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

/** Single-task application service, shared by run and the batch coordinator. */
public final class PipelineService {
    public enum Stage { FETCH, COMPATIBILITY, GENERATE, VERIFY, EXPORT }
    private final ProblemSourceProvider.Adapter source;
    private final AiBackendProvider.Backend backend;
    private final ProblemVerifier verifier;
    private final JsonFiles json;
    private final Clock clock;
    private final java.util.function.Consumer<Stage> observer;

    public PipelineService(ProblemSourceProvider.Adapter source, AiBackendProvider.Backend backend,
                           ProblemVerifier verifier, JsonFiles json, Clock clock) {
        this(source, backend, verifier, json, clock, stage -> {});
    }
    public PipelineService(ProblemSourceProvider.Adapter source, AiBackendProvider.Backend backend,
                           ProblemVerifier verifier, JsonFiles json, Clock clock, java.util.function.Consumer<Stage> observer) {
        this.source = source; this.backend = backend; this.verifier = verifier; this.json = json; this.clock = clock;
        this.observer = observer;
    }

    public Outcome run(String reference, GenerationOptions options, String instructions,
                       ProblemExporter exporter, Path destination) throws IOException, InterruptedException {
        Path root = destination.toAbsolutePath().normalize();
        prepareEmptyDirectory(root);
        Path reportPath = root.resolve("pipeline-report.json");
        ObjectNode report = json.mapper().createObjectNode().put("schemaVersion", "1.0")
                .put("source", source.source().provider()).put("reference", reference).put("target", exporter.profile())
                .put("startedAt", Instant.now(clock).toString()).put("status", "RUNNING");
        Stage stage = Stage.FETCH;
        try {
            json.write(root.resolve("pipeline-settings.json"), java.util.Map.of("backend", backend.identity(), "generation", options));
            progress(report, reportPath, stage);
            var fetchFailure = new java.util.concurrent.atomic.AtomicReference<Exception>();
            var fetched = new FetchService(source.source(), source.normalizer(), json).fetch(List.of(reference), root, false, fetchFailure::set);
            if (fetched.hasFailures()) throw new IOException("Source fetch failed; inspect fetch-report.json", fetchFailure.get());
            Path normalized = root.resolve(fetched.entries().getFirst().normalizedPath());
            report.put("normalizedPath", root.relativize(normalized).toString());
            Problem problem = json.read(normalized, Problem.class);

            stage = Stage.COMPATIBILITY; progress(report, reportPath, stage);
            RewriteSchema.forProblem(problem);
            exporter.validateSource(problem);
            String requirements = exporter.generationRequirements();
            String prompt = requirements.isBlank() ? instructions : instructions + "\nTarget export requirements:\n" + requirements;

            stage = Stage.GENERATE; progress(report, reportPath, stage);
            var generated = new DraftService(backend, verifier, json, clock).generate(problem, options, prompt, root);
            report.put("draftPath", root.relativize(generated.path()).toString());

            stage = Stage.VERIFY; progress(report, reportPath, stage);
            var draft = json.read(generated.path(), ProblemDraft.class);
            var validation = verifier.verify(draft);
            json.write(root.resolve("validation.json"), validation);
            if (validation.hasFailures()) throw new IOException("Draft failed structural validation; inspect validation.json");
            var checked = new ProblemDraft(draft.schemaVersion(), draft.revisionId(), draft.original(), draft.rewrite(),
                    draft.generation(), validation, "NEEDS_REVIEW");

            stage = Stage.EXPORT; progress(report, reportPath, stage);
            Path exported = exporter.export(checked, root.resolve("export"));
            report.put("exportPath", root.relativize(exported).toString()).put("status", "EXPORTED_NEEDS_REVIEW");
            progress(report, reportPath, stage);
            return new Outcome(generated.path(), exported, reportPath);
        } catch (InterruptedException interrupted) {
            failure(report, reportPath, stage, "INTERRUPTED", "Interrupted; completed artifacts were preserved", interrupted);
            throw interrupted;
        } catch (IOException | RuntimeException invalid) {
            String message = invalid.getMessage() == null ? invalid.getClass().getSimpleName() : invalid.getMessage();
            message = message.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
            if (message.length() > 1500) message = message.substring(0, 1500);
            failure(report, reportPath, stage, "FAILED", message, invalid);
            throw new Failure(stage, reportPath, message, invalid);
        }
    }

    private void progress(ObjectNode report, Path path, Stage stage) throws IOException {
        boolean changed = !stage.name().equals(report.path("stage").asText());
        report.put("stage", stage.name()).put("updatedAt", Instant.now(clock).toString()); json.write(path, report);
        if (changed) observer.accept(stage);
    }
    private void failure(ObjectNode report, Path path, Stage stage, String status, String message, Exception primary) {
        report.put("status", status).put("error", message);
        try { progress(report, path, stage); } catch (IOException writeFailure) { primary.addSuppressed(writeFailure); }
    }
    private static void prepareEmptyDirectory(Path root) throws IOException {
        if (Files.exists(root)) {
            if (!Files.isDirectory(root)) throw new IOException("Pipeline output must be a directory");
            try (var entries = Files.list(root)) {
                if (entries.findAny().isPresent()) throw new IOException("Pipeline output must be empty; choose a new directory: " + root);
            }
        }
        Files.createDirectories(root);
    }

    public record Outcome(Path draft, Path exported, Path report) {}
    public static final class Failure extends IOException {
        private final Stage stage;
        private final Path report;
        public Failure(Stage stage, Path report, String message, Throwable cause) {
            super("Pipeline failed at " + stage + ": " + message + ". Report: " + report, cause);
            this.stage = stage; this.report = report;
        }
        public Stage stage() { return stage; }
        public Path report() { return report; }
    }
}
