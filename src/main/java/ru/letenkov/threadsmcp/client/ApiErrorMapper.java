package ru.letenkov.threadsmcp.client;

import java.time.Clock;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

public final class ApiErrorMapper {
    public enum Code {
        TARGET_UNAVAILABLE("Cannot verify the reply target and its context.", false),
        TARGET_CHANGED("The reply target changed. Review it again.", false),
        DECLINED("Publication declined.", false),
        CANCELLED("Confirmation cancelled.", false),
        NOT_CONFIRMED("Explicit confirmation required.", false),
        CONFIRMATION_TIMEOUT("Confirmation expired.", false),
        PUBLISH_BUSY("Another local publication is in progress.", false),
        PUBLISH_STATE_UNAVAILABLE("Check the private publication journal before continuing.", false),
        IMAGE_UNRESOLVED("Inspect the unfinished image publication. Do not retry.", false),
        ALREADY_SIMULATED("Identical image simulation completed within 24 hours. Nothing sent.", false),
        SIMULATION_UNRESOLVED("Check the unfinished local image simulation. Do not retry.", false),
        ALREADY_PUBLISHED("This post was already published.", false),
        FORM_UNAVAILABLE("This operation requires MCP form elicitation.", false),
        WRITE_DISABLED("Publishing is disabled.", false),
        CONTAINER_FAILED("Container expired or failed. No publish request was sent.", false),
        CONTAINER_NOT_READY("Container is not ready. No publish request was sent.", false),
        PUBLISH_REJECTED("Threads rejected publication. Check the diagnostic fields.", false),
        PUBLISH_OUTCOME_UNKNOWN("Outcome unknown. Check Threads manually before attempting another write.", false),
        INVALID_DRAFT("Prepare a new image preview.", false),
        IMAGE_UNAVAILABLE("Image unavailable.", false),
        TEXT_TOO_LONG("Shorten the text to fit the weighted limit.", false),
        INVALID_ARGUMENT("Check tool arguments.", false),
        NOT_AUTHORIZED("Check the Threads access token and its expiry.", false),
        PERMISSION_DENIED("Check the account and permissions.", false),
        NOT_FOUND("Resource unavailable.", false),
        RATE_LIMITED("Threads quota reached.", true),
        CIRCUIT_OPEN("Threads reads for this tool are temporarily paused.", false),
        CONCURRENCY_LIMIT_EXCEEDED("Too many concurrent Threads reads.", false),
        AGENT_LOOP_DETECTED("Repeated read failure. Stop retrying this call and review its arguments.", false),
        UPSTREAM_TIMEOUT("Threads request timed out.", true),
        UPSTREAM_ERROR("Invalid or unsuccessful Threads response.", true);

        final String message;
        final boolean retryable;

        Code(String message, boolean retryable) {
            this.message = message;
            this.retryable = retryable;
        }
    }

    public enum ImageReason {
        PATH_POLICY("Use a simple PNG or JPEG filename directly in the configured folder."),
        UNSUPPORTED_FORMAT("Export as an 8-bit RGB PNG without alpha or a baseline JPEG."),
        SIZE_LIMIT("Reduce file and preview to 8000000 bytes each, 4096 pixels per side and 16000000 pixels total."),
        UNAVAILABLE("Check local access and try a fresh export.");

        private final String message;

        ImageReason(String message) {
            this.message = message;
        }
    }

    public record Problem(
            Code code,
            String message,
            boolean retryable,
            Integer retryAfterSeconds,
            String containerId,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer actualLength,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer limit,
            @JsonInclude(JsonInclude.Include.NON_NULL) Integer exceededBy,
            @JsonInclude(JsonInclude.Include.NON_NULL) ImageReason reason) {
        public Problem(Code code, String message, boolean retryable, Integer retryAfterSeconds, String containerId) {
            this(code, message, retryable, retryAfterSeconds, containerId, null, null, null, null);
        }
    }

    public enum Stage {
        FETCH_PROFILE,
        FETCH_REPLY_TARGET,
        CREATE_CONTAINER,
        CHECK_CONTAINER_STATUS,
        PUBLISH_CONTAINER
    }

