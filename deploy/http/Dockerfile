FROM eclipse-temurin:21-jre-noble@sha256:24993b031606539deb2743c4623a63285995177fcabbf8f99378a241dddab5f7

WORKDIR /app
COPY --chmod=0444 target/threads-mcp-spring-ai.jar /app/server.jar
USER 10001:10001
# MCP SDK messages can include client input and session identifiers.
ENTRYPOINT ["java", "-jar", "/app/server.jar", "--spring.profiles.active=streamable-http", \
            "--spring.config.additional-location=file:/run/threads/http.properties", \
            "--logging.level.io.modelcontextprotocol=OFF", \
            "--threads.write-enabled=false", "--threads.bootstrap.smoke-enabled=false"]
