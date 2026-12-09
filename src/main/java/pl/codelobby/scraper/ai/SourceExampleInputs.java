package pl.codelobby.scraper.ai;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Best-effort parsing of source example inputs, never a calculator of expected results. */
public final class SourceExampleInputs {
    private SourceExampleInputs() {}
    public static Optional<List<List<JsonNode>>> parse(Problem problem, JsonFiles json) {
        String text = problem.exampleInputsRaw();
        int arity = problem.contract().parameters().size();
        if (arity == 0 || text == null || text.isBlank() || text.length() > 65536) return Optional.empty();
        var values = new ArrayList<JsonNode>();
        var reader = json.mapper().readerFor(JsonNode.class).without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        try (var parser = json.mapper().createParser(text)) {
            while (parser.nextToken() != null) values.add(reader.readValue(parser));
        } catch (IOException | RuntimeException invalid) { return Optional.empty(); }
        if (values.isEmpty() || values.size() % arity != 0) return Optional.empty();
        var examples = new ArrayList<List<JsonNode>>();
        for (int i = 0; i < values.size(); i += arity) examples.add(List.copyOf(values.subList(i, i + arity)));
        return Optional.of(List.copyOf(examples));
    }
}
