package pl.codelobby.scraper.source.leetcode;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.source.ProblemSource;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class LeetCodeSource implements ProblemSource {
    public static final URI ENDPOINT = URI.create("https://leetcode.com/graphql/");
    private final JsonTransport transport;
    private final JsonFiles json;

    public LeetCodeSource(JsonTransport transport, JsonFiles json) { this.transport = transport; this.json = json; }
    @Override public String provider() { return "leetcode"; }

    @Override public List<String> discover(Selection selection) throws IOException, InterruptedException {
        var result = new ArrayList<String>();
        var seen = new HashSet<String>();
        int skip = 0;
        while (result.size() < selection.limit()) {
            ObjectNode variables = json.mapper().createObjectNode();
            // This scraper generates function tasks; the all-category catalog also includes SQL exercises.
            variables.put("categorySlug", "algorithms").put("limit", 50).put("skip", skip);
            ObjectNode filters = variables.putObject("filters");
            if (!selection.difficulty().isBlank()) filters.put("difficulty", selection.difficulty());
            if (!selection.tag().isBlank()) filters.putArray("tags").add(selection.tag());
            JsonNode page = query("ScraperCatalog", """
                    query ScraperCatalog($categorySlug: String, $limit: Int, $skip: Int, $filters: QuestionListFilterInput) {
                      questionList(categorySlug: $categorySlug, limit: $limit, skip: $skip, filters: $filters) {
                        totalNum data { titleSlug isPaidOnly }
                      }
                    }
                    """, variables).path("data").path("questionList");
            if (!page.path("data").isArray() || !page.path("totalNum").canConvertToInt())
                throw new IOException("Unexpected LeetCode catalog shape");
            JsonNode entries = page.path("data");
            if (entries.isEmpty()) break;
            boolean progress = false;
            for (JsonNode entry : entries) {
                String slug = entry.path("titleSlug").asText("");
                validateSlug(slug);
                boolean fresh = seen.add(slug);
                progress |= fresh;
                if (!entry.path("isPaidOnly").isBoolean()) throw new IOException("Missing access flag in catalog");
                if (fresh && !entry.path("isPaidOnly").asBoolean()) result.add(slug);
                if (result.size() == selection.limit()) break;
            }
            skip += entries.size();
            if (!progress) throw new IOException("LeetCode pagination made no progress");
            if (skip >= page.path("totalNum").asInt()) break;
        }
        return List.copyOf(result);
    }

    @Override public JsonNode fetch(String slug) throws IOException, InterruptedException {
        validateSlug(slug);
        JsonNode response = query("ScraperQuestion", """
                query ScraperQuestion($titleSlug: String!) {
                  question(titleSlug: $titleSlug) {
                    questionId questionFrontendId title titleSlug content difficulty isPaidOnly
                    topicTags { name slug }
                    codeSnippets { lang langSlug code }
                    sampleTestCase exampleTestcases metaData
                  }
                }
                """, json.mapper().createObjectNode().put("titleSlug", slug));
        JsonNode question = response.path("data").path("question");
        if (!question.isObject()) throw new IOException("Question unavailable: " + slug);
        if (!slug.equals(question.path("titleSlug").asText())) throw new IOException("Source slug mismatch");
        if (!question.path("isPaidOnly").isBoolean() || question.path("isPaidOnly").asBoolean())
            throw new IOException("Paid or unknown access question skipped: " + slug);
        return response;
    }

    private JsonNode query(String name, String query, JsonNode variables) throws IOException, InterruptedException {
        ObjectNode body = json.mapper().createObjectNode().put("operationName", name).put("query", query);
        body.set("variables", variables);
        JsonNode response = transport.post(ENDPOINT, Map.of("Referer", "https://leetcode.com/problemset/"), body);
        if (response == null || response.has("errors"))
            throw new IOException("LeetCode GraphQL errors; partial data was not accepted");
        return response;
    }

    public static void validateSlug(String slug) {
        if (slug == null || !slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || slug.length() > 200)
            throw new IllegalArgumentException("Invalid LeetCode slug");
    }
}
