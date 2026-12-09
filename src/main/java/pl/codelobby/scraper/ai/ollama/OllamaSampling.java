package pl.codelobby.scraper.ai.ollama;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.function.Function;

/** Explicit Qwen3 thinking defaults; persisted in the public backend/cache configuration. */
public record OllamaSampling(double temperature, double topP, int topK, double minP, int seed) {
    public OllamaSampling {
        if (!Double.isFinite(temperature) || temperature < 0 || temperature > 2
                || !Double.isFinite(topP) || topP <= 0 || topP > 1 || topK < 1 || topK > 1000
                || !Double.isFinite(minP) || minP < 0 || minP > 1 || seed < 0)
            throw new IllegalArgumentException("Invalid Ollama sampling settings");
    }
    public static OllamaSampling defaults() { return new OllamaSampling(0.6, 0.95, 20, 0, 42); }
    public static OllamaSampling from(Function<String, String> environment) {
        try {
            return new OllamaSampling(Double.parseDouble(value(environment, "TEMPERATURE", "0.6")),
                    Double.parseDouble(value(environment, "TOP_P", "0.95")), Integer.parseInt(value(environment, "TOP_K", "20")),
                    Double.parseDouble(value(environment, "MIN_P", "0")), Integer.parseInt(value(environment, "SEED", "42")));
        } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Ollama sampling environment variables must be numeric"); }
    }
    private static String value(Function<String, String> environment, String name, String fallback) {
        String value = environment.apply("SCRAPER_OLLAMA_" + name); return value == null || value.isBlank() ? fallback : value;
    }
    public void apply(ObjectNode options) {
        options.put("temperature", temperature).put("top_p", topP).put("top_k", topK).put("min_p", minP).put("seed", seed);
    }
    public Map<String, String> identity() {
        return Map.of("temperature", Double.toString(temperature), "topP", Double.toString(topP),
                "topK", Integer.toString(topK), "minP", Double.toString(minP), "seed", Integer.toString(seed));
    }
}
