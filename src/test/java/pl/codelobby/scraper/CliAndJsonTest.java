package pl.codelobby.scraper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CliAndJsonTest {
    @TempDir Path root;
    private final JsonFiles json = new JsonFiles();
    @Test void offlineCliVerifyAndExport() throws Exception {
        Path input = root.resolve("draft.json"); json.write(input, TestFixtures.draft(json));
        assertEquals(0, Main.commandLine().execute("verify", "--input", input.toString()));
        assertEquals(0, Main.commandLine().execute("export", "--input", input.toString(), "--output", root.resolve("export").toString()));
        assertEquals(0, Main.commandLine().execute("--help"));
        assertEquals(2, Main.commandLine().execute("generate"));
    }
    @Test void rejectsDuplicateUnknownAndTrailingJsonFields() throws Exception {
        assertThrows(IOException.class, () -> json.tree("{\"x\":1,\"x\":2}"));
        assertThrows(IOException.class, () -> json.mapper().readValue("{\"unknown\":1}", Problem.class));
        assertThrows(IOException.class, () -> json.mapper().readTree("{} {}"));
    }
    @Test void fingerprintsMapContentRatherThanInsertionOrder() throws Exception {
        var first = new LinkedHashMap<String, String>(); first.put("b", "2"); first.put("a", "1");
        var second = new LinkedHashMap<String, String>(); second.put("a", "1"); second.put("b", "2");
        assertEquals(json.hash(first), json.hash(second));
    }
    @Test void rejectsTraversalAndUnknownExporter() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> JsonFiles.safeId("../x"));
        Path input = root.resolve("draft.json"); json.write(input, TestFixtures.draft(json));
        assertEquals(1, Main.commandLine().execute("export", "--input", input.toString(), "--target", "unknown"));
    }
}
