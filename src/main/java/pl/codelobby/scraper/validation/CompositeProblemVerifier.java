package pl.codelobby.scraper.validation;

import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

/** Composite: independent validators contribute checks without changing the generation pipeline. */
public final class CompositeProblemVerifier implements ProblemVerifier {
    private final List<ProblemVerifier> verifiers;
    public CompositeProblemVerifier(List<ProblemVerifier> verifiers) {
        if (verifiers.isEmpty()) throw new IllegalArgumentException("At least one verifier required");
        this.verifiers = List.copyOf(verifiers);
    }
    @Override public ValidationReport verify(ProblemDraft draft) {
        var checks = new LinkedHashMap<String, ValidationReport.Check>();
        var warnings = new LinkedHashSet<String>();
        for (var verifier : verifiers) {
            var report = verifier.verify(draft);
            for (var check : report.checks()) {
                checks.merge(check.name(), check, (existing, incoming) -> {
                    if (existing.status() == ValidationReport.Status.NOT_RUN) return incoming;
                    if (incoming.status() == ValidationReport.Status.NOT_RUN) return existing;
                    throw new IllegalStateException("Multiple validators own check: " + check.name());
                });
            }
            warnings.addAll(report.warnings());
        }
        return new ValidationReport(new ArrayList<>(checks.values()), new ArrayList<>(warnings));
    }
}
