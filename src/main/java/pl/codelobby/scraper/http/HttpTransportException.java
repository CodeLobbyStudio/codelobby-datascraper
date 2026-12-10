package pl.codelobby.scraper.http;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpTimeoutException;

/** Controlled diagnostics: no request headers, URL credentials, response body or cause text. */
public final class HttpTransportException extends IOException {
    public enum Reason { CONNECTION_FAILED, TIMEOUT, INVALID_RESPONSE, TRANSPORT_ERROR }
    private final Reason reason;

    public HttpTransportException(Reason reason, URI endpoint, Throwable cause) {
        super(message(reason, endpoint), cause);
        this.reason = reason;
    }

    public Reason reason() { return reason; }

    static HttpTransportException fromFailure(URI endpoint, Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 20; depth++, current = current.getCause()) {
            if (current instanceof HttpTimeoutException)
                return new HttpTransportException(Reason.TIMEOUT, endpoint, failure);
            if (current instanceof ConnectException)
                return new HttpTransportException(Reason.CONNECTION_FAILED, endpoint, failure);
        }
        return new HttpTransportException(Reason.TRANSPORT_ERROR, endpoint, failure);
    }

    private static String message(Reason reason, URI endpoint) {
        String address = endpoint.getHost() + (endpoint.getPort() < 0 ? "" : ":" + endpoint.getPort());
        return switch (reason) {
            case CONNECTION_FAILED -> "Cannot connect to " + address
                    + "; check that the service is running and the configured endpoint is correct";
            case TIMEOUT -> "HTTP deadline exceeded for " + address;
            case INVALID_RESPONSE -> "Expected a complete JSON response from " + address;
            case TRANSPORT_ERROR -> "HTTP transport failed for " + address;
        };
    }
}
