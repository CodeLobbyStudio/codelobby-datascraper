package pl.codelobby.scraper.ai;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.TestFixtures;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class RewriteCodecTest {
    private final JsonFiles json = new JsonFiles();
    public static final String VALID = """
            {"title":"Nowy tytuł","statement":"Zsumuj liczby.",
            "examples":[{"arguments":{"nums":[2,3]},"expected":5,"explanation":"Suma."}],
            "tests":[{"id":"p1","visibility":"PUBLIC","arguments":{"nums":[]},"expected":0,"comparison":"EXACT","purpose":"Empty"}]}
            """;
    @Test void sharesInputContractWithoutSendingUnrelatedSnippets() throws Exception {
        var codec = new RewriteCodec(json);
        var input = json.tree(codec.input(TestFixtures.problem(), new GenerationOptions("model", "pl", "JAVA", 1, 0, 2000)));
        assertEquals(TestFixtures.problem().statementHtml(), input.path("source").path("statementHtml").asText());
        assertFalse(input.path("source").has("starterCode"));
        assertFalse(input.path("source").has("provenance"));
        assertTrue(input.path("source").has("contract"));
    }
    @Test void rejectsContractInjectionUnknownArgumentsAndMalformedJson() {
        for (String text : List.of(
                VALID.replace("\"title\":", "\"contract\":{},\"title\":"),
                VALID.replace("\"nums\"", "\"wrong\""),
                VALID + " {}", "```json\n" + VALID + "\n```"))
            assertThrows(IOException.class, () -> new RewriteCodec(json).decode(TestFixtures.problem(), text));
    }
    @Test void mapsNamedArgumentsIntoOriginalParameterOrder() throws Exception {
        var p = TestFixtures.problem();
        var contract = new Problem.Contract("METHOD", "subtract", List.of(new Problem.Parameter("a", "integer"),
                new Problem.Parameter("b", "integer")), "integer", "", "{}");
        var two = new Problem(p.schemaVersion(), p.id(), p.provenance(), p.title(), p.difficulty(), p.tags(),
                p.statementHtml(), p.statementText(), contract, p.starterCode(), p.exampleInputsRaw());
        String text = VALID.replace("\"nums\":[2,3]", "\"b\":3,\"a\":2").replace("\"nums\":[]", "\"b\":9,\"a\":7");
        var rewrite = new RewriteCodec(json).decode(two, text);
        assertEquals(2, rewrite.examples().getFirst().arguments().getFirst().asInt());
        assertEquals(7, rewrite.tests().getFirst().arguments().getFirst().asInt());
    }
}
