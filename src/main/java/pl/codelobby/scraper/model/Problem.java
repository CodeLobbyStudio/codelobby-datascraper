package pl.codelobby.scraper.model;

import java.util.List;
import java.util.Map;

/** Source-neutral snapshot. Source content is never overwritten by an AI rewrite. */
public record Problem(
        String schemaVersion, String id, Provenance provenance, String title,
        String difficulty, List<String> tags, String statementHtml, String statementText,
        Contract contract, Map<String, String> starterCode, String exampleInputsRaw) {
    public static final String SCHEMA_VERSION = "1.0";

    public Problem {
        tags = List.copyOf(tags);
        starterCode = Map.copyOf(starterCode);
    }

    public record Provenance(String provider, String sourceId, String displayId, String slug,
                             String url, String fetchedAt, String contentSha256, String usageRights) {}

    public record Contract(String kind, String methodName, List<Parameter> parameters,
                           String returnType, String constraintsText, String sourceMetadataJson) {
        public Contract { parameters = List.copyOf(parameters); }
    }

    public record Parameter(String name, String type) {}
}
