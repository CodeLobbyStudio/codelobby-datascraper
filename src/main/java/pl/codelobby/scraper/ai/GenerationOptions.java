package pl.codelobby.scraper.ai;

public record GenerationOptions(String model, String locale, String language,
                                 int publicTests, int hiddenTests, int maxOutputTokens) {
    public GenerationOptions {
        if (model == null || model.isBlank()) throw new IllegalArgumentException("Specify a model or use the backend default");
        if (locale == null || !locale.matches("[a-z]{2}(?:-[A-Z]{2})?")) throw new IllegalArgumentException("Invalid locale");
        if (!"JAVA".equals(language)) throw new IllegalArgumentException("This version exports JAVA only");
        if (publicTests < 1 || hiddenTests < 0 || publicTests + hiddenTests > 50)
            throw new IllegalArgumentException("Require 1+ public tests and at most 50 tests in total");
        if (maxOutputTokens < 1000 || maxOutputTokens > 32000)
            throw new IllegalArgumentException("max-output-tokens must be 1000..32000");
    }
}
