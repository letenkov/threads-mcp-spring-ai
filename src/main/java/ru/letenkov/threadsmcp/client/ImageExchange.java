package ru.letenkov.threadsmcp.client;

import java.net.URI;
import java.util.List;

/** One HTTP dispatch per request. A failed pre-dispatch TLS setup can be retried for reads. */
interface ImageExchange {
    enum Key {
        PAGE,
        THREADS,
        NONE
    }

    enum Step {
        PAGE,
        PROFILE,
        UPLOAD,
        PHOTO,
        SOURCE,
        CREATE,
        STATUS,
        PUBLISH,
        POST,
        MEDIA,
        DELETE
    }

    record Request(Step step, String method, URI uri, Key key, String contentType, byte[] body, String address) {
        @Override
        public String toString() {
            return "ImageRequest[" + step + "]";
        }
    }

    record Response(int status, String type, byte[] body, String peer, Runnable onGraphLimit) {
        Response(int status, String type, byte[] body, String peer) {
            this(status, type, body, peer, () -> {});
        }

        @Override
        public String toString() {
            return "ImageResponse[" + status + "]";
        }
    }

    default void pause() {}

    List<String> resolve(String host);

    Response exchange(Request request);
}
