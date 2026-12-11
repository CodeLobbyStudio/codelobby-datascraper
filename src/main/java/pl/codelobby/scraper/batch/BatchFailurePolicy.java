package pl.codelobby.scraper.batch;

import pl.codelobby.scraper.ai.AiConfigurationException;
import pl.codelobby.scraper.ai.GenerationRejectedException;
import pl.codelobby.scraper.ai.AiResponseException;
import pl.codelobby.scraper.app.PipelineService;
import pl.codelobby.scraper.http.HttpApiException;
import pl.codelobby.scraper.http.HttpTransportException;

/** Keep service outages separate from a rejected candidate; do not burn the queue on an outage. */
public final class BatchFailurePolicy {
    private BatchFailurePolicy() {}
    public static BatchReport.Result classify(PipelineService.Failure failure) {
        boolean rejected = false;
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof AiResponseException response && response.reason() == AiResponseException.Reason.PROVIDER_ERROR)
                return BatchReport.Result.PAUSED;
            if (cause instanceof HttpTransportException || cause instanceof AiConfigurationException
                    || cause instanceof java.nio.file.FileSystemException) return BatchReport.Result.PAUSED;
            if (cause instanceof HttpApiException api && (api.statusCode() == 401 || api.statusCode() == 403
                    || api.statusCode() == 429 || api.statusCode() >= 500
                    || failure.stage() == PipelineService.Stage.GENERATE)) return BatchReport.Result.PAUSED;
            rejected |= cause instanceof GenerationRejectedException;
        }
        return switch (failure.stage()) {
            case COMPATIBILITY -> BatchReport.Result.SKIPPED;
            case FETCH, VERIFY -> BatchReport.Result.FAILED;
            case GENERATE -> rejected ? BatchReport.Result.FAILED : BatchReport.Result.PAUSED;
            case EXPORT -> BatchReport.Result.PAUSED;
        };
    }
}
