package pl.codelobby.scraper.batch;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.export.ProblemExporter;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.source.ProblemSource;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import static pl.codelobby.scraper.batch.BatchReport.Result;
import static pl.codelobby.scraper.batch.BatchReport.Status;

/** Sequential coordinator. Every candidate uses the existing single-task application service. */
public final class BatchService {
    public static final String REPORT = "batch-report.json";
    private final ProblemSource source;
    private final UnaryOperator<String> canonicalReference;
    private final PipelineService pipeline;
    private final ProblemExporter exporter;
    private final JsonFiles json;
    private final Clock clock;
    private final Consumer<BatchReport> observer;

    public BatchService(ProblemSource source, UnaryOperator<String> canonicalReference, PipelineService pipeline,
                        ProblemExporter exporter, JsonFiles json, Clock clock, Consumer<BatchReport> observer) {
        this.source = source; this.canonicalReference = canonicalReference; this.pipeline = pipeline;
        this.exporter = exporter; this.json = json; this.clock = clock; this.observer = observer;
    }

    public static BatchReport read(Path root, JsonFiles json) throws IOException {
        var report = json.read(root.resolve(REPORT), BatchReport.class);
        if (!"1.0".equals(report.schemaVersion()) || !json.hash(report.plan()).equals(report.planSha256()))
            throw new IOException("Unsupported or modified batch plan");
        return report;
    }

