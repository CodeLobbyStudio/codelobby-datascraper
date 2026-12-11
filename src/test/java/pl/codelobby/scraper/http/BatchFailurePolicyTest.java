package pl.codelobby.scraper.http;

import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.ai.GenerationRejectedException;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.batch.BatchFailurePolicy;
import pl.codelobby.scraper.batch.BatchReport;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class BatchFailurePolicyTest {
    final JsonFiles json = new JsonFiles();
    @Test void pausesOnRateLimitsAuthenticationAndServerFailuresInSourceAndAiStages() {
        for (int status : new int[]{401, 403, 429, 500, 503}) {
            for (var stage : new PipelineService.Stage[]{PipelineService.Stage.FETCH, PipelineService.Stage.GENERATE}) {
                var api = HttpApiException.from(status, URI.create("https://example.invalid"), Map.of(), new byte[0], json);
                var failure = new PipelineService.Failure(stage, Path.of("report.json"), "fixture", api);
                assertEquals(BatchReport.Result.PAUSED, BatchFailurePolicy.classify(failure), stage + " " + status);
            }
        }
    }
    @Test void distinguishesUnavailableSourceTaskFromUnavailableAiModel() throws Exception {
        var missing = HttpApiException.from(404, URI.create("https://example.invalid"), Map.of(), new byte[0], json);
        assertEquals(BatchReport.Result.FAILED, BatchFailurePolicy.classify(
                new PipelineService.Failure(PipelineService.Stage.FETCH, Path.of("report.json"), "fixture", new IOException("wrapped", missing))));
        assertEquals(BatchReport.Result.PAUSED, BatchFailurePolicy.classify(
                new PipelineService.Failure(PipelineService.Stage.GENERATE, Path.of("report.json"), "fixture",
                        new GenerationRejectedException("editorial", "fixture", json.tree("{}"), missing))));
    }
    @Test void storagePermissionFailurePausesEvenDuringFetching() {
        var failure = new PipelineService.Failure(PipelineService.Stage.FETCH, Path.of("report.json"), "fixture",
                new java.nio.file.AccessDeniedException("fixture"));
        assertEquals(BatchReport.Result.PAUSED, BatchFailurePolicy.classify(failure));
    }
    @Test void serviceErrorsPauseButPerCandidateOutputLimitDoesNotConsumeTheWholeBatch() throws Exception {
        for (var reason : java.util.List.of(pl.codelobby.scraper.ai.AiResponseException.Reason.PROVIDER_ERROR,
                pl.codelobby.scraper.ai.AiResponseException.Reason.OUTPUT_LIMIT)) {
            var cause = new pl.codelobby.scraper.ai.AiResponseException(reason, json.tree("{}"));
            var rejected = new GenerationRejectedException("cases", "fixture", json.tree("{}"), cause);
            var failure = new PipelineService.Failure(PipelineService.Stage.GENERATE, Path.of("report.json"), "fixture", rejected);
            assertEquals(reason == pl.codelobby.scraper.ai.AiResponseException.Reason.PROVIDER_ERROR
                    ? BatchReport.Result.PAUSED : BatchReport.Result.FAILED, BatchFailurePolicy.classify(failure));
        }
    }
}
