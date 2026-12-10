package pl.codelobby.scraper.export;

import pl.codelobby.scraper.io.JsonFiles;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One target lookup shared by manual export and the complete pipeline. */
public final class ExporterRegistry {
    private final Map<String, ProblemExporter> exporters;
    public ExporterRegistry(Collection<ProblemExporter> exporters) {
        var index = new TreeMap<String, ProblemExporter>();
        for (var exporter : exporters) {
            if (!exporter.profile().matches("[a-z][a-z0-9-]*") || index.putIfAbsent(exporter.profile(), exporter) != null)
                throw new IllegalArgumentException("Invalid or duplicate exporter profile");
        }
        if (index.isEmpty()) throw new IllegalArgumentException("No exporters registered");
        this.exporters = Map.copyOf(index);
    }
    public static ExporterRegistry standard(JsonFiles json) {
        return new ExporterRegistry(List.of(new UniversalJsonExporter(json), new CodeLobbyJavaExporter(json)));
    }
    public ProblemExporter require(String profile) {
        var exporter = exporters.get(profile);
        if (exporter == null) throw new IllegalArgumentException("Unknown export target: " + profile);
        return exporter;
    }
}
