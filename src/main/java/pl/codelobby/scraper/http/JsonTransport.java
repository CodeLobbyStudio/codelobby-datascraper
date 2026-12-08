package pl.codelobby.scraper.http;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Port shared by HTTP adapters; tests inject a local server or a deterministic transport. */
public interface JsonTransport {
    JsonNode post(URI uri, Map<String, String> headers, JsonNode body) throws IOException, InterruptedException;
}
