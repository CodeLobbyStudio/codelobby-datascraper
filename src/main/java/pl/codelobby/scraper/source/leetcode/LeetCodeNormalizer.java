package pl.codelobby.scraper.source.leetcode;

import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.source.ProblemNormalizer;
import pl.codelobby.scraper.source.HtmlText;
import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;

public final class LeetCodeNormalizer implements ProblemNormalizer {
    private final JsonFiles json;
    private final Clock clock;
    public LeetCodeNormalizer(JsonFiles json, Clock clock) { this.json = json; this.clock = clock; }

    @Override public Problem normalize(JsonNode response) throws IOException {
        JsonNode q = response.path("data").path("question");
        String id = required(q, "questionId"), slug = required(q, "titleSlug");
        LeetCodeSource.validateSlug(slug);
        String html = required(q, "content");
        String metadata = q.path("metaData").asText("");
        JsonNode meta;
        try { meta = metadata.isBlank() ? json.mapper().createObjectNode() : json.tree(metadata); }
        catch (IOException invalid) { throw new IOException("Invalid LeetCode metaData"); }
        if (meta == null || !meta.isObject()) throw new IOException("Expected object in LeetCode metaData");
        var parameters = new ArrayList<Problem.Parameter>();
        if (meta.path("params").isArray()) {
            for (JsonNode p : meta.path("params"))
                parameters.add(new Problem.Parameter(required(p, "name"), required(p, "type")));
        }
        String method = meta.path("name").asText("");
        String returnType = meta.path("return").path("type").asText("");
        String kind = !method.isBlank() && !returnType.isBlank() && !meta.path("manual").asBoolean()
                ? "METHOD" : "UNSUPPORTED";
        var snippets = new LinkedHashMap<String, String>();
        for (JsonNode snippet : q.path("codeSnippets")) {
            if (snippet.path("langSlug").isTextual() && snippet.path("code").isTextual())
                snippets.put(snippet.path("langSlug").asText(), snippet.path("code").asText());
        }
        var tags = new ArrayList<String>();
        for (JsonNode tag : q.path("topicTags")) if (tag.path("slug").isTextual()) tags.add(tag.path("slug").asText());
        var contract = new Problem.Contract(kind, method, parameters, returnType, constraints(html), metadata);
        return new Problem(Problem.SCHEMA_VERSION, JsonFiles.safeId("leetcode-" + id),
                new Problem.Provenance("leetcode", id, q.path("questionFrontendId").asText(""), slug,
                        "https://leetcode.com/problems/" + slug + "/", Instant.now(clock).toString(), json.hash(q), "NOT_ESTABLISHED"),
                required(q, "title"), required(q, "difficulty").toUpperCase(java.util.Locale.ROOT),
                tags, html, HtmlText.fromHtml(html), contract, snippets,
                q.path("exampleTestcases").asText(q.path("sampleTestCase").asText("")));
    }

    private static String constraints(String html) {
        var document = Jsoup.parseBodyFragment(html);
        for (Element heading : document.select("p, strong, b")) {
            if (heading.text().trim().matches("(?i)Constraints\\s*:.*")) {
                Element block = heading;
                if (!heading.tagName().equals("p") && heading.parent() != null && heading.parent().tagName().equals("p"))
                    block = heading.parent();
                Element next = block.nextElementSibling();
                if (next != null && next.tagName().equals("ul"))
                    return String.join("\n", next.select("li").stream().map(HtmlText::fromElement).toList());
            }
        }
        return ""; // Absence is explicit; no constraints are invented by the normalizer.
    }

    private static String required(JsonNode node, String field) throws IOException {
        if (!node.path(field).isTextual() || node.path(field).asText().isBlank())
            throw new IOException("Missing source field: " + field);
        return node.path(field).asText();
    }
}
