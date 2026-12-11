package pl.codelobby.scraper;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import pl.codelobby.scraper.ai.GenerationInstructions;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.batch.BatchPlan;
import pl.codelobby.scraper.batch.BatchReport;
import pl.codelobby.scraper.batch.BatchService;
import pl.codelobby.scraper.config.PipelineConfiguration;
import pl.codelobby.scraper.http.JdkJsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.Callable;

@Command(name = "batch", mixinStandardHelpOptions = true,
        description = "Discover tasks and run sequentially until the export goal or attempt budget is reached. Resume with --resume DIR.")
public final class BatchCommand implements Callable<Integer> {
    @ParentCommand Main parent;
    @Spec CommandSpec spec;
    @Option(names = "--source", description = "Registered source ID, e.g. leetcode.") String source;
    @Option(names = "--target", description = "Export profile, e.g. codelobby-java-v1.") String target;
    @Option(names = "--count", description = "Desired exports (1..1000); default 50.") Integer count;
    @Option(names = "--max-attempts", description = "Total task attempts, including interrupted/retried tasks; default twice count, at most 1000.") Integer maxAttempts;
    @Option(names = "--difficulty", description = "Optional EASY, MEDIUM or HARD catalog filter.") String difficulty;
    @Option(names = "--tag", description = "Optional source tag slug, e.g. array.") String tag;
    @Option(names = {"--output", "-o"}, description = "New or empty batch directory; otherwise unique under work/batches.") Path output;
    @Option(names = "--resume", description = "Resume an existing batch using its saved configuration; do not combine with other options.") Path resume;
    @Mixin PipelineOptions options = new PipelineOptions();

    @Override public Integer call() throws Exception {
        var json = new JsonFiles();
        BatchPlan saved = null;
        if (resume != null) {
            if (spec.commandLine().getParseResult().matchedOptions().stream().anyMatch(o -> !o.longestName().equals("--resume")))
                throw new IllegalArgumentException("Use --resume DIR alone; the saved plan supplies all settings");
            saved = BatchService.read(resume, json).plan();
        } else if (source == null || target == null) {
            throw new IllegalArgumentException("A new batch requires --source and --target");
        }
        var provider = parent.sources().require(saved == null ? source : saved.source());
        var exporter = parent.exporters().require(saved == null ? target : saved.target());
        var settings = saved == null
                ? PipelineConfiguration.load(options.config, json).resolve(options.overrides(), parent.environment(), parent.backends())
                : saved.configuration().resolve(PipelineConfiguration.empty(), key -> null, parent.backends());
        int goal = count == null ? 50 : count;
        int budget = maxAttempts == null ? Math.min(1000, 2 * Math.min(goal, 1000)) : maxAttempts;
        if (saved == null && (goal < 1 || goal > 1000 || budget < goal || budget > 1000))
            throw new IllegalArgumentException("Require 1 <= count <= max-attempts <= 1000");
        String instructions = saved == null ? GenerationInstructions.load(options.promptFile) : saved.instructions();
        Clock clock = Clock.systemUTC();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            var sourceTransport = new JdkJsonTransport(http, json, Duration.ofSeconds(30), 3, settings.requestIntervalMs());
            var aiTransport = new JdkJsonTransport(http, json, settings.requestTimeout(), 1, 0);
            var adapter = provider.configure(sourceTransport, json, clock);
            var backend = parent.backends().require(settings.backend()).configure(settings.backendSettings(), aiTransport, json, parent.environment());
            BatchPlan plan = saved == null ? new BatchPlan(provider.id(), exporter.profile(), goal, budget,
                    difficulty == null ? "" : difficulty.toUpperCase(Locale.ROOT), tag == null ? "" : tag,
                    PipelineConfiguration.snapshot(settings), backend.identity(), instructions, exporter.generationRequirements()) : saved;
            if (!backend.identity().equals(plan.backend()))
                throw new IOException("Backend identity changed since this batch started; restore its endpoint and sampling settings before resume");
            Path destination = resume == null ? output : resume;
            if (destination == null) {
                Path batches = Path.of("work", "batches"); Files.createDirectories(batches);
                destination = Files.createTempDirectory(batches, provider.id() + "-");
            }
            var console = spec.commandLine().getOut();
            console.println("Batch output: " + destination.toAbsolutePath().normalize()); console.flush();
            var pipeline = new PipelineService(adapter, backend, Main.verifier(json), json, clock,
                    stage -> { console.println("Stage: " + stage); console.flush(); });
            var report = new BatchService(adapter.source(), provider::resolveReference, pipeline, exporter, json, clock, r -> {
                console.printf("Batch: %s; exports=%d/%d; attempts=%d/%d%n", r.status(), r.exportedCount(),
                        r.plan().count(), r.attempts().size(), r.plan().maxAttempts());
                if (!r.attempts().isEmpty()) {
                    var last = r.attempts().getLast();
                    console.printf("Task: %s; result=%s%n", last.reference(), last.result());
                }
                console.flush();
            }).execute(destination, plan, resume != null);
            console.println("Report: " + destination.toAbsolutePath().normalize().resolve(BatchService.REPORT));
            if (!report.message().isEmpty()) console.println(report.message());
            console.println("NEEDS_REVIEW: exported tasks require human review; no database writes or participant execution.");
            return switch (report.status()) {
                case COMPLETED -> 0;
                case BUDGET_EXHAUSTED, SOURCE_EXHAUSTED -> 3;
                default -> 4;
            };
        }
    }
}
