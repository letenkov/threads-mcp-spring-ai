package ru.letenkov.threadsmcp.service;

import java.net.URLEncoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

class PublishingServiceTest {
    private static final String BASE = "https://graph.threads.net/v1.0/";
    private static final String TOKEN = "fixture-secret";
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();
    private final ThreadsApiClient client = client(TOKEN, "");
    private final PublishingService service = new PublishingService(client, "true", false);

    private ThreadsApiClient client(String token, String expected) {
        return new ThreadsApiClient(
                new ThreadsProperties(token, expected, "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30)),
                builder.build());
    }

    @AfterEach
    void verifyRequests() {
        mock.verify();
    }

    private ResponseActions request(HttpMethod verb, String path) {
        return mock.expect(requestTo(BASE + path))
                .andExpect(method(verb))
                .andExpect(header("Authorization", "Bearer " + TOKEN));
    }

    private ResponseActions create(String text, String target) {
        String body = "media_type=TEXT&text=" + URLEncoder.encode(text, StandardCharsets.UTF_8)
                + (target == null ? "" : "&reply_to_id=" + target);
        return request(HttpMethod.POST, "me/threads")
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_FORM_URLENCODED))
                .andExpect(content().string(body));
    }

    private ResponseActions status() {
        return request(HttpMethod.GET, "7001?fields=status");
    }

    private ResponseActions publish() {
        return request(HttpMethod.POST, "me/threads_publish")
                .andExpect(content().string("creation_id=7001"));
    }

    private void ready(String text, String target) {
        create(text, target)
                .andRespond(withSuccess(new ClassPathResource("fixtures/container.json"), MediaType.APPLICATION_JSON));
        status().andRespond(withSuccess(new ClassPathResource("fixtures/ready.json"), MediaType.APPLICATION_JSON));
    }

    private void failure(Code expected, String container, Executable operation) {
        var problem = assertThrows(Failure.class, operation).problem;
        assertEquals(expected, problem.code());
        assertEquals(container, problem.containerId());
        assertFalse(problem.retryable());
        assertFalse(problem.toString().contains(TOKEN));
    }

    @Test
    void disabledBeforeValidationOrHttp() {
        var disabled = new PublishingService(client, "false", false);
        failure(WRITE_DISABLED, null, () -> disabled.create("test"));
        failure(WRITE_DISABLED, null, () -> disabled.reply(null, null));
    }

    @Test
    void sharedModeBlocksStandaloneWritesEvenWithGlobalFlag() {
        var shared = new PublishingService(client, "true", true);
        failure(WRITE_DISABLED, null, () -> shared.create("test"));
        failure(WRITE_DISABLED, null, () -> shared.reply("73", "test"));
    }

    @Test
    void missingToken() {
        var missing = new PublishingService(client("", ""), "true", false);
        failure(NOT_AUTHORIZED, null, () -> missing.create("test"));
    }

    @Test
    void wrongAccountPreventsBothPosts() {
        request(HttpMethod.GET, "me?fields=id,username,name,threads_biography,threads_profile_picture_url")
                .andRespond(withSuccess(new ClassPathResource("fixtures/profile.json"), MediaType.APPLICATION_JSON));
        var wrong = new PublishingService(client(TOKEN, "43"), "true", false);
        failure(PERMISSION_DENIED, null, () -> wrong.reply("123", "test"));
    }

    @Test
    void invalidTextAndTargetsNeverReachHttp() {
        for (String text : new String[] {null, "", " \n\t", "\u00A0", "\t\u00A0", "\uD800", "a".repeat(1001)}) {
            failure(INVALID_ARGUMENT, null, () -> service.create(text));
            failure(INVALID_ARGUMENT, null, () -> service.reply("123", text));
        }
        for (String target : new String[] {null, " ", "123?x=1", "../me", "https://example.org", "1".repeat(33)}) {
            failure(INVALID_ARGUMENT, null, () -> service.reply(target, "test"));
        }
    }

    @Test
    void weightedLengthBeforeAnyRequest() {
        PublishingService.validateText("a".repeat(491) + "🚀😁");
        PublishingService.validateText("a".repeat(492) + "🚀😁");
        assertLength("a".repeat(493) + "🚀😁", 501);
        assertLength("a".repeat(505) + "🚀😁", 513);
        assertLength("я".repeat(501), 501);
        assertLength("😀".repeat(126), 504);
        assertLength("a".repeat(500) + " \nhttps://x.io", 514);
        assertLength("a".repeat(500) + "👩‍💻", 511);
    }

    private void assertLength(String text, int length) {
        for (Executable call : new Executable[] {
            () -> service.create(text), () -> service.reply("123", text), () -> PublishingService.validateCaption(text)
        }) {
            var problem = assertThrows(Failure.class, call).problem;
            assertEquals(Code.TEXT_TOO_LONG, problem.code());
            assertEquals(length, problem.actualLength());
            assertEquals(500, problem.limit());
            assertEquals(length - 500, problem.exceededBy());
            assertFalse(problem.retryable());
            assertFalse(problem.message().contains(text));
        }
    }

    @Test
    void publishExactApprovedTextOnce() {
        String text = "  Привет & +%=?#\n😀  ";
        ready(text, null);
        publish().andRespond(withSuccess(new ClassPathResource("fixtures/published.json"), MediaType.APPLICATION_JSON));
        assertEquals(new PublishingService.PublishedPost("8001", "7001"), service.create(text));
    }

    @Test
    void replyUsesParentOnlyOnCreation() {
        String text = "я".repeat(496) + "😀";
        ready(text, "123");
        publish().andRespond(withSuccess(new ClassPathResource("fixtures/published.json"), MediaType.APPLICATION_JSON));
        assertEquals("8001", service.reply("123", text).postId());
    }

    @Test
    void rejectedCreationStopsBeforeStatus() {
        create("test", null).andRespond(withBadRequest().body(new ClassPathResource("fixtures/token.json")));
        failure(NOT_AUTHORIZED, null, () -> service.create("test"));
    }

    @Test
    void creationTimeoutIsNotRetried() {
        create("test", null).andRespond(withException(new HttpTimeoutException(TOKEN)));
        failure(PUBLISH_OUTCOME_UNKNOWN, null, () -> service.create("test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"id\":\"../me\"}", "{\"id\":\"fixture-secret\"}", "broken"})
    void invalidCreationResultStopsBeforeStatus(String response) {
        create("test", null).andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        failure(PUBLISH_OUTCOME_UNKNOWN, null, () -> service.create("test"));
    }

    @ParameterizedTest
    @CsvSource({
        "IN_PROGRESS,CONTAINER_NOT_READY",
        "EXPIRED,CONTAINER_FAILED",
        "ERROR,CONTAINER_FAILED",
        "PUBLISHED,PUBLISH_OUTCOME_UNKNOWN",
        "unknown,UPSTREAM_ERROR"
    })
    void onlyReadyContainerCanBePublished(String value, Code code) {
        create("test", null)
                .andRespond(withSuccess(new ClassPathResource("fixtures/container.json"), MediaType.APPLICATION_JSON));
        status().andRespond(withSuccess("{\"status\":\"" + value + "\"}", MediaType.APPLICATION_JSON));
        failure(code, "7001", () -> service.create("test"));
    }

    @Test
    void statusTimeoutStopsBeforePublish() {
        create("test", null)
                .andRespond(withSuccess(new ClassPathResource("fixtures/container.json"), MediaType.APPLICATION_JSON));
        status().andRespond(withException(new HttpTimeoutException(TOKEN)));
        failure(UPSTREAM_TIMEOUT, "7001", () -> service.create("test"));
    }

    @Test
    void publishTimeoutReturnsContainerWithoutRetry() {
        ready("test", "123");
        publish().andRespond(withException(new HttpTimeoutException(TOKEN)));
        failure(PUBLISH_OUTCOME_UNKNOWN, "7001", () -> service.reply("123", "test"));
    }

    @ParameterizedTest
    @CsvSource({
        "200,PUBLISH_OUTCOME_UNKNOWN",
        "302,PUBLISH_OUTCOME_UNKNOWN",
        "403,PERMISSION_DENIED",
        "408,PUBLISH_OUTCOME_UNKNOWN",
        "429,RATE_LIMITED",
        "500,PUBLISH_OUTCOME_UNKNOWN",
        "504,PUBLISH_OUTCOME_UNKNOWN"
    })
    void failedPublicationDoesNotReplay(int status, Code expected) {
        ready("test", null);
        publish().andRespond(withRawStatus(status).body("{\"message\":\"fixture-secret\"}"));
        failure(expected, "7001", () -> service.create("test"));
    }
}
