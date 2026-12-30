package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

class ThreadsApiClientTest {
    static final String BASE = "https://graph.threads.net/v1.0/";
    static final String TOKEN = "fixture-secret";
    private static final String OUTGOING = "me/replies?fields=id,text,timestamp,permalink,media_type,"
            + "root_post,replied_to,is_reply,is_reply_owned_by_me&limit=";
    private static final String OWN =
            """
            {"id":"101","is_reply":true,"is_reply_owned_by_me":true}
            """;

    final RestClient.Builder builder = RestClient.builder();
    final MockRestServiceServer mock = MockRestServiceServer.bindTo(builder).build();
    final ThreadsApiClient api = client(TOKEN, "");

    ThreadsApiClient client(String token, String expected) {
        var props = new ThreadsProperties(token, expected, "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        assertFalse(props.toString().contains(TOKEN));
        return new ThreadsApiClient(props, builder.build());
    }

    void fixture(String path, String name) {
        mock.expect(requestTo(BASE + path))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(
                        withSuccess(new ClassPathResource("fixtures/" + name + ".json"), MediaType.APPLICATION_JSON));
    }

    @Test
    void outgoingPagesPreserveOrderAndOnlyExposeCursor() {
        mock.expect(requestTo(BASE + OUTGOING + "25"))
                .andExpect(header("Authorization", "Bearer " + TOKEN))
                .andRespond(withSuccess(
                        """
                        {"data":[
                          {"id":"103","is_reply":true,"is_reply_owned_by_me":true,
                           "root_post":{"id":"100"},"replied_to":{"id":"102"},"text":"private-marker",
                           "timestamp":"2026-12-01T10:00:00+0000",
                           "permalink":"https://example.org/103","media_type":"TEXT_POST"},
                          {"id":"104","is_reply":true,"is_reply_owned_by_me":true,
                           "root_post":{"id":"100"},"replied_to":{"id":"100"},"media_type":"IMAGE"},
                          {"id":"105","is_reply":true,"is_reply_owned_by_me":true,"root_post":null,"replied_to":{}}],
                         "paging":{"next":"https://example.org/?access_token=fixture-secret",
                                   "cursors":{"after":"a+/="}}}
                        """,
                        MediaType.APPLICATION_JSON));
        mock.expect(requestTo(BASE + OUTGOING + "1&after=a%2B%2F%3D"))
                .andRespond(withSuccess(
                        """
                        {"data":[],"paging":{"cursors":{"after":"ignored"}}}
                        """,
                        MediaType.APPLICATION_JSON));
        var page = api.myReplies(null, null);
        assertEquals("a+/=", page.nextCursor());
        assertEquals(
                List.of(
                        new ThreadsApiClient.OutgoingReply(
                                "103",
                                "private-marker",
                                "2026-12-01T10:00:00+0000",
                                "https://example.org/103",
                                "TEXT_POST",
                                "100",
                                "102"),
                        new ThreadsApiClient.OutgoingReply("104", null, null, null, "IMAGE", "100", "100"),
                        new ThreadsApiClient.OutgoingReply("105", null, null, null, null, null, null)),
                page.items());
        assertFalse(page.toString().contains("private-marker"));
        assertFalse(JsonMapper.shared().writeValueAsString(page).contains(TOKEN));
        var last = api.myReplies(1, page.nextCursor());
        assertTrue(last.items().isEmpty());
        assertNull(last.nextCursor());
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"id\":\"101\",\"is_reply\":true",
                "\"id\":\"101\",\"is_reply\":true,\"is_reply_owned_by_me\":false",
                "\"id\":\"101\",\"is_reply\":true,\"is_reply_owned_by_me\":\"true\"",
                "\"id\":\"101\",\"is_reply\":false,\"is_reply_owned_by_me\":true",
                "\"id\":\"bad\",\"is_reply\":true,\"is_reply_owned_by_me\":true",
                "\"id\":\"102\",\"is_reply\":true,\"is_reply_owned_by_me\":true,\"replied_to\":{\"id\":\"bad\"}"
            })
    void outgoingRejectsWholePageOnUnverifiedItem(String fields) {
        rejectOutgoing("{\"data\":[" + OWN + ",{" + fields + "}]}");
    }

