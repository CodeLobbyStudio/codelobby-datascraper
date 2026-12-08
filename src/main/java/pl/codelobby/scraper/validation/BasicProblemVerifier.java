package pl.codelobby.scraper.validation;

import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import pl.codelobby.scraper.model.ValidationReport;
import pl.codelobby.scraper.model.ValueTypes;
import pl.codelobby.scraper.io.JsonFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import static pl.codelobby.scraper.model.ValidationReport.Status.*;

/** Structural checks only. NOT_RUN is a deliberate result, never a successful substitute. */
public final class BasicProblemVerifier implements ProblemVerifier {
    private final JsonFiles json;
    public BasicProblemVerifier(JsonFiles json) { this.json = json; }
    @Override public ValidationReport verify(ProblemDraft draft) {
        var errors = new ArrayList<String>();
        var warnings = new ArrayList<String>();
        var problem = draft.original();
        var rewrite = draft.rewrite();
        try {
            if (!json.hash(problem).equals(draft.generation().inputSha256()))
                errors.add("Original snapshot differs from the generation input; regenerate after changing the contract");
        } catch (java.io.IOException failure) { errors.add("Cannot fingerprint the original snapshot"); }
        if (!Problem.SCHEMA_VERSION.equals(draft.schemaVersion()) || !Problem.SCHEMA_VERSION.equals(problem.schemaVersion()))
            errors.add("Unsupported schemaVersion");
        if (!"NEEDS_REVIEW".equals(draft.reviewStatus())) errors.add("This version accepts NEEDS_REVIEW drafts only");
        if (rewrite.title().isBlank() || rewrite.title().length() > 200) errors.add("Title must contain 1..200 characters");
        if (rewrite.statement().isBlank() || rewrite.statement().length() > 16000) errors.add("Statement must contain 1..16000 characters");
        if (!"METHOD".equals(problem.contract().kind())) errors.add("Unsupported contract kind");
        var names = problem.contract().parameters().stream().map(Problem.Parameter::name).toList();
        if (new HashSet<>(names).size() != names.size()) errors.add("Duplicate parameter names");
        if (names.stream().anyMatch(String::isBlank)) errors.add("Empty parameter name");
        if (!ValueTypes.supported(problem.contract().returnType()) || problem.contract().parameters().stream()
                .anyMatch(p -> !ValueTypes.supported(p.type()))) errors.add("Unsupported value type");
        if (rewrite.examples().isEmpty() || rewrite.examples().size() > 5) errors.add("Require 1..5 examples");
        for (var example : rewrite.examples()) checkValues(problem.contract(), example.arguments(), example.expected(), errors, "example");
        if (rewrite.tests().isEmpty() || rewrite.tests().size() > 50) errors.add("Require 1..50 tests");
        Set<String> ids = new HashSet<>();
        for (var test : rewrite.tests()) {
            if (test.id() == null || !test.id().matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}") || !ids.add(test.id()))
                errors.add("Invalid or duplicate test ID");
            if (test.visibility() == null || test.comparison() == null) errors.add("Missing test policy");
            checkValues(problem.contract(), test.arguments(), test.expected(), errors, "test " + test.id());
            if (test.comparison() == ProblemDraft.Comparison.UNORDERED_ARRAY && !test.expected().isArray())
                errors.add("UNORDERED_ARRAY requires an array result");
        }
        long publicCount = rewrite.tests().stream().filter(t -> t.visibility() == ProblemDraft.Visibility.PUBLIC).count();
        long hiddenCount = rewrite.tests().size() - publicCount;
        if (publicCount != draft.generation().publicTests() || hiddenCount != draft.generation().hiddenTests())
            errors.add("Generated test counts differ from the request");
        if (problem.contract().constraintsText().isBlank()) warnings.add("No constraints section extracted; consult the original statement");
        warnings.add("Structural checks alone do not prove statement equivalence or expected-result correctness");
        var checks = new ArrayList<ValidationReport.Check>();
        checks.add(new ValidationReport.Check("structureAndValueTypes", errors.isEmpty() ? PASSED : FAILED, errors));
        checks.add(new ValidationReport.Check("statementEquivalence", NOT_RUN, List.of()));
        checks.add(new ValidationReport.Check("inputConstraints", NOT_RUN, List.of()));
        checks.add(new ValidationReport.Check("expectedResults", NOT_RUN, List.of()));
        checks.add(new ValidationReport.Check("runnerExecution", NOT_RUN, List.of()));
        return new ValidationReport(checks, warnings);
    }

    private static void checkValues(Problem.Contract contract, List<JsonNode> args, JsonNode expected,
                                    List<String> errors, String label) {
        if (args.size() != contract.parameters().size()) errors.add(label + ": wrong argument count");
        else for (int i = 0; i < args.size(); i++) {
            if (!ValueTypes.matches(contract.parameters().get(i).type(), args.get(i)))
                errors.add(label + ": invalid argument " + contract.parameters().get(i).name());
        }
        if (!ValueTypes.matches(contract.returnType(), expected)) errors.add(label + ": invalid result type");
    }
}
