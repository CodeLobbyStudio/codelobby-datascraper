package pl.codelobby.scraper.export;

import pl.codelobby.scraper.io.JsonFiles;
import pl.codelobby.scraper.model.Problem;
import pl.codelobby.scraper.model.ProblemDraft;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;

/** Adapter for the backend's isolated JAVA_METHOD contract, not the Runner submission API. */
public final class CodeLobbyJavaExporter implements ProblemExporter {
    private final JsonFiles json;
    public CodeLobbyJavaExporter(JsonFiles json) { this.json = json; }
    @Override public String profile() { return "codelobby-java-v1"; }

    @Override public void validateSource(Problem problem) {
        JavaEvaluationCompatibility.validate(problem);
        var contract = problem.contract();
        if (!"METHOD".equals(contract.kind()) || contract.parameters().size() > 8)
            throw new IllegalArgumentException("Runner requires a method with at most eight parameters");
        if (!Set.of("EASY", "MEDIUM", "HARD").contains(problem.difficulty()))
            throw new IllegalArgumentException("Unsupported backend difficulty");
        JavaValues.identifier(contract.methodName()); JavaValues.type(contract.returnType());
        for (var parameter : contract.parameters()) {
            JavaValues.identifier(parameter.name()); JavaValues.type(parameter.type());
        }
    }

    @Override public String generationRequirements() {
        return """
                Target: codelobby-java-v1. Runner compares exact, typed return values and array contents.
                It cannot express unordered answers, alternative valid results or floating-point tolerance.
                It cannot inspect mutations to input parameters or execute source-specific custom judges.
                Preserve the ORIGINAL evaluation rules. Never impose an order or choose EXACT merely to fit this target.
                The reviewer must report FAIL or UNCERTAIN if the candidate relies on unsupported evaluation semantics.
                A matching signature is not proof that the original problem is compatible with this target.
                """;
    }

    @Override public Path export(ProblemDraft draft, Path destination) throws IOException {
        validateSource(draft.original());
        var contract = draft.original().contract();
        if (!"JAVA".equals(draft.generation().language())) throw new IllegalArgumentException("JAVA drafts only");
        if (draft.rewrite().tests().stream().anyMatch(t -> t.comparison() != ProblemDraft.Comparison.EXACT))
            throw new IllegalArgumentException("Runner cannot express UNORDERED_ARRAY; export universal-v1 or extend the runner");
        String method = JavaValues.identifier(contract.methodName());
        String returnType = JavaValues.type(contract.returnType());
        var signature = new StringJoiner(", ");
        for (var parameter : contract.parameters())
            signature.add(JavaValues.type(parameter.type()) + " " + JavaValues.identifier(parameter.name()));
        String starter = "public class Solution {\n    public static " + returnType + " " + method + "(" + signature
                + ") {\n        throw new UnsupportedOperationException(\"TODO\");\n    }\n}\n";
        var files = new ArrayList<TaskFile>();
        files.add(new TaskFile("src/Solution.java", "EDITABLE", starter));
        var publicCases = draft.rewrite().tests().stream().filter(t -> t.visibility() == ProblemDraft.Visibility.PUBLIC).toList();
        var hiddenCases = draft.rewrite().tests().stream().filter(t -> t.visibility() == ProblemDraft.Visibility.HIDDEN).toList();
        if (publicCases.isEmpty()) throw new IllegalArgumentException("At least one PUBLIC test required");
        files.add(new TaskFile("tests/PublicTests.java", "VISIBLE_TEST", suite("PublicTests", contract, publicCases)));
        if (!hiddenCases.isEmpty()) files.add(new TaskFile("tests/HiddenTests.java", "HIDDEN_TEST", suite("HiddenTests", contract, hiddenCases)));
        var execution = new Method("Solution", method, contract.parameters().stream().map(p -> JavaValues.type(p.type())).toList(), returnType);
        var language = new Language("JAVA", files, new Tests("PublicTests", publicCases.stream().map(ProblemDraft.TestCase::id).toList(), execution),
                hiddenCases.isEmpty() ? null : new Tests("HiddenTests", hiddenCases.stream().map(ProblemDraft.TestCase::id).toList(), execution));
        String description = description(draft);
        if (description.length() > 20000) throw new IllegalArgumentException("Backend description exceeds 20000 characters");
        var task = new Task(draft.rewrite().title(), description, draft.original().difficulty(), List.of(language));
        Path folder = destination.resolve(JsonFiles.safeId(draft.revisionId()));
        // A complete directory is published once. Never leave a new payload with an old sidecar.
        Files.createDirectories(destination);
        if (Files.exists(folder)) throw new IOException("Export directory already exists; choose a new destination: " + folder);
        Path staging = Files.createTempDirectory(destination, ".export-");
        try {
            json.write(staging.resolve("create-task.json"), task);
            json.write(staging.resolve("draft.json"), draft);
            json.write(staging.resolve("manifest.json"), new Manifest("1.0", profile(), "NEEDS_REVIEW", "create-task.json",
                    json.hash(task), "draft.json", List.of(
                    "Local draft export only. No semantic or execution validation was performed.",
                    "POST /api/tasks creates CUSTOM tasks; an OFFICIAL catalog importer belongs in the backend.",
                    "The method is adapted to public static. Original instance-method source is not directly compatible.",
                    "Description is plain text. Review rendering and task semantics before import.")));
            Files.move(staging, folder);
        } catch (IOException | RuntimeException error) {
            // Only our unpublished staging files are removed, never an existing user export.
            for (String name : List.of("create-task.json", "draft.json", "manifest.json")) Files.deleteIfExists(staging.resolve(name));
            Files.deleteIfExists(staging);
            throw error;
        }
        return folder;
    }

