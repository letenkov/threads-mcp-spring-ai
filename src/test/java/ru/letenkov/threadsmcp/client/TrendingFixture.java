package ru.letenkov.threadsmcp.client;

import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import ru.letenkov.threadsmcp.client.TrendingTopicsClient.Response;
import ru.letenkov.threadsmcp.token.AppAccessToken;

import static org.mockito.Mockito.mock;

/** In-memory exchange for the test catalog. No environment, files or network. */
public final class TrendingFixture {
    public static final List<String> COUNTRIES = TrendingTopicsPayload.COUNTRIES;
    public static final String MARKER = "private-fixture-marker";
    public final AtomicInteger owners = new AtomicInteger();
    public final AtomicInteger sends = new AtomicInteger();
    private final MetaQuotas quotas;
    private final TrendingTopicsClient client;
    private volatile Response response = new Response(200, null, "{\"trends\":[]}");

    public TrendingFixture(Clock clock) {
        quotas = new MetaQuotas(clock);
        client = new TrendingTopicsClient(quotas, mock(AppAccessToken.class), (uri, app, deadline) -> {
            sends.incrementAndGet();
            if (response == null) {
                throw new HttpTimeoutException(MARKER);
            }
            return response;
        });
    }

    public void respond(int status, String body) {
        response = new Response(status, "5", body);
    }

    public void timeout() {
        response = null;
    }

    public List<Map<String, String>> list(String country) {
        var budget = new ReadDeadline(Duration.ofSeconds(5), System::nanoTime);
        return client
                .list(country, budget, deadline -> quotas.dispatchThreads(deadline, owners::incrementAndGet))
                .stream()
                .map(topic -> topic.description() == null
                        ? Map.of("trendId", topic.trendId(), "title", topic.title())
                        : Map.of(
                                "trendId", topic.trendId(), "title", topic.title(), "description", topic.description()))
                .toList();
    }
}
