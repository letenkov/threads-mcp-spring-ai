package ru.letenkov.threadsmcp.config;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

/** Count application HTTP exchanges before security, independently of MCP tool outcomes. */
final class McpRequestMetrics extends OncePerRequestFilter implements Ordered {
    private final MeterRegistry registry;

    McpRequestMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 100;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"/mcp".equals(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var observation = new Observation(response);
        try {
            chain.doFilter(request, response);
        } catch (IOException | ServletException | RuntimeException error) {
            observation.record("aborted");
            throw error;
        }
        if (request.isAsyncStarted()) {
            try {
                request.getAsyncContext().addListener(observation);
                return;
            } catch (IllegalStateException completed) {
                // Async completion raced listener registration.
            }
        }
        observation.complete();
    }

    private final class Observation implements AsyncListener {
        private final AtomicBoolean recorded = new AtomicBoolean();
        private final HttpServletResponse response;

        Observation(HttpServletResponse response) {
            this.response = response;
        }

        void record(String result) {
            if (recorded.compareAndSet(false, true)) {
                registry.counter("threads.mcp.http.requests", "result", result).increment();
            }
        }

        void complete() {
            int group = response.getStatus() / 100;
            record(group >= 2 && group <= 5 ? group + "xx" : "other");
        }

        @Override
        public void onComplete(AsyncEvent event) {
            complete();
        }

        @Override
        public void onTimeout(AsyncEvent event) {
            record("aborted");
        }

        @Override
        public void onError(AsyncEvent event) {
            record("aborted");
        }

        @Override
        public void onStartAsync(AsyncEvent event) {
            event.getAsyncContext().addListener(this);
        }
    }
}
