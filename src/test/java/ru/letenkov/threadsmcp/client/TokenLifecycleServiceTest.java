package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleConfiguration;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.TokenLifecycleService;
import ru.letenkov.threadsmcp.token.TokenState;
import ru.letenkov.threadsmcp.token.TokenStore;

import static java.time.Duration.ofDays;
import static java.time.Duration.ofHours;
import static java.time.Duration.ofSeconds;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.RedactionAssertions.assertClean;
import static ru.letenkov.threadsmcp.RedactionAssertions.assertCleanMeters;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.BLOCKED;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.REAUTHORIZE;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.RETRY;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.STORAGE_FAILED;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.UNSUPPORTED;
import static ru.letenkov.threadsmcp.token.TokenLifecycleService.Phase.WAITING;

@ExtendWith(OutputCaptureExtension.class)
class TokenLifecycleServiceTest {
    private static final Instant START = Instant.parse("2026-03-01T00:00:00Z");
    private static final String OLD = "synthetic-old";
    private static final String NEW = "synthetic-new";
    private static final String BASE = "https://graph.threads.net/";
    private static final Duration INTERVAL = ofHours(6);
    private final AtomicReference<Instant> now = new AtomicReference<>(START);
    private final Clock clock = new TestClock(now::get);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();
    private final ThreadsApiClient api = new ThreadsApiClient(
            new ThreadsProperties("manual", "42", "v1.0", ofSeconds(5), ofSeconds(30)), builder.build(), clock);
    private final AtomicReference<TokenState> active = new AtomicReference<>(state(ofDays(2), ofDays(7)));
    private final CountDownLatch saved = new CountDownLatch(1);
    private final List<TokenState> writes = new ArrayList<>();
    private boolean diskFailure;
    private final TokenStore store = new TokenStore() {
        public Optional<TokenState> load() {
            return Optional.ofNullable(writes.isEmpty() ? null : writes.getLast());
        }

        public void save(TokenState state) throws IOException {
            assertEquals(OLD, active.get().accessToken());
            if (diskFailure) {
                throw new IOException("sensitive path " + NEW);
            }
            writes.add(state);
            saved.countDown();
        }

        public void close() {}
    };
    private final TokenLifecycleService service = service(true);

    private TokenLifecycleService service(boolean auto) {
        var settings = new TokenLifecycleProperties(
                true,
                auto,
                false,
                7,
                INTERVAL,
                TokenLifecycleProperties.Storage.FILE,
                java.nio.file.Path.of("fixture").toAbsolutePath().toString(),
                TokenState.Kind.LONG,
                List.of(ofDays(7), ofDays(3), ofDays(1)));
        return new TokenLifecycleService(settings, clock, api, store, active);
    }

    private TokenState state(Duration age, Duration remaining) {
        return new TokenState(OLD, TokenState.Kind.LONG, START.minus(age), START.plus(remaining), null, null);
    }

    private ResponseActions refresh() {
        return mock.expect(requestTo(BASE + "refresh_access_token?grant_type=th_refresh_token&access_token=" + OLD))
                .andExpect(headerDoesNotExist("Authorization"));
    }

    private void candidate() {
        refresh()
                .andRespond(withSuccess(
                        """
                {"access_token":"synthetic-new","token_type":"bearer","expires_in":5183944}
                """,
                        MediaType.APPLICATION_JSON));
    }

    private ResponseActions profile(String token) {
        return mock.expect(requestTo(BASE + "v1.0/me?fields=id")).andExpect(header("Authorization", "Bearer " + token));
    }

