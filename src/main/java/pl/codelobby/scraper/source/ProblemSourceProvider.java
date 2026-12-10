package pl.codelobby.scraper.source;

import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.net.URI;
import java.time.Clock;
import java.util.Objects;

/** Factory for a source and its matching normalizer. Registered using ServiceLoader. */
public interface ProblemSourceProvider {
    String id();
    boolean supports(URI url);
    String resolveReference(String reference);
    Adapter configure(JsonTransport transport, JsonFiles json, Clock clock);

    record Adapter(ProblemSource source, ProblemNormalizer normalizer) {
        public Adapter { Objects.requireNonNull(source); Objects.requireNonNull(normalizer); }
    }
}
