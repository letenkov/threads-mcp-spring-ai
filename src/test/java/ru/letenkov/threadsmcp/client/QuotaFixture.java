package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

public class QuotaFixture {
    private volatile Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer upstream =
            MockRestServiceServer.bindTo(builder).build();

    @Bean
    SimpleMeterRegistry fixtureMeters() {
        return new SimpleMeterRegistry();
    }

    @Bean
    Clock fixtureClock() {
        return new TestClock(() -> now);
    }

    public static ApiErrorMapper.Failure failure(int status) {
        return ApiErrorMapper.map(status, null, null, Clock.systemUTC());
    }

    @Bean
    @Primary
    ThreadsApiClient client(Clock clock) {
        var timeout = Duration.ofSeconds(5);
        var config = new ThreadsProperties("fixture-secret", "42", "v1.0", timeout, timeout);
        return new ThreadsApiClient(config, builder.build(), clock);
    }

    // Configure the mock-backed client before the first read. The production factory creates a real HTTP client.
    public void loadLimits(ThreadsApiClient client, int slots, int retries) {
        ReflectionTestUtils.setField(client, "quotas", new MetaQuotas(fixtureClock(), slots, retries));
    }

    public int availableSlots(ThreadsApiClient client) {
        return client.quotas().reads().availablePermits();
    }

    public void advance(Duration elapsed) {
        now = now.plus(elapsed);
    }

    public void expectReads(ResponseCreator response) {
        upstream.expect(
                        ExpectedCount.manyTimes(),
                        requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/")))
                .andRespond(response);
    }

    public void expectOwner() {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/me?")))
                .andRespond(withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON));
    }

    public void expectKeywordSearch(String encodedAfter, String response) {
        String url = "https://graph.threads.net/v1.0/keyword_search?q=Example"
                + "&search_mode=KEYWORD&search_type=RECENT"
                + "&fields=id,text,timestamp,permalink,media_type,has_replies,username&limit=5";
        if (encodedAfter != null) {
            url += "&after=" + encodedAfter;
        }
        upstream.expect(requestTo(url))
                .andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
    }

    public void expectUnavailablePost() {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/0?")))
                .andRespond(withRawStatus(400)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":100,\"error_subcode\":33}}"));
    }

    public void expectMissing(String path) {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/" + path + "?")))
                .andRespond(withRawStatus(404).body("private-upstream-marker"));
    }

    public void expectProfileRateLimit() {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/me?")))
                .andRespond(withRawStatus(429).header("Retry-After", "60"));
    }

    public void expectOwnerFailure() {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/me?")))
                .andRespond(withRawStatus(503));
    }

    public void expectOwnerBadRequest() {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/me?")))
                .andRespond(withRawStatus(400));
    }

    public void expectPost(int status) {
        upstream.expect(requestTo(org.hamcrest.Matchers.startsWith("https://graph.threads.net/v1.0/123?")))
                .andRespond(
                        switch (status) {
                            case 200 -> withSuccess("{\"id\":\"123\"}", MediaType.APPLICATION_JSON);
                            case 429 -> withRawStatus(429).header("Retry-After", "60");
                            default -> withRawStatus(status);
                        });
    }

    public void verifyAndReset() {
        upstream.verify();
        upstream.reset();
    }
}
