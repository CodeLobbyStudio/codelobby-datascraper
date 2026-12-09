package pl.codelobby.scraper;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import pl.codelobby.scraper.ai.BackendRegistry;
import pl.codelobby.scraper.ai.BackendSettings;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.ai.gemini.GeminiClient;
import pl.codelobby.scraper.ai.gemini.GeminiConnectionCheck;
import pl.codelobby.scraper.app.DraftService;
import pl.codelobby.scraper.app.FetchService;
import pl.codelobby.scraper.export.CodeLobbyJavaExporter;
import pl.codelobby.scraper.export.ProblemExporter;
import pl.codelobby.scraper.export.UniversalJsonExporter;
import pl.codelobby.scraper.http.JdkJsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.source.ProblemSource;
import pl.codelobby.scraper.source.leetcode.LeetCodeNormalizer;
import pl.codelobby.scraper.source.leetcode.LeetCodeSource;
import pl.codelobby.scraper.validation.BasicProblemVerifier;
import pl.codelobby.scraper.validation.CompositeProblemVerifier;
import pl.codelobby.scraper.validation.ProblemVerifier;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.net.http.HttpClient;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.function.Function;

/** Composition root: concrete adapters are selected here, not inside application services. */
@Command(name = "codelobby-scraper", mixinStandardHelpOptions = true, version = "0.2.0",
        description = "LeetCode snapshots, AI-assisted drafts and local CodeLobby exports.",
        subcommands = {Main.Fetch.class, Main.Generate.class, Main.Verify.class, Main.Export.class, Main.Backends.class, Main.CheckGemini.class})
public final class Main implements Runnable {
    private final BackendRegistry backends;
    private final Function<String, String> environment;

    public Main() { this(BackendRegistry.discover(), System::getenv); }
    public Main(BackendRegistry backends, Function<String, String> environment) {
        this.backends = backends; this.environment = environment;
    }
    @Override public void run() { new CommandLine(this).usage(System.out); }

    public static void main(String[] args) { System.exit(commandLine().execute(args)); }
    public static CommandLine commandLine() {
        return commandLine(BackendRegistry.discover(), System::getenv);
    }
    public static CommandLine commandLine(BackendRegistry backends, Function<String, String> environment) {
        CommandLine cli = new CommandLine(new Main(backends, environment));
        cli.setCaseInsensitiveEnumValuesAllowed(true);
        cli.setExecutionExceptionHandler((error, command, parseResult) -> {
            if (error instanceof InterruptedException) {
                Thread.currentThread().interrupt(); command.getErr().println("Interrupted; completed artifacts were preserved."); return 130;
            }
            command.getErr().println("Error: " + error.getMessage());
            return 1;
        });
        return cli;
    }

    private static String configured(String argument, Function<String, String> environment, String variable, String fallback) {
        if (argument != null && !argument.isBlank()) return argument;
        String value = environment.apply(variable);
        return value == null || value.isBlank() ? fallback : value;
    }

    @Command(name = "backends", mixinStandardHelpOptions = true, description = "List registered AI backends and their default models without network access.")
    public static final class Backends implements Callable<Integer> {
        @ParentCommand Main parent;
        @Override public Integer call() {
            parent.backends.providers().forEach(provider -> System.out.println(provider.id() + "\t" + provider.defaultModel()));
            return 0;
        }
    }

    private static ProblemVerifier verifier(JsonFiles json) {
        return new CompositeProblemVerifier(List.of(new BasicProblemVerifier(json)));
    }

    @Command(name = "check-gemini", mixinStandardHelpOptions = true,
            description = "Send one small Gemini request to diagnose access; no task files are read or written.")
    public static final class CheckGemini implements Callable<Integer> {
        @ParentCommand Main parent;
        @Option(names = "--model", description = "Model ID; SCRAPER_AI_MODEL or the Gemini default.") String model;
        @Option(names = "--api-version", defaultValue = "v1beta", description = "v1beta (same as generate) or v1, for an explicit comparison.") String apiVersion;
        @Option(names = "--structured", description = "Also request and validate a small JSON Schema response.") boolean structured;
        @Option(names = "--request-timeout-seconds", defaultValue = "120") int timeoutSeconds;

