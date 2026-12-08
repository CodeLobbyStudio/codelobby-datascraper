package pl.codelobby.scraper.validation;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.ValidationReport;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CompositeProblemVerifierTest {
    private final JsonFiles json = new JsonFiles();
    @Test void newVerifierReplacesNotRunWithoutChangingBasicVerifier() throws Exception {
        ProblemVerifier actual = draft -> new ValidationReport(List.of(new ValidationReport.Check(
                "expectedResults", ValidationReport.Status.FAILED, List.of("Reference mismatch"))), List.of());
        var report = new CompositeProblemVerifier(List.of(new BasicProblemVerifier(json), actual)).verify(TestFixtures.draft(json));
        assertTrue(report.hasFailures());
        assertEquals(1, report.checks().stream().filter(c -> c.name().equals("expectedResults")).count());
        assertEquals(ValidationReport.Status.FAILED, report.checks().stream()
                .filter(c -> c.name().equals("expectedResults")).findFirst().orElseThrow().status());
    }
    @Test void placeholderCannotHideAnEarlierActualFailure() throws Exception {
        ProblemVerifier actual = draft -> new ValidationReport(List.of(new ValidationReport.Check(
                "expectedResults", ValidationReport.Status.FAILED, List.of())), List.of());
        assertTrue(new CompositeProblemVerifier(List.of(actual, new BasicProblemVerifier(json)))
                .verify(TestFixtures.draft(json)).hasFailures());
    }
    @Test void duplicateActualChecksAreAConfigurationError() throws Exception {
        ProblemVerifier actual = draft -> new ValidationReport(List.of(new ValidationReport.Check(
                "expectedResults", ValidationReport.Status.PASSED, List.of())), List.of());
        var draft = TestFixtures.draft(json);
        assertThrows(IllegalStateException.class, () -> new CompositeProblemVerifier(List.of(actual, actual)).verify(draft));
    }
}
