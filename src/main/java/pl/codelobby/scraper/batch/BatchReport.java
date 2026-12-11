package pl.codelobby.scraper.batch;

import java.util.List;

/** One atomically replaced checkpoint, containing both the queue and completed work. */
public record BatchReport(String schemaVersion, BatchPlan plan, String planSha256, Status status,
                          boolean discovered, List<String> candidates, List<Attempt> attempts,
                          String createdAt, String updatedAt, String message) {
    public enum Status { DISCOVERING, RUNNING, COMPLETED, BUDGET_EXHAUSTED, SOURCE_EXHAUSTED, PAUSED, INTERRUPTED }
    public enum Result { RUNNING, EXPORTED_NEEDS_REVIEW, SKIPPED, FAILED, PAUSED, INTERRUPTED }
    public record Attempt(int number, String reference, Result result, String stage, String directory,
                          String exportPath, String exportSha256, String error) {}
    public BatchReport { candidates = List.copyOf(candidates); attempts = List.copyOf(attempts); }
    public long exportedCount() { return attempts.stream().filter(a -> a.result() == Result.EXPORTED_NEEDS_REVIEW).count(); }
}
