package pl.codelobby.scraper.validation;

import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;

/** Extension point for future semantic reviewers, reference executions and mutation checks. */
public interface ProblemVerifier {
    ValidationReport verify(ProblemDraft draft);
}
