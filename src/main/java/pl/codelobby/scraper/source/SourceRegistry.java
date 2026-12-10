package pl.codelobby.scraper.source;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.TreeMap;

/** Resolves identifiers and supported URLs locally, before any network request. */
public final class SourceRegistry {
    private final Map<String, ProblemSourceProvider> providers;

    public SourceRegistry(Collection<ProblemSourceProvider> providers) {
        var index = new TreeMap<String, ProblemSourceProvider>();
        for (var provider : providers) {
            if (!provider.id().matches("[a-z][a-z0-9-]*") || index.putIfAbsent(provider.id(), provider) != null)
                throw new IllegalArgumentException("Invalid or duplicate source ID");
        }
        if (index.isEmpty()) throw new IllegalArgumentException("No sources registered");
        this.providers = Map.copyOf(index);
    }

    public static SourceRegistry discover() {
        return new SourceRegistry(ServiceLoader.load(ProblemSourceProvider.class).stream().map(ServiceLoader.Provider::get).toList());
    }

    public ProblemSourceProvider require(String id) {
        var provider = providers.get(id);
        if (provider == null) throw new IllegalArgumentException("Unknown source: " + id);
        return provider;
    }

    public Selection resolve(String source, String reference) {
        if (!source.contains("://")) {
            var provider = require(source);
            if (reference == null || reference.isBlank())
                throw new IllegalArgumentException("Single-task run needs --slug or a task URL in --source");
            return new Selection(provider, provider.resolveReference(reference));
        }
        if (reference != null) throw new IllegalArgumentException("Use a task URL or --slug, not both");
        final URI url;
        try { url = URI.create(source); }
        catch (IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid source URL"); }
        List<ProblemSourceProvider> matches = providers.values().stream().filter(p -> p.supports(url)).toList();
        if (matches.size() != 1) throw new IllegalArgumentException("No unique source adapter for this task URL");
        var provider = matches.getFirst();
        return new Selection(provider, provider.resolveReference(source));
    }

    public record Selection(ProblemSourceProvider provider, String reference) {}
}
