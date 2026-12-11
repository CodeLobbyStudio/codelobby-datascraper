package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.model.ProblemDraft;
import java.util.List;
import java.util.stream.IntStream;
import static org.junit.jupiter.api.Assertions.*;

class TestAssignmentTest {
    @Test void assignsAllTenGoalsIncludingThePreviouslyOmittedNinthGoal() {
        var goals = IntStream.rangeClosed(1, 10).mapToObj(i -> "goal" + i).toList();
        var assignments = TestAssignment.forPlan(goals, new GenerationOptions("model", "pl", "JAVA", 3, 7, 12000));
        assertEquals(10, assignments.size());
        assertEquals("test009", assignments.get(8).id());
        assertEquals(List.of("goal9"), assignments.get(8).coverageIds());
        assertEquals(goals, assignments.stream().flatMap(a -> a.coverageIds().stream()).toList());
        assertEquals(3, assignments.stream().filter(a -> a.visibility() == ProblemDraft.Visibility.PUBLIC).count());
        assertEquals(7, assignments.stream().filter(a -> a.visibility() == ProblemDraft.Visibility.HIDDEN).count());
    }

    @Test void additionalTestsRetainAllGoalsAndUniqueIds() {
        var assignments = TestAssignment.forPlan(List.of("a", "b"), new GenerationOptions("model", "pl", "JAVA", 2, 3, 12000));
        assertEquals(5, assignments.size());
        assertEquals(5, assignments.stream().map(TestAssignment::id).distinct().count());
        assertEquals(List.of("a", "b"), assignments.stream().flatMap(a -> a.coverageIds().stream()).distinct().toList());
        assertTrue(assignments.subList(2, 5).stream().allMatch(a -> a.coverageIds().isEmpty()));
        assertThrows(UnsupportedOperationException.class, () -> assignments.getFirst().coverageIds().add("other"));
    }

    @Test void singletonBoundaryIsAssignedExactlyOnceWhileSurplusTestsRemainDistinctExtraCases() {
        var assignments = TestAssignment.forPlan(List.of("exactly-n-one"), new GenerationOptions("model", "pl", "JAVA", 3, 7, 12000));
        assertEquals(1, assignments.stream().filter(a -> a.coverageIds().contains("exactly-n-one")).count());
        assertEquals(9, assignments.stream().filter(a -> a.coverageIds().isEmpty()).count());
        assertEquals(List.of("exactly-n-one"), assignments.getFirst().coverageIds());
        assertEquals(7, assignments.stream().filter(a -> a.visibility() == ProblemDraft.Visibility.HIDDEN).count());
    }

    @Test void rejectsImpossibleOrAmbiguousPlans() {
        var options = new GenerationOptions("model", "pl", "JAVA", 1, 0, 12000);
        assertThrows(IllegalArgumentException.class, () -> TestAssignment.forPlan(List.of(), options));
        assertThrows(IllegalArgumentException.class, () -> TestAssignment.forPlan(List.of("a", "b"), options));
        assertThrows(IllegalArgumentException.class, () -> TestAssignment.forPlan(List.of("a", "a"), options));
    }
}
