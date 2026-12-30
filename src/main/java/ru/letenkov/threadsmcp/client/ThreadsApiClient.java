package ru.letenkov.threadsmcp.client;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.token.AppAccessToken;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.TARGET_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Stage;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.TokenIssue;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.map;

public final class ThreadsApiClient {
    public record Profile(String id, String username, String name, String biography, String profilePictureUrl) {}

    public record Post(
            String id, String text, String timestamp, String permalink, String mediaType, Boolean hasReplies) {}

    public record PostDetails(
            String id,
            String text,
            String timestamp,
            String permalink,
            String mediaType,
            Boolean hasReplies,
            String username) {}

    public record Page<T>(List<T> items, String nextCursor) {}

    private static final String GRAPH = "https://graph.threads.net";
    private static final String POST_FIELDS = "id,text,timestamp,permalink,media_type,has_replies";
    private static final String DETAIL_FIELDS = POST_FIELDS + ",username";
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final JsonMapper DIAGNOSTIC_JSON = JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Set<String> POST_SCOPES = Set.of("threads_basic", "threads_content_publish");
    private static final Set<String> REPLY_SCOPES =
            Set.of("threads_basic", "threads_content_publish", "threads_manage_replies", "threads_read_replies");
    private final ThreadsProperties config;
    private final RestClient http;
    private final Clock clock;
    private final ThreadsTokenProvider tokens;
    private final MetaQuotas quotas;
    private final boolean desktopWrite;
    private final ReadGuard guard;
    private final ReadMetrics metrics;
    private final LongSupplier nanoTime;

    @FunctionalInterface
    public interface ReadGuard {
        JsonNode execute(Runnable verifyOwner, Supplier<JsonNode> mainRead);

        default boolean sharing() {
            return false;
        }

        default void verified(VerifiedRead context) {}

        default void checkDispatch() {}

        default boolean probe() {
            return false;
        }
    }

    private static final ReadGuard UNGUARDED = (verifyOwner, mainRead) -> {
        verifyOwner.run();
        return mainRead.get();
    };

    public static List<String> trendingCountries() {
        return TrendingTopicsPayload.COUNTRIES;
    }

    public List<Map<String, String>> trendingTopics(String country, AppAccessToken app) {
        return trendingTopics(country, new TrendingTopicsClient(quotas, app, new TrendingHttpExchange()));
    }

    List<Map<String, String>> trendingTopics(String country, TrendingTopicsClient trends) {
        var deadline = new ReadDeadline(config.readTimeout(), nanoTime);
        return trends
                .list(country, deadline, budget -> {
                    if (!config.expectedUserId().isEmpty()) {
                        ownerProfile(budget);
                    }
                })
                .stream()
                .map(TrendingTopicsPayload.Topic::fields)
                .toList();
    }

    MetaQuotas quotas() {
        return quotas;
    }

    public ThreadsApiClient(ThreadsProperties config, RestClient http) {
        this(config, http, Clock.systemUTC());
    }

    ThreadsApiClient(ThreadsProperties config, RestClient http, Clock clock) {
        this(config, http, clock, ThreadsTokenProvider.environment(config, TokenState.Kind.UNKNOWN));
    }

    ThreadsApiClient(ThreadsProperties config, RestClient http, Clock clock, ThreadsTokenProvider tokens) {
        this(config, http, clock, tokens, System::nanoTime);
    }

    ThreadsApiClient(
            ThreadsProperties config,
            RestClient http,
            Clock clock,
            ThreadsTokenProvider tokens,
            LongSupplier nanoTime) {
        this(config, http, clock, tokens, new MetaQuotas(clock), false, UNGUARDED, ReadMetrics.DISABLED, nanoTime);
    }

    private ThreadsApiClient(
            ThreadsProperties config,
            RestClient http,
            Clock clock,
            ThreadsTokenProvider tokens,
            MetaQuotas quotas,
            boolean desktopWrite,
            ReadGuard guard,
            ReadMetrics metrics,
            LongSupplier nanoTime) {
        this.nanoTime = nanoTime;
        this.metrics = metrics;
        this.guard = guard;
        this.desktopWrite = desktopWrite;
        this.quotas = quotas;
        this.tokens = tokens;
        this.clock = clock;
        this.config = config;
        this.http = http;
    }

    /** A single MCP call shares the transport, token provider and quotas of the server. */
    public ThreadsApiClient forRead(ReadGuard guard) {
        return forRead(ReadMetrics.DISABLED, guard);
    }

