package pl.codelobby.scraper.batch;

import pl.codelobby.scraper.ai.BackendIdentity;
import pl.codelobby.scraper.ai.GenerationOptions;
import pl.codelobby.scraper.config.PipelineConfiguration;
import java.util.List;
import java.util.Objects;

/** Immutable job specification. Credentials never belong in the persisted plan. */
public record BatchPlan(String source, String target, int count, int maxAttempts, String difficulty, String tag,
                        PipelineConfiguration configuration, BackendIdentity backend, String instructions,
                        String targetRequirements) {
    public BatchPlan {
        Objects.requireNonNull(source); Objects.requireNonNull(target); Objects.requireNonNull(configuration);
        Objects.requireNonNull(backend); Objects.requireNonNull(instructions); Objects.requireNonNull(targetRequirements);
        if (count < 1 || count > 1000 || maxAttempts < count || maxAttempts > 1000)
            throw new IllegalArgumentException("Require 1 <= count <= max-attempts <= 1000");
        if (!List.of("", "EASY", "MEDIUM", "HARD").contains(difficulty)) throw new IllegalArgumentException("Invalid difficulty");
        if (tag == null || !tag.isEmpty() && !tag.matches("[a-z0-9]+(?:-[a-z0-9]+)*"))
            throw new IllegalArgumentException("Tag must be an empty string or a source tag slug");
    }
    public GenerationOptions generation() {
        return new GenerationOptions(configuration.model(), configuration.locale(), configuration.language(),
                configuration.publicTests(), configuration.hiddenTests(), configuration.maxOutputTokens());
    }
}
