package pl.codelobby.scraper.ai;

import pl.codelobby.scraper.http.JsonTransport;
import pl.codelobby.scraper.io.JsonFiles;
import java.util.function.Function;

/** Service Provider Interface. Register an adapter through META-INF/services, without editing the CLI. */
public interface AiBackendProvider {
    String id();
    String defaultModel();
    Backend configure(BackendSettings settings, JsonTransport transport, JsonFiles json,
                      Function<String, String> environment);

    record Backend(BackendIdentity identity, ProblemEnricher enricher) {
        public Backend { java.util.Objects.requireNonNull(identity); java.util.Objects.requireNonNull(enricher); }
    }
}