    public ThreadsApiClient forRead(ReadMetrics metrics, ReadGuard guard) {
        return new ThreadsApiClient(config, http, clock, tokens, quotas, desktopWrite, guard, metrics, nanoTime);
    }

    /** Shared keeps one immutable object per verified generation. Never substitute a refreshed token mid-call. */
    public ThreadsApiClient forDesktopWrite(Runnable check) {
        if (config.expectedUserId().isEmpty()) {
            throw new Failure(PERMISSION_DENIED);
        }
        var original = tokens.current();
        if (original.scopes() == null || !original.scopes().containsAll(POST_SCOPES)) {
            throw new Failure(PERMISSION_DENIED);
        }
        var pinned = new ThreadsTokenProvider() {
            @Override
            public TokenState current() {
                if (tokens.current() != original) {
                    throw new Failure(NOT_AUTHORIZED);
                }
                check.run();
                return original;
            }

            @Override
            public void authorizationRejected(TokenState snapshot) {
                tokens.authorizationRejected(snapshot);
            }
        };
        return new ThreadsApiClient(
                config, http, clock, pinned, quotas, true, UNGUARDED, ReadMetrics.DISABLED, nanoTime);
    }

    /** Recheck the approved account, token generation and local permissions before each request. */
    Runnable desktopWriteGuard(String account, String token, Runnable check) {
        var pinned = forDesktopWrite(check);
        Runnable guard = () -> {
            if (token == null
                    || !account.equals(config.expectedUserId())
                    || !pinned.tokens.current().accessToken().equals(token)) {
                throw new Failure(PERMISSION_DENIED);
            }
        };
        guard.run();
        return guard;
    }

    public static ThreadsApiClient create(ThreadsProperties config) {
        return create(config, ThreadsTokenProvider.environment(config, TokenState.Kind.UNKNOWN));
    }

    public static ThreadsApiClient create(ThreadsProperties config, ThreadsTokenProvider tokens) {
        return create(config, tokens, MetaQuotas.DEFAULT_READS);
    }

    public static ThreadsApiClient create(ThreadsProperties config, ThreadsTokenProvider tokens, int maxReads) {
        return create(config, tokens, maxReads, MetaQuotas.DEFAULT_RETRIES);
    }

