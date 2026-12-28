package ru.letenkov.threadsmcp.client;

import tools.jackson.databind.JsonNode;

/** Only enumerated causes and bounded numeric metadata may cross the MCP boundary. */
public record ImageDiagnostic(Reason reason, Integer httpStatus, Integer apiErrorCode) {
    public enum Reason {
        DNS_FAILED,
        ADDRESS_REJECTED,
        TIMEOUT,
        BUDGET_TIMEOUT,
        DNS_TIMEOUT,
        CONNECT_TIMEOUT,
        TLS_TIMEOUT,
        EXCHANGE_TIMEOUT,
        RESPONSE_TIMEOUT,
        SOCKET_TIMEOUT,
        TLS_BEFORE_SEND,
        TLS_EXCHANGE_FAILED,
        TLS_RESPONSE_FAILED,
        TLS_CLOSE_FAILED,
        CONNECTION_FAILED,
        NETWORK_ERROR,
        HTTP_ERROR,
        GRAPH_ERROR,
        INVALID_RESPONSE,
        IDENTITY_MISMATCH,
        ACCESS_CHANGED,
        RATE_LIMITED,
        PHOTO_OWNER_MISMATCH,
        SOURCE_METADATA_INVALID,
        SOURCE_SIZE_UNAVAILABLE,
        CDN_URL_REJECTED,
        CDN_PEER_MISMATCH,
        CDN_BODY_INVALID,
        UNSUPPORTED_PROFILE,
        IMAGE_DECODE_FAILED,
        DIMENSIONS_MISMATCH,
        PIXELS_MISMATCH,
        JOURNAL_UNAVAILABLE,
        INTERRUPTED,
        CHECK_FAILED
    }

    static final class Stop extends IllegalStateException {
        final ImageDiagnostic diagnostic;

        Stop(Reason reason, Integer status, Integer code) {
            super(reason.name());
            diagnostic =
                    new ImageDiagnostic(reason, status != null && status >= 100 && status <= 599 ? status : null, code);
        }
    }

    public static IllegalStateException rejectedImage(Reason reason) {
        return new Stop(reason, 200, null);
    }

    static Stop stop(Reason reason) {
        return new Stop(reason, null, null);
    }

    static Stop graph(int status, JsonNode json) {
        var code = json == null ? null : json.path("error").path("code");
        Integer numeric = code != null && code.isIntegralNumber() && code.canConvertToInt() && code.asInt() >= 0
                ? code.asInt()
                : null;
        return new Stop(json != null && json.has("error") ? Reason.GRAPH_ERROR : Reason.HTTP_ERROR, status, numeric);
    }

    static ImageDiagnostic from(RuntimeException error) {
        if (error instanceof Stop stop) {
            return stop.diagnostic;
        }
        if (error instanceof ApiErrorMapper.Failure failure) {
            if (failure.problem.code() == ApiErrorMapper.Code.RATE_LIMITED) {
                return new ImageDiagnostic(Reason.RATE_LIMITED, null, null);
            }
            return new ImageDiagnostic(
                    failure.problem.code() == ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE
                            ? Reason.JOURNAL_UNAVAILABLE
                            : Reason.ACCESS_CHANGED,
                    null,
                    null);
        }
        return new ImageDiagnostic(Reason.CHECK_FAILED, null, null);
    }
}
