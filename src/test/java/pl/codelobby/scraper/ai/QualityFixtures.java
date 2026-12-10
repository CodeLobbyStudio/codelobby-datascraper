package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;

/** Synthetic staged replies; no source material from LeetCode or live AI responses. */
public final class QualityFixtures {
    private QualityFixtures() {}
    public static ObjectNode reply(String stage, JsonFiles json) throws IOException {
        return (ObjectNode) switch (stage) {
            case "editorial" -> json.tree("{\"title\":\"Sum\",\"statement\":\"Return the sum of nums.\"}");
            case "coverage" -> json.tree("""
                    {"goals":[{"id":"empty","rule":"Empty input","rationale":"Zero identity"},
                    {"id":"normal","rule":"Nonempty input","rationale":"Accumulate elements"}]}
                    """);
            case "cases" -> json.tree("""
                    {"examples":[{"arguments":{"nums":[2,3]},"expected":5,"explanation":"Sum."}],
                    "tests":{"test001":{"arguments":{"nums":[]},"expected":0,
                    "comparison":"EXACT","purpose":"Empty"},
                    "test002":{"arguments":{"nums":[1]},"expected":1,
                    "comparison":"EXACT","purpose":"Nonempty"}}}
                    """);
            case "test-repair" -> json.mapper().createObjectNode().set("tests", reply("cases", json).path("tests").deepCopy());
            case "review" -> {
                var review = json.mapper().createObjectNode(); var checks = review.putObject("checks");
                QualitySchemas.REVIEW_CHECKS.forEach(c -> checks.put(c, "PASS")); review.putArray("issues"); yield review;
            }
            default -> throw new IllegalArgumentException("Unknown stage");
        };
    }
}
