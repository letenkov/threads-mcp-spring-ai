package ru.letenkov.threadsmcp.client;

import tools.jackson.databind.JsonNode;

public final class ApiErrorMapper {
    public enum Code {
        WRITE_DISABLED("Publishing is disabled.", false),
        CONTAINER_FAILED("Container expired or failed. No publish request was sent.", false),
        CONTAINER_NOT_READY("Container is not ready. No publish request was sent.", false),
        PUBLISH_OUTCOME_UNKNOWN("Outcome unknown. Check Threads manually before attempting another write.", false),
        INVALID_ARGUMENT("Check tool arguments.", false),
        NOT_AUTHORIZED("Check the Threads access token and its expiry.", false),
        PERMISSION_DENIED("Check the account and permissions.", false),
        NOT_FOUND("Resource unavailable.", false),
        RATE_LIMITED("Threads quota reached.", true),
        UPSTREAM_TIMEOUT("Threads request timed out.", true),
        UPSTREAM_ERROR("Invalid or unsuccessful Threads response.", true);

        final String message;
        final boolean retryable;

        Code(String message, boolean retryable) {
            this.message = message;
            this.retryable = retryable;
        }
    }

    public record Problem(Code code, String message, boolean retryable, Integer retryAfterSeconds, String containerId) {}

    public static final class Failure extends RuntimeException {
        public final Problem problem;

        public Failure(Code code) {
            this(code, null);
        }

        private Failure(Code code, Integer delay) {
            this(new Problem(code, code.message, code.retryable, delay, null));
        }

        private Failure(Problem problem) {
            super(problem.message());
            this.problem = problem;
        }

        public Failure forWrite(String containerId) {
            return new Failure(new Problem(problem.code(), problem.message(), false,
                    problem.retryAfterSeconds(), containerId));
        }
    }

    static Failure map(int status, JsonNode body, String retryAfter) {
        int graph = body == null ? -1 : body.path("error").path("code").asInt(-1);
        Code code = switch (graph) {
            case 102, 190 -> Code.NOT_AUTHORIZED;
            case 10, 200, 294 -> Code.PERMISSION_DENIED;
            case 4, 17, 32, 613, 80001 -> Code.RATE_LIMITED;
            case 100 -> body.path("error").path("error_subcode").asInt(-1) == 33
                    ? Code.NOT_FOUND : Code.INVALID_ARGUMENT;
            default -> switch (status) {
                case 400 -> Code.INVALID_ARGUMENT;
                case 401 -> Code.NOT_AUTHORIZED;
                case 403 -> Code.PERMISSION_DENIED;
                case 404 -> Code.NOT_FOUND;
                case 429 -> Code.RATE_LIMITED;
                case 408, 504 -> Code.UPSTREAM_TIMEOUT;
                default -> Code.UPSTREAM_ERROR;
            };
        };
        Integer delay = code == Code.RATE_LIMITED && retryAfter != null && retryAfter.matches("[0-9]{1,8}")
                ? Integer.valueOf(retryAfter) : null;
        return new Failure(code, delay);
    }
}
