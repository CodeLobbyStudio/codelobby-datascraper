package pl.codelobby.scraper;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Original synthetic fixtures, not a copied LeetCode dataset. */
public final class TestFixtures {
    private TestFixtures() {}
    public static Problem problem() {
        return new Problem("1.0", "local-sum", new Problem.Provenance("local", "sum", "", "sum",
                "https://example.invalid/sum", "2026-01-01T00:00:00Z", "0".repeat(64), "PROJECT_FIXTURE"),
                "Sum numbers", "EASY", List.of("array"), "<p>Return the sum.</p>", "Return the sum.",
                new Problem.Contract("METHOD", "sumNumbers", List.of(new Problem.Parameter("nums", "integer[]")),
                        "integer", "0 <= nums.length <= 100; -10000 <= nums[i] <= 10000", "{}"),
                Map.of("java", "class Solution {}"), "[1,2]");
    }
    public static ProblemDraft.Rewrite rewrite(JsonFiles json) throws IOException {
        return new ProblemDraft.Rewrite("Suma pomiarów", "Zwróć sumę wszystkich liczb w tablicy.",
                List.of(new ProblemDraft.Example(List.of(json.tree("[1,2]")), json.tree("3"), "1 + 2 = 3")),
                List.of(new ProblemDraft.TestCase("public-1", ProblemDraft.Visibility.PUBLIC,
                        List.of(json.tree("[1,2]")), json.tree("3"), ProblemDraft.Comparison.EXACT, "Zwykły przypadek"),
                        new ProblemDraft.TestCase("hidden-1", ProblemDraft.Visibility.HIDDEN,
                                List.of(json.tree("[]")), json.tree("0"), ProblemDraft.Comparison.EXACT, "Pusta tablica")));
    }
    public static ProblemDraft draft(JsonFiles json) throws IOException { return draft(json, problem(), rewrite(json)); }
    public static ProblemDraft draft(JsonFiles json, Problem p, ProblemDraft.Rewrite rewrite) throws IOException {
        return new ProblemDraft("1.0", "local-sum-revision", p, rewrite,
                new ProblemDraft.Generation("fixture", "none", "fixture-v1", "0".repeat(64), json.hash(p),
                        "2026-01-01T00:00:00Z", "fixture", "JAVA", 1, 1, 0),
                new ValidationReport(List.of(), List.of()), "NEEDS_REVIEW");
    }
    public static JsonNode leetcodeResponse(JsonFiles json) throws IOException {
        return json.tree("""
                {"data":{"question":{
                  "questionId":"123", "questionFrontendId":"123", "title":"Synthetic sum fixture",
                  "titleSlug":"synthetic-sum", "content":"<p>Return the sum.</p><p><strong>Constraints:</strong></p><ul><li>0 &lt;= nums.length &lt;= 100</li></ul>",
                  "difficulty":"Easy", "isPaidOnly":false,
                  "topicTags":[{"name":"Array","slug":"array"}],
                  "codeSnippets":[{"lang":"Java","langSlug":"java","code":"class Solution {}"}],
                  "exampleTestcases":"[1,2]", "sampleTestCase":"[1,2]",
                  "metaData":"{\\"name\\":\\"sumNumbers\\",\\"params\\":[{\\"name\\":\\"nums\\",\\"type\\":\\"integer[]\\"}],\\"return\\":{\\"type\\":\\"integer\\"},\\"manual\\":false}"
                }}}
                """);
    }
}
