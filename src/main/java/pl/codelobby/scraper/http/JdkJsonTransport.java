package pl.codelobby.scraper.http;

import com.fasterxml.jackson.databind.JsonNode;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.List;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class JdkJsonTransport implements JsonTransport {
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private final HttpClient client;
    private final JsonFiles json;
    private final Duration timeout;
    private final int attempts;
    private final long intervalMillis;
    private long lastRequestNanos;

    public JdkJsonTransport(HttpClient client, JsonFiles json, Duration timeout, int attempts, long intervalMillis) {
        if (attempts < 1 || attempts > 5 || intervalMillis < 0 || timeout.isNegative() || timeout.isZero())
            throw new IllegalArgumentException("Invalid HTTP policy");
        this.client = client; this.json = json; this.timeout = timeout;
        this.attempts = attempts; this.intervalMillis = intervalMillis;
    }

    @Override public synchronized JsonNode post(URI uri, Map<String, String> headers, JsonNode body)
            throws IOException, InterruptedException {
        if (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme())
                && ("localhost".equals(uri.getHost()) || "127.0.0.1".equals(uri.getHost()))))
            throw new IllegalArgumentException("HTTPS required outside localhost");
        HttpRequest.Builder request = HttpRequest.newBuilder(uri).timeout(timeout)
                .header("Content-Type", "application/json").header("Accept", "application/json")
                .header("User-Agent", "CodeLobbyScraper/0.2")
                .POST(HttpRequest.BodyPublishers.ofString(json.compact(body)));
        headers.forEach(request::header);
        for (int attempt = 1; attempt <= attempts; attempt++) {
            pace();
            // Ambiguous connection failures are deliberately not retried (especially paid API calls).
            var pending = client.sendAsync(request.build(), info -> new LimitedBodySubscriber());
            HttpResponse<byte[]> response;
            try {
                // Unlike a headers-only timeout, this also bounds a stalled response body.
                response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException failure) {
                pending.cancel(true); throw new HttpTransportException(HttpTransportException.Reason.TIMEOUT, uri, failure);
            } catch (ExecutionException failure) {
                throw HttpTransportException.fromFailure(uri, failure.getCause());
            } catch (InterruptedException interrupted) {
                pending.cancel(true); throw interrupted;
            }
            int status = response.statusCode();
            if (status == 429 || status >= 500) {
                if (attempt < attempts) {
                    long wait = retryDelay(response, attempt);
                    if (wait > 60_000) throw new IOException("Server requested a long retry delay; retry later");
                    Thread.sleep(wait);
                    continue;
                }
            }
            if (status < 200 || status >= 300)
                throw HttpApiException.from(status, uri, headers, response.body(), json);
            String type = response.headers().firstValue("Content-Type").orElse("");
            if (!type.toLowerCase(java.util.Locale.ROOT).contains("json"))
                throw new HttpTransportException(HttpTransportException.Reason.INVALID_RESPONSE, uri, null);
            try { return json.mapper().readTree(response.body()); }
            catch (IOException invalid) { throw new HttpTransportException(HttpTransportException.Reason.INVALID_RESPONSE, uri, invalid); }
        }
        throw new IllegalStateException("Unreachable retry state");
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> result = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return result; }
        @Override public void onSubscribe(Flow.Subscription value) { subscription = value; value.request(1); }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (buffer.remaining() > MAX_BYTES - bytes.size()) {
                    subscription.cancel(); result.completeExceptionally(new IOException("Response exceeds 16 MiB")); return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable error) { result.completeExceptionally(error); }
        @Override public void onComplete() { result.complete(bytes.toByteArray()); }
    }

    private void pace() throws InterruptedException {
        if (lastRequestNanos != 0) {
            long remaining = intervalMillis * 1_000_000L - (System.nanoTime() - lastRequestNanos);
            if (remaining > 0) java.util.concurrent.TimeUnit.NANOSECONDS.sleep(remaining);
        }
        lastRequestNanos = System.nanoTime();
    }

    static long retryDelay(HttpResponse<?> response, int attempt) {
        String value = response.headers().firstValue("Retry-After").orElse("");
        try { return Math.multiplyExact(Math.max(0, Long.parseLong(value)), 1000); }
        catch (NumberFormatException | ArithmeticException ignored) {
            try {
                return Math.max(0, Duration.between(ZonedDateTime.now(),
                        ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME)).toMillis());
            } catch (java.time.DateTimeException invalid) { return Math.min(30_000, 1000L << (attempt - 1)); }
        }
    }
}