        @Override public Integer call() throws Exception {
            String selectedModel = configured(model, parent.environment, "SCRAPER_AI_MODEL", parent.backends.require("gemini").defaultModel());
            URI endpoint = GeminiClient.endpoint(apiVersion);
            if (timeoutSeconds < 1 || timeoutSeconds > 1800) throw new IllegalArgumentException("request-timeout-seconds must be 1..1800");
            var json = new JsonFiles();
            System.out.println("Checking Gemini: model=" + selectedModel + ", api=" + apiVersion
                    + ", format=" + (structured ? "json-schema" : "text") + "; one API request.");
            try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER).build()) {
                var transport = new JdkJsonTransport(http, json, Duration.ofSeconds(timeoutSeconds), 1, 0);
                var client = new GeminiClient(transport, parent.environment.apply("GEMINI_API_KEY"), endpoint);
                new GeminiConnectionCheck(client, json).check(selectedModel, structured);
            }
            System.out.println("Gemini connection check PASSED. This does not validate full task generation.");
            return 0;
        }
    }

    @Command(name = "fetch", mixinStandardHelpOptions = true,
            description = "Fetch free LeetCode questions, preserving raw responses and normalized JSON.")
    public static final class Fetch implements Callable<Integer> {
        @Option(names = "--source", defaultValue = "leetcode") String source;
        @Option(names = "--slug", split = ",", description = "Explicit slugs; may be repeated or comma-separated.") List<String> slugs;
        @Option(names = "--limit", defaultValue = "10", description = "Number of free catalog questions (1..1000).") int limit;
        @Option(names = "--difficulty", defaultValue = "", description = "EASY, MEDIUM or HARD.") String difficulty;
        @Option(names = "--tag", defaultValue = "") String tag;
        @Option(names = {"--output", "-o"}, defaultValue = "work") Path output;
        @Option(names = "--refresh", description = "Refetch raw snapshots; existing drafts are preserved.") boolean refresh;
        @Option(names = "--request-interval-ms", defaultValue = "1500") long interval;
        @Override public Integer call() throws Exception {
            if (!"leetcode".equals(source)) throw new IllegalArgumentException("Available source: leetcode");
            if (interval < 500 || interval > 60000) throw new IllegalArgumentException("request-interval-ms must be 500..60000");
            difficulty = difficulty.toUpperCase(Locale.ROOT);
            if (!List.of("", "EASY", "MEDIUM", "HARD").contains(difficulty)) throw new IllegalArgumentException("Invalid difficulty");
            var selection = new ProblemSource.Selection(limit, difficulty, tag);
            var json = new JsonFiles();
            System.err.println("LeetCode terms restrict scraping and reuse. Establish permission for your use; exports retain provenance.");
            try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER).build()) {
                var transport = new JdkJsonTransport(http, json, Duration.ofSeconds(30), 3, interval);
                var adapter = new LeetCodeSource(transport, json);
                List<String> chosen = slugs == null || slugs.isEmpty() ? adapter.discover(selection) : slugs;
                chosen.forEach(LeetCodeSource::validateSlug);
                var service = new FetchService(adapter, new LeetCodeNormalizer(json, Clock.systemUTC()), json);
                var report = service.fetch(chosen, output, refresh);
                System.out.println("Processed " + report.entries().size() + " questions. Report: " + output.resolve("fetch-report.json"));
                return report.hasFailures() ? 1 : 0;
            }
        }
    }

    @Command(name = "generate", mixinStandardHelpOptions = true,
            description = "Rewrite a snapshot and propose tests using a selected AI backend (default: Gemini Hydrogen).")
    public static final class Generate implements Callable<Integer> {
        @ParentCommand Main parent;
        @Option(names = {"--input", "-i"}, required = true) Path input;
        @Option(names = {"--output", "-o"}, defaultValue = "work") Path output;
        @Option(names = "--backend", description = "Backend ID; SCRAPER_AI_BACKEND or gemini by default. See backends.") String backend;
        @Option(names = "--model", description = "Model ID; SCRAPER_AI_MODEL or the backend's default model.") String model;
        @Option(names = "--thinking-level", description = "Gemini: low, medium, high, xhigh; default uses high. Ollama: default only.") String thinkingLevel;
        @Option(names = "--ollama-url", description = "Ollama origin; OLLAMA_BASE_URL or http://localhost:11434.") URI ollamaUrl;
        @Option(names = "--request-timeout-seconds", defaultValue = "180", description = "Full response deadline (1..1800 seconds).") int timeoutSeconds;
        @Option(names = "--locale", defaultValue = "pl") String locale;
        @Option(names = "--language", defaultValue = "JAVA") String language;
        @Option(names = "--public-tests", defaultValue = "3") int publicTests;
        @Option(names = "--hidden-tests", defaultValue = "7") int hiddenTests;
        @Option(names = "--max-output-tokens", defaultValue = "16000", description = "Output budget including reasoning tokens, depending on backend.") int maxOutputTokens;
        @Option(names = "--prompt-file", description = "Additional editorial requirements; the fixed preservation prompt is retained.") Path promptFile;

        @Override public Integer call() throws Exception {
            String selected = configured(backend, parent.environment, "SCRAPER_AI_BACKEND", "gemini").toLowerCase(Locale.ROOT);
            var provider = parent.backends.require(selected);
            String selectedModel = configured(model, parent.environment, "SCRAPER_AI_MODEL", provider.defaultModel());
            String thinking = configured(thinkingLevel, parent.environment, "SCRAPER_AI_THINKING_LEVEL", "default").toLowerCase(Locale.ROOT);
            URI origin = ollamaUrl == null ? URI.create(configured(null, parent.environment, "OLLAMA_BASE_URL", "http://localhost:11434")) : ollamaUrl;
            if (timeoutSeconds < 1 || timeoutSeconds > 1800) throw new IllegalArgumentException("request-timeout-seconds must be 1..1800");
            var settings = new BackendSettings(thinking, origin);
            var options = new GenerationOptions(selectedModel, locale, language.toUpperCase(Locale.ROOT), publicTests, hiddenTests, maxOutputTokens);
            var json = new JsonFiles();
            Problem problem = json.read(input, Problem.class);
            String prompt;
            try (var stream = Main.class.getResourceAsStream("/prompts/" + DraftService.PROMPT_VERSION + ".txt")) {
                if (stream == null) throw new IOException("Bundled prompt missing");
                prompt = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (promptFile != null) {
                if (Files.size(promptFile) > 32000) throw new IllegalArgumentException("Additional prompt exceeds 32 KiB");
                prompt += "\nAdditional editorial requirements (preserve all rules above):\n" + Files.readString(promptFile);
            }
            // Validate supported types before contacting any backend.
            pl.codelobby.scraper.ai.RewriteSchema.forProblem(problem);
            try (HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                    .followRedirects(HttpClient.Redirect.NEVER).build()) {
                // One selected backend and one attempt: no automatic paid or cross-provider fallback.
                var transport = new JdkJsonTransport(http, json, Duration.ofSeconds(timeoutSeconds), 1, 0);
                var configuredBackend = provider.configure(settings, transport, json, parent.environment);
                var result = new DraftService(configuredBackend, verifier(json), json, Clock.systemUTC()).generate(problem, options, prompt, output);
                System.out.println((result.cached() ? "Reused: " : "Generated: ") + result.path());
                System.out.println("NEEDS_REVIEW: AI review is advisory; semantics, constraints and expected results were not independently verified.");
                return 0;
            }
        }
    }

    @Command(name = "verify", mixinStandardHelpOptions = true,
            description = "Run structural/type checks on a draft. Semantic and execution checks are NOT_RUN.")
    public static final class Verify implements Callable<Integer> {
        @Option(names = {"--input", "-i"}, required = true) Path input;
        @Option(names = {"--output", "-o"}, description = "Optional path for the validation report.") Path output;
        @Override public Integer call() throws Exception {
            var json = new JsonFiles();
            var report = verifier(json).verify(json.read(input, ProblemDraft.class));
            if (output != null) json.write(output, report);
            System.out.println(json.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(report));
            return report.hasFailures() ? 1 : 0;
        }
    }

    @Command(name = "export", mixinStandardHelpOptions = true,
            description = "Export a local draft; no database writes or backend requests are performed.")
    public static final class Export implements Callable<Integer> {
        @Option(names = {"--input", "-i"}, required = true) Path input;
        @Option(names = {"--output", "-o"}, defaultValue = "export") Path output;
        @Option(names = "--target", defaultValue = "universal-v1") String target;
        @Override public Integer call() throws Exception {
            var json = new JsonFiles();
            var draft = json.read(input, ProblemDraft.class);
            var report = verifier(json).verify(draft); // Never trust a stale/manually edited PASSED report.
            if (report.hasFailures()) throw new IllegalArgumentException("Draft failed structural validation; run verify");
            var checked = new ProblemDraft(draft.schemaVersion(), draft.revisionId(), draft.original(), draft.rewrite(),
                    draft.generation(), report, "NEEDS_REVIEW");
            Map<String, ProblemExporter> exporters = Map.of("universal-v1", new UniversalJsonExporter(json),
                    "codelobby-java-v1", new CodeLobbyJavaExporter(json));
            var exporter = exporters.get(target);
            if (exporter == null) throw new IllegalArgumentException("Targets: " + String.join(", ", exporters.keySet()));
            System.out.println("Exported draft: " + exporter.export(checked, output));
            System.out.println("NEEDS_REVIEW. Review manifest/provenance before importing into CodeLobby.");
            return 0;
        }
    }
}
