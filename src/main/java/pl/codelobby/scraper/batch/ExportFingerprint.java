package pl.codelobby.scraper.batch;

import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;

/** Detect missing/modified completed exports before counting them during resume. */
final class ExportFingerprint {
    private ExportFingerprint() {}
    static String calculate(Path path, JsonFiles json) throws IOException {
        if (Files.isSymbolicLink(path)) throw new IOException("Export must not be a symbolic link");
        if (Files.isRegularFile(path)) return JsonFiles.sha256(Files.readAllBytes(path));
        if (!Files.isDirectory(path)) throw new IOException("Completed export is missing: " + path);
        var hashes = new TreeMap<String, String>();
        try (var files = Files.walk(path)) {
            for (Path file : files.toList()) {
                if (Files.isSymbolicLink(file)) throw new IOException("Export must not contain symbolic links");
                if (Files.isRegularFile(file)) hashes.put(path.relativize(file).toString(), JsonFiles.sha256(Files.readAllBytes(file)));
            }
        }
        if (hashes.isEmpty()) throw new IOException("Completed export is empty");
        return json.hash(hashes);
    }
}
