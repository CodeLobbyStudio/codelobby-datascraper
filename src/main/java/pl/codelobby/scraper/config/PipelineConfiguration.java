package pl.codelobby.scraper.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import pl.codelobby.scraper.ai.BackendRegistry;
import pl.codelobby.scraper.ai.BackendSettings;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;
import java.util.function.Function;

/** Partial file/CLI overrides. Credentials are deliberately not part of this schema. */
public record PipelineConfiguration(Integer schemaVersion, String backend, String model, String thinkingLevel,
        URI ollamaUrl, String locale, String language, Integer publicTests, Integer hiddenTests,
        Integer maxOutputTokens, Integer requestTimeoutSeconds, Long requestIntervalMs, Integer caseRepairAttempts,
        Integer reviewRepairAttempts) {

    public PipelineConfiguration(Integer schemaVersion, String backend, String model, String thinkingLevel,
            URI ollamaUrl, String locale, String language, Integer publicTests, Integer hiddenTests,
            Integer maxOutputTokens, Integer requestTimeoutSeconds, Long requestIntervalMs, Integer caseRepairAttempts) {
        this(schemaVersion, backend, model, thinkingLevel, ollamaUrl, locale, language, publicTests, hiddenTests,
                maxOutputTokens, requestTimeoutSeconds, requestIntervalMs, caseRepairAttempts, null);
    }

    public PipelineConfiguration(Integer schemaVersion, String backend, String model, String thinkingLevel,
            URI ollamaUrl, String locale, String language, Integer publicTests, Integer hiddenTests,
            Integer maxOutputTokens, Integer requestTimeoutSeconds, Long requestIntervalMs) {
        this(schemaVersion, backend, model, thinkingLevel, ollamaUrl, locale, language, publicTests, hiddenTests,
                maxOutputTokens, requestTimeoutSeconds, requestIntervalMs, null, null);
    }

    public static PipelineConfiguration empty() {
        return new PipelineConfiguration(null, null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Complete, non-secret snapshot used to resume a batch without current CLI/env defaults. */
    public static PipelineConfiguration snapshot(Resolved resolved) {
        var generation = resolved.generation();
        return new PipelineConfiguration(1, resolved.backend(), generation.model(), resolved.backendSettings().thinkingLevel(),
                resolved.backendSettings().ollamaBaseUrl(), generation.locale(), generation.language(), generation.publicTests(),
                generation.hiddenTests(), generation.maxOutputTokens(), Math.toIntExact(resolved.requestTimeout().toSeconds()),
                resolved.requestIntervalMs(), resolved.backendSettings().caseRepairAttempts(), resolved.backendSettings().reviewRepairAttempts());
    }

    public static PipelineConfiguration load(Path explicit, JsonFiles json) throws IOException {
        Path path = explicit == null ? Path.of("scraper-config.json") : explicit;
        if (explicit == null && !Files.exists(path)) return empty();
        if (!Files.isRegularFile(path) || Files.size(path) > 32000)
            throw new IOException("Pipeline configuration must be a regular JSON file of at most 32 KiB: " + path);
        PipelineConfiguration configuration;
        try {
            configuration = json.mapper().readerFor(PipelineConfiguration.class)
                    .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
                    .without(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                    .without(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES).readValue(path.toFile());
        } catch (IOException invalid) {
            throw new IOException("Invalid pipeline configuration (check field names, types and JSON syntax): " + path);
        }
        if (configuration == null || configuration.schemaVersion() != null && configuration.schemaVersion() != 1)
            throw new IllegalArgumentException("Pipeline configuration schemaVersion must be 1");
        return configuration;
    }

    /** Precedence: CLI, supported environment variables, file, built-in defaults. */
    public Resolved resolve(PipelineConfiguration cli, Function<String, String> env, BackendRegistry backends) {
        String chosenBackend = text(cli.backend, env.apply("SCRAPER_AI_BACKEND"), backend, "ollama").toLowerCase(Locale.ROOT);
        var provider = backends.require(chosenBackend);
        String fileBackend = backend == null || backend.isBlank() ? "ollama" : backend.toLowerCase(Locale.ROOT);
        String chosenModel = text(cli.model, env.apply("SCRAPER_AI_MODEL"),
                chosenBackend.equals(fileBackend) ? model : null, provider.defaultModel());
        String thinking = text(cli.thinkingLevel, env.apply("SCRAPER_AI_THINKING_LEVEL"), thinkingLevel, "default").toLowerCase(Locale.ROOT);
        URI origin = URI.create(text(cli.ollamaUrl == null ? null : cli.ollamaUrl.toString(), env.apply("OLLAMA_BASE_URL"),
                ollamaUrl == null ? null : ollamaUrl.toString(), "http://127.0.0.1:11434"));
        int timeout = value(cli.requestTimeoutSeconds, requestTimeoutSeconds, 900);
        long interval = value(cli.requestIntervalMs, requestIntervalMs, 1500L);
        if (timeout < 1 || timeout > 1800) throw new IllegalArgumentException("request-timeout-seconds must be 1..1800");
        if (interval < 500 || interval > 60000) throw new IllegalArgumentException("request-interval-ms must be 500..60000");
        var options = new GenerationOptions(chosenModel, text(cli.locale, null, locale, "pl"),
                text(cli.language, null, language, "JAVA").toUpperCase(Locale.ROOT),
                value(cli.publicTests, publicTests, 3), value(cli.hiddenTests, hiddenTests, 7),
                value(cli.maxOutputTokens, maxOutputTokens, 12000));
        return new Resolved(chosenBackend, new BackendSettings(thinking, origin,
                value(cli.caseRepairAttempts, caseRepairAttempts, 1), value(cli.reviewRepairAttempts, reviewRepairAttempts, 1)),
                options, Duration.ofSeconds(timeout), interval);
    }

    private static String text(String cli, String env, String file, String fallback) {
        for (String candidate : new String[]{cli, env, file}) if (candidate != null && !candidate.isBlank()) return candidate;
        return fallback;
    }
    private static <T> T value(T cli, T file, T fallback) { return cli != null ? cli : file != null ? file : fallback; }

    public record Resolved(String backend, BackendSettings backendSettings, GenerationOptions generation,
                           Duration requestTimeout, long requestIntervalMs) {}
}
