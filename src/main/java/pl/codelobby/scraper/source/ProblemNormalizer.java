package pl.codelobby.scraper.source;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.model.Problem;
import java.io.IOException;

public interface ProblemNormalizer {
    Problem normalize(JsonNode sourceResponse) throws IOException;
}
