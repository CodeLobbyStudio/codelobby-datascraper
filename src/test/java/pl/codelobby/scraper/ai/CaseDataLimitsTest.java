package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import static org.junit.jupiter.api.Assertions.*;

class CaseDataLimitsTest {
    final JsonFiles json = new JsonFiles();
    @Test void enforcesArrayAndUnicodeCodePointBoundsRecursively() {
        var array = json.mapper().createArrayNode();
        for (int i = 0; i < CaseDataLimits.MAX_ARRAY_ITEMS; i++) array.add(i);
        assertTrue(CaseDataLimits.accepts(array)); array.add(0); assertFalse(CaseDataLimits.accepts(array));
        var nested = json.mapper().createArrayNode().add(array); assertFalse(CaseDataLimits.accepts(nested));
        String text = "😀".repeat(CaseDataLimits.MAX_STRING_CODE_POINTS);
        assertTrue(CaseDataLimits.accepts(json.mapper().getNodeFactory().textNode(text)));
        assertFalse(CaseDataLimits.accepts(json.mapper().getNodeFactory().textNode(text + "x")));
    }
    @Test void schemasAndModelInputDescribeGenerationLimitsWithoutEditingSourceConstraints() throws Exception {
        var p = TestFixtures.problem();
        var options = new GenerationOptions("model", "pl", "JAVA", 1, 1, 2000);
        var input = json.tree(new RewriteCodec(json).input(p, options));
        assertEquals(p.contract().constraintsText(), input.path("source").path("contract").path("constraintsText").asText());
        assertEquals(CaseDataLimits.MAX_ARRAY_ITEMS, input.path("caseDataLimits").path("maxArrayItems").asInt());
        var schema = RewriteSchema.forProblem(p);
        assertEquals(CaseDataLimits.MAX_ARRAY_ITEMS, schema.path("properties").path("examples").path("items")
                .path("properties").path("arguments").path("properties").path("nums").path("maxItems").asInt());
        var nested = CaseDataLimits.schema("string[][]");
        assertEquals(CaseDataLimits.MAX_ARRAY_ITEMS, nested.path("items").path("maxItems").asInt());
        assertEquals(CaseDataLimits.MAX_STRING_CODE_POINTS, nested.path("items").path("items").path("maxLength").asInt());
    }
}
