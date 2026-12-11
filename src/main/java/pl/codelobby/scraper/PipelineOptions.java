package pl.codelobby.scraper;

import picocli.CommandLine.Option;
import pl.codelobby.scraper.config.PipelineConfiguration;
import java.net.URI;
import java.nio.file.Path;

/** Shared CLI options; defaults and precedence live in PipelineConfiguration. */
final class PipelineOptions {
    @Option(names = "--config", description = "Partial JSON configuration; otherwise scraper-config.json if present.") Path config;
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
    @Option(names = "--case-repair-attempts", description = "0 or 1; default 1. Repair invalid typed values, comparisons, duplicate inputs or missing novel examples.") Integer caseRepairs;
    @Option(names = "--review-repair-attempts", description = "0 or 1; default 1. Repair tests from review feedback, then review again.") Integer reviewRepairs;
    @Option(names = "--prompt-file") Path promptFile;

    PipelineConfiguration overrides() {
        return new PipelineConfiguration(null, backend, model, thinking, ollamaUrl, locale, language,
                publicTests, hiddenTests, maxOutputTokens, timeout, interval, caseRepairs, reviewRepairs);
    }
}
