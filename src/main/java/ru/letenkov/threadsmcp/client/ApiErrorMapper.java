package ru.letenkov.threadsmcp.client;

import tools.jackson.databind.JsonNode;

public final class ApiErrorMapper {
    public enum Code {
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

    public record Problem(Code code, String message, boolean retryable, Integer retryAfterSeconds) {}

    public static final class Failure extends RuntimeException {
        public final Problem problem;

        public Failure(Code code) {
            this(code, null);
        }

        private Failure(Code code, Integer delay) {
            super(code.message);
            problem = new Problem(code, code.message, code.retryable, delay);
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