    /** Only Desktop publishing exposes these fields. Never include upstream messages or payloads. */
    public record Diagnostic(Stage stage, Integer httpStatus, Integer apiErrorCode, Integer apiErrorSubcode) {}

    /** Internal token diagnostics never cross the MCP boundary. */
    public enum TokenIssue {
        TOKEN_MISSING,
        TOKEN_INVALID,
        TOKEN_EXPIRED,
        TOKEN_REFRESH_FAILED,
        TOKEN_REFRESH_NOT_SUPPORTED,
        TOKEN_REAUTHORIZATION_REQUIRED,
        INSUFFICIENT_PERMISSIONS,
        RATE_LIMIT_EXCEEDED
    }

    public static final class Failure extends RuntimeException {
        public final Problem problem;
        public final TokenIssue tokenIssue;
        public final Diagnostic diagnostic;
        final boolean transientGateway;
        public final boolean circuitFailure;
        private final boolean loopEligible;

        public Failure(Code code) {
            this(code, null, null);
        }

        public static Failure imageUnavailable(ImageReason reason) {
            return new Failure(
                    new Problem(Code.IMAGE_UNAVAILABLE, reason.message, false, null, null, null, null, null, reason),
                    null,
                    null);
        }

        public static Failure textTooLong(int length, int limit) {
            String message = ("Shorten the text by %d weighted units (%d/%d). "
                            + "Emoji count as UTF-8 bytes, other text as code points.")
                    .formatted(length - limit, length, limit);
            return new Failure(
                    new Problem(Code.TEXT_TOO_LONG, message, false, null, null, length, limit, length - limit, null),
                    null,
                    null);
        }

        private Failure(Code code, Integer delay, TokenIssue issue) {
            this(new Problem(code, code.message, code.retryable, delay, null), issue, null);
        }

        private Failure(Problem problem, TokenIssue tokenIssue, Diagnostic diagnostic) {
            this(problem, tokenIssue, diagnostic, false, false);
        }

        private Failure(
                Problem problem,
                TokenIssue tokenIssue,
                Diagnostic diagnostic,
                boolean transientGateway,
                boolean circuitFailure) {
            super(problem.message());
            this.loopEligible = eligible(problem.code(), diagnostic);
            this.transientGateway = transientGateway;
            this.circuitFailure = circuitFailure;
            this.problem = problem;
            this.tokenIssue = tokenIssue;
            this.diagnostic = diagnostic;
        }

        // Retain only the safe problem and the loop decision across the app credential boundary.
        private Failure(Failure appFailure) {
            super(appFailure.problem.message());
            problem = appFailure.problem;
            loopEligible = appFailure.loopEligible;
            tokenIssue = null;
            diagnostic = null;
            transientGateway = false;
            circuitFailure = false;
        }

        private static boolean eligible(Code code, Diagnostic diagnostic) {
            if (diagnostic == null || diagnostic.httpStatus() == null) {
                return false;
            }
            int status = diagnostic.httpStatus();
            return (code == Code.NOT_FOUND || code == Code.INVALID_ARGUMENT)
                    && (status == 400 || status == 404 || (status >= 200 && status < 300));
        }

        public boolean loopEligible() {
            return loopEligible;
        }

        Failure response(int status, JsonNode body) {
            var error = body == null ? null : body.path("error");
            return new Failure(
                    problem,
                    tokenIssue,
                    new Diagnostic(null, status, numericField(error, "code"), numericField(error, "error_subcode")));
        }

        private static Integer numericField(JsonNode error, String field) {
            var value = error == null ? null : error.path(field);
            return value != null && value.isIntegralNumber() && value.canConvertToInt() && value.asInt() >= 0
                    ? value.asInt()
                    : null;
        }

        Failure unknownWrite() {
            Code code = Code.PUBLISH_OUTCOME_UNKNOWN;
            return new Failure(new Problem(code, code.message, false, null, null), null, diagnostic);
        }

