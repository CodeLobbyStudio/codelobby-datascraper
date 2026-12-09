package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class SourceExampleInputsTest {
    private final JsonFiles json = new JsonFiles();
    @Test void preservesRootArraysInsteadOfTreatingThemAsExampleSequences() throws Exception {
        var examples = SourceExampleInputs.parse(withInputs("[1,\n2]\n[3,4]", 1), json).orElseThrow();
        assertEquals(2, examples.size()); assertEquals(json.tree("[1,2]"), examples.getFirst().getFirst());
    }
    @Test void groupsConsecutiveValuesByFixedArity() throws Exception {
        var examples = SourceExampleInputs.parse(withInputs("[1,2]\n3\n[4,5]\n9", 2), json).orElseThrow();
        assertEquals(2, examples.size()); assertEquals(json.tree("3"), examples.getFirst().get(1));
    }
    @Test void leavesUnknownFormatsUnparsedInsteadOfInventingInputs() {
        assertTrue(SourceExampleInputs.parse(withInputs("nums = [1,2]", 1), json).isEmpty());
        assertTrue(SourceExampleInputs.parse(withInputs("[1,2]", 2), json).isEmpty());
    }
    private Problem withInputs(String inputs, int arity) {
        var p = TestFixtures.problem();
        var params = arity == 1 ? p.contract().parameters() : List.of(new Problem.Parameter("nums", "integer[]"), new Problem.Parameter("n", "integer"));
        var c = new Problem.Contract("METHOD", p.contract().methodName(), params, p.contract().returnType(), p.contract().constraintsText(), "{}");
        return new Problem(p.schemaVersion(), p.id(), p.provenance(), p.title(), p.difficulty(), p.tags(), p.statementHtml(), p.statementText(), c, p.starterCode(), inputs);
    }
}
