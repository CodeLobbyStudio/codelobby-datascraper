package pl.codelobby.scraper.ai;

import java.util.Map;

/** Non-secret settings that affect generation and therefore its cache identity. */
public record BackendIdentity(String provider, String protocolVersion, String endpoint, Map<String, String> settings) {
    public BackendIdentity {
        if (provider == null || !provider.matches("[a-z][a-z0-9-]*")) throw new IllegalArgumentException("Invalid backend ID");
        if (protocolVersion == null || protocolVersion.isBlank() || endpoint == null || endpoint.isBlank())
            throw new IllegalArgumentException("Backend protocol and endpoint are required");
        settings = Map.copyOf(settings);
    }
}
