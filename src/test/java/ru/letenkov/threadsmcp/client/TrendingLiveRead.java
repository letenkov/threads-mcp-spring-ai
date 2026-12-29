package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.TrendingTopicsPayload.Topic;

/** Private STDIO preview, scoped to one explicitly supplied test token. */
final class TrendingLiveRead {
    private static final String ENDPOINT = "https://graph.threads.com/v1.0/trending_topics?country_code=";
    private static final int LIMIT = 1024 * 1024;
    private final String token;
    private final HttpClient client;
    private final MetaQuota budget;
    private final TrendAccess access;

    TrendingLiveRead(String token, HttpClient client, Clock clock) {
        if (!validToken(token)) {
            throw new IllegalArgumentException("Set THREADS_TRENDS_TEST_TOKEN");
        }
        this.token = token;
        this.client = client;
        this.budget = new MetaQuota(clock, 5);
        this.access = new TrendAccess(clock);
    }

    static boolean validToken(String token) {
        return token != null && token.matches("[!-~]{1,8192}");
    }

    List<Topic> list(String country) {
        if (country == null || !TrendingTopicsPayload.COUNTRIES.contains(country)) {
            throw new Failure(Code.INVALID_ARGUMENT);
        }
        var deadline = new ReadDeadline(Duration.ofSeconds(15), System::nanoTime);
        return deadline.await(() -> send(country, deadline));
    }

    private synchronized List<Topic> send(String country, ReadDeadline deadline) {
        access.acquire(budget, deadline);
        var request = HttpRequest.newBuilder(URI.create(ENDPOINT + country))
                .timeout(Duration.ofSeconds(12))
                .header("Authorization", "Bearer " + token)
                .GET()
                .build();
        try {
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    throw new Failure(Code.UPSTREAM_ERROR);
                }
                var bytes = body.readNBytes(LIMIT + 1);
                var json = bytes.length > LIMIT
                        ? null
                        : TrendingTopicsPayload.parse(new String(bytes, StandardCharsets.UTF_8));
                if (status != 200 || (json != null && json.has("error"))) {
                    var retry = response.headers().firstValue("Retry-After").orElse(null);
                    throw access.rejection(status, json, retry);
                }
                var topics = TrendingTopicsPayload.topics(json, country);
                for (var topic : topics) {
                    if (topic.title().contains(token)
                            || topic.trendId().contains(token)
                            || (topic.description() != null
                                    && topic.description().contains(token))) {
                        throw new Failure(Code.UPSTREAM_ERROR);
                    }
                }
                return topics;
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new Failure(Code.UPSTREAM_TIMEOUT);
        } catch (HttpTimeoutException timeout) {
            throw new Failure(Code.UPSTREAM_TIMEOUT);
        } catch (IOException failed) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
    }
}
