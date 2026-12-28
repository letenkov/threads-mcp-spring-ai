package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.ConnectException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NoRouteToHostException;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpException;
import org.apache.hc.core5.http.config.Http1Config;
import org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection;
import org.apache.hc.core5.http.impl.io.HttpRequestExecutor;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpRequest;
import org.apache.hc.core5.http.protocol.HttpCoreContext;

import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.ADDRESS_REJECTED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.BUDGET_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.CONNECTION_FAILED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.CONNECT_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.DNS_FAILED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.DNS_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.EXCHANGE_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.INTERRUPTED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.INVALID_RESPONSE;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.NETWORK_ERROR;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.RESPONSE_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.SOCKET_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.TLS_BEFORE_SEND;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.TLS_CLOSE_FAILED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.TLS_EXCHANGE_FAILED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.TLS_RESPONSE_FAILED;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.TLS_TIMEOUT;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Stop;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.graph;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.stop;

/** Single direct TLS connection per request. No proxy, redirects, cookies or automatic replay. */
final class LiveImageExchange implements ImageExchange {
    private final String page;
    private final String threads;
    private final Runnable guard;
    private final ImageBudget budget;
    private final MetaQuotas quotas;

    LiveImageExchange(String page, String threads, Runnable guard) {
        this(page, threads, guard, new ImageBudget(System::nanoTime));
    }

    LiveImageExchange(String page, String threads, Runnable guard, ImageBudget budget) {
        this(page, threads, guard, budget, new MetaQuotas(java.time.Clock.systemUTC()));
    }