    public static ThreadsApiClient create(
            ThreadsProperties config, ThreadsTokenProvider tokens, int maxReads, int maxRetries) {
        var client = HttpClient.newBuilder()
                .connectTimeout(config.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(config.readTimeout());
        var clock = Clock.systemUTC();
        return new ThreadsApiClient(
                config,
                RestClient.builder().requestFactory(factory).build(),
                clock,
                tokens,
                new MetaQuotas(clock, maxReads, maxRetries),
                false,
                UNGUARDED,
                ReadMetrics.DISABLED,
                System::nanoTime);
    }

    /** Return a candidate only. Selection and persistence belong to the lifecycle service. */
    public TokenState exchangeShortLivedToken(TokenState source, String appSecret) {
        checkSource(source, TokenState.Kind.SHORT);
        if (appSecret == null || !appSecret.matches("[!-~]+")) {
            throw Failure.token(TokenIssue.TOKEN_REFRESH_NOT_SUPPORTED);
        }
        URI uri = UriComponentsBuilder.fromUriString(GRAPH)
                .path("/access_token")
                .queryParam("grant_type", "th_exchange_token")
                .queryParam("client_secret", "{secret}")
                .queryParam("access_token", "{token}")
                .encode()
                .buildAndExpand(appSecret, source.accessToken())
                .toUri();
        return requestToken(uri, source, appSecret);
    }

    public TokenState refreshLongLivedToken(TokenState source) {
        checkSource(source, TokenState.Kind.LONG);
        Instant since = source.lastRefreshedAt() != null ? source.lastRefreshedAt() : source.issuedAt();
        if (since == null
                || source.expiresAt() == null
                || Duration.between(since, clock.instant()).compareTo(Duration.ofDays(1)) < 0) {
            throw Failure.token(TokenIssue.TOKEN_REFRESH_NOT_SUPPORTED);
        }
        return refresh(source);
    }

    /** The verified import time is a lower bound on token age, never an inferred expiry. */
    public TokenState refreshImportedToken(TokenState source, Instant importedAt) {
        checkSource(source, TokenState.Kind.LONG);
        if (source.expiresAt() != null
                || source.issuedAt() != null
                || source.lastRefreshedAt() != null
                || importedAt == null
                || Duration.between(importedAt, clock.instant()).compareTo(Duration.ofDays(1)) < 0) {
            throw Failure.token(TokenIssue.TOKEN_REFRESH_NOT_SUPPORTED);
        }
        return refresh(source);
    }

    private TokenState refresh(TokenState source) {
        URI uri = UriComponentsBuilder.fromUriString(GRAPH)
                .path("/refresh_access_token")
                .queryParam("grant_type", "th_refresh_token")
                .queryParam("access_token", "{token}")
                .encode()
                .buildAndExpand(source.accessToken())
                .toUri();
        return requestToken(uri, source, null);
    }

    private void checkSource(TokenState source, TokenState.Kind kind) {
        if (source == null) {
            throw Failure.token(TokenIssue.TOKEN_MISSING);
        }
        switch (source.status(clock)) {
            case MISSING -> throw Failure.token(TokenIssue.TOKEN_MISSING);
            case INVALID -> throw Failure.token(TokenIssue.TOKEN_INVALID);
            case EXPIRED -> throw Failure.token(TokenIssue.TOKEN_EXPIRED);
            default -> {}
        }
        if (source.kind() != kind) {
            throw Failure.token(TokenIssue.TOKEN_REFRESH_NOT_SUPPORTED);
        }
    }

    private TokenState requestToken(URI uri, TokenState source, String appSecret) {
        // Meta requires query parameters here. Never use the normal Bearer path or propagate raw errors.
        Instant started = clock.instant();
        if (source.expiresAt() != null && !started.isBefore(source.expiresAt())) {
            throw Failure.token(TokenIssue.TOKEN_EXPIRED);
        }
        try {
            JsonNode body = quotas.tokens()
                    .dispatch(() -> http.get().uri(uri).exchange((request, response) -> readResponse(response)));
            String value = required(body, "access_token");
            JsonNode ttl = body.path("expires_in");
            if (value.equals(appSecret)
                    || !value.matches("[!-~]+")
                    || !"bearer".equalsIgnoreCase(required(body, "token_type"))
                    || !ttl.isIntegralNumber()
                    || !ttl.canConvertToLong()
                    || ttl.asLong() <= 0) {
                throw new Failure(UPSTREAM_ERROR);
            }
            Instant received = clock.instant();
            Instant expiry = started.plusSeconds(ttl.asLong());
            if (received.isBefore(started) || !expiry.isAfter(received)) {
                throw new Failure(UPSTREAM_ERROR);
            }
            return new TokenState(
                    value,
                    TokenState.Kind.LONG,
                    received,
                    expiry,
                    source.kind() == TokenState.Kind.LONG ? received : null,
                    source.scopes());
        } catch (Failure failure) {
            throw failure.forTokenRequest();
        } catch (RuntimeException failure) {
            throw transportFailure(failure).forTokenRequest();
        }
    }

    /** Validate a candidate without making it visible to ordinary requests. */
    public void verifyTokenOwner(TokenState candidate) {
        verifyTokenOwner(candidate, config.expectedUserId());
    }

    /** Refuse a mismatched local store before sending a candidate to Meta. */
    public void verifyTokenOwner(TokenState candidate, String storeOwner) {
        if (config.expectedUserId().isEmpty() || !config.expectedUserId().equals(storeOwner)) {
            throw new Failure(PERMISSION_DENIED);
        }
        checkSource(candidate, TokenState.Kind.LONG);
        var uri = path("me").queryParam("fields", "id").build().toUri();
        var body = exchange(http.get().uri(uri), false, candidate.accessToken());
        if (!config.expectedUserId().equals(required(body, "id"))) {
            throw new Failure(PERMISSION_DENIED);
        }
    }

    /** Diagnostic failure removes write grants without invalidating an independently verified reader. */
    public TokenState inspectDesktopScopes(TokenState token, String owner) {
        if (config.expectedUserId().isEmpty() || !config.expectedUserId().equals(owner)) {
            throw new Failure(PERMISSION_DENIED);
        }
        checkSource(token, TokenState.Kind.LONG);
        Set<String> scopes;
        try {
            var uri = UriComponentsBuilder.fromUriString(GRAPH)
                    .path("/debug_token")
                    .queryParam("input_token", "{token}")
                    .encode()
                    .buildAndExpand(token.accessToken())
                    .toUri();
            scopes = quotas.tokens().dispatch(() -> http.get()
                    .uri(uri)
                    .headers(h -> h.setBearerAuth(token.accessToken()))
                    .exchange((request, response) -> {
                        var body = readResponse(response, DIAGNOSTIC_JSON);
                        return response.getStatusCode().value() == 200 ? desktopScopes(body.path("data"), owner) : null;
                    }));
        } catch (RuntimeException unavailable) {
            // Never propagate URI, response, or transport diagnostics containing the credential.
            scopes = null;
        }
        return new TokenState(
                token.accessToken(),
                token.kind(),
                token.issuedAt(),
                token.expiresAt(),
                token.lastRefreshedAt(),
                scopes);
    }

    private Set<String> desktopScopes(JsonNode data, String owner) {
        var valid = data.path("is_valid");
        var expiry = data.path("expires_at");
        var user = data.path("user_id");
        var grants = data.path("scopes");
        if (data.has("error")
                || !valid.isBoolean()
                || !valid.asBoolean()
                || !(user.isString() || user.isIntegralNumber())
                || !owner.equals(user.asString())
                || !expiry.isIntegralNumber()
                || !expiry.canConvertToLong()
                || !Instant.ofEpochSecond(expiry.asLong()).isAfter(clock.instant())
                || !grants.isArray()) {
            return null;
        }
        var result = new HashSet<String>();
        for (var grant : grants) {
            if (!grant.isString() || !grant.asString().matches("[a-z][a-z0-9_]{0,127}")) {
                return null;
            }
            if (REPLY_SCOPES.contains(grant.asString())) {
                result.add(grant.asString());
            }
        }
        return result;
    }

    public Profile profile() {
        return desktopWrite ? ownerProfile(ReadDeadline.UNBOUNDED) : parseProfile(guardedRead(profileUri(), false));
    }

    private URI profileUri() {
        return path("me")
                .queryParam("fields", "id,username,name,threads_biography,threads_profile_picture_url")
                .build()
                .toUri();
    }

    private Profile ownerProfile(ReadDeadline deadline) {
        URI uri = profileUri();
        return parseProfile(
                withToken(token -> exchange(http.get().uri(uri), false, token, ReadMetrics.Phase.OWNER, deadline)));
    }

    private Profile parseProfile(JsonNode node) {
        String id = required(node, "id");
        if (!config.expectedUserId().isEmpty() && !config.expectedUserId().equals(id)) {
            throw new Failure(PERMISSION_DENIED);
        }
        return new Profile(
                id,
                required(node, "username"),
                field(node, "name"),
                field(node, "threads_biography"),
                field(node, "threads_profile_picture_url"));
    }

    /** Private confirmation projection. Never infer a root post from missing reply metadata. */
    public record ReplyTarget(String id, String username, String text, String rootId, String parentId) {
        public boolean comment() {
            return rootId != null;
        }

        @Override
        public String toString() {
            return "ReplyTarget[redacted]";
        }
    }

    public ReplyTarget replyTarget(String id) {
        validatedId(id);
        var scopes = tokens.current().scopes();
        if (scopes == null || !scopes.containsAll(REPLY_SCOPES)) {
            throw new Failure(PERMISSION_DENIED);
        }
        var node = get(path(id).queryParam("fields", "id,username,text,is_reply,root_post,replied_to")
                .build()
                .toUri());
        String username = field(node, "username");
        String text = field(node, "text");
        if (!id.equals(field(node, "id"))
                || !node.path("is_reply").isBoolean()
                || username == null
                || !username.matches("[A-Za-z0-9._]{1,64}")
                || text == null
                || text.isBlank()
                || text.length() > 2000
                || text.codePoints()
                        .anyMatch(c -> c == 0x061c
                                || c == 0x200e
                                || c == 0x200f
                                || c >= 0x2028 && c <= 0x202e
                                || c >= 0x2066 && c <= 0x2069)) {
            throw new Failure(TARGET_UNAVAILABLE);
        }
        if (!node.get("is_reply").booleanValue()) {
            if (node.hasNonNull("root_post") || node.hasNonNull("replied_to")) {
                throw new Failure(TARGET_UNAVAILABLE);
            }
            return new ReplyTarget(id, username, text, null, null);
        }
        String root = field(node.path("root_post"), "id");
        String parent = field(node.path("replied_to"), "id");
        if (!validId(root) || !validId(parent) || id.equals(root) || id.equals(parent)) {
            throw new Failure(TARGET_UNAVAILABLE);
        }
        return new ReplyTarget(id, username, text, root, parent);
    }

    public PostDetails thread(String id) {
        var node = checked(path(validatedId(id))
                .queryParam("fields", DETAIL_FIELDS)
                .build()
                .toUri());
        var result = details(node);
        if (!id.equals(result.id())) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return result;
    }

    private static PostDetails details(JsonNode node) {
        var result = post(node);
        if (!validId(result.id())) {
            throw new Failure(UPSTREAM_ERROR);
        }
        String username = field(node, "username");
        return new PostDetails(
                result.id(),
                result.text(),
                result.timestamp(),
                result.permalink(),
                result.mediaType(),
                result.hasReplies(),
                username == null || username.isBlank() ? null : username);
    }

    public Page<PostDetails> searchPosts(
            String query, String searchMode, String searchType, Integer limit, String after) {
        String mode = searchMode == null ? ReadDefaults.SEARCH_MODE : searchMode;
        String type = searchType == null ? ReadDefaults.SEARCH_TYPE : searchType;
        if (query == null
                || query.isBlank()
                || query.codePoints().anyMatch(Character::isISOControl)
                || !("KEYWORD".equals(mode) || "TAG".equals(mode))
                || !("RECENT".equals(type) || "TOP".equals(type))) {
            throw new Failure(INVALID_ARGUMENT);
        }
        // Expand as a URI variable so reserved characters remain part of the search term.
        var uri = path("keyword_search")
                .queryParam("q", "{query}")
                .queryParam("search_mode", mode)
                .queryParam("search_type", type)
                .uriVariables(Map.of("query", ReadDefaults.searchQuery(query)));
        return page(uri, DETAIL_FIELDS, limit, after, ThreadsApiClient::details);
    }

    public Page<PostDetails> mentions(Long since, Long until, Integer limit, String after) {
        var uri = path("me", "mentions");
        if (since != null || until != null) {
            if (since == null
                    || until == null
                    || since < 0
                    || since >= until
                    || until > clock.instant().getEpochSecond()) {
                throw new Failure(INVALID_ARGUMENT);
            }
            uri.queryParam("since", since).queryParam("until", until);
        }
        return page(uri, DETAIL_FIELDS, limit, after, ThreadsApiClient::details);
    }

    public Page<Post> threads(Integer limit, String after) {
        return page(path("me", "threads"), POST_FIELDS, limit, after, ThreadsApiClient::post);
    }

    private static Post post(JsonNode node) {
        var replies = node.path("has_replies");
        return new Post(
                required(node, "id"),
                field(node, "text"),
                field(node, "timestamp"),
                field(node, "permalink"),
                field(node, "media_type"),
                replies.isBoolean() ? replies.asBoolean() : null);
    }

    public record Reply(String id, String text, String username, String timestamp, String permalink) {}

    private static final String REPLY_FIELDS = "id,text,username,timestamp,permalink";

    public record OutgoingReply(
            String id,
            String text,
            String timestamp,
            String permalink,
            String mediaType,
            String rootPostId,
            String repliedToId) {
        @Override
        public String toString() {
            return "OutgoingReply[redacted]";
        }
    }

    private static final String OUTGOING_FIELDS =
            "id,text,timestamp,permalink,media_type,root_post,replied_to,is_reply,is_reply_owned_by_me";

    public Page<OutgoingReply> myReplies(Integer limit, String after) {
        return page(path("me", "replies"), OUTGOING_FIELDS, limit, after, ThreadsApiClient::outgoingReply);
    }

    private static OutgoingReply outgoingReply(JsonNode node) {
        var reply = node.path("is_reply");
        var owned = node.path("is_reply_owned_by_me");
        if (!reply.isBoolean() || !reply.asBoolean() || !owned.isBoolean() || !owned.asBoolean()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return new OutgoingReply(
                outgoingId(node),
                outgoingField(node, "text", 4096),
                outgoingField(node, "timestamp", 64),
                outgoingField(node, "permalink", 2048),
                outgoingField(node, "media_type", 64),
                linkedId(node.path("root_post")),
                linkedId(node.path("replied_to")));
    }

    private static String outgoingField(JsonNode node, String key, int maxLength) {
        String value = field(node, key);
        if (value != null && value.length() > maxLength) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return value;
    }

    private static String outgoingId(JsonNode node) {
        String id = field(node, "id");
        if (!validId(id)) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return id;
    }

    private static String linkedId(JsonNode node) {
        return node.isMissingNode() || node.isNull() || (node.isObject() && !node.hasNonNull("id"))
                ? null
                : outgoingId(node);
    }

    public Page<Reply> replies(String id, Integer limit, String after) {
        return page(path(validatedId(id), "replies"), REPLY_FIELDS, limit, after, ThreadsApiClient::reply);
    }

    public Page<Reply> conversation(String id, Integer limit, String after) {
        return page(path(validatedId(id), "conversation"), REPLY_FIELDS, limit, after, ThreadsApiClient::reply);
    }

    private static Reply reply(JsonNode node) {
        return new Reply(
                required(node, "id"),
                field(node, "text"),
                field(node, "username"),
                field(node, "timestamp"),
                field(node, "permalink"));
    }

    public record Insights(String target, String threadId, Long since, Long until, List<Insight> items) {}

    public record Insight(
            String metric,
            String period,
            List<Value> values,
            Long totalValue,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<LinkTotalValue> linkTotalValues,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<Breakdown> breakdowns) {}

    public record Breakdown(List<String> dimensionKeys, List<DimensionResult> results) {}

    public record DimensionResult(List<String> dimensionValues, Long value) {}

    public record LinkTotalValue(String linkUrl, Long value) {}

    public record Value(Long value, String endTime) {}

    private static final long FIRST_INSIGHT = 1712991600L;
    static final String DEMOGRAPHICS = "follower_demographics";
    private static final Set<String> BREAKDOWNS = Set.of("country", "city", "age", "gender");
    private static final Set<String> ACCOUNT =
            Set.of("views", "likes", "replies", "reposts", "quotes", "clicks", "followers_count", DEMOGRAPHICS);
    private static final Set<String> POST = Set.of("views", "likes", "replies", "reposts", "quotes", "shares");

    public Insights insights(String target, String threadId, List<String> metrics, Long since, Long until) {
        return insights(target, threadId, metrics, since, until, null);
    }

    public Insights insights(
            String target, String threadId, List<String> metrics, Long since, Long until, String breakdown) {
        boolean account = "ACCOUNT".equals(target);
        Set<String> allowed = account ? ACCOUNT : POST;
        if ((!account && !"POST".equals(target))
                || (account && threadId != null)
                || (!account && (since != null || until != null))
                || metrics == null
                || metrics.isEmpty()
                || metrics.size() > allowed.size()
                || metrics.stream().anyMatch(m -> m == null || !allowed.contains(m))
                || (since != null && metrics.contains("followers_count"))
                || metrics.stream().distinct().count() != metrics.size()) {
            throw new Failure(INVALID_ARGUMENT);
        }

        if (metrics.contains(DEMOGRAPHICS)) {
            if (metrics.size() != 1
                    || since != null
                    || until != null
                    || breakdown == null
                    || !BREAKDOWNS.contains(breakdown)) {
                throw new Failure(INVALID_ARGUMENT);
            }
        } else if (breakdown != null) {
            throw new Failure(INVALID_ARGUMENT);
        }

        long now = Instant.now().getEpochSecond();
        if ((since == null) != (until == null)
                || (since != null && (since < FIRST_INSIGHT || since >= now))
                || (until != null && (until <= FIRST_INSIGHT || until > now))
                || (since != null && until != null && since >= until)) {
            throw new Failure(INVALID_ARGUMENT);
        }

        var uri = account ? path("me", "threads_insights") : path(validatedId(threadId), "insights");
        uri.queryParam("metric", String.join(",", metrics));
        if (breakdown != null) {
            uri.queryParam("breakdown", breakdown);
        }
        if (since != null) {
            uri.queryParam("since", since);
        }
        if (until != null) {
            uri.queryParam("until", until);
        }
        var rows = data(checked(uri.build().toUri()));
        return new Insights(target, threadId, since, until, InsightsMapper.map(rows, metrics, breakdown));
    }

    private <T> Page<T> page(
            UriComponentsBuilder uri, String fields, Integer limit, String after, Function<JsonNode, T> convert) {
        int size = limit == null ? ReadDefaults.LIMIT : limit;
        if (size < 1 || size > 50 || (after != null && !cursor(after))) {
            throw new Failure(INVALID_ARGUMENT);
        }
        uri.queryParam("fields", fields).queryParam("limit", size);
        if (after != null) {
            uri.queryParam("after", "{cursor}");
        }
        var body = checked(uri.encode()
                .buildAndExpand(Map.of("cursor", after == null ? "" : after))
                .toUri());
        var paging = body.path("paging");
        String next = field(paging, "next") == null ? null : field(paging.path("cursors"), "after");
        if (paging.has("next") && (next == null || !cursor(next))) {
            throw new Failure(UPSTREAM_ERROR);
        }
        var data = data(body);
        if (data.size() > size) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return new Page<>(data.valueStream().map(convert).toList(), next);
    }

    private static boolean cursor(String value) {
        return value.matches("[a-zA-Z0-9_+./=-]{1,1024}") && !value.startsWith("//");
    }

    private static boolean validId(String value) {
        return value != null && value.matches("[0-9]{1,32}");
    }

    private static String validatedId(String value) {
        if (!validId(value)) {
            throw new Failure(INVALID_ARGUMENT);
        }
        return value;
    }

    private static JsonNode data(JsonNode node) {
        if (!node.path("data").isArray()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return node.get("data");
    }

    static String field(JsonNode node, String key) {
        return node.path(key).isString() ? node.get(key).asString() : null;
    }

    static String required(JsonNode node, String key) {
        String value = field(node, key);
        if (value == null || value.isBlank()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return value;
    }

    private UriComponentsBuilder path(String... segments) {
        return UriComponentsBuilder.fromUriString(GRAPH)
                .pathSegment(config.version())
                .pathSegment(segments);
    }

    private JsonNode read(URI uri, ReadDeadline deadline) {
        if (guard.probe()) {
            return withToken(token -> exchange(http.get().uri(uri), false, token, ReadMetrics.Phase.MAIN, deadline));
        }
        return withToken(token ->
                ReadRetry.execute(deadline, phase -> exchange(http.get().uri(uri), false, token, phase, deadline)));
    }

    private JsonNode checked(URI uri) {
        return guardedRead(uri, true);
    }

    private VerifiedRead verifyForSharing(ReadDeadline deadline) {
        var snapshot = tokens.current();
        var context = new VerifiedRead(tokens, snapshot, clock, deadline);
        parseProfile(withSnapshot(
                snapshot,
                token -> exchange(http.get().uri(profileUri()), false, token, ReadMetrics.Phase.OWNER, deadline)));
        context.check();
        return context;
    }

    private JsonNode guardedRead(URI uri, boolean verifyOwner) {
        var deadline = desktopWrite ? ReadDeadline.UNBOUNDED : new ReadDeadline(config.readTimeout(), nanoTime);
        quotas.threads().check();
        return guard.execute(
                () -> {
                    if (verifyOwner && !config.expectedUserId().isEmpty()) {
                        if (guard.sharing() && !guard.probe()) {
                            guard.verified(deadline.await(() -> verifyForSharing(deadline)));
                        } else {
                            deadline.await(() -> ownerProfile(deadline));
                        }
                    }
                },
                () -> desktopWrite ? get(uri) : deadline.await(() -> read(uri, deadline)));
    }

    public String createTextContainer(String text, String replyTo) {
        var form = new LinkedMultiValueMap<String, String>();
        form.set("media_type", "TEXT");
        form.set("text", text);
        if (replyTo != null) {
            form.set("reply_to_id", validatedId(replyTo));
        }
        if (!config.expectedUserId().isEmpty()) {
            try {
                ownerProfile(ReadDeadline.UNBOUNDED);
            } catch (Failure failure) {
                throw failure.at(Stage.FETCH_PROFILE);
            }
        }
        return postForId("threads", form);
    }

    public String containerStatus(String containerId) {
        var uri = path(validatedId(containerId))
                .queryParam("fields", "status")
                .build()
                .toUri();
        return required(get(uri), "status");
    }

    public String publishContainer(String containerId) {
        var form = new LinkedMultiValueMap<String, String>();
        form.set("creation_id", validatedId(containerId));
        return postForId("threads_publish", form);
    }

    private String postForId(String edge, MultiValueMap<String, String> form) {
        var request = http.post()
                .uri(path("me", edge).build().toUri())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(form);
        try {
            String id = field(exchange(request, true), "id");
            if (!validId(id)) {
                throw new Failure(PUBLISH_OUTCOME_UNKNOWN);
            }
            return id;
        } catch (Failure failure) {
            // A transport failure or unusable success response cannot rule out a committed write.
            throw switch (failure.problem.code()) {
                case UPSTREAM_TIMEOUT, UPSTREAM_ERROR -> failure.unknownWrite();
                default -> failure;
            };
        }
    }

    private JsonNode get(URI uri) {
        return exchange(http.get().uri(uri), false);
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> spec, boolean writing) {
        return withToken(token -> exchange(spec, writing, token));
    }

    private JsonNode withToken(Function<String, JsonNode> operation) {
        quotas.threads().check();
        return withSnapshot(tokens.current(), operation);
    }

    private JsonNode withSnapshot(TokenState snapshot, Function<String, JsonNode> operation) {
        if (snapshot.status(clock) == TokenState.Status.EXPIRED) {
            throw Failure.token(TokenIssue.TOKEN_EXPIRED);
        }
        try {
            return operation.apply(snapshot.accessToken());
        } catch (Failure failure) {
            if (failure.tokenIssue == TokenIssue.TOKEN_REAUTHORIZATION_REQUIRED) {
                tokens.authorizationRejected(snapshot);
            }
            throw failure;
        }
    }

    private JsonNode exchange(RestClient.RequestHeadersSpec<?> spec, boolean writing, String token) {
        return exchange(spec, writing, token, ReadMetrics.Phase.UNTRACKED, ReadDeadline.UNBOUNDED);
    }

    private JsonNode exchange(
            RestClient.RequestHeadersSpec<?> spec,
            boolean writing,
            String token,
            ReadMetrics.Phase phase,
            ReadDeadline deadline) {
        if (token == null || token.isEmpty()) {
            throw Failure.token(TokenIssue.TOKEN_MISSING);
        }
        if (!token.matches("[!-~]+")) {
            throw Failure.token(TokenIssue.TOKEN_INVALID);
        }
        try {
            guard.checkDispatch();
            return quotas.dispatchThreads(
                    deadline,
                    phase == ReadMetrics.Phase.RETRY,
                    () -> metrics.dispatch(phase, () -> spec.headers(h -> h.setBearerAuth(token))
                            .exchange((request, response) -> readThreadsResponse(response, writing, token))));
        } catch (MetaQuota.RetryBudgetExhausted skipped) {
            metrics.retrySkipped();
            throw skipped;
        } catch (Failure e) {
            throw e;
        } catch (RuntimeException e) {
            throw transportFailure(e);
        }
    }

    private JsonNode readThreadsResponse(ClientHttpResponse response, boolean writing, String token)
            throws java.io.IOException {
        int status = response.getStatusCode().value();
        JsonNode body;
        try {
            body = readResponse(response);
        } catch (Failure failure) {
            // A Graph error inside an ambiguous POST response cannot establish non-delivery.
            if (writing && (status >= 500 || status == 408 || (status >= 300 && status < 400))) {
                throw failure.unknownWrite();
            }
            throw failure;
        }
        // Paging URLs may echo the access token. Keep only the continuation signal.
        if (body.path("paging") instanceof ObjectNode paging) {
            paging.remove("previous");
            if (paging.path("next").isString()
                    && !paging.path("next").asString().isBlank()) {
                paging.put("next", "present");
            } else {
                paging.remove("next");
            }
        }
        if (body.toString().contains(token)) {
            throw new Failure(UPSTREAM_ERROR).response(status, null);
        }
        return body;
    }

    private static Failure transportFailure(RuntimeException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return Failure.transportTimeout();
            }
        }
        return new Failure(UPSTREAM_ERROR);
    }

    private JsonNode readResponse(ClientHttpResponse response) throws java.io.IOException {
        return readResponse(response, JSON);
    }

    private JsonNode readResponse(ClientHttpResponse response, JsonMapper mapper) throws java.io.IOException {
        int status = response.getStatusCode().value();
        JsonNode body;
        try {
            body = mapper.readTree(response.getBody());
        } catch (tools.jackson.core.JacksonException ex) {
            if (status >= 200 && status < 300) {
                throw new Failure(UPSTREAM_ERROR).response(status, null);
            }
            throw map(status, null, response.getHeaders().getFirst("Retry-After"), clock);
        }
        if (!response.getStatusCode().is2xxSuccessful() || body == null || !body.isObject() || body.has("error")) {
            throw map(status, body, response.getHeaders().getFirst("Retry-After"), clock);
        }
        return body;
    }
}