    private String suite(String name, Problem.Contract contract, List<ProblemDraft.TestCase> cases) throws IOException {
        var code = new StringBuilder("import codelobby.testing.Cases;\npublic class " + name
                + " {\n    public static void main(String[] args) throws Exception {\n        try (var tests = new Cases()) {\n");
        for (var test : cases) {
            code.append("            tests.equal(").append(json.compact(test.id())).append(", ")
                    .append(JavaValues.literal(contract.returnType(), test.expected(), json));
            for (int i = 0; i < contract.parameters().size(); i++) {
                String type = contract.parameters().get(i).type();
                // Parentheses make signed scalar literals valid reference-cast operands.
                // The Object cast also prevents String[]/Object... varargs expansion.
                code.append(", (Object) (").append(JavaValues.literal(type, test.arguments().get(i), json)).append(')');
            }
            code.append(");\n");
        }
        return code.append("        }\n    }\n}\n").toString();
    }

    private String description(ProblemDraft draft) throws IOException {
        StringBuilder text = new StringBuilder(draft.rewrite().statement()).append("\n\nExamples:\n");
        for (var example : draft.rewrite().examples()) {
            for (int i = 0; i < draft.original().contract().parameters().size(); i++)
                text.append(draft.original().contract().parameters().get(i).name()).append(" = ")
                        .append(json.compact(example.arguments().get(i))).append('\n');
            text.append("Result: ").append(json.compact(example.expected())).append('\n')
                    .append(example.explanation()).append("\n\n");
        }
        return text.append("Source constraints (unchanged):\n")
                .append(draft.original().contract().constraintsText()).toString();
    }

    public record Task(String title, String description, String difficulty, List<Language> languages) {}
    public record Language(String language, List<TaskFile> files, Tests javaPublicTests,
                           @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
                           Tests javaHiddenTests) {}
    public record TaskFile(String path, String type, String content) {}
    public record Tests(String mainClass, List<String> testIds, Method method) {}
    public record Method(String className, String methodName, List<String> parameterTypes, String returnType) {}
    public record Manifest(String schemaVersion, String targetProfile, String reviewStatus, String payload,
                           String payloadSha256, String provenanceAndValidation, List<String> warnings) {}
}
