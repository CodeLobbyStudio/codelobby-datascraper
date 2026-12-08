package pl.codelobby.scraper.model;

import java.util.List;

public record ValidationReport(List<Check> checks, List<String> warnings) {
    public ValidationReport { checks = List.copyOf(checks); warnings = List.copyOf(warnings); }
    public enum Status { PASSED, FAILED, NOT_RUN }
    public record Check(String name, Status status, List<String> details) {
        public Check { details = List.copyOf(details); }
    }
    public boolean hasFailures() { return checks.stream().anyMatch(c -> c.status() == Status.FAILED); }
}
