package ru.letenkov.threadsmcp.config;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("threads.http")
record HttpSettings(String issuer, String jwks, String resource, String subject, String origin) {
    static final String SCOPE = "threads.read";
    static final String METADATA = "/.well-known/oauth-protected-resource/mcp";

    HttpSettings {
        https(issuer);
        https(jwks);
        if (!"/mcp".equals(https(resource).getRawPath()) || subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("Expected HTTPS resource ending in /mcp and an owner subject");
        }
        if (origin != null && !https(origin).getRawPath().isEmpty()) {
            throw new IllegalArgumentException("Expected an HTTPS origin without a path");
        }
    }

    private static URI https(String value) {
        URI uri = URI.create(value == null ? "" : value);
        if (!"https".equals(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Configure HTTPS issuer, JWKS and resource URLs without credentials");
        }
        return uri;
    }

    String metadataUrl() {
        return resource.substring(0, resource.length() - "/mcp".length()) + METADATA;
    }
}
