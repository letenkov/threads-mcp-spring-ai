package ru.letenkov.threadsmcp.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;

import com.sun.security.auth.module.UnixSystem;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Terminal filter for the private scrape chain only. No MVC route or container-wide registration. */
final class MetricsEndpoint extends OncePerRequestFilter {
    private final transient byte[] credential;
    private final PrometheusMeterRegistry registry;

    MetricsEndpoint(String file, PrometheusMeterRegistry registry) {
        this.registry = registry;
        try {
            credential = load(Path.of(file));
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Expected a private metrics token file");
        }
    }

    private static byte[] load(Path file) throws IOException {
        if (!file.isAbsolute() || !file.equals(file.toRealPath())) {
            throw new IOException();
        }
        var attrs = Files.readAttributes(file, "unix:uid,mode,nlink", NOFOLLOW_LINKS);
        int mode = (int) attrs.get("mode");
        if ((mode != 0100400 && mode != 0100600)
                || (int) attrs.get("nlink") != 1
                || (int) attrs.get("uid") != new UnixSystem().getUid()) {
            throw new IOException();
        }
        try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            String token = new String(stream.readNBytes(45), US_ASCII);
            if (token.endsWith("\n")) {
                token = token.substring(0, token.length() - 1);
            }
            if (token.length() != 43
                    || !Base64.getUrlEncoder()
                            .withoutPadding()
                            .encodeToString(Base64.getUrlDecoder().decode(token))
                            .equals(token)) {
                throw new IOException();
            }
            return ("Bearer " + token).getBytes(US_ASCII);
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException {
        response.setHeader("Cache-Control", "no-store");
        if (!"127.0.0.1".equals(request.getRemoteAddr())
                || request.getHeader("Origin") != null
                || request.getQueryString() != null
                || request.getContentLengthLong() > 0
                || request.getHeader("Transfer-Encoding") != null) {
            response.setStatus(403);
            return;
        }
        var headers = Collections.list(request.getHeaders("Authorization"));
        if (headers.size() != 1
                || !MessageDigest.isEqual(credential, headers.getFirst().getBytes(US_ASCII))) {
            response.setHeader("WWW-Authenticate", "Bearer");
            response.setStatus(401);
            return;
        }
        response.setContentType("text/plain; version=0.0.4; charset=utf-8");
        response.getWriter().write(registry.scrape());
    }
}