    LiveImageExchange(String page, String threads, Runnable guard, ImageBudget budget, MetaQuotas quotas) {
        this.quotas = quotas;
        this.budget = budget;
        this.page = Objects.requireNonNull(page);
        this.threads = Objects.requireNonNull(threads);
        this.guard = guard;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("Image transport unavailable");
        }
    }

    private Reason timeout(Reason local) {
        return budget.left() <= 0 ? BUDGET_TIMEOUT : local;
    }

    @Override
    public void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw stop(INTERRUPTED);
        }
    }

    @Override
    public List<String> resolve(String host) {
        var lookup = new FutureTask<>(() -> Arrays.stream(InetAddress.getAllByName(host))
                .filter(Inet4Address.class::isInstance)
                .map(InetAddress::getHostAddress)
                .toList());
        budget.remaining();
        Thread.startVirtualThread(lookup);
        try {
            var addresses = lookup.get(Math.min(budget.remaining(), TimeUnit.SECONDS.toNanos(4)), TimeUnit.NANOSECONDS);
            if (addresses.isEmpty()) {
                throw stop(DNS_FAILED);
            }
            if (addresses.size() > 16 || !addresses.stream().allMatch(ImageCdn::allowed)) {
                throw stop(ADDRESS_REJECTED);
            }
            return addresses;
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw stop(INTERRUPTED);
        } catch (ExecutionException failure) {
            throw stop(DNS_FAILED);
        } catch (TimeoutException failure) {
            throw stop(timeout(DNS_TIMEOUT));
        } finally {
            lookup.cancel(true);
        }
    }

    BasicClassicHttpRequest prepare(Request request) {
        URI uri = request.uri();
        String host = uri.getHost();
        require("https".equals(uri.getScheme())
                && host != null
                && host.equals(uri.getRawAuthority())
                && uri.getRawFragment() == null
                && uri.normalize().equals(uri));
        Key expected =
                switch (request.step()) {
                    case PAGE, UPLOAD, PHOTO, DELETE -> Key.PAGE;
                    case PROFILE, CREATE, STATUS, PUBLISH, POST -> Key.THREADS;
                    case SOURCE, MEDIA -> Key.NONE;
                };
        String method =
                switch (request.step()) {
                    case UPLOAD, CREATE, PUBLISH -> "POST";
                    case DELETE -> "DELETE";
                    default -> "GET";
                };
        require(expected == request.key()
                && method.equals(request.method())
                && method.equals("POST") == (request.body() != null));
        if (expected == Key.NONE) {
            ImageCdn.link(uri.toString(), request.step() == Step.MEDIA);
            require(ImageCdn.allowed(request.address()));
        } else {
            require(request.address() == null
                    && (expected == Key.PAGE
                            ? host.equals("graph.facebook.com")
                                    && uri.getRawPath().startsWith("/v27.0/")
                            : host.equals("graph.threads.net")
                                    && uri.getRawPath().startsWith("/v1.0/")));
        }
        var message = new BasicClassicHttpRequest(method, uri);
        message.setHeader("Host", host);
        message.setHeader("Connection", "close");
        message.setHeader("Accept-Encoding", "identity");
        if (expected != Key.NONE) {
            message.setHeader("Authorization", "Bearer " + (expected == Key.PAGE ? page : threads));
        }
        if (request.body() != null) {
            message.setHeader("Content-Type", request.contentType());
            message.setHeader("Content-Length", Integer.toString(request.body().length));
            message.setEntity(new ByteArrayEntity(request.body(), ContentType.APPLICATION_OCTET_STREAM));
        }
        return message;
    }

    @Override
    public Response exchange(Request request) {
        var message = prepare(request);
        MetaQuota quota =
                switch (request.key()) {
                    case THREADS -> quotas.threads();
                    case PAGE -> quotas.page();
                    case NONE -> null;
                };
        if (quota != null) {
            quota.check();
        }
        String host = request.uri().getHost();
        String pin = request.address() == null ? resolve(host).getFirst() : request.address();
        var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        Reason tlsFailure = TLS_BEFORE_SEND;
        Reason timeoutPhase = CONNECT_TIMEOUT;
        try (var raw = new Socket(Proxy.NO_PROXY)) {
            long limit = Math.min(budget.remaining(), TimeUnit.SECONDS.toNanos(10));
            Thread timeout = Thread.startVirtualThread(() -> {
                try {
                    TimeUnit.NANOSECONDS.sleep(limit);
                    timedOut.set(true);
                    raw.close();
                } catch (InterruptedException | IOException ignored) {
                }
            });
            try {
                raw.connect(new InetSocketAddress(InetAddress.getByName(pin), 443), 4000);
                timeoutPhase = TLS_TIMEOUT;
                String peer = raw.getInetAddress().getHostAddress();
                if (!pin.equals(peer)) {
                    throw stop(ADDRESS_REJECTED);
                }
                var factory = (SSLSocketFactory) SSLSocketFactory.getDefault();
                try (var tls = (SSLSocket) factory.createSocket(raw, host, 443, true);
                        var connection = new DefaultBHttpClientConnection(Http1Config.custom()
                                .setMaxHeaderCount(64)
                                .setMaxLineLength(16384)
                                .build())) {
                    tls.setSoTimeout(6000);
                    var parameters = tls.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    tls.setSSLParameters(parameters);
                    tls.startHandshake();
                    connection.bind(tls);
                    tlsFailure = TLS_EXCHANGE_FAILED;
                    timeoutPhase = EXCHANGE_TIMEOUT;
                    var result = send(message, connection, peer, quota);
                    tlsFailure = TLS_CLOSE_FAILED;
                    return result;
                }
            } finally {
                timeout.interrupt();
            }
        } catch (Stop known) {
            if (timedOut.get()
                    && (known.diagnostic.reason() == INVALID_RESPONSE
                            || known.diagnostic.reason() == TLS_RESPONSE_FAILED
                            || known.diagnostic.reason() == RESPONSE_TIMEOUT)) {
                throw new Stop(timeout(SOCKET_TIMEOUT), known.diagnostic.httpStatus(), null);
            }
            throw known;
        } catch (ApiErrorMapper.Failure known) {
            throw known;
        } catch (SocketTimeoutException timeout) {
            throw stop(timeout(timeoutPhase));
        } catch (javax.net.ssl.SSLException invalid) {
            throw stop(timedOut.get() ? timeout(SOCKET_TIMEOUT) : tlsFailure);
        } catch (ConnectException | NoRouteToHostException failed) {
            throw stop(CONNECTION_FAILED);
        } catch (IOException | HttpException | RuntimeException error) {
            throw stop(timedOut.get() ? timeout(SOCKET_TIMEOUT) : NETWORK_ERROR);
        }
    }

    Response send(
            BasicClassicHttpRequest message, DefaultBHttpClientConnection connection, String peer, MetaQuota quota)
            throws IOException, HttpException {
        guard.run();
        budget.remaining();
        if (quota != null) {
            quota.acquire();
        }
        try (var response = new HttpRequestExecutor().execute(message, connection, HttpCoreContext.create())) {
            return readWithQuota(response, peer, quota);
        }
    }

    static Response readWithQuota(ClassicHttpResponse response, String peer, MetaQuota quota) throws IOException {
        if (quota == null) {
            return read(response, peer, true);
        }
        var header = response.getFirstHeader("Retry-After");
        int delay = quota.retryDelay(header == null ? null : header.getValue());
        if (response.getCode() == 429) {
            // Even a malformed or absent Graph body must start the cooldown.
            quota.pause(delay);
            return read(response, peer, false);
        }
        var result = read(response, peer, false);
        return new Response(result.status(), result.type(), result.body(), peer, () -> quota.pause(delay));
    }

    static Response read(ClassicHttpResponse response, String peer, boolean cdn) throws IOException {
        int status = response.getCode();
        if (status != 200 && (cdn || status < 400 || status > 599)) {
            throw graph(status, null);
        }
        try {
            return body(response, peer, cdn);
        } catch (SocketTimeoutException timeout) {
            throw new Stop(RESPONSE_TIMEOUT, status, null);
        } catch (javax.net.ssl.SSLException interrupted) {
            throw new Stop(TLS_RESPONSE_FAILED, status, null);
        } catch (IOException | RuntimeException invalid) {
            if (status != 200) {
                throw graph(status, null);
            }
            throw new Stop(INVALID_RESPONSE, status, null);
        }
    }

    private static Response body(ClassicHttpResponse response, String peer, boolean cdn) throws IOException {
        require(response.countHeaders("Content-Type") == 1
                && !response.containsHeader("Content-Encoding")
                && response.getEntity() != null);
        String type = response.getFirstHeader("Content-Type")
                .getValue()
                .split(";", 2)[0]
                .trim()
                .toLowerCase(Locale.ROOT);
        if (!cdn && type.equals("text/javascript")) {
            type = "application/json";
        }
        require(cdn ? Set.of("image/png", "image/jpeg").contains(type) : type.equals("application/json"));
        int limit = cdn ? 8_000_000 : 65536;
        require(response.getEntity().getContentLength() <= limit);
        byte[] bytes = response.getEntity().getContent().readNBytes(limit + 1);
        require(bytes.length <= limit);
        return new Response(response.getCode(), type, bytes, peer);
    }
}
