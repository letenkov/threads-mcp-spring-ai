#!/usr/bin/env bash
# Run only against an isolated local Docker engine with a trusted, prebuilt JAR.
set -euo pipefail
cd "$(dirname "$0")"
test -s Dockerfile.dockerignore
test -s ../../target/threads-mcp-spring-ai.jar
work=$(mktemp -d)
project="threads-test-${work##*.}"
project=$(printf '%s' "$project" | tr '[:upper:]' '[:lower:]')
export HTTP_SETTINGS_FILE="$work/http.properties"
compose=(docker compose --env-file /dev/null -p "$project" -f compose.yaml)

cleanup() {
    "${compose[@]}" down --rmi local
    rm -f "$HTTP_SETTINGS_FILE" "$work/invalid.log"
    rmdir "$work"
}
trap cleanup EXIT

# Only public fixture values. The enclosing temporary directory is private.
cp http.example.properties "$HTTP_SETTINGS_FILE"
chmod 444 "$HTTP_SETTINGS_FILE"
"${compose[@]}" up -d --build --wait --wait-timeout 90

check_server() {
    local id
    id=$("${compose[@]}" ps -q mcp)
    test "$(docker inspect -f '{{.State.Health.Status}}' "$id")" = healthy
    test "$(docker inspect -f '{{len .HostConfig.PortBindings}}' "$id")" = 0
    test "$(docker inspect -f '{{.HostConfig.ReadonlyRootfs}}' "$id")" = true
    "${compose[@]}" exec -T mcp timeout 10 bash -es <<'PROBE'
set -eu
uname -m
test "$(id -u)" = 10001
test ! -w /run/threads/http.properties
request() {
    exec 3<>/dev/tcp/127.0.0.1/8080
    printf 'GET %s HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n' "$1" >&3
    cat <&3
    exec 3>&-
}
metadata=$(request /.well-known/oauth-protected-resource/mcp)
[[ "$metadata" == 'HTTP/1.1 200 '* && "$metadata" == *'https://mcp.example.org/mcp'* ]]
challenge=$(request /mcp)
[[ "$challenge" == 'HTTP/1.1 401 '* && "$challenge" == *'resource_metadata="https://mcp.example.org/.well-known/oauth-protected-resource/mcp"'* ]]
echo 'PASS non-root, read-only, no published ports, metadata 200, challenge 401'
PROBE
}

check_server
"${compose[@]}" restart mcp
"${compose[@]}" up -d --no-recreate --wait --wait-timeout 90
check_server
"${compose[@]}" down

reject_settings() {
    chmod 444 "$HTTP_SETTINGS_FILE"
    if "${compose[@]}" up -d --no-build --wait --wait-timeout 45; then
        echo 'Unexpected startup with invalid settings' >&2
        exit 1
    fi
    "${compose[@]}" logs --no-color mcp >"$work/invalid.log"
    grep -q "$1" "$work/invalid.log"
    echo "PASS rejected $2"
}

chmod 644 "$HTTP_SETTINGS_FILE"
grep -v '^threads.http.subject=' http.example.properties >"$HTTP_SETTINGS_FILE"
reject_settings 'Expected HTTPS resource ending in /mcp and an owner subject' 'missing owner'
"${compose[@]}" down
chmod 644 "$HTTP_SETTINGS_FILE"
cp http.example.properties "$HTTP_SETTINGS_FILE"
echo 'threads.api.expected-user-id=invalid' >>"$HTTP_SETTINGS_FILE"
reject_settings 'Invalid Threads version, account or timeout' 'invalid Threads ID'
