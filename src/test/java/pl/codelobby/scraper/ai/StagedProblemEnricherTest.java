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
            assertTrue(input.path("exampleNovelty").path("sourceInputsParsed").asBoolean());
            assertEquals(json.tree("[1,2]"), input.path("exampleNovelty").path("forbiddenExampleArguments").get(0).path("nums"));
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

    @Test void selectsNovelExamplesBeforeReviewWithoutChangingTestsOrValues() throws Exception {
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("cases")) {
                var examples = value.withArray("examples");
                var source = examples.addObject(); source.putObject("arguments").set("nums", json.tree("[1,2]"));
                source.put("expected", 3).put("explanation", "Source copy");
                examples.add(examples.get(0).deepCopy());
            }
            if (stage.equals("review")) {
                assertEquals(1, input.path("cases").path("examples").size());
                assertEquals(2, input.path("cases").path("tests").size());
                assertEquals(5, input.path("cases").path("examples").get(0).path("expected").asInt());
                assertEquals("Sum.", input.path("cases").path("examples").get(0).path("explanation").asText());
            }
            return reply(stage, value);
        }, json);
        var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
        assertEquals(1, result.rewrite().examples().size()); assertEquals(2, result.rewrite().tests().size());
        JsonNode entry = result.rawResponse().path("stages").get(2);
        assertEquals(3, entry.path("response").path("examples").size());
        assertEquals(1, entry.path("exampleSelection").path("selectedCount").asInt());
        assertEquals("SOURCE_INPUT", entry.path("exampleSelection").path("omitted").get(0).path("reason").asText());
        assertEquals("DUPLICATE_GENERATED_INPUT", entry.path("exampleSelection").path("omitted").get(1).path("reason").asText());
    }

    @Test void sourceOnlyExamplesStillRejectAndRetainSelectionDetails() {
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("review")) fail("No review without a novel example");
            if (stage.equals("cases")) ((ObjectNode) value.path("examples").get(0).path("arguments")).set("nums", json.tree("[1,2]"));
            return reply(stage, value);
        }, json);
        var error = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals("cases", error.stage());
        assertTrue(error.getMessage().contains("no novel examples remain"));
        assertEquals(0, error.audit().path("stages").get(2).path("exampleSelection").path("selectedCount").asInt());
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

    @Test void transportFailuresRemainActionableWithoutExposingUntrustedCauseText() {
        var transport = new pl.codelobby.scraper.http.HttpTransportException(
                pl.codelobby.scraper.http.HttpTransportException.Reason.CONNECTION_FAILED,
                java.net.URI.create("http://127.0.0.1:11434/api/chat?key=private-query-key"),
                new java.net.ConnectException("Untrusted cause with private-secret"));
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> { throw transport; }, json);
        var error = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertTrue(error.getMessage().contains("Cannot connect to 127.0.0.1:11434"));
        assertEquals("CONNECTION_FAILED", error.audit().path("errorCode").asText());
        assertEquals("HttpTransportException", error.audit().path("errorType").asText());
        assertFalse(error.audit().toString().contains("private-secret"));
        assertFalse(error.audit().toString().contains("private-query-key"));
        assertSame(transport, error.getCause());
    }

    @Test void repairsOnlyCasesOnceAndReviewsTheCorrectedCandidate() throws Exception {
        var seen = new ArrayList<String>(); var casesCalls = new AtomicInteger();
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); seen.add(stage); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("cases") && casesCalls.incrementAndGet() == 1) {
                ((ObjectNode) value.path("tests").path("test002")).set("arguments", value.path("tests").path("test001").path("arguments"));
            } else if (stage.equals("cases")) {
                assertEquals("DUPLICATE_TEST_INPUTS", input.path("caseRepair").path("code").asText());
                assertEquals("test002", input.path("caseRepair").path("details").get(0).path("duplicateId").asText());
                assertEquals("Return the sum of nums.", input.path("editorial").path("statement").asText());
                assertEquals(2, input.path("testAssignments").size()); assertFalse(input.has("cases"));
            }
            return reply(stage, value);
        }, json, 1);
        var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
        assertEquals(List.of("editorial", "coverage", "cases", "cases", "review"), seen);
        assertEquals("REJECTED_FOR_REPAIR", result.rawResponse().path("stages").get(2).path("status").asText());
        assertEquals(2, result.rawResponse().path("stages").get(3).path("attempt").asInt());
        assertEquals(50, result.totalTokens()); assertEquals(2, result.rewrite().tests().size());
    }

    @Test void repairBudgetIsBoundedAndChangesTheCacheContract() throws Exception {
        var calls = new AtomicInteger();
        StructuredModel duplicateModel = (o,i,input,schema) -> {
            calls.incrementAndGet(); String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("cases")) ((ObjectNode) value.path("tests").path("test002"))
                    .set("arguments", value.path("tests").path("test001").path("arguments"));
            return reply(stage, value);
        };
        var pipeline = new StagedProblemEnricher(duplicateModel, json, 1);
        var failure = assertThrows(GenerationRejectedException.class,
                () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals(4, calls.get()); assertEquals("cases", failure.stage());
        assertEquals("DUPLICATE_TEST_INPUTS", failure.audit().path("errorCode").asText());
        assertNotEquals(pipeline.cacheIdentity(TestFixtures.problem()), new StagedProblemEnricher(duplicateModel, json).cacheIdentity(TestFixtures.problem()));
    }

    @Test void singletonCoverageGoalDoesNotForceDuplicateInputsForAdditionalTests() throws Exception {
        var many = new GenerationOptions("test-model", "pl", "JAVA", 3, 7, 2000);
        var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
            String stage = input.path("stage").asText(); var value = QualityFixtures.reply(stage, json);
            if (stage.equals("coverage")) value = (ObjectNode) json.tree("{\"goals\":[{\"id\":\"onlyEmpty\",\"rule\":\"The input is empty\",\"rationale\":\"Singleton boundary\"}]}");
            if (stage.equals("cases")) {
                assertEquals(0, input.path("testAssignments").get(1).path("coverageIds").size());
                var tests = value.putObject("tests");
                for (int n = 0; n < 10; n++) {
                    var test = tests.putObject(String.format(java.util.Locale.ROOT, "test%03d", n + 1));
                    test.putObject("arguments").set("nums", json.tree(n == 0 ? "[]" : "[" + n + "]"));
                    test.put("expected", n).put("comparison", "EXACT").put("purpose", n == 0 ? "Mandatory empty input" : "Additional distinct input");
                }
            }
            if (stage.equals("review")) {
                assertEquals(1, input.path("cases").path("tests").get(0).path("coverageIds").size());
                assertEquals(0, input.path("cases").path("tests").get(9).path("coverageIds").size());
            }
            return reply(stage, value);
        }, json);
        var result = pipeline.enrich(TestFixtures.problem(), many, "preserve");
        assertEquals(10, result.rewrite().tests().size());
        assertEquals(10, result.rewrite().tests().stream().map(t -> t.arguments()).distinct().count());
        assertEquals(TestAssignment.POLICY, result.rawResponse().path("testAssignmentPolicy").asText());
    }

    @Test void malformedTypedCasesReceiveOneBoundedRepairWithSpecificFeedback() throws Exception {
        for (String mode : List.of("overflow", "unordered-scalar", "oversized-data")) {
            var requests = new AtomicInteger(); var seen = new ArrayList<String>();
            var pipeline = new StagedProblemEnricher((o,i,input,schema) -> {
                String stage = input.path("stage").asText(); seen.add(stage); var value = QualityFixtures.reply(stage, json);
                if (stage.equals("cases")) {
                    if (requests.getAndIncrement() == 0) {
                        if (mode.equals("overflow")) ((ObjectNode) value.path("tests").path("test002").path("arguments")).set("nums", json.tree("[3000000000]"));
                        else if (mode.equals("unordered-scalar")) ((ObjectNode) value.path("tests").path("test002")).put("comparison", "UNORDERED_ARRAY");
                        else {
                            var array = json.mapper().createArrayNode();
                            for (int n = 0; n <= CaseDataLimits.MAX_ARRAY_ITEMS; n++) array.add(0);
                            ((ObjectNode) value.path("tests").path("test002").path("arguments")).set("nums", array);
                        }
                    } else {
                        String code = switch (mode) { case "overflow" -> "INVALID_VALUE_TYPE"; case "unordered-scalar" -> "INVALID_COMPARISON"; default -> "CASE_DATA_LIMIT"; };
                        assertEquals(code, input.path("caseRepair").path("code").asText());
                        assertTrue(input.path("caseRepair").path("details").isObject());
                        assertEquals(2, input.path("testAssignments").size());
                    }
                }
                return reply(stage, value);
            }, json, 1);
            var result = pipeline.enrich(TestFixtures.problem(), options, "preserve");
            assertEquals(List.of("editorial", "coverage", "cases", "cases", "review"), seen);
            assertEquals(2, result.rewrite().tests().size());
        }
    }

    @Test void nativeProviderRejectionKeepsPartialResponseInAuditAndDoesNotRetryOrAcceptIt() throws Exception {
        var calls = new AtomicInteger();
        var adapter = new pl.codelobby.scraper.ai.ollama.OllamaProblemEnricher((uri,headers,body) -> {
            calls.incrementAndGet();
            var input = json.tree(body.path("messages").get(1).path("content").asText());
            String stage = input.path("stage").asText();
            var response = json.mapper().createObjectNode().put("done", true).put("done_reason", stage.equals("cases") ? "length" : "stop")
                    .put("eval_count", 12000).put("prompt_eval_count", 3000);
            response.putObject("message").put("role", "assistant").put("content", stage.equals("cases") ? "{\"examples\":[" : json.compact(QualityFixtures.reply(stage, json)));
            return response;
        }, json, java.net.URI.create("http://localhost:11434/api/chat"));
        var pipeline = new StagedProblemEnricher(adapter, json, 1, 1);
        var rejected = assertThrows(GenerationRejectedException.class, () -> pipeline.enrich(TestFixtures.problem(), options, "preserve"));
        assertEquals(3, calls.get()); assertEquals("cases", rejected.stage());
        assertEquals("OUTPUT_LIMIT", rejected.audit().path("errorCode").asText());
        var last = rejected.audit().path("stages").get(2);
        assertEquals("PROVIDER_RESPONSE_REJECTED", last.path("status").asText());
        assertEquals(12000, last.path("response").path("eval_count").asInt());
        assertEquals("{\"examples\":[", last.path("response").path("message").path("content").asText());
        assertFalse(rejected.getMessage().contains("examples"));
    }

    private StructuredModel.Reply reply(String stage, JsonNode value) throws java.io.IOException {
        return new StructuredModel.Reply(json.compact(value), stage + "-id", "resolved-test-model", 10, value);
    }
}
