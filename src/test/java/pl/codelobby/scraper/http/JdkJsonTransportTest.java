package pl.codelobby.scraper.http;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.codelobby.scraper.io.JsonFiles;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class JdkJsonTransportTest {
    private HttpServer server;
    private HttpClient client;
    private final JsonFiles json = new JsonFiles();
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); server.start();
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    }
    @AfterEach void stop() { if (server != null) server.stop(0); if (client != null) client.close(); }
    private URI url() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/test"); }
    private JdkJsonTransport transport(int attempts) { return new JdkJsonTransport(client, json, Duration.ofSeconds(2), attempts, 0); }

    @Test void retriesRateLimitAndReadsJson() throws Exception {
        var calls = new AtomicInteger();
        server.createContext("/test", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Retry-After", "0");
            byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(calls.incrementAndGet() == 1 ? 429 : 200, body.length);
            exchange.getResponseBody().write(body); exchange.close();
        });
        assertTrue(transport(2).post(url(), Map.of(), json.tree("{}")).path("ok").asBoolean());
        assertEquals(2, calls.get());
    }
    @Test void refusesHtmlAndDoesNotExposeErrorBodies() throws Exception {
        server.createContext("/test", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] body = "private-server-data".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(403, body.length); exchange.getResponseBody().write(body); exchange.close();
        });
        var error = assertThrows(IOException.class, () -> transport(1).post(url(), Map.of("Authorization", "Bearer test-key"), json.tree("{}")));
        assertTrue(error.getMessage().contains("403"));
        assertFalse(error.getMessage().contains("private-server-data"));
        assertFalse(error.getMessage().contains("test-key"));
    }
    @Test void showsGoogleErrorDetailsWithoutLeakingApiKeyOrRetrying() throws Exception {
        var calls = new AtomicInteger();
        server.createContext("/test", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = """
                    {"error":{"code":503,"status":"UNAVAILABLE","message":"Service unavailable for test-api-key.",
                    "details":[{"private":"do-not-log-this"}]}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(503, body.length);
            exchange.getResponseBody().write(body); exchange.close();
        });
        var error = assertThrows(HttpApiException.class,
                () -> transport(1).post(url(), Map.of("x-goog-api-key", "test-api-key"), json.tree("{}")));
        assertEquals(503, error.statusCode());
        assertTrue(error.getMessage().contains("status=UNAVAILABLE"));
        assertTrue(error.getMessage().contains("Service unavailable for [REDACTED]."));
        assertFalse(error.getMessage().contains("test-api-key"));
        assertFalse(error.getMessage().contains("do-not-log-this"));
        assertEquals(1, calls.get());
    }
    @Test void rejectsSuccessfulHtmlInsteadOfParsingChallengePage() throws Exception {
        server.createContext("/test", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, 0); exchange.close();
        });
        assertThrows(IOException.class, () -> transport(1).post(url(), Map.of(), json.tree("{}")));
    }
    @Test void doesNotFollowRedirectWithAuthorization() throws Exception {
        var redirected = new AtomicInteger();
        server.createContext("/test", exchange -> {
            exchange.getResponseHeaders().set("Location", "/secret"); exchange.sendResponseHeaders(302, -1); exchange.close();
        });
        server.createContext("/secret", exchange -> { redirected.incrementAndGet(); exchange.close(); });
        assertThrows(IOException.class, () -> transport(1).post(url(), Map.of("Authorization", "Bearer test-key"), json.tree("{}")));
        assertEquals(0, redirected.get());
    }
    @Test void refusesLongRetryAfterWithoutSleeping() throws Exception {
        server.createContext("/test", exchange -> {
            exchange.getResponseHeaders().set("Retry-After", "3600"); exchange.sendResponseHeaders(429, -1); exchange.close();
        });
        assertTimeout(Duration.ofSeconds(2), () -> assertThrows(IOException.class,
                () -> transport(2).post(url(), Map.of(), json.tree("{}"))));
    }
    @Test void boundsAStalledResponseBody() throws Exception {
        server.createContext("/test", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write('{'); exchange.getResponseBody().flush();
            // Headers arrive, but no complete JSON body follows before the deadline.
        });
        var shortDeadline = new JdkJsonTransport(client, json, Duration.ofMillis(150), 1, 0);
        var error = assertTimeout(Duration.ofSeconds(2), () -> assertThrows(HttpTransportException.class,
                () -> shortDeadline.post(url(), Map.of(), json.tree("{}"))));
        assertEquals(HttpTransportException.Reason.TIMEOUT, error.reason());
    }
    @Test void connectionFailureIdentifiesServiceWithoutExposingCredentials() {
        URI endpoint = url(); server.stop(0);
        var error = assertThrows(HttpTransportException.class,
                () -> transport(1).post(endpoint, Map.of("Authorization", "Bearer private-test-key"), json.tree("{}")));
        assertEquals(HttpTransportException.Reason.CONNECTION_FAILED, error.reason());
        assertTrue(error.getMessage().contains("Cannot connect to 127.0.0.1:" + endpoint.getPort()));
        assertFalse(error.getMessage().contains("private-test-key"));
    }
}
