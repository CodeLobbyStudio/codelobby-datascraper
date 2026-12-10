package pl.codelobby.scraper.ai;

import pl.codelobby.scraper.app.DraftService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Shared immutable preservation prompt and optional user requirements. */
public final class GenerationInstructions {
    private GenerationInstructions() {}
    public static String load(Path extra) throws IOException {
        String prompt;
        try (var stream = GenerationInstructions.class.getResourceAsStream("/prompts/" + DraftService.PROMPT_VERSION + ".txt")) {
            if (stream == null) throw new IOException("Bundled prompt missing");
            prompt = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (extra != null) {
            if (Files.size(extra) > 32000) throw new IllegalArgumentException("Additional prompt exceeds 32 KiB");
            prompt += "\nAdditional editorial requirements (preserve all rules above):\n" + Files.readString(extra, StandardCharsets.UTF_8);
        }
        return prompt;
    }
}
