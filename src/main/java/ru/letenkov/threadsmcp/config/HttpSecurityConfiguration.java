package ru.letenkov.threadsmcp.config;

import java.io.IOException;
import java.util.List;

import io.modelcontextprotocol.spec.McpStreamableServerTransportProvider;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.context.SecurityContextHolderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(HttpSettings.class)
class HttpSecurityConfiguration {
    HttpSecurityConfiguration(Environment env) {
        if (!env.matchesProfiles("streamable-http")
                || !"127.0.0.1".equals(env.getProperty("server.address"))
                || !"/mcp".equals(env.getProperty("spring.ai.mcp.server.streamable-http.mcp-endpoint"))
                || env.getProperty("threads.write-enabled", Boolean.class, false)
                || env.getProperty("threads.bootstrap.smoke-enabled", Boolean.class, false)
                || env.getProperty("spring.ai.mcp.server.stdio", Boolean.class, true)
                || !"STREAMABLE".equalsIgnoreCase(env.getProperty("spring.ai.mcp.server.protocol"))) {
            throw new IllegalStateException("HTTP requires loopback /mcp without STDIO, writes or ping");
        }
    }

    @Bean
    JwtDecoder accessTokens(HttpSettings settings) {
        return validate(NimbusJwtDecoder.withJwkSetUri(settings.jwks()).build(), settings);
    }

    static JwtDecoder validate(NimbusJwtDecoder decoder, HttpSettings settings) {
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(settings.issuer()),
                new JwtClaimValidator<List<String>>("aud", aud -> aud != null && aud.contains(settings.resource())),
                new JwtClaimValidator<>("exp", exp -> exp != null)));
        return decoder;
    }

    @Bean
    SecurityFilterChain mcpSecurity(
            HttpSecurity http,
            HttpSettings settings,
            JwtDecoder decoder,
            McpStreamableServerTransportProvider transport) {
        AuthenticationEntryPoint challenge = (request, response, error) -> {
            response.setHeader(
                    "WWW-Authenticate",
                    "Bearer resource_metadata=\"" + settings.metadataUrl() + "\", scope=\"" + HttpSettings.SCOPE
                            + "\"");
            response.setStatus(401);
        };
        return http.csrf(csrf -> csrf.disable()) // Only explicit Authorization headers, never cookies.
                .requestCache(cache -> cache.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilterBefore(new OriginFilter(settings.origin()), SecurityContextHolderFilter.class)
                .addFilterAfter(new ProtocolVersionFilter(transport.protocolVersions()), AuthorizationFilter.class)
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpSettings.METADATA)
                        .permitAll()
                        .requestMatchers("/mcp")
                        .access((authn, context) -> {
                            var user = authn.get();
                            return new AuthorizationDecision(settings.subject().equals(user.getName())
                                    && user.getAuthorities().stream()
                                            .anyMatch(a -> ("SCOPE_" + HttpSettings.SCOPE).equals(a.getAuthority())));
                        })
                        .anyRequest()
                        .denyAll())
                .exceptionHandling(errors -> errors.authenticationEntryPoint(challenge)
                        .accessDeniedHandler((req, res, ex) -> res.setStatus(403)))
                .oauth2ResourceServer(
                        resource -> resource.protectedResourceMetadata(meta -> meta.protectedResourceMetadataCustomizer(
                                        builder -> builder.resource(settings.resource())
                                                .authorizationServer(settings.issuer())
                                                .scope(HttpSettings.SCOPE)
                                                .tlsClientCertificateBoundAccessTokens(false)))
                                .jwt(jwt -> jwt.decoder(decoder))
                                .authenticationEntryPoint(challenge))
                .build();
    }

    private static final class ProtocolVersionFilter extends OncePerRequestFilter {
        private final List<String> supported;

        ProtocolVersionFilter(List<String> supported) {
            this.supported = List.copyOf(supported);
        }

        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !"/mcp".equals(request.getServletPath());
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            // Initialization negotiates the version in the body. Older clients may omit the header.
            var versions = request.getHeaders("MCP-Protocol-Version");
            if (versions.hasMoreElements()
                    && (!supported.contains(versions.nextElement()) || versions.hasMoreElements())) {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            chain.doFilter(request, response);
        }
    }

    private static final class OriginFilter extends OncePerRequestFilter {
        private final String allowed;

        OriginFilter(String allowed) {
            this.allowed = allowed;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws IOException, ServletException {
            var origins = request.getHeaders("Origin");
            if (origins.hasMoreElements() && (!origins.nextElement().equals(allowed) || origins.hasMoreElements())) {
                response.setStatus(403);
                return;
            }
            chain.doFilter(request, response);
        }
    }
}
