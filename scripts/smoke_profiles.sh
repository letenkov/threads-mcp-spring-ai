#!/usr/bin/env bash
# Exercise the packaged owner CLI with no Python, MCP client or host credentials.
set -Eeuo pipefail
jar=${1:-target/threads-mcp-spring-ai.jar}
java_bin=$(command -v java)
home=$(mktemp -d)
home=$(cd "$home" && pwd -P)
child=
cleanup() {
    if [[ -n $child ]]; then
        kill "$child" 2>/dev/null || true
        wait "$child" 2>/dev/null || true
    fi
    rm -rf -- "$home"
}
trap cleanup EXIT
trap 'echo "Profile smoke failed at line $LINENO" >&2' ERR
dir="$home/.threads-mcp/profiles/work"

profile_command() {
    local expected=$1 status=0
    shift
    env -i HOME="$home" PATH=/nonexistent "$java_bin" "-Duser.home=$home" -jar "$jar" profile "$@" \
        >"$home/out" 2>"$home/err" || status=$?
    [[ $status == "$expected" && ! -s "$home/out" ]] || exit 1
    if grep -Eq '912345|fixture-secret|Spring Boot|Starting ThreadsMcp' "$home/err"; then
        exit 1
    fi
}

profile_command 0 list </dev/null
[[ ! -s "$home/err" ]]
profile_command 0 create work <<< '{"userId":"912345","tokenMode":"manual"}'
profile_command 0 list </dev/null
[[ $(cat "$home/err") == work ]]
profile_command 0 update work <<< '{"trendingEnabled":true}'
grep -q '"trendingEnabled":true' "$dir/config.json"
grep -q '"tokenMode":"manual"' "$dir/config.json"
cp "$dir/config.json" "$home/expected"
profile_command 1 create work <<< '{"userId":"1"}'
profile_command 1 update work <<< '{"userId":"1"}'
profile_command 1 update work <<< '{"accessToken":"fixture-secret"}'
profile_command 1 unknown work </dev/null
profile_command 0 delete work </dev/null
profile_command 0 delete work <<< 'Work'
cmp "$home/expected" "$dir/config.json"
profile_command 0 delete work <<< 'work'
[[ ! -e "$dir" && -f "$home/.threads-mcp/profile-locks/work.lock" ]]
echo "PASS packaged profile commands"

# A plain launch creates a draft and refuses even a usable global credential.
profile_java() {
    exec env -i HOME="$home" PATH=/nonexistent THREADS_ACCESS_TOKEN=global-fixture THREADS_WRITE_ENABLED=true \
        THREADS_PROFILE_DEFAULT_ACCESS_TOKEN="${default_token:-}" THREADS_PROFILE_WORK_ACCESS_TOKEN=work-fixture \
        "$java_bin" "-Duser.home=$home" -jar "$jar" "$@"
}

check_output() {
    if grep -Eq 'global-fixture|default-fixture|work-fixture' "$home/out" "$home/err"; then
        exit 1
    fi
}

expect_failure() {
    local status=0
    (profile_java "$@") </dev/null >"$home/out" 2>"$home/err" || status=$?
    [[ $status == 1 && ! -s "$home/out" ]]
    check_output
}

# Keep the client connected until the asynchronous initialize response arrives.
check_initialize() {
    local response
    profile_java "$@" <"$home/request" >"$home/reply" 2>"$home/err" &
    child=$!
    exec 3>"$home/request"
    exec 4<"$home/reply"
    cat "$home/input" >&3
    if ! IFS= read -r -t 30 response <&4; then
        echo "No MCP initialize response for ${*:-implicit default}" >&2
        exit 1
    fi
    exec 3>&-
    printf '%s\n' "$response" >"$home/out"
    cat <&4 >>"$home/out"
    exec 4<&-
    wait "$child"
    child=
    check_output
    grep -q '"serverInfo"' "$home/out"
}

default_token=
expect_failure --profile missing
[[ ! -e "$home/.threads-mcp/profiles/default" ]]
expect_failure
grep -q 'profile update default' "$home/err"
draft="$home/.threads-mcp/profiles/default/config.json"
grep -q '"userId":""' "$draft"
profile_command 0 update default <<< '{"userId":"912345"}'
expect_failure
grep -q '"userId":"912345"' "$draft"
default_token=default-fixture
cat > "$home/input" <<'JSON'
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"offline","version":"1"}}}
JSON
mkfifo "$home/request" "$home/reply"
check_initialize
check_initialize --profile default
echo "PASS implicit and explicit default"