        public Failure at(Stage stage) {
            // Keep the most specific stage when a write performs a nested identity check.
            if (diagnostic != null && diagnostic.stage() != null) {
                return this;
            }
            Problem result = problem;
            if (stage == Stage.PUBLISH_CONTAINER
                    && problem.code() == Code.INVALID_ARGUMENT
                    && diagnostic != null
                    && Integer.valueOf(400).equals(diagnostic.httpStatus())) {
                Code code = Code.PUBLISH_REJECTED;
                result = new Problem(code, code.message, false, null, problem.containerId());
            }
            return new Failure(
                    result,
                    tokenIssue,
                    new Diagnostic(
                            stage,
                            diagnostic == null ? null : diagnostic.httpStatus(),
                            diagnostic == null ? null : diagnostic.apiErrorCode(),
                            diagnostic == null ? null : diagnostic.apiErrorSubcode()));
        }

        public static Failure circuitOpen(Integer seconds) {
            return new Failure(Code.CIRCUIT_OPEN, seconds, null);
        }

        static Failure transportTimeout() {
            var failure = new Failure(Code.UPSTREAM_TIMEOUT);
            return new Failure(failure.problem, null, null, false, true);
        }

        static Failure rateLimited(int seconds) {
            return new Failure(Code.RATE_LIMITED, seconds, TokenIssue.RATE_LIMIT_EXCEEDED);
        }

        static Failure token(TokenIssue issue) {
            return new Failure(Code.NOT_AUTHORIZED, null, issue);
        }

        Failure forAppRead() {
            // App responses must never drive user-token renewal or carry upstream diagnostics.
            return new Failure(this);
        }

        Failure forTokenRequest() {
            if (tokenIssue != null) {
                return this;
            }
            return new Failure(problem, TokenIssue.TOKEN_REFRESH_FAILED, diagnostic);
        }

        public Failure forWrite(String containerId) {
            return new Failure(
                    new Problem(
                            problem.code(),
                            problem.message(),
                            false,
                            problem.retryAfterSeconds(),
                            containerId,
                            problem.actualLength(),
                            problem.limit(),
                            problem.exceededBy(),
                            problem.reason()),
                    tokenIssue,
                    diagnostic);
        }
    }

    static boolean isQuotaCode(int graph) {
        return switch (graph) {
            case 4, 17, 32, 613, 80001 -> true;
            default -> false;
        };
    }

    static Failure map(int status, JsonNode body, String retryAfter, Clock clock) {
        int graph = body == null ? -1 : body.path("error").path("code").asInt(-1);
        Code code = status == 429 || isQuotaCode(graph)
                ? Code.RATE_LIMITED
                : switch (graph) {
                    case 102, 190 -> Code.NOT_AUTHORIZED;
                    case 10, 200, 294 -> Code.PERMISSION_DENIED;
                    case 100 -> body.path("error").path("error_subcode").asInt(-1) == 33
                            ? Code.NOT_FOUND
                            : Code.INVALID_ARGUMENT;
                    default -> switch (status) {
                        case 400 -> Code.INVALID_ARGUMENT;
                        case 401 -> Code.NOT_AUTHORIZED;
                        case 403 -> Code.PERMISSION_DENIED;
                        case 404 -> Code.NOT_FOUND;
                        case 408, 504 -> Code.UPSTREAM_TIMEOUT;
                        default -> Code.UPSTREAM_ERROR;
                    };
                };
        Integer delay = code == Code.RATE_LIMITED ? RetryAfter.seconds(retryAfter, clock) : null;
        TokenIssue issue =
                switch (code) {
                    case NOT_AUTHORIZED -> TokenIssue.TOKEN_REAUTHORIZATION_REQUIRED;
                    case PERMISSION_DENIED -> TokenIssue.INSUFFICIENT_PERMISSIONS;
                    case RATE_LIMITED -> TokenIssue.RATE_LIMIT_EXCEEDED;
                    default -> null;
                };
        var failure = new Failure(code, delay, issue).response(status, body);
        if ((status == 500 || status == 502 || status == 503 || status == 504)
                && (body == null || !body.has("error"))) {
            return new Failure(failure.problem, issue, failure.diagnostic, status != 500 && retryAfter == null, true);
        }
        return failure;
    }
}
