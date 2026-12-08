package pl.codelobby.scraper.http;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Bounded API diagnostics. Neither raw error documents nor request credentials are exposed. */
public final class HttpApiException extends IOException {
    private final int statusCode;

    private HttpApiException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public int statusCode() { return statusCode; }

    static HttpApiException from(int status, URI endpoint, Map<String, String> requestHeaders,
                                 byte[] body, JsonFiles json) {
        String prefix = "HTTP " + status + " from " + endpoint.getHost();
        // A proxy's HTML page or an arbitrary response body must never become terminal output.
        if (body.length > 64 * 1024) return new HttpApiException(status, prefix + " (error body omitted)");
        try {
            JsonNode error = json.mapper().readTree(body).path("error");
            if (!error.isObject()) return new HttpApiException(status, prefix + " (error body omitted)");
            List<String> secrets = credentials(requestHeaders);
            var details = new ArrayList<String>();
            for (String field : List.of("code", "status", "message")) {
                JsonNode value = error.path(field);
                if (value.isTextual() || value.isIntegralNumber()) {
                    String text = safe(value.asText(), secrets);
                    if (!text.isBlank()) details.add(field + "=" + text);
                }
            }
            return new HttpApiException(status, prefix + (details.isEmpty()
                    ? " (error body omitted)" : " [" + String.join("; ", details) + "]"));
        } catch (IOException | RuntimeException invalid) {
            return new HttpApiException(status, prefix + " (error body omitted)");
        }
    }

    private static List<String> credentials(Map<String, String> headers) {
        var secrets = new ArrayList<String>();
        headers.forEach((name, value) -> {
            String header = name.toLowerCase(Locale.ROOT);
            if (value != null && !value.isBlank() && (header.contains("key") || header.contains("token")
                    || header.contains("authorization") || header.contains("cookie"))) {
                secrets.add(value);
                if (value.regionMatches(true, 0, "Bearer ", 0, 7) && value.length() > 7)
                    secrets.add(value.substring(7));
                if (value.regionMatches(true, 0, "Basic ", 0, 6) && value.length() > 6)
                    secrets.add(value.substring(6));
            }
        });
        secrets.sort(Comparator.comparingInt(String::length).reversed());
        return secrets;
    }

    private static String safe(String value, List<String> secrets) {
        for (String secret : secrets) value = value.replace(secret, "[REDACTED]");
        value = value.replaceAll("AIza[0-9A-Za-z_-]{20,}", "[REDACTED]");
        value = value.replaceAll("(?i)\\bBearer\\s+\\S+", "Bearer [REDACTED]");
        // Includes newlines, ANSI escape characters and bidirectional formatting controls.
        value = value.replaceAll("[\\p{Cc}\\p{Cf}]", " ").replaceAll("\\s+", " ").trim();
        return value.length() <= 1000 ? value : value.substring(0, 1000) + "...";
    }
}