    private void owner(String token) {
        profile(token).andRespond(withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON));
    }

    @AfterEach
    void verify(CapturedOutput output) {
        mock.verify();
        String signals = output.getAll() + service.diagnostics();
        assertFalse(signals.contains(OLD));
        assertFalse(signals.contains(NEW));
    }

    @Test
    void refreshWindowAndStaleRejection() {
        var old = active.get();
        candidate();
        owner(NEW);
        now.set(START.minusSeconds(1));
        service.check();
        assertEquals(START, service.nextCheck());
        now.set(START);
        service.check();
        assertSame(writes.getFirst(), active.get());
        assertEquals(NEW, active.get().accessToken());
        assertEquals(START, service.diagnostics().lastRefreshedAt());
        service.authorizationRejected(old);
        assertEquals(WAITING, service.diagnostics().phase());
        service.authorizationRejected(active.get());
        assertTrue(service.diagnostics().reauthorizationRequired());
        assertNull(service.nextCheck());
    }

    @Test
    void minimumAgeAndConcurrentChecks() throws Exception {
        active.set(state(ofDays(1).minusSeconds(1), ofDays(2)));
        candidate();
        owner(NEW);
        service.check();
        assertTrue(writes.isEmpty());
        assertEquals(START.plusSeconds(1), service.nextCheck());
        now.set(service.nextCheck());
        checkConcurrently();
        assertEquals(1, writes.size());
        assertEquals(NEW, active.get().accessToken());
    }

    @Test
    void concurrentChecksRespectRetryAfterAndRotateOnce() throws Exception {
        var original = active.get();
        refresh().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120"));
        candidate();
        owner(NEW);

        service.check();
        assertEquals(RETRY, service.diagnostics().phase());
        assertEquals(START.plusSeconds(120), service.nextCheck());
        now.set(START.plusSeconds(119));
        checkConcurrently();
        assertSame(original, active.get());
        assertTrue(writes.isEmpty());
        assertEquals(START.plusSeconds(120), service.nextCheck());

        now.set(START.plusSeconds(120));
        checkConcurrently();
        assertEquals(1, writes.size());
        assertSame(writes.getFirst(), active.get());
        assertEquals(NEW, active.get().accessToken());
        assertEquals(WAITING, service.diagnostics().phase());
    }

    private void checkConcurrently() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var start = new CountDownLatch(1);
            List<Future<?>> tasks = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                tasks.add(pool.submit(() -> {
                    start.await();
                    service.check();
                    return null;
                }));
            }
            start.countDown();
            for (var task : tasks) {
                task.get(5, TimeUnit.SECONDS);
            }
        }
    }

    @Test
    void warningThresholdsWithoutRotation(CapturedOutput output) {
        var manual = service(false);
        for (int day : List.of(0, 4, 6, 7)) {
            now.set(START.plus(ofDays(day)));
            manual.check();
            manual.check();
        }
        String messages = output.getAll();
        assertEquals(
                3,
                messages.lines().filter(line -> line.contains("expires within")).count());
        for (String value : List.of("PT168H", "PT72H", "PT24H")) {
            assertTrue(messages.contains(value));
        }
        assertEquals(
                1, messages.lines().filter(line -> line.contains("REAUTHORIZE")).count());
        assertNull(manual.nextCheck());
    }

    @Test
    void missedWarningsOnlyEmitMostUrgent(CapturedOutput output) {
        now.set(START.plus(ofDays(6)));
        service(false).check();
        assertTrue(output.getAll().contains("PT24H"));
        assertFalse(output.getAll().contains("PT72H"));
        assertFalse(output.getAll().contains("PT168H"));
    }

    @Test
    void unknownDatesNeverCauseNetworkCalls(CapturedOutput output) {
        active.set(new TokenState(OLD, TokenState.Kind.LONG, null, null, null, null));
        service.check();
        service.check();
        assertEquals(UNSUPPORTED, service.diagnostics().phase());
        assertNull(service.nextCheck());
        assertEquals(
                1,
                output.getAll()
                        .lines()
                        .filter(line -> line.contains("available metadata"))
                        .count());
    }

    @Test
    void failedRefreshAndExpiryKeepSensitiveValuesOutOfDiagnostics(CapturedOutput output) {
        String upstream = "private-refresh-response";
        String[] markers = {OLD, NEW, upstream};
        var meters = new SimpleMeterRegistry();
        try {
            service.bindMetrics(meters);
            refresh()
                    .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
                            .header("Retry-After", "120")
                            .body(upstream + OLD + NEW));
            service.check();
            assertEquals(RETRY, service.diagnostics().phase());
            assertEquals(
                    1,
                    meters.get("threads_token_refresh_failures_total").counter().count());
            assertClean("refresh diagnostics", service.diagnostics().toString(), markers);
            assertCleanMeters(meters, markers);

            now.set(active.get().expiresAt());
            service.check();
            assertEquals(REAUTHORIZE, service.diagnostics().phase());
            assertEquals(1, meters.get("threads_token_refresh_total").counter().count());
            assertClean("expiry diagnostics", service.diagnostics().toString(), markers);
            assertCleanMeters(meters, markers);
        } finally {
            meters.close();
        }
        assertClean("lifecycle logs", output.getAll(), markers);
    }

    @Test
    void expiredTokenNeverRefreshes() {
        now.set(active.get().expiresAt());
        service.check();
        assertEquals(REAUTHORIZE, service.diagnostics().phase());
        assertNull(service.nextCheck());
    }

    @Test
    void retryAfterAndThreeAttemptLimit() {
        for (int i = 0; i < 3; i++) {
            refresh().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "120"));
        }
        for (int i = 0; i < 3; i++) {
            service.check();
            assertEquals(RETRY, service.diagnostics().phase());
            assertEquals(now.get().plus(i == 2 ? INTERVAL : ofSeconds(120)), service.nextCheck());
            service.check();
            now.set(service.nextCheck());
        }
        assertTrue(writes.isEmpty());
    }

    @Test
    void backoffIncreasesAndChecksOwnerAfterUncertainResponse() {
        refresh().andRespond(withException(new HttpTimeoutException(OLD)));
        owner(OLD);
        refresh().andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        owner(OLD);
        candidate();
        owner(NEW);
        for (int seconds : List.of(30, 60)) {
            service.check();
            long delay = Duration.between(now.get(), service.nextCheck()).getSeconds();
            assertTrue(delay >= seconds && delay < seconds * 1.5);
            now.set(service.nextCheck());
        }
        service.check();
        assertEquals(NEW, active.get().accessToken());
    }

    @Test
    void rateLimitCannotExtendTokenLifetime() {
        active.set(state(ofDays(2), ofSeconds(20)));
        refresh().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "600"));
        service.check();
        assertEquals(active.get().expiresAt(), service.nextCheck());
        now.set(service.nextCheck());
        service.check();
        assertNull(service.nextCheck());
    }

    @Test
    void failedVerificationRetriesOnlyCandidate() {
        candidate();
        profile(NEW).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        owner(NEW);
        service.check();
        assertTrue(writes.isEmpty());
        assertEquals(OLD, active.get().accessToken());
        now.set(service.nextCheck());
        service.check();
        assertEquals(NEW, active.get().accessToken());
    }

    @Test
    void rejectedOwnerCannotReplaceToken() {
        candidate();
        profile(NEW).andRespond(withSuccess("{\"id\":\"43\"}", MediaType.APPLICATION_JSON));
        service.check();
        assertEquals(BLOCKED, service.diagnostics().phase());
        service.check();
        assertTrue(writes.isEmpty());
        assertEquals(OLD, active.get().accessToken());
    }

    @Test
    void authorizationFailureStopsRetries() {
        refresh().andRespond(withBadRequest().body("{\"error\":{\"code\":190}}"));
        service.check();
        assertTrue(service.diagnostics().reauthorizationRequired());
        service.check();
        assertNull(service.nextCheck());
    }

    @Test
    void storageFailureKeepsOldStateAndStopsRotation() {
        diskFailure = true;
        candidate();
        owner(NEW);
        service.check();
        assertEquals(STORAGE_FAILED, service.diagnostics().phase());
        service.check();
        assertEquals(OLD, active.get().accessToken());
        assertTrue(writes.isEmpty());
    }

    @Test
    void diagnosticsAndMetersDoNotExposeTokens() {
        var registry = new SimpleMeterRegistry();
        try {
            service.bindMetrics(registry);
            assertTrue(service.diagnostics().configured());
            assertEquals(
                    ofDays(7).toSeconds(),
                    registry.get("threads_token_expires_in_seconds").gauge().value());
            refresh().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
            candidate();
            profile(NEW).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
            service.check();
            now.set(service.nextCheck());
            service.check();
            assertEquals(
                    2, registry.get("threads_token_refresh_total").counter().count());
            assertEquals(
                    1,
                    registry.get("threads_token_refresh_failures_total")
                            .counter()
                            .count());
            assertEquals(
                    1,
                    registry.get("threads_token_validation_failures_total")
                            .counter()
                            .count());
            assertEquals(
                    1, registry.get("threads_api_auth_errors_total").counter().count());
            registry.getMeters()
                    .forEach(meter -> assertTrue(meter.getId().getTags().isEmpty()));
        } finally {
            registry.close();
        }
    }

    @Test
    void noExpiryGaugeForUnknownLifetime() {
        active.set(new TokenState(OLD, TokenState.Kind.LONG, null, null, null, null));
        var registry = new SimpleMeterRegistry();
        try {
            service.bindMetrics(registry);
            assertNull(registry.find("threads_token_expires_in_seconds").gauge());
        } finally {
            registry.close();
        }
    }

    @Test
    void warningDoesNotBypassRetryAfter() {
        active.set(state(ofDays(2), ofDays(3).plusSeconds(10)));
        refresh().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "300"));
        service.check();
        assertEquals(START.plusSeconds(10), service.nextCheck());
        now.set(service.nextCheck());
        service.check();
        assertEquals(START.plusSeconds(300), service.nextCheck());
    }

    @Test
    void noRefreshWhenMinimumAgeWouldExceedExpiry() {
        active.set(state(ofHours(1), ofHours(2)));
        service.check();
        assertEquals(UNSUPPORTED, service.diagnostics().phase());
        assertEquals(active.get().expiresAt(), service.nextCheck());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void schedulerFollowsSpringContext(boolean enabled) {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setClock(Clock.systemUTC());
        var realClock = Clock.systemUTC();
        now.set(realClock.instant());
        active.set(new TokenState(
                OLD, TokenState.Kind.LONG, now.get().minus(ofDays(2)), now.get().plus(ofDays(5)), null, null));
        if (enabled) {
            candidate();
            owner(NEW);
        }
        new ApplicationContextRunner()
                .withUserConfiguration(TokenLifecycleConfiguration.class)
                .withPropertyValues("threads.token.management-enabled=" + enabled)
                .withBean(TokenLifecycleService.class, () -> service)
                .withBean(ThreadPoolTaskScheduler.class, () -> scheduler)
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    if (enabled) {
                        assertTrue(saved.await(5, TimeUnit.SECONDS));
                    } else {
                        assertTrue(context.getBeansOfType(
                                        org.springframework.scheduling.annotation.SchedulingConfigurer.class)
                                .isEmpty());
                    }
                });
        assertTrue(scheduler.getScheduledThreadPoolExecutor().isShutdown());
    }
}
