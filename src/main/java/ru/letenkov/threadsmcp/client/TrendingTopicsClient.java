package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.token.AppAccessToken;

/** Fixture-only boundary. No network implementation, Spring bean or MCP registration. */
final class TrendingTopicsClient {
    private static final String ENDPOINT = "https://graph.threads.com/v1.0/trending_topics?country_code=";
    private static final Set<String> COUNTRIES = Set.of("BR", "JP", "TW", "US", "VN");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private final MetaQuotas quotas;
    private final AppAccessToken token;
    private final Exchange exchange;

    TrendingTopicsClient(MetaQuotas quotas, AppAccessToken token, Exchange exchange) {
        this.quotas = Objects.requireNonNull(quotas);
        this.token = Objects.requireNonNull(token);
        this.exchange = Objects.requireNonNull(exchange);
    }

    @FunctionalInterface
    interface Exchange {
        Response get(URI uri, AppAccessToken app, ReadDeadline deadline) throws IOException;
    }

    record Response(int status, String retryAfter, String body) {
        @Override
        public String toString() {
            return "Response[redacted]";
        }
    }

    record Topic(String trendId, String title, String description) {
        @Override
        public String toString() {
            return "Topic[redacted]";
        }
    }

    List<Topic> list(String country, ReadDeadline deadline, Consumer<ReadDeadline> verifyOwner) {
        if (country == null || !COUNTRIES.contains(country)) {
            throw new Failure(Code.INVALID_ARGUMENT);
        }
        URI uri = URI.create(ENDPOINT + country);
        return deadline.await(() -> {
            quotas.trends().check();
            verifyOwner.accept(deadline);
            return quotas.withReadSlot(deadline, () -> {
                quotas.trends().acquire(quotas.threads(), deadline);
                return decode(get(uri, deadline), country);
            });
        });
    }

    private Response get(URI uri, ReadDeadline deadline) {
        try {
            return Objects.requireNonNull(exchange.get(uri, token, deadline));
        } catch (HttpTimeoutException | SocketTimeoutException timeout) {
            throw Failure.transportTimeout();
        } catch (Failure failure) {
            throw new Failure(
                    failure.problem.code() == Code.UPSTREAM_TIMEOUT ? Code.UPSTREAM_TIMEOUT : Code.UPSTREAM_ERROR);
        } catch (IOException | RuntimeException unsafe) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
    }

    private List<Topic> decode(Response response, String country) {
        int status = response.status();
        if (status >= 300 && status < 400) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
        JsonNode body = parse(response.body());
        if (status != 200 || (body != null && body.has("error"))) {
            throw quotas.trends().rejection(status, body, response.retryAfter());
        }
        if (body == null || !body.path("trends").isArray()) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
        var result = new ArrayList<Topic>();
        for (JsonNode item : body.path("trends")) {
            String id = required(item, "trend_id");
            if (!id.matches("[0-9]+")) {
                throw new Failure(Code.UPSTREAM_ERROR);
            }
            String description =
                    country.equals("JP") && !item.has("description") ? null : required(item, "description");
            result.add(new Topic(id, required(item, "title"), description));
        }
        return List.copyOf(result);
    }

    private static JsonNode parse(String text) {
        try {
            return text == null ? null : JSON.readTree(text);
        } catch (JacksonException invalid) {
            // HTTP status still determines the error for an unreadable rejection.
            return null;
        }
    }

    private static String required(JsonNode item, String field) {
        var value = item.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
        return value.asString();
    }
}
