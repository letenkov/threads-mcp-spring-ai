package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.protocol.HttpCoreContext;
import org.apache.hc.core5.io.CloseMode;

import ru.letenkov.threadsmcp.client.TrendingTopicsClient.Response;
import ru.letenkov.threadsmcp.token.AppAccessToken;

/** Direct HTTP/1.1 over TLS. One connection, one GET, no redirects or automatic replay. */
final class TrendingHttpExchange implements TrendingTopicsClient.Exchange {
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final Http1Config CONFIG =
            Http1Config.custom().setMaxHeaderCount(64).setMaxLineLength(16384).build();

    private final Connector connector;

    TrendingHttpExchange() {
        this(TrendingHttpExchange::connect);
    }

    TrendingHttpExchange(Connector connector) {
        this.connector = connector;
    }

    @FunctionalInterface
    interface Connector {
        SSLSocket open(String host, ReadDeadline deadline) throws IOException;
    }

    @Override
    public Response get(URI uri, AppAccessToken app, ReadDeadline deadline) throws IOException {
        if (TrendingTopicsPayload.COUNTRIES.stream()
                .noneMatch(country -> (TrendingTopicsClient.ENDPOINT + country).equals(uri.toString()))) {
            throw new IOException("Unexpected trends endpoint");
        }
        if (deadline == ReadDeadline.UNBOUNDED) {
            throw new IOException("Missing trends deadline");
        }
        deadline.check();
        try (var tls = connector.open(uri.getHost(), deadline)) {
            return send(tls, uri, app, deadline);
        }
    }

    private static SSLSocket connect(String host, ReadDeadline deadline) throws IOException {
        var raw = new Socket(Proxy.NO_PROXY);
        try {
            var address = new InetSocketAddress(host, 443);
            raw.connect(address, timeoutMillis(deadline));
            var factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
            return (SSLSocket) factory.createSocket(raw, host, 443, true);
        } catch (IOException | RuntimeException error) {
            raw.close();
            throw error;
        }
    }

    private static int timeoutMillis(ReadDeadline deadline) {
        return (int) Math.clamp(TimeUnit.NANOSECONDS.toMillis(deadline.remainingNanos()), 1, 6000);
    }

    private static Response send(SSLSocket tls, URI uri, AppAccessToken app, ReadDeadline deadline) throws IOException {
        tls.setSoTimeout(timeoutMillis(deadline));
        var parameters = tls.getSSLParameters();
        parameters.setEndpointIdentificationAlgorithm("HTTPS");
        tls.setSSLParameters(parameters);
        tls.startHandshake();
        tls.setSoTimeout(timeoutMillis(deadline));
        var connection = new DefaultBHttpClientConnection(CONFIG);
        try {
            connection.bind(tls);
            var request = new BasicClassicHttpRequest("GET", uri.getRawPath() + "?" + uri.getRawQuery());
            request.setHeader("Host", uri.getHost());
            request.setHeader("Connection", "close");
            request.setHeader("Accept", "application/json");
            request.setHeader("Accept-Encoding", "identity");
            request.setHeader("Authorization", app.authorizationHeader());
            deadline.check();
            var response = new HttpRequestExecutor().execute(request, connection, HttpCoreContext.create());
            return read(response, deadline);
        } catch (HttpException invalid) {
            throw new IOException("Invalid trends response");
        } finally {
            // Closing a streaming entity can drain an untrusted, oversized body.
            connection.close(CloseMode.IMMEDIATE);
        }
    }

    private static Response read(ClassicHttpResponse response, ReadDeadline deadline) throws IOException {
        int status = response.getCode();
        var retry = response.getFirstHeader("Retry-After");
        String delay = retry == null ? null : retry.getValue();
        var entity = response.getEntity();
        if (entity == null || status / 100 == 3 || status == 429 || entity.getContentLength() > MAX_BYTES) {
            return new Response(status, delay, null);
        }
        try {
            deadline.check();
            byte[] bytes = entity.getContent().readNBytes(MAX_BYTES + 1);
            deadline.check();
            String body = bytes.length > MAX_BYTES
                    ? null
                    : StandardCharsets.UTF_8
                            .newDecoder()
                            .decode(ByteBuffer.wrap(bytes))
                            .toString();
            return new Response(status, delay, body);
        } catch (IOException malformed) {
            // A valid 403 body may signal quota (613). Otherwise preserve the HTTP rejection.
            if (status == 401 || status == 403) {
                return new Response(status, delay, null);
            }
            throw malformed;
        }
    }
}
