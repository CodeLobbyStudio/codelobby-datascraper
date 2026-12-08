package pl.codelobby.scraper.source;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.util.List;

/** Strategy for a source. Pagination details and protocols stay in the adapter. */
public interface ProblemSource {
    String provider();
    List<String> discover(Selection selection) throws IOException, InterruptedException;
    JsonNode fetch(String slug) throws IOException, InterruptedException;
    record Selection(int limit, String difficulty, String tag) {
        public Selection {
            if (limit < 1 || limit > 1000) throw new IllegalArgumentException("Limit must be 1..1000");
        }
    }
}
