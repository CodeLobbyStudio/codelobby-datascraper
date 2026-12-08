package pl.codelobby.scraper.ai;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.TreeMap;

/** Registry and factory lookup; backend implementations own their protocol, credentials and defaults. */
public final class BackendRegistry {
    private final Map<String, AiBackendProvider> providers;
    public BackendRegistry(Collection<AiBackendProvider> providers) {
        var indexed = new TreeMap<String, AiBackendProvider>();
        for (var provider : providers) {
            if (!provider.id().matches("[a-z][a-z0-9-]*")) throw new IllegalArgumentException("Invalid backend ID");
            if (indexed.putIfAbsent(provider.id(), provider) != null)
                throw new IllegalArgumentException("Duplicate AI backend: " + provider.id());
        }
        if (indexed.isEmpty()) throw new IllegalArgumentException("No AI backends registered");
        this.providers = java.util.Collections.unmodifiableMap(indexed);
    }
    public static BackendRegistry discover() {
        return new BackendRegistry(ServiceLoader.load(AiBackendProvider.class).stream().map(ServiceLoader.Provider::get).toList());
    }
    public AiBackendProvider require(String id) {
        var provider = providers.get(id);
        if (provider == null) throw new IllegalArgumentException("Unknown AI backend '" + id + "'. Available: " + String.join(", ", providers.keySet()));
        return provider;
    }
    public List<AiBackendProvider> providers() { return List.copyOf(providers.values()); }
}
