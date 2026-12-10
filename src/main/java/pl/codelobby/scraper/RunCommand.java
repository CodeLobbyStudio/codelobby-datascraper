package pl.codelobby.scraper;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;
import picocli.CommandLine.Model.CommandSpec;
import pl.codelobby.scraper.ai.GenerationInstructions;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.config.PipelineConfiguration;
import pl.codelobby.scraper.http.JdkJsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Callable;

@Command(name = "run", mixinStandardHelpOptions = true,
        description = "Fetch, generate, validate and export one task. Defaults to local Ollama; no database writes.")
public final class RunCommand implements Callable<Integer> {
    @ParentCommand Main parent;
    @Spec CommandSpec spec;
    @Option(names = "--source", required = true, description = "Task URL, or source ID with --slug.") String source;
    @Option(names = "--slug", description = "Task reference when --source is a provider ID.") String slug;
    @Option(names = "--target", required = true) String target;
    @Option(names = "--config", description = "Partial JSON configuration; otherwise scraper-config.json if present.") Path config;
    @Option(names = {"--output", "-o"}, description = "New or empty output directory; otherwise a unique directory under work/runs.") Path output;
    @Option(names = "--backend") String backend;
    @Option(names = "--model") String model;
    @Option(names = "--thinking-level") String thinking;
    @Option(names = "--ollama-url") URI ollamaUrl;
    @Option(names = "--locale") String locale;
    @Option(names = "--language") String language;
    @Option(names = "--public-tests") Integer publicTests;
    @Option(names = "--hidden-tests") Integer hiddenTests;
    @Option(names = "--max-output-tokens") Integer maxOutputTokens;
    @Option(names = "--request-timeout-seconds") Integer timeout;
    @Option(names = "--request-interval-ms") Long interval;
    @Option(names = "--case-repair-attempts", description = "0 or 1; default 1. One extra cases request for duplicate inputs or missing novel examples.") Integer caseRepairs;
    @Option(names = "--review-repair-attempts", description = "0 or 1; default 1. Repair tests from review feedback, then review again.") Integer reviewRepairs;
    @Option(names = "--prompt-file") Path promptFile;

    @Override public Integer call() throws Exception {
        var json = new JsonFiles();
        var selection = parent.sources().resolve(source, slug);
        var exporter = parent.exporters().require(target);
        var overrides = new PipelineConfiguration(null, backend, model, thinking, ollamaUrl, locale, language,
                publicTests, hiddenTests, maxOutputTokens, timeout, interval, caseRepairs, reviewRepairs);
        var settings = PipelineConfiguration.load(config, json).resolve(overrides, parent.environment(), parent.backends());
        String instructions = GenerationInstructions.load(promptFile);
        Clock clock = Clock.systemUTC();
        try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            var sourceTransport = new JdkJsonTransport(http, json, Duration.ofSeconds(30), 3, settings.requestIntervalMs());
            var aiTransport = new JdkJsonTransport(http, json, settings.requestTimeout(), 1, 0);
            var adapter = selection.provider().configure(sourceTransport, json, clock);
            var ai = parent.backends().require(settings.backend()).configure(settings.backendSettings(), aiTransport, json, parent.environment());
            Path destination = output;
            if (destination == null) {
                Path runs = Path.of("work", "runs"); Files.createDirectories(runs);
                destination = Files.createTempDirectory(runs, selection.provider().id() + "-");
            }
            var console = spec.commandLine().getOut();
            console.println("Pipeline output: " + destination.toAbsolutePath().normalize());
            var result = new PipelineService(adapter, ai, Main.verifier(json), json, clock,
                    stage -> { console.println("Stage: " + stage); console.flush(); })
                    .run(selection.reference(), settings.generation(), instructions, exporter, destination);
            console.println("Exported: " + result.exported());
            console.println("Report: " + result.report());
            console.println("NEEDS_REVIEW: AI review is advisory; no independent semantic verification or runner execution was performed.");
        }
        return 0;
    }
}
