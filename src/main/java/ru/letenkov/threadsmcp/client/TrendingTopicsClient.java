package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.TrendingTopicsPayload.Topic;
import ru.letenkov.threadsmcp.token.AppAccessToken;

/** Fixture-only boundary. No network implementation, Spring bean or MCP registration. */
final class TrendingTopicsClient {
    private static final String ENDPOINT = "https://graph.threads.com/v1.0/trending_topics?country_code=";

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

    List<Topic> list(String country, ReadDeadline deadline, Consumer<ReadDeadline> verifyOwner) {
        if (country == null || !TrendingTopicsPayload.COUNTRIES.contains(country)) {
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
        JsonNode body = TrendingTopicsPayload.parse(response.body());
        if (status != 200 || (body != null && body.has("error"))) {
            throw quotas.trends().rejection(status, body, response.retryAfter());
        }
        return TrendingTopicsPayload.topics(body, country);
    }
}
