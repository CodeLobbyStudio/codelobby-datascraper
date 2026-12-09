package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class StagedProblemEnricherTest {
    private final JsonFiles json = new JsonFiles();
    private final GenerationOptions options = new GenerationOptions("test-model", "pl", "JAVA", 1, 1, 2000);

    @Test void stagesAreIsolatedAndEditorialCannotBeOverwrittenByCases() throws Exception {
        var seen = new ArrayList<String>();
        var pipeline = new StagedProblemEnricher((o, instructions, input, schema) -> {
            String stage = input.path("stage").asText(); seen.add(stage);
            assertEquals(TestFixtures.problem().statementHtml(), input.path("source").path("statementHtml").asText());
            assertTrue(instructions.startsWith("preserve"));
            if (stage.equals("cases")) {
                assertFalse(schema.path("properties").has("statement"));
                assertEquals("object", schema.path("properties").path("tests").path("type").asText());
                assertEquals(2, schema.path("properties").path("tests").path("required").size());
                assertTrue(schema.path("properties").path("tests").path("properties").has("test002"));
                assertEquals("normal", input.path("testAssignments").get(1).path("coverageIds").get(0).asText());
                assertEquals("Return the sum of nums.", input.path("editorial").path("statement").asText());
            }
            return reply(stage, QualityFixtures.reply(stage, json));
        }, json);
        var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
        assertEquals(List.of("editorial", "coverage", "cases", "review"), seen);
        assertEquals("Return the sum of nums.", result.rewrite().statement());
        assertEquals(2, result.rewrite().tests().size());
        assertEquals("test001", result.rewrite().tests().getFirst().id());
        assertEquals(pl.codelobby.scraper.model.ProblemDraft.Visibility.PUBLIC, result.rewrite().tests().getFirst().visibility());
        assertEquals("normal", result.rawResponse().path("stages").get(3).path("request").path("input")
                .path("cases").path("tests").get(1).path("coverageIds").get(0).asText());
        assertEquals(40, result.totalTokens());
        assertEquals(4, result.rawResponse().path("stages").size());
        assertEquals("ACCEPTED_FOR_HUMAN_REVIEW", result.rawResponse().path("status").asText());
    }

    @Test void negativeOrUncertainSemanticReviewRejectsAnUnrelatedStatement() throws Exception {
        for (String verdict : List.of("FAIL", "UNCERTAIN")) {
            var pipeline = new StagedProblemEnricher((o,i,input,s) -> {
                String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
                if (stage.equals("editorial")) value.put("statement", "Check whether an integer is perfect.");
                if (stage.equals("review")) {
                    ((ObjectNode) value.path("checks")).put("statementEquivalence", verdict);
                    value.withArray("issues").add("Candidate changes the input and mathematical task.");
                }
                return reply(stage, value);
            }, json);
            var error = assertThrows(GenerationRejectedException.class,
                    () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
            assertEquals("review", error.stage());
            assertEquals(verdict, error.audit().path("reviewOpinion").path("checks").path("statementEquivalence").asText());
            assertEquals(4, error.audit().path("stages").size());
        }
    }

    @Test void rejectsMissingAssignmentsAndRepeatedSourceInputsBeforeReview() throws Exception {
        for (String mode : List.of("missing-test", "override-assignment", "source-example", "duplicate-tests", "wrong-type", "extra-statement")) {
            var calls = new AtomicInteger();
            var pipeline = new StagedProblemEnricher((o,i,input,s) -> {
                calls.incrementAndGet(); String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
                if (stage.equals("cases")) {
                    ObjectNode test = (ObjectNode) value.path("tests").path("test002");
                    switch (mode) {
                        case "missing-test" -> ((ObjectNode) value.path("tests")).remove("test002");
                        case "override-assignment" -> test.putArray("coverageIds").add("empty");
                        case "source-example" -> ((ObjectNode) value.path("examples").get(0).path("arguments"))
                                .set("nums", json.tree("[1,2]"));
                        case "duplicate-tests" -> test.set("arguments", value.path("tests").path("test001").path("arguments"));
                        case "wrong-type" -> test.put("expected", "not an integer");
                        default -> value.put("statement", "Injected replacement");
                    }
                }
                return reply(stage, value);
            }, json);
            var error = assertThrows(GenerationRejectedException.class,
                    () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"), mode);
            assertEquals("cases", error.stage(), mode); assertEquals(3, calls.get(), mode);
            assertNotEquals("NullPointerException", error.audit().path("errorType").asText(), mode);
            if (mode.equals("missing-test")) assertTrue(error.getMessage().contains("fixed assignments"));
        }
    }

    @Test void reviewCanRejectCoverageEvenWhenAllAssignmentsAreStructurallyPresent() throws Exception {
        var pipeline = new StagedProblemEnricher((o,i,input,s) -> {
            String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("review")) {
                ((ObjectNode) value.path("checks")).put("coverageAdequate", "FAIL");
                value.withArray("issues").add("One input does not exercise its assigned rule.");
            }
            return reply(stage, value);
        }, json);
        var error = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals("review", error.stage());
        assertEquals("FAIL", error.audit().path("reviewOpinion").path("checks").path("coverageAdequate").asText());
    }

    @Test void retainsCompletedStagesWhenProviderFailsAndDoesNotRetry() throws Exception {
        var calls = new AtomicInteger();
        var pipeline = new StagedProblemEnricher((o,i,input,s) -> {
            String stage = input.path("stage").asText(); calls.incrementAndGet();
            if (stage.equals("coverage")) throw new java.io.IOException("connection failed");
            return reply(stage, QualityFixtures.reply(stage, json));
        }, json);
        var error = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals("coverage", error.stage()); assertEquals(2, calls.get());
        assertTrue(error.audit().path("stages").get(0).has("response"));
        assertFalse(error.audit().path("stages").get(1).has("response"));
    }

    @Test void cacheContractIncludesPromptsAndSignatureSchemasWithoutCallingModel() throws Exception {
        var pipeline = new StagedProblemEnricher((o,i,input,s) -> { fail(); return null; }, json);
        String identity = pipeline.cacheIdentity(TestFixtures.problem());
        assertEquals(64, identity.length());
        assertEquals(identity, pipeline.cacheIdentity(TestFixtures.problem()));
        assertNotEquals("direct-rewrite-v1", identity);
    }

    private StructuredModel.Reply reply(String stage, JsonNode value) throws java.io.IOException {
        return new StructuredModel.Reply(json.compact(value), stage + "-id", "resolved-test-model", 10, value);
    }
}
