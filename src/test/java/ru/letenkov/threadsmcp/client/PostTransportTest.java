package ru.letenkov.threadsmcp.client;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PostTransportTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void droppedResponseDoesNotReplayPost(boolean publish) throws Exception {
        var requests = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getRequestBody().readAllBytes();
                requests.incrementAndGet();
                // Close after receiving the body, without sending even a status line.
            }
        });
        server.start();
        try {
            var transport = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build());
            transport.setReadTimeout(Duration.ofSeconds(5));
            var http = RestClient.builder()
                    .requestFactory((uri, method) -> transport.createRequest(
                            URI.create("http://127.0.0.1:" + server.getAddress().getPort() + uri.getRawPath()), method))
                    .build();
            var api = new ThreadsApiClient(
                    new ThreadsProperties("fixture-secret", "", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(5)),
                    http);
            var failure = assertThrows(ApiErrorMapper.Failure.class, () -> {
                if (publish) {
                    api.publishContainer("7001");
                } else {
                    api.createTextContainer("test", null);
                }
            });
            assertEquals(ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN, failure.problem.code());
            assertEquals(1, requests.get());
        } finally {
            server.stop(0);
        }
    }
}