    private void rejectOutgoing(String body) {
        mock.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.myReplies(2, null))
                        .problem
                        .code());
        mock.verify();
    }

    @Test
    void outgoingAcceptsMaximumPageWithLongText() {
        var row = OWN.replace("}", ",\"text\":\"" + "Я".repeat(4096) + "\"}");
        var body = "{\"data\":[" + String.join(",", java.util.Collections.nCopies(50, row)) + "]}";
        mock.expect(requestTo(BASE + OUTGOING + "50")).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertEquals(50, api.myReplies(50, null).items().size());
        mock.verify();
    }

    @Test
    void outgoingRejectsExcessRows() {
        rejectOutgoing("{\"data\":[" + OWN + "," + OWN + "," + OWN + "]}");
    }

    @Test
    void outgoingRejectsMissingCursor() {
        rejectOutgoing("{\"data\":[],\"paging\":{\"next\":\"private-marker\"}}");
    }

    @Test
    void outgoingRejectsOversizedField() {
        rejectOutgoing("{\"data\":[" + OWN.replace("}", ",\"text\":\"" + "x".repeat(4097) + "\"}") + "]}");
    }

    @Test
    void outgoingRejectsInvalidArgumentsBeforeDispatch() {
        for (int limit : List.of(0, 51)) {
            assertEquals(
                    Code.INVALID_ARGUMENT,
                    assertThrows(Failure.class, () -> api.myReplies(limit, null))
                            .problem
                            .code());
        }
        assertEquals(
                Code.INVALID_ARGUMENT,
                assertThrows(Failure.class, () -> api.myReplies(1, "//host"))
                        .problem
                        .code());
        mock.verify();
    }

    @ParameterizedTest
    @CsvSource({"403,PERMISSION_DENIED", "429,RATE_LIMITED", "401,NOT_AUTHORIZED"})
    void outgoingErrorsAreRedacted(int status, Code expected) {
        mock.expect(requestTo(BASE + OUTGOING + "25"))
                .andRespond(withRawStatus(status).header("Retry-After", "9").body(TOKEN));
        var problem = assertThrows(Failure.class, () -> api.myReplies(null, null)).problem;
        assertEquals(expected, problem.code());
        assertEquals(status == 429 ? 9 : null, problem.retryAfterSeconds());
        assertFalse(problem.toString().contains(TOKEN));
        mock.verify();
    }

    @Test
    void outgoingTimeoutDoesNotExposeToken() {
        mock.expect(anything()).andRespond(withException(new HttpTimeoutException(TOKEN)));
        var problem = assertThrows(Failure.class, () -> api.myReplies(null, null)).problem;
        assertEquals(Code.UPSTREAM_TIMEOUT, problem.code());
        assertFalse(problem.toString().contains(TOKEN));
        mock.verify();
    }

    private static final String DISCOVERY = "fields=id,text,timestamp,permalink,media_type,has_replies,username";

    @Test
    void searchEncodesQueryAndCursorExactlyOnce() {
        fixture(
                "keyword_search?q=%D0%AF%20C%2B%2B%20%26%23%25%3D%7Bx%7D&search_mode=KEYWORD&search_type=RECENT&"
                        + DISCOVERY + "&limit=25&after=a%2B%2F%3D",
                "search");
        fixture("keyword_search?q=Java&search_mode=TAG&search_type=TOP&" + DISCOVERY + "&limit=50", "mentions");
        var page = api.searchPosts(" Я C++ &#%={x} ", null, null, null, "a+/=");
        assertEquals("a+/=", page.nextCursor());
        assertFalse(page.toString().contains(TOKEN));
        assertEquals(
                new ThreadsApiClient.PostDetails(
                        "123",
                        "Spring AI",
                        "2026-01-02T10:00:00+0000",
                        "https://example.org/posts/123",
                        "TEXT_POST",
                        false,
                        "post_author"),
                page.items().getFirst());
        var empty = api.searchPosts("Java", "TAG", "TOP", 50, null);
        assertTrue(empty.items().isEmpty());
        assertNull(empty.nextCursor());
        mock.verify();
    }

    @Test
    void mentionsUsesOnlyConfiguredProfileAndReturnsNullableDetails() {
        fixture("me/mentions?" + DISCOVERY + "&limit=25", "mentions");
        fixture("me/mentions?since=1&until=2&" + DISCOVERY + "&limit=1", "search");
        mock.expect(requestTo(BASE + "me/mentions?since=1&until=2&" + DISCOVERY + "&limit=1&after=a%2B%2F%3D"))
                .andRespond(withSuccess("{\"data\":[{\"id\":\"456\"}]}", MediaType.APPLICATION_JSON));
        assertTrue(api.mentions(null, null, null, null).items().isEmpty());
        var first = api.mentions(1L, 2L, 1, null);
        assertEquals("post_author", first.items().getFirst().username());
        var last = api.mentions(1L, 2L, 1, first.nextCursor());
        assertNull(last.nextCursor());
        assertEquals(
                new ThreadsApiClient.PostDetails("456", null, null, null, null, null, null),
                last.items().getFirst());
        mock.verify();
    }

    @Test
    void invalidDiscoveryInputMakesNoRequest() {
        for (Runnable call : List.<Runnable>of(
                () -> api.searchPosts(null, null, null, null, null),
                () -> api.searchPosts("  ", null, null, null, null),
                () -> api.searchPosts("a\nb", null, null, null, null),
                () -> api.searchPosts("a", "ALL", null, null, null),
                () -> api.searchPosts("a", null, "top", null, null),
                () -> api.searchPosts("a", null, null, 51, null),
                () -> api.mentions(1L, null, null, null),
                () -> api.mentions(null, 2L, null, null),
                () -> api.mentions(-1L, 2L, null, null),
                () -> api.mentions(2L, 2L, null, null),
                () -> api.mentions(2L, 1L, null, null),
                () -> api.mentions(1L, 1767830400000L, null, null),
                () -> api.mentions(null, null, 0, null),
                () -> api.mentions(null, null, null, "https://example.org"))) {
            assertEquals(
                    Code.INVALID_ARGUMENT,
                    assertThrows(Failure.class, call::run).problem.code());
        }
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"data\":[{}]}",
                "{\"data\":[{\"id\":\"abc\"}]}",
                "{\"data\":[{\"id\":\"1\"},{\"id\":\"2\"}]}",
                "{\"data\":[],\"paging\":{\"next\":\"https://example.org/\"}}"
            })
    void malformedDiscoveryResultsFailClosed(String body) {
        mock.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.mentions(null, null, 1, null))
                        .problem
                        .code());
        mock.verify();
    }

    @Test
    void discoveryDenialDoesNotDisableExistingReads() {
        mock.expect(anything())
                .andRespond(withBadRequest()
                        .body("{\"error\":{\"code\":10,\"error_subcode\":4279067,\"message\":\"raw error\"}}"));
        fixture("me?fields=id,username,name,threads_biography,threads_profile_picture_url", "profile");
        var problem =
                assertThrows(Failure.class, () -> api.searchPosts("private-marker", null, null, null, null)).problem;
        assertEquals(Code.PERMISSION_DENIED, problem.code());
        assertFalse(problem.toString().contains("private-marker"));
        assertFalse(problem.toString().contains("raw error"));
        assertEquals("fixture", api.profile().username());
        mock.verify();
    }

    @Test
    void profileAndPosts() {
        String fields = "?fields=id,text,timestamp,permalink,media_type,has_replies";
        fixture("me?fields=id,username,name,threads_biography,threads_profile_picture_url", "profile");
        fixture("me/threads" + fields + "&limit=25", "posts");
        mock.expect(requestTo(BASE + "me/threads" + fields + "&limit=1&after=a%2B%2F%3D"))
                .andRespond(withSuccess(
                        "{\"data\":[],\"paging\":{\"cursors\":{\"after\":\"old\"}}}", MediaType.APPLICATION_JSON));
        fixture("123" + fields + ",username", "post");
        assertEquals("hello", api.profile().biography());
        var first = api.threads(null, null);
        assertEquals("a+/=", first.nextCursor());
        assertFalse(first.toString().contains(TOKEN));
        assertNull(api.threads(1, first.nextCursor()).nextCursor());
        var detail = api.thread("123");
        assertEquals("post_author", detail.username());
        assertEquals(
                first.items().getFirst(),
                new ThreadsApiClient.Post(
                        detail.id(),
                        detail.text(),
                        detail.timestamp(),
                        detail.permalink(),
                        detail.mediaType(),
                        detail.hasReplies()));
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"id\":\"123\"}",
                "{\"id\":\"123\",\"username\":null}",
                "{\"id\":\"123\",\"username\":42}",
                "{\"id\":\"123\",\"username\":\" \"}"
            })
    void unavailableAuthorLeavesThePostReadable(String body) {
        mock.expect(anything()).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertNull(api.thread("123").username());
        mock.verify();
    }

    @Test
    void validation() {
        assertThrows(IllegalArgumentException.class, () -> client(TOKEN, "me/.."));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ThreadsProperties(TOKEN, "", "v1.0", Duration.ZERO, Duration.ZERO));
        assertThrows(
                IllegalArgumentException.class,
                () -> new ThreadsProperties(TOKEN, "", "../", Duration.ofSeconds(1), Duration.ofSeconds(1)));
        assertEquals(
                Code.NOT_AUTHORIZED,
                assertThrows(Failure.class, () -> client("", "").profile())
                        .problem
                        .code());
        assertThrows(Failure.class, () -> api.thread("1?url=2"));
        assertThrows(Failure.class, () -> api.threads(51, null));
        assertThrows(Failure.class, () -> api.threads(0, null));
        assertThrows(Failure.class, () -> api.threads(1, "https://example.org"));
        assertThrows(Failure.class, () -> api.threads(1, "a".repeat(1025)));
        mock.verify();
    }

    @Test
    void wrongAccountStopsBeforeRead() {
        fixture("me?fields=id,username,name,threads_biography,threads_profile_picture_url", "profile");
        assertEquals(
                Code.PERMISSION_DENIED,
                assertThrows(Failure.class, () -> client(TOKEN, "43").thread("123"))
                        .problem
                        .code());
        mock.verify();
    }

    @ParameterizedTest
    @CsvSource({
        "400,INVALID_ARGUMENT",
        "401,NOT_AUTHORIZED",
        "403,PERMISSION_DENIED",
        "404,NOT_FOUND",
        "429,RATE_LIMITED",
        "500,UPSTREAM_ERROR",
        "302,UPSTREAM_ERROR",
        "200,UPSTREAM_ERROR"
    })
    void errors(int status, Code expected) {
        mock.expect(anything())
                .andRespond(withRawStatus(status).header("Retry-After", "9").body(TOKEN));
        var problem = assertThrows(Failure.class, api::profile).problem;
        assertEquals(expected, problem.code());
        assertEquals(status == 429 ? 9 : null, problem.retryAfterSeconds());
        assertFalse(problem.toString().contains(TOKEN));
        mock.verify();
    }

    @Test
    void diagnosticRejectsTextAndOutOfRangeGraphCodes() {
        for (String code : java.util.List.of("\"private-marker\"", "18043255253851882", "-1", "3.5")) {
            mock.expect(anything()).andRespond(withBadRequest().body("{\"error\":{\"code\":" + code + "}}"));
        }
        for (int i = 0; i < 4; i++) {
            var failure = assertThrows(Failure.class, api::profile);
            assertEquals(400, failure.diagnostic.httpStatus());
            assertNull(failure.diagnostic.apiErrorCode());
        }
        mock.verify();
    }

    @Test
    void graphAndTimeout() {
        mock.expect(anything()).andRespond(withBadRequest().body(new ClassPathResource("fixtures/token.json")));
        mock.expect(anything()).andRespond(withException(new HttpTimeoutException(TOKEN)));
        assertEquals(
                Code.NOT_AUTHORIZED,
                assertThrows(Failure.class, api::profile).problem.code());
        assertEquals(
                Code.UPSTREAM_TIMEOUT,
                assertThrows(Failure.class, api::profile).problem.code());
        mock.verify();
    }

    static List<Arguments> insightCases() throws IOException {
        var cases = new ArrayList<Arguments>();
        for (String file : List.of("clicks", "followers", "shares", "demographics", "invalid-arguments")) {
            var resource = new ClassPathResource("fixtures/analytics/" + file + ".json");
            for (var row : JsonMapper.shared().readTree(resource.getContentAsByteArray())) {
                String name = row.get("name").asString();
                cases.add(Arguments.of(name, row));
            }
        }
        return cases;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("insightCases")
    void insightContract(String name, JsonNode row) {
        var args = row.get("arguments");
        String target = args.get("target").asString();
        String threadId = args.has("threadId") ? args.get("threadId").asString() : null;
        var metrics = args.get("metrics").valueStream().map(JsonNode::asString).toList();
        String breakdown = args.has("breakdown") ? args.get("breakdown").asString() : null;
        Long since = args.has("since") ? args.get("since").asLong() : null;
        Long until = args.has("until") ? args.get("until").asLong() : null;
        if (row.has("upstream")) {
            String dates = since == null ? "" : "&since=" + since + "&until=" + until;
            String path = target.equals("POST") ? threadId + "/insights" : "me/threads_insights";
            String group = breakdown == null ? "" : "&breakdown=" + breakdown;
            mock.expect(requestTo(BASE + path + "?metric=" + String.join(",", metrics) + group + dates))
                    .andExpect(header("Authorization", "Bearer " + TOKEN))
                    .andRespond(withSuccess(row.get("upstream").toString(), MediaType.APPLICATION_JSON));
        }
        if (row.has("error")) {
            var error =
                    assertThrows(Failure.class, () -> api.insights(target, threadId, metrics, since, until, breakdown));
            assertEquals(row.get("error").asString(), error.problem.code().name());
        } else {
            var result = api.insights(target, threadId, metrics, since, until, breakdown);
            var json = JsonMapper.shared();
            assertEquals(row.get("items"), json.readTree(json.writeValueAsString(result.items())));
        }
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"  \"", "42", "null"})
    void rejectsInvalidLinkUrls(String link) {
        mock.expect(requestTo(BASE + "me/threads_insights?metric=clicks"))
                .andRespond(withSuccess(
                        """
                        {"data":[{"name":"clicks","link_total_values":[{"link_url":%s,"value":1}]}]}
                        """
                                .formatted(link),
                        MediaType.APPLICATION_JSON));
        var error = assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, List.of("clicks"), null, null));
        assertEquals(Code.UPSTREAM_ERROR, error.problem.code());
        mock.verify();
    }

    @Test
    void preservesRepeatedLinksAndIndependentTotal() {
        mock.expect(requestTo(BASE + "me/threads_insights?metric=clicks,followers_count"))
                .andRespond(withSuccess(
                        """
                        {"data":[{"name":"clicks","total_value":{"value":9},"link_total_values":[
                          {"link_url":"https://example.org/?q=a%20b&x=1","value":2},
                          {"link_url":"https://example.org/?q=a%20b&x=1","value":3}]}]}
                        """,
                        MediaType.APPLICATION_JSON));
        var item = api.insights("ACCOUNT", null, List.of("clicks", "followers_count"), null, null)
                .items()
                .getFirst();
        assertEquals(9L, item.totalValue());
        String url = "https://example.org/?q=a%20b&x=1";
        assertEquals(
                List.of(new ThreadsApiClient.LinkTotalValue(url, 2L), new ThreadsApiClient.LinkTotalValue(url, 3L)),
                item.linkTotalValues());
        mock.verify();
    }

    private static final String CITY = BASE + "me/threads_insights?metric=follower_demographics&breakdown=city";

    private ThreadsApiClient.Insights cityInsights() {
        return api.insights("ACCOUNT", null, List.of("follower_demographics"), null, null, "city");
    }

    @Test
    void preservesGroupOrderMissingCountsAndIndependentTotal() {
        mock.expect(requestTo(CITY))
                .andRespond(withSuccess(
                        """
                {"data":[{"name":"follower_demographics","total_value":{"value":15,"breakdowns":[
                    {"dimension_keys":["city"],"results":[]},
                    {"dimension_keys":["city"],"results":[
                        {"dimension_values":["B"]},{"dimension_values":["A"],"value":2}]}]}}]}
                """,
                        MediaType.APPLICATION_JSON));
        var item = cityInsights().items().getFirst();
        assertEquals(15L, item.totalValue());
        assertEquals(2, item.breakdowns().size());
        assertTrue(item.breakdowns().getFirst().results().isEmpty());
        assertEquals(
                List.of(
                        new ThreadsApiClient.DimensionResult(List.of("B"), null),
                        new ThreadsApiClient.DimensionResult(List.of("A"), 2L)),
                item.breakdowns().getLast().results());
        mock.verify();
    }

    @Test
    void demographicsDeniedIsNotAnEmptyAudience() {
        mock.expect(requestTo(CITY)).andRespond(withRawStatus(403).body("private-marker"));
        var error = assertThrows(Failure.class, this::cityInsights).problem;
        assertEquals(Code.PERMISSION_DENIED, error.code());
        assertFalse(error.toString().contains("private-marker"));
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[{}]",
                "[{\"dimension_keys\":[\"city\",\"age\"],\"results\":[]}]",
                "[{\"dimension_keys\":[\"city\"],\"results\":null}]",
                "[{\"dimension_keys\":[\"city\"],\"results\":[{\"dimension_values\":[42]}]}]",
                "[{\"dimension_keys\":[\"city\"],\"results\":[{\"dimension_values\":[\"A\",\"B\"]}]}]"
            })
    void malformedGroupsRejectTheResponse(String groups) {
        mock.expect(requestTo(CITY))
                .andRespond(withSuccess(
                        """
                {"data":[{"name":"follower_demographics","total_value":{"breakdowns":%s}}]}
                """
                                .formatted(groups),
                        MediaType.APPLICATION_JSON));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, this::cityInsights).problem.code());
        mock.verify();
    }

    @Test
    void sharesRequirePostIdAndPreserveMissingPeriod() {
        assertEquals(
                Code.INVALID_ARGUMENT,
                assertThrows(Failure.class, () -> api.insights("POST", null, List.of("shares"), null, null))
                        .problem
                        .code());
        mock.expect(requestTo(BASE + "123/insights?metric=shares"))
                .andRespond(withSuccess(
                        """
                {"data":[{"name":"shares","values":[{"value":6}]}]}
                """,
                        MediaType.APPLICATION_JSON));
        var item = api.insights("POST", "123", List.of("shares"), null, null)
                .items()
                .getFirst();
        assertNull(item.period());
        assertEquals(6L, item.values().getFirst().value());
        mock.verify();
    }

    @Test
    void insightRangesAndMissingMetrics() {
        fixture("me/threads_insights?metric=views,likes,quotes&since=1726358400&until=1726617600", "account");
        fixture("123/insights?metric=likes,views", "insights");
        var account = api.insights("ACCOUNT", null, List.of("views", "likes", "quotes"), 1726358400L, 1726617600L);
        assertEquals(1726358400L, account.since());
        assertEquals(1726617600L, account.until());
        assertEquals(2, account.items().size());
        var views = account.items().getFirst();
        assertEquals("day", views.period());
        assertEquals("2024-09-16T07:00:00+0000", views.values().getFirst().endTime());
        assertNull(views.values().getLast().value());
        assertEquals(0L, account.items().getLast().totalValue());
        var post = api.insights("POST", "123", List.of("likes", "views"), null, null);
        assertEquals(7L, post.items().getFirst().values().getFirst().value());
        assertNull(post.items().getLast().values());
        assertNull(post.items().getLast().totalValue());
        mock.verify();
    }

    @Test
    void mismatchedPostNeverReturnsContent() {
        fixture("999?fields=id,text,timestamp,permalink,media_type,has_replies,username", "post");
        var failure = assertThrows(Failure.class, () -> api.thread("999"));
        assertEquals(Code.UPSTREAM_ERROR, failure.problem.code());
        assertFalse(failure.problem.toString().contains("Привет"));
        mock.verify();
    }

    @ParameterizedTest
    @CsvSource({"ACCOUNT,me/threads_insights", "POST,123/insights"})
    void onlyRequestedMetricsSurvive(String target, String path) {
        mock.expect(requestTo(BASE + path + "?metric=likes,views,replies"))
                .andRespond(withSuccess(
                        """
                {"data":[{"name":"new_metric","values":[{"value":"unexpected"}]},
                         {"name":"quotes","total_value":{"value":15}},
                         {"name":"likes","total_value":{"value":0}},
                         {"name":"views","values":[{}]}]}
                """,
                        MediaType.APPLICATION_JSON));
        var result = api.insights(
                target, target.equals("POST") ? "123" : null, List.of("likes", "views", "replies"), null, null);
        assertEquals(
                List.of("likes", "views"),
                result.items().stream().map(ThreadsApiClient.Insight::metric).toList());
        assertEquals(0L, result.items().getFirst().totalValue());
        assertNull(result.items().getLast().values().getFirst().value());
        mock.verify();
    }

    @ParameterizedTest
    @CsvSource({"ACCOUNT,me/threads_insights", "POST,123/insights"})
    void duplicateMetricFailsWithoutChoosingAValue(String target, String path) {
        mock.expect(requestTo(BASE + path + "?metric=views"))
                .andRespond(withSuccess(
                        """
                {"data":[{"name":"views","total_value":{"value":0}},{"name":"views","total_value":{"value":4}}]}
                """,
                        MediaType.APPLICATION_JSON));
        var failure = assertThrows(
                Failure.class,
                () -> api.insights(target, target.equals("POST") ? "123" : null, List.of("views"), null, null));
        assertEquals(Code.UPSTREAM_ERROR, failure.problem.code());
        mock.verify();
    }

    @Test
    void invalidMetricsAndTargetsNeverReachApi() {
        var metrics = List.of("views");
        assertThrows(Failure.class, () -> api.insights("OTHER", "1", metrics, null, null));
        assertThrows(Failure.class, () -> api.insights("POST", null, metrics, null, null));
        assertThrows(Failure.class, () -> api.insights("POST", "1", List.of("followers_count"), null, null));
        assertThrows(Failure.class, () -> api.insights("POST", "1", metrics, 1726358400L, 1726617600L));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", "1", metrics, null, null));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, List.of(), null, null));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, List.of("views", "views"), null, null));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, List.of("views&x"), null, null));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, metrics, 1712991599L, 1726617600L));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, metrics, 1726617600L, 1726358400L));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, metrics, 1726617600L, Long.MAX_VALUE));
        assertThrows(Failure.class, () -> api.insights("ACCOUNT", null, metrics, 1726617600L, null));
        mock.verify();
    }

    @Test
    void discussions() {
        String fields = "?fields=id,text,username,timestamp,permalink&limit=50&after=start";
        fixture("123/replies" + fields, "replies");
        fixture("123/conversation" + fields, "conversation");
        var replies = api.replies("123", 50, "start");
        assertEquals("next1", replies.nextCursor());
        assertEquals("reader", replies.items().getFirst().username());
        var conversation = api.conversation("123", 50, "start");
        assertEquals("next2", conversation.nextCursor());
        assertEquals("789", conversation.items().getLast().id());
        mock.verify();
    }

    @Test
    void graphQuotaBlocksSubsequentReads() {
        mock.expect(anything()).andRespond(withBadRequest().body("{\"error\":{\"code\":613}}"));
        assertEquals(
                Code.RATE_LIMITED,
                assertThrows(Failure.class, api::profile).problem.code());
        assertEquals(
                Code.RATE_LIMITED,
                assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        mock.verify();
    }

    @Test
    void echoedSecretIsRejected() {
        mock.expect(anything())
                .andRespond(withSuccess("{\"id\":\"123\",\"text\":\"fixture-secret\"}", MediaType.APPLICATION_JSON));
        mock.expect(anything()).andRespond(withSuccess("{\"id\":\"123\"}", MediaType.APPLICATION_JSON));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.replies("123", 1, null))
                        .problem
                        .code());
        mock.verify();
    }

    @Test
    void profileRecoversOnceAndChargesBothAttempts() {
        mock.expect(anything()).andRespond(withRawStatus(502).body("bad gateway"));
        fixture("me?fields=id,username,name,threads_biography,threads_profile_picture_url", "profile");
        assertEquals("42", api.profile().id());
        mock.verify();
        for (int i = 0; i < 58; i++) {
            api.quotas().threads().acquire();
        }
        assertThrows(Failure.class, api.quotas().threads()::check);
    }

    @Test
    void neverRetryWhenUpstreamRequestsADelay() {
        mock.expect(anything()).andRespond(withRawStatus(503).header("Retry-After", "90"));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, api::profile).problem.code());
        mock.verify();
    }

    @Test
    void failedOwnerCheckIsNotRetried() {
        var pinned = client(TOKEN, "42");
        mock.expect(anything()).andRespond(withRawStatus(503));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> pinned.thread("123")).problem.code());
        mock.verify();
    }

    @Test
    void secondAttemptRateLimitBlocksTheNextCall() {
        mock.expect(anything()).andRespond(withRawStatus(504));
        mock.expect(anything()).andRespond(withRawStatus(429));
        assertEquals(
                Code.RATE_LIMITED,
                assertThrows(Failure.class, api::profile).problem.code());
        assertEquals(
                Code.RATE_LIMITED,
                assertThrows(Failure.class, api::profile).problem.code());
        mock.verify();
    }
}
