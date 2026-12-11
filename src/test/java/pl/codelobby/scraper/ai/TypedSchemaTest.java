package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ValueTypes;
import static org.junit.jupiter.api.Assertions.*;

class TypedSchemaTest {
    @Test void integerSchemasExposeTheSameNumericBoundsAsTheValidatorIncludingArrayItems() throws Exception {
        var ints = ValueTypes.schema("integer[]").path("items");
        assertEquals(Integer.MIN_VALUE, ints.path("minimum").asInt()); assertEquals(Integer.MAX_VALUE, ints.path("maximum").asInt());
        var longs = ValueTypes.schema("long");
        assertEquals(Long.MIN_VALUE, longs.path("minimum").asLong()); assertEquals(Long.MAX_VALUE, longs.path("maximum").asLong());
        assertFalse(ValueTypes.matches("integer", new JsonFiles().tree("3000000000")));
        assertFalse(ValueTypes.matches("integer", new JsonFiles().tree("1.0")));
    }
    @Test void scalarReturnSchemaDoesNotOfferArrayComparison() {
        var schema = RewriteSchema.forProblem(TestFixtures.problem());
        var choices = schema.path("properties").path("tests").path("items").path("properties").path("comparison").path("enum");
        assertEquals(1, choices.size()); assertEquals("EXACT", choices.get(0).asText());
    }
}
