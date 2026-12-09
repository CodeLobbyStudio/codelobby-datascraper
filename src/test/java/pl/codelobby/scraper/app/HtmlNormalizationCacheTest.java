package pl.codelobby.scraper.app;

import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.source.ProblemSource;
import pl.codelobby.scraper.source.leetcode.LeetCodeNormalizer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class HtmlNormalizationCacheTest {
    @TempDir Path root;
    @Test void repairsOldProjectionFromRawCacheWithoutChangingHistoricalDrafts() throws Exception {
        var json = new JsonFiles();
        var raw = (ObjectNode) TestFixtures.leetcodeResponse(json);
        ((ObjectNode) raw.path("data").path("question")).put("content",
                "<p>Constraints:</p><ul><li>n &lt;= 10<sup>4</sup></li></ul>");
        var calls = new AtomicInteger();
        ProblemSource source = new ProblemSource() {
            public String provider() { return "leetcode"; }
            public List<String> discover(Selection selection) { return List.of(); }
            public com.fasterxml.jackson.databind.JsonNode fetch(String slug) { calls.incrementAndGet(); return raw; }
        };
        Clock clock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        var service = new FetchService(source, new LeetCodeNormalizer(json, clock), json);
        assertFalse(service.fetch(List.of("synthetic-sum"), root, false).hasFailures());
        Path normalized = root.resolve("normalized/leetcode-123.json");
        ObjectNode old = (ObjectNode) json.mapper().readTree(normalized.toFile());
        old.put("statementText", "n <= 104");
        ((ObjectNode) old.path("contract")).put("constraintsText", "n <= 104");
        json.write(normalized, old);
        String oldHash = json.hash(json.read(normalized, Problem.class));
        Path historical = root.resolve("drafts/old.json"); json.write(historical, old);
        byte[] before = Files.readAllBytes(historical);
        var report = service.fetch(List.of("synthetic-sum"), root, false);
        var repaired = json.read(normalized, Problem.class);
        assertTrue(report.entries().getFirst().cached());
        assertEquals(1, calls.get());
        assertEquals("n <= 10^(4)", repaired.contract().constraintsText());
        assertEquals("2026-01-01T00:00:00Z", repaired.provenance().fetchedAt());
        assertNotEquals(oldHash, json.hash(repaired));
        assertArrayEquals(before, Files.readAllBytes(historical));
    }
}
