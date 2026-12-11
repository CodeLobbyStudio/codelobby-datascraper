package pl.codelobby.scraper.ai;

import pl.codelobby.scraper.model.ProblemDraft;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Required coverage obligations assigned by the application, not claims made by the model. */
public record TestAssignment(String id, ProblemDraft.Visibility visibility, List<String> coverageIds) {
    public static final String POLICY = "mandatory-once-plus-extra-v1";
    public TestAssignment { coverageIds = List.copyOf(coverageIds); }

    public static List<TestAssignment> forPlan(List<String> goalIds, GenerationOptions options) {
        int total = options.publicTests() + options.hiddenTests();
        if (goalIds.isEmpty() || goalIds.size() > total || new HashSet<>(goalIds).size() != goalIds.size())
            throw new IllegalArgumentException("Coverage goals must be distinct and fit the test count");
        var assignments = new ArrayList<TestAssignment>();
        for (int i = 0; i < total; i++) {
            assignments.add(new TestAssignment(String.format(Locale.ROOT, "test%03d", i + 1),
                    i < options.publicTests() ? ProblemDraft.Visibility.PUBLIC : ProblemDraft.Visibility.HIDDEN,
                    // A goal may admit only one input. Repeating it would conflict with input uniqueness.
                    i < goalIds.size() ? List.of(goalIds.get(i)) : List.of()));
        }
        return List.copyOf(assignments);
    }
}
