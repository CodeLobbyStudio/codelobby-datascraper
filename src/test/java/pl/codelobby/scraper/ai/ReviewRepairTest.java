package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ReviewRepairTest {
    private final JsonFiles json = new JsonFiles();
    private final GenerationOptions options = new GenerationOptions("fixture", "pl", "JAVA", 1, 1, 2000);

    @Test void correctsTestsUsingReviewThenIndependentlyReviewsTheResult() throws Exception {
        var seen = new ArrayList<String>(); var reviews = new AtomicInteger();
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); seen.add(stage); var answer = QualityFixtures.reply(stage, json);
            if (stage.equals("cases")) ((ObjectNode) answer.path("tests").path("test002")).put("expected", 99);
            if (stage.equals("review") && reviews.incrementAndGet() == 1) answer = failedReview("FAIL");
            if (stage.equals("test-repair")) {
                assertEquals("FAIL", input.path("testRepairFeedback").path("checks").path("testConsistency").asText());
                assertTrue(input.path("testRepairFeedback").path("issues").get(0).asText().contains("test002"));
                assertEquals("Return the sum of nums.", input.path("editorial").path("statement").asText());
                assertEquals(2, input.path("coverage").path("goals").size());
                assertEquals(2, input.path("testAssignments").size());
                assertEquals(99, input.path("cases").path("tests").get(1).path("expected").asInt());
                assertEquals(1, schema.path("properties").size());
                assertTrue(schema.path("properties").has("tests")); assertFalse(schema.path("properties").has("examples"));
            }
            if (stage.equals("review") && reviews.get() == 2) {
                assertFalse(input.has("testRepairFeedback"));
                assertEquals(1, input.path("cases").path("tests").get(1).path("expected").asInt());
            }
            return reply(stage, answer);
        }, json, 0, 1);
        var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
        assertEquals(List.of("editorial", "coverage", "cases", "review", "test-repair", "review"), seen);
        assertEquals(60, result.totalTokens());
        assertEquals("Return the sum of nums.", result.rewrite().statement());
        assertEquals(5, result.rewrite().examples().getFirst().expected().asInt());
        assertEquals("Sum.", result.rewrite().examples().getFirst().explanation());
        assertEquals(1, result.rewrite().tests().get(1).expected().asInt());
        assertEquals("test002", result.rewrite().tests().get(1).id());
        assertEquals(pl.codelobby.scraper.model.ProblemDraft.Visibility.HIDDEN, result.rewrite().tests().get(1).visibility());
        JsonNode audit = result.rawResponse();
        assertEquals(1, audit.path("reviewRepairsUsed").asInt());
        assertEquals("REJECTED_FOR_TEST_REPAIR", audit.path("stages").get(3).path("status").asText());
        assertEquals(2, audit.path("stages").get(5).path("attempt").asInt());
        assertEquals("PASS", audit.path("reviewOpinion").path("checks").path("testConsistency").asText());
        assertEquals("ACCEPTED_FOR_HUMAN_REVIEW", audit.path("status").asText());
    }

    @Test void secondNegativeOrUncertainReviewRejectsWithoutAnotherCorrection() throws Exception {
        for (String verdict : List.of("FAIL", "UNCERTAIN")) {
            var calls = new AtomicInteger();
            var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
                calls.incrementAndGet(); String stage = input.path("stage").asText();
                return reply(stage, stage.equals("review") ? failedReview(verdict) : QualityFixtures.reply(stage, json));
            }, json, 1, 1);
            var failure = assertThrows(GenerationRejectedException.class,
                    () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
            assertEquals(6, calls.get()); assertEquals("review", failure.stage());
            assertEquals(6, failure.audit().path("stages").size());
            assertEquals(1, failure.audit().path("reviewRepairsUsed").asInt());
        }
    }

    @Test void cannotRepairEditorialOrExampleFailuresByChangingTests() throws Exception {
        for (String check : List.of("statementEquivalence", "constraintsPreserved", "exampleConsistency", "examplesNovel")) {
            var calls = new AtomicInteger();
            var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
                calls.incrementAndGet(); String stage = input.path("stage").asText(); var answer = QualityFixtures.reply(stage, json);
                if (stage.equals("review")) {
                    answer = failedReview("FAIL"); ((ObjectNode) answer.path("checks")).put(check, "FAIL");
                }
                return reply(stage, answer);
            }, json, 1, 1);
            var failure = assertThrows(GenerationRejectedException.class,
                    () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
            assertEquals(4, calls.get()); assertEquals("review", failure.stage());
            assertEquals(0, failure.audit().path("reviewRepairsUsed").asInt());
        }
    }

    @Test void malformedReviewDoesNotTriggerRepair() throws Exception {
        var calls = new AtomicInteger();
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            calls.incrementAndGet(); String stage = input.path("stage").asText(); var answer = QualityFixtures.reply(stage, json);
            if (stage.equals("review")) { answer = failedReview("MAYBE"); }
            return reply(stage, answer);
        }, json, 0, 1);
        assertThrows(GenerationRejectedException.class, () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals(4, calls.get());
    }

    @Test void invalidTestRepairCannotChangeExamplesOrConsumeAnotherStructuralRepair() throws Exception {
        for (String defect : List.of("examples", "duplicates", "missing-id")) {
            var calls = new AtomicInteger();
            var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
                calls.incrementAndGet(); String stage = input.path("stage").asText(); var answer = QualityFixtures.reply(stage, json);
                if (stage.equals("review")) answer = failedReview("FAIL");
                if (stage.equals("test-repair")) {
                    switch (defect) {
                        case "examples" -> answer.set("examples", QualityFixtures.reply("cases", json).path("examples"));
                        case "duplicates" -> ((ObjectNode) answer.path("tests").path("test002"))
                                .set("arguments", answer.path("tests").path("test001").path("arguments"));
                        default -> ((ObjectNode) answer.path("tests")).remove("test002");
                    }
                }
                return reply(stage, answer);
            }, json, 1, 1);
            var failure = assertThrows(GenerationRejectedException.class,
                    () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"), defect);
            assertEquals(5, calls.get()); assertEquals("test-repair", failure.stage());
            assertTrue(failure.audit().path("stages").get(4).has("response"));
        }
    }

    @Test void transportErrorDuringRepairPreservesPriorReviewAndStops() throws Exception {
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText();
            if (stage.equals("test-repair")) throw new IOException("fixture unavailable");
            return reply(stage, stage.equals("review") ? failedReview("FAIL") : QualityFixtures.reply(stage, json));
        }, json, 1, 1);
        var failure = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals("test-repair", failure.stage());
        assertEquals(5, failure.audit().path("stages").size());
        assertTrue(failure.audit().path("stages").get(3).has("response"));
        assertFalse(failure.audit().path("stages").get(4).has("response"));
    }

    @Test void bothCorrectionBudgetsAreIndependentAndBoundTheRunToSevenCalls() throws Exception {
        var seen = new ArrayList<String>(); var cases = new AtomicInteger(); var reviews = new AtomicInteger();
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); seen.add(stage); var answer = QualityFixtures.reply(stage, json);
            if (stage.equals("cases") && cases.incrementAndGet() == 1)
                ((ObjectNode) answer.path("tests").path("test002")).set("arguments", answer.path("tests").path("test001").path("arguments"));
            if (stage.equals("review") && reviews.incrementAndGet() == 1) answer = failedReview("FAIL");
            return reply(stage, answer);
        }, json, 1, 1);
        var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
        assertEquals(List.of("editorial", "coverage", "cases", "cases", "review", "test-repair", "review"), seen);
        assertEquals(70, result.totalTokens());
        assertNotEquals(pipeline.cacheIdentity(TestFixtures.problem()),
                new StagedProblemEnricher((o,i,p,s) -> { fail(); return null; }, json, 1, 0).cacheIdentity(TestFixtures.problem()));
    }

    private ObjectNode failedReview(String verdict) throws IOException {
        var review = QualityFixtures.reply("review", json);
        ((ObjectNode) review.path("checks")).put("testConsistency", verdict);
        review.withArray("issues").add("test002 has expected 99; the original specification requires 1.");
        return review;
    }
    private StructuredModel.Reply reply(String stage, JsonNode value) throws IOException {
        return new StructuredModel.Reply(json.compact(value), stage, "fixture", 10, value);
    }
}
