package pl.codelobby.scraper.validation;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BasicProblemVerifierTest {
    private final JsonFiles json = new JsonFiles();
    private final BasicProblemVerifier verifier = new BasicProblemVerifier(json);
    @Test void doesNotClaimSemanticOrExecutionValidation() throws Exception {
        var report = verifier.verify(TestFixtures.draft(json));
        assertFalse(report.hasFailures());
        assertEquals(4, report.checks().stream().filter(c -> c.status() == ValidationReport.Status.NOT_RUN).count());
    }
    @Test void detectsWrongArgumentTypesAndDuplicateIds() throws Exception {
        var original = TestFixtures.draft(json);
        var bad = new ProblemDraft.TestCase("duplicate", ProblemDraft.Visibility.PUBLIC,
                List.of(json.tree("\"not-an-array\"")), json.tree("0"), ProblemDraft.Comparison.EXACT, "bad");
        var rewrite = new ProblemDraft.Rewrite("Title", "Description", original.rewrite().examples(), List.of(bad, bad));
        var draft = TestFixtures.draft(json, original.original(), rewrite);
        var report = verifier.verify(draft);
        assertTrue(report.hasFailures());
        String details = report.checks().getFirst().details().toString();
        assertTrue(details.contains("duplicate")); assertTrue(details.contains("invalid argument"));
    }
    @Test void detectsContractModificationAfterGeneration() throws Exception {
        var draft = TestFixtures.draft(json);
        var p = draft.original();
        var changed = new Problem(p.schemaVersion(), p.id(), p.provenance(), p.title(), p.difficulty(), p.tags(),
                p.statementHtml(), p.statementText(), new Problem.Contract("METHOD", "changedName", p.contract().parameters(),
                p.contract().returnType(), p.contract().constraintsText(), p.contract().sourceMetadataJson()), p.starterCode(), p.exampleInputsRaw());
        var edited = new ProblemDraft(draft.schemaVersion(), draft.revisionId(), changed, draft.rewrite(), draft.generation(), draft.validation(), draft.reviewStatus());
        assertTrue(verifier.verify(edited).hasFailures());
    }
    @Test void rejectsFalseReadyStatus() throws Exception {
        var d = TestFixtures.draft(json);
        var ready = new ProblemDraft(d.schemaVersion(), d.revisionId(), d.original(), d.rewrite(), d.generation(), d.validation(), "READY");
        assertTrue(verifier.verify(ready).hasFailures());
    }
    @Test void checksStructuralCountsButNotMathematicalCorrectness() throws Exception {
        var d = TestFixtures.draft(json);
        var t = d.rewrite().tests().getFirst();
        var wrong = new ProblemDraft.TestCase(t.id(), t.visibility(), t.arguments(), json.tree("999"), t.comparison(), t.purpose());
        var rewrite = new ProblemDraft.Rewrite(d.rewrite().title(), d.rewrite().statement(), d.rewrite().examples(),
                List.of(wrong, d.rewrite().tests().getLast()));
        var report = verifier.verify(TestFixtures.draft(json, d.original(), rewrite));
        assertFalse(report.hasFailures(), "Basic verifier must not pretend to calculate expected results");
        assertEquals(ValidationReport.Status.NOT_RUN, report.checks().stream()
                .filter(c -> c.name().equals("expectedResults")).findFirst().orElseThrow().status());
    }
}
