package pl.codelobby.scraper.source;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.source.leetcode.LeetCodeNormalizer;
import pl.codelobby.scraper.source.leetcode.LeetCodeSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class LeetCodeTest {
    private final JsonFiles json = new JsonFiles();
    @Test void preservesSourceAndExtractsSignatureAndConstraints() throws Exception {
        var response = TestFixtures.leetcodeResponse(json);
        var normalizer = new LeetCodeNormalizer(json, Clock.fixed(Instant.parse("2026-01-02T00:00:00Z"), ZoneOffset.UTC));
        var p = normalizer.normalize(response);
        assertEquals("leetcode-123", p.id());
        assertEquals("integer[]", p.contract().parameters().getFirst().type());
        assertEquals("0 <= nums.length <= 100", p.contract().constraintsText());
        assertEquals(response.path("data").path("question").path("content").asText(), p.statementHtml());
        assertEquals("NOT_ESTABLISHED", p.provenance().usageRights());
        assertEquals("2026-01-02T00:00:00Z", p.provenance().fetchedAt());
    }
    @Test void skipsPaidQuestionsAndAdvancesByFetchedCount() throws Exception {
        var skips = new ArrayList<Integer>();
        var source = new LeetCodeSource((uri, headers, body) -> {
            int skip = body.path("variables").path("skip").asInt(); skips.add(skip);
            assertEquals("EASY", body.path("variables").path("filters").path("difficulty").asText());
            return json.tree(skip == 0 ? """
                    {"data":{"questionList":{"totalNum":3,"data":[
                    {"titleSlug":"paid-one","isPaidOnly":true},{"titleSlug":"free-one","isPaidOnly":false}]}}}
                    """ : """
                    {"data":{"questionList":{"totalNum":3,"data":[{"titleSlug":"free-two","isPaidOnly":false}]}}}
                    """);
        }, json);
        assertEquals(java.util.List.of("free-one", "free-two"), source.discover(new ProblemSource.Selection(2, "EASY", "")));
        assertEquals(java.util.List.of(0, 2), skips);
    }
    @Test void rejectsGraphqlErrorsEvenWhenPartialDataExists() {
        var source = new LeetCodeSource((uri, headers, body) -> json.tree("{\"errors\":[],\"data\":{\"question\":{}}}"), json);
        assertThrows(IOException.class, () -> source.fetch("synthetic-sum"));
    }
    @Test void rejectsPaidDetailsAndUnsafeSlugsBeforeRequest() throws Exception {
        ObjectNode response = (ObjectNode) TestFixtures.leetcodeResponse(json);
        ((ObjectNode) response.path("data").path("question")).put("isPaidOnly", true);
        var calls = new AtomicInteger();
        var source = new LeetCodeSource((uri, headers, body) -> { calls.incrementAndGet(); return response; }, json);
        assertThrows(IllegalArgumentException.class, () -> source.fetch("../../secret"));
        assertEquals(0, calls.get());
        assertThrows(IOException.class, () -> source.fetch("synthetic-sum"));
    }
    @Test void rejectsRepeatingCatalogPages() {
        var source = new LeetCodeSource((uri, headers, body) -> json.tree("""
                {"data":{"questionList":{"totalNum":100,"data":[{"titleSlug":"same","isPaidOnly":false}]}}}
                """), json);
        assertThrows(IOException.class, () -> source.discover(new ProblemSource.Selection(3, "", "")));
    }
    @Test void retainsUnsupportedDesignTaskWithoutInventingSignature() throws Exception {
        ObjectNode response = (ObjectNode) TestFixtures.leetcodeResponse(json);
        ((ObjectNode) response.path("data").path("question")).put("metaData", "{\"manual\":true}");
        var p = new LeetCodeNormalizer(json, Clock.systemUTC()).normalize(response);
        assertEquals("UNSUPPORTED", p.contract().kind());
        assertTrue(p.contract().parameters().isEmpty());
    }
}