    public BatchReport execute(Path destination, BatchPlan plan, boolean resume) throws IOException, InterruptedException {
        Path root = destination.toAbsolutePath().normalize();
        Files.createDirectories(root);
        // The lock file is retained; OS locks are released even if the process is killed.
        try (var channel = FileChannel.open(root.resolve(".batch.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
            java.nio.channels.FileLock lock;
            try { lock = channel.tryLock(); }
            catch (OverlappingFileLockException busy) { throw new IOException("Batch directory is already in use"); }
            if (lock == null) throw new IOException("Batch directory is already in use");
            try (lock) { return locked(root, plan, resume); }
        }
    }

    private BatchReport locked(Path root, BatchPlan plan, boolean resume) throws IOException, InterruptedException {
        if (!plan.source().equals(source.provider()) || !plan.target().equals(exporter.profile())
                || !plan.targetRequirements().equals(exporter.generationRequirements()))
            throw new IOException("Batch adapters or export requirements do not match the saved plan");
        BatchReport report;
        if (resume) {
            report = read(root, json);
            if (!json.hash(plan).equals(report.planSha256())) throw new IOException("Resume settings differ from the saved plan");
            validateCheckpoint(root, report);
        } else {
            try (var files = Files.list(root)) {
                if (files.anyMatch(p -> !p.getFileName().toString().equals(".batch.lock")))
                    throw new IOException("Batch output must be new or empty; use --resume for an existing batch");
            }
            report = new BatchReport("1.0", plan, json.hash(plan), Status.DISCOVERING, false, List.of(), List.of(), now(), now(), "");
            save(root, report);
        }
        try {
            if (!report.discovered()) {
                List<String> candidates;
                try {
                    var unique = new LinkedHashSet<String>();
                    for (String reference : source.discover(new ProblemSource.Selection(plan.maxAttempts(), plan.difficulty(), plan.tag()))) {
                        unique.add(JsonFiles.safeId(canonicalReference.apply(reference)));
                        if (unique.size() == plan.maxAttempts()) break;
                    }
                    candidates = List.copyOf(unique);
                } catch (IOException unavailable) {
                    report = update(report, Status.PAUSED, false, List.of(), report.attempts(),
                            "Discovery failed; check source availability and resume this batch");
                    save(root, report); return report;
                }
                report = update(report, Status.RUNNING, true, candidates, report.attempts(), "");
                save(root, report);
            }
            report = recoverRunningAttempt(root, report);
            while (true) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                Status finished = report.exportedCount() >= plan.count() ? Status.COMPLETED
                        : report.attempts().size() >= plan.maxAttempts() ? Status.BUDGET_EXHAUSTED : null;
                String next = nextReference(report);
                if (finished == null && next == null) finished = Status.SOURCE_EXHAUSTED;
                if (finished != null) {
                    report = update(report, finished, true, report.candidates(), report.attempts(), "");
                    save(root, report); return report;
                }
                int number = report.attempts().size() + 1;
                var attempt = new BatchReport.Attempt(number, next, Result.RUNNING, "", directory(number), "", "", "");
                var attempts = new ArrayList<>(report.attempts()); attempts.add(attempt);
                report = update(report, Status.RUNNING, true, report.candidates(), attempts, "");
                save(root, report); // Persist the attempt BEFORE any source/AI request.
                try {
                    var outcome = pipeline.run(next, plan.generation(), plan.instructions(), exporter, root.resolve(attempt.directory()));
                    String exported = relativeExport(root, attempt, outcome.exported());
                    attempt = new BatchReport.Attempt(number, next, Result.EXPORTED_NEEDS_REVIEW, "EXPORT", attempt.directory(),
                            exported, ExportFingerprint.calculate(outcome.exported(), json), "");
                    report = replaceLast(report, attempt, Status.RUNNING, "");
                } catch (PipelineService.Failure failure) {
                    Result result = BatchFailurePolicy.classify(failure);
                    attempt = new BatchReport.Attempt(number, next, result, failure.stage().name(), attempt.directory(), "", "", safe(failure.getMessage()));
                    report = replaceLast(report, attempt, result == Result.PAUSED ? Status.PAUSED : Status.RUNNING,
                            result == Result.PAUSED ? "Service or export failure; inspect the task audit and resume when available" : "");
                }
                if (report.status() == Status.PAUSED && report.attempts().size() == plan.maxAttempts())
                    report = update(report, Status.BUDGET_EXHAUSTED, true, report.candidates(), report.attempts(),
                            "The last allowed attempt failed; no attempt budget remains");
                save(root, report);
                if (report.status() == Status.PAUSED || report.status() == Status.BUDGET_EXHAUSTED) return report;
            }
        } catch (InterruptedException interrupted) {
            if (!report.attempts().isEmpty() && report.attempts().getLast().result() == Result.RUNNING) {
                var last = report.attempts().getLast();
                report = replaceLast(report, new BatchReport.Attempt(last.number(), last.reference(), Result.INTERRUPTED,
                        last.stage(), last.directory(), "", "", "Interrupted; preserved for inspection"), Status.INTERRUPTED, "Interrupted");
            } else report = update(report, Status.INTERRUPTED, report.discovered(), report.candidates(), report.attempts(), "Interrupted");
            try { save(root, report); } catch (IOException writeFailure) { interrupted.addSuppressed(writeFailure); }
            throw interrupted;
        }
    }

    private BatchReport recoverRunningAttempt(Path root, BatchReport report) throws IOException {
        if (report.attempts().isEmpty() || report.attempts().getLast().result() != Result.RUNNING) return report;
        var last = report.attempts().getLast();
        Path taskReport = root.resolve(last.directory()).resolve("pipeline-report.json");
        JsonNode task = Files.isRegularFile(taskReport) ? json.read(taskReport, JsonNode.class) : json.mapper().createObjectNode();
        BatchReport.Attempt recovered;
        if ("EXPORTED_NEEDS_REVIEW".equals(task.path("status").asText())) {
            if (!last.reference().equals(task.path("reference").asText()) || !report.plan().source().equals(task.path("source").asText())
                    || !report.plan().target().equals(task.path("target").asText())) throw new IOException("Recovered pipeline report does not match the batch");
            String exported = relativeExport(root, last, root.resolve(last.directory()).resolve(task.path("exportPath").asText()));
            recovered = new BatchReport.Attempt(last.number(), last.reference(), Result.EXPORTED_NEEDS_REVIEW, "EXPORT", last.directory(),
                    exported, ExportFingerprint.calculate(root.resolve(exported), json), "");
        } else {
            recovered = new BatchReport.Attempt(last.number(), last.reference(), Result.INTERRUPTED, task.path("stage").asText(),
                    last.directory(), "", "", "Previous process ended without a completed export; a new attempt will use a new directory");
        }
        report = replaceLast(report, recovered, Status.RUNNING, ""); save(root, report); return report;
    }

    private void validateCheckpoint(Path root, BatchReport report) throws IOException {
        if (report.candidates().size() > report.plan().maxAttempts() || new HashSet<>(report.candidates()).size() != report.candidates().size()
                || report.attempts().size() > report.plan().maxAttempts() || !report.discovered() && !report.attempts().isEmpty())
            throw new IOException("Invalid batch queue or attempt budget");
        for (String reference : report.candidates())
            if (!reference.equals(JsonFiles.safeId(canonicalReference.apply(reference)))) throw new IOException("Non-canonical batch reference");
        var terminal = new HashSet<String>();
        for (int i = 0; i < report.attempts().size(); i++) {
            var a = report.attempts().get(i);
            if (a.number() != i + 1 || !a.directory().equals(directory(i + 1)) || !report.candidates().contains(a.reference())
                    || a.result() == Result.RUNNING && i != report.attempts().size() - 1 || terminal.contains(a.reference()))
                throw new IOException("Invalid batch attempt history");
            if (isTerminal(a.result())) terminal.add(a.reference());
            if (a.result() == Result.EXPORTED_NEEDS_REVIEW) {
                relativeExport(root, a, root.resolve(a.exportPath()));
                if (!a.exportSha256().equals(ExportFingerprint.calculate(root.resolve(a.exportPath()), json)))
                    throw new IOException("Completed export changed; restore it before resuming: " + a.exportPath());
            }
        }
    }
    private static boolean isTerminal(Result result) {
        return result == Result.EXPORTED_NEEDS_REVIEW || result == Result.SKIPPED || result == Result.FAILED;
    }
    private static String nextReference(BatchReport report) {
        var terminal = new HashSet<String>();
        report.attempts().stream().filter(a -> isTerminal(a.result())).forEach(a -> terminal.add(a.reference()));
        return report.candidates().stream().filter(r -> !terminal.contains(r)).findFirst().orElse(null);
    }
    private static String directory(int number) { return "tasks/attempt-" + String.format(Locale.ROOT, "%04d", number); }
    private static String relativeExport(Path root, BatchReport.Attempt attempt, Path exported) throws IOException {
        Path normalized = exported.toAbsolutePath().normalize();
        Path expected = root.resolve(attempt.directory()).resolve("export");
        if (!normalized.startsWith(expected) || normalized.equals(expected)) throw new IOException("Invalid export path in batch checkpoint");
        Path realRoot = root.toRealPath();
        if (!normalized.toRealPath().startsWith(realRoot.resolve(attempt.directory()).resolve("export")))
            throw new IOException("Export resolves outside its task directory");
        return root.relativize(normalized).toString();
    }
    private BatchReport replaceLast(BatchReport report, BatchReport.Attempt attempt, Status status, String message) {
        var attempts = new ArrayList<>(report.attempts()); attempts.set(attempts.size() - 1, attempt);
        return update(report, status, report.discovered(), report.candidates(), attempts, message);
    }
    private BatchReport update(BatchReport report, Status status, boolean discovered, List<String> candidates,
                               List<BatchReport.Attempt> attempts, String message) {
        return new BatchReport(report.schemaVersion(), report.plan(), report.planSha256(), status, discovered, candidates,
                attempts, report.createdAt(), now(), message);
    }
    private String now() { return Instant.now(clock).toString(); }
    private void save(Path root, BatchReport report) throws IOException { json.write(root.resolve(REPORT), report); observer.accept(report); }
    private static String safe(String value) {
        String text = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ");
        return text.substring(0, Math.min(1500, text.length()));
    }
}
