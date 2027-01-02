#!/usr/bin/env bash
# Direct JAR by default. Pass --python to exercise the matching launcher with the same fixtures.
set -Eeuo pipefail
launcher=direct
if [[ ${1:-} == --python ]]; then
    launcher=python
    shift
fi
jar=${1:-target/threads-mcp-spring-ai.jar}
java_bin=$(command -v java)
home=$(mktemp -d)
home=$(cd "$home" && pwd -P)
child=
second=
cleanup() {
    local pid
    for pid in "$child" "$second"; do
        [[ -n $pid ]] || continue
        kill "$pid" 2>/dev/null || true
        wait "$pid" 2>/dev/null || true
    done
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

launch_path=/nonexistent
launch_command=("$java_bin" "-Duser.home=$home" -jar "$jar")
if [[ $launcher == python ]]; then
    # The JVM can resolve user.home from the OS account even with a temporary HOME.
    # Pin it in a private wrapper and keep the checkout's real .env out of reach.
    mkdir "$home/bin" "$home/scripts" "$home/target"
    cp scripts/run_local.py "$home/scripts/"
    cp "$jar" "$home/target/threads-mcp-spring-ai.jar"
    (umask 077; printf '%s\n' 'THREADS_ACCESS_TOKEN=env-fixture' >"$home/.env")
    printf '#!/bin/bash\nexec %q %q "$@"\n' "$java_bin" "-Duser.home=$home" >"$home/bin/java"
    chmod 700 "$home/bin/java"
    launch_path="$home/bin"
    launch_command=("$(command -v python3)" -I "$home/scripts/run_local.py")
fi

# A plain launch creates a draft and refuses even a usable global credential.
profile_java() {
    exec env -i HOME="$home" PATH="$launch_path" THREADS_ACCESS_TOKEN=global-fixture THREADS_WRITE_ENABLED=true \
        THREADS_PROFILE_DEFAULT_ACCESS_TOKEN="${default_token:-}" THREADS_PROFILE_WORK_ACCESS_TOKEN="$work_token" \
        SPRING_PROFILES_ACTIVE="$active" "${launch_command[@]}" "$@"
}

check_output() {
    if grep -Eq 'global-fixture|default-fixture|work-fixture|store-fixture|env-fixture' "$home/out" "$home/err"; then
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
work_token=work-fixture
active=
expect_failure --profile
expect_failure --profile ../work
expect_failure --profile default --profile work
expect_failure --profile default profile list
expect_failure --profile default --spring.profiles.active=streamable-http
if [[ $launcher == direct ]]; then
    active=streamable-http expect_failure --profile default
else
    expect_failure --env-file --profile work
fi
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

# Use only initialize and tools/list. Both profiles have synthetic manual tokens.
profile_command 0 create work <<< '{"userId":"73","tokenMode":"manual","writeEnabled":true}'
work_token='' expect_failure --profile work
profile_command 0 update work <<< '{"writeEnabled":true}'

catalog() {
    local response count
    cat "$home/input"
    IFS= read -r -t 30 response
    [[ $response == *'"serverInfo"'* ]]
    printf '%s\n' "$response" >"$home/$1.out"
    printf '%s\n' '{"jsonrpc":"2.0","method":"notifications/initialized"}'
    printf '%s\n' '{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}'
    IFS= read -r -t 30 response
    printf '%s\n' "$response" >>"$home/$1.out"
    [[ $response == *'"threads_get_profile"'* && $response == *'"threads_get_my_replies"'* ]]
    count=$(printf '%s\n' "$response" | grep -Eo '"name":[[:space:]]*"threads_[a-z_]+"' | wc -l)
    if [[ $1 == work ]]; then
        [[ $count -eq 11 ]]
        [[ $response == *'"threads_create_thread"'* && $response == *'"threads_reply_to_thread"'* ]]
    else
        [[ $count -eq 9 ]]
        [[ $response != *'"threads_create_thread"'* && $response != *'"threads_reply_to_thread"'* ]]
    fi
}

mkfifo "$home/work.in" "$home/work.reply"
profile_java <"$home/request" >"$home/reply" 2>"$home/default.err" &
child=$!
exec 3>"$home/request" 4<"$home/reply"
# The second JVM must not retain the first client's write end across EOF.
profile_java --profile work 3>&- 4<&- <"$home/work.in" >"$home/work.reply" 2>"$home/work.err" &
second=$!
exec 5>"$home/work.in" 6<"$home/work.reply"
catalog default <&4 >&3
catalog work <&6 >&5

profile_command 1 update default <<< '{"writeEnabled":true}'
profile_command 1 delete work <<< 'work'
exec 3>&-
wait "$child"
child=
exec 4<&-
profile_command 0 update default <<< '{"writeEnabled":false}'
profile_command 1 update work <<< '{"writeEnabled":false}'
exec 5>&-
wait "$second"
second=
exec 6<&-
profile_command 0 delete work <<< 'work'
expect_failure --profile work
if grep -Eq 'global-fixture|default-fixture|work-fixture|store-fixture|env-fixture' "$home"/{work,default}.{out,err}; then
    exit 1
fi
echo "PASS simultaneous profile catalogs, lock lifetime and no fallback"

# A broken managed store must fail before owner verification and release the lock.
profile_command 0 create work <<< '{"userId":"73","tokenMode":"managed"}'
expect_failure --profile work
(umask 077; printf '%s' 'store-fixture' >"$dir/token.json")
expect_failure --profile work
[[ $(cat "$dir/token.json") == store-fixture ]]
profile_command 0 delete work <<< 'work'
profile_command 0 create work <<< '{"userId":"73","tokenMode":"manual"}'
check_initialize --profile work
echo "PASS managed startup failure, redaction and restart"

if [[ $launcher == python ]]; then
    profile_command 0 delete default <<< 'cancel'
    grep -q '"userId":"912345"' "$draft"
    profile_command 0 delete default <<< 'default'
    check_initialize --env-file
    [[ ! -e $draft ]]
    expect_failure
    grep -q '"userId":""' "$draft"
    check_initialize --profile work

    # Legacy managed profile, deliberately expired before any owner lookup.
    legacy="$home/.threads-mcp/profiles/legacy"
    mkdir -m 700 "$legacy"
    (umask 077
     printf '%s\n' '{"userId":"73"}' >"$legacy/config.json"
     printf '%s\n' '{"version":1,"ownerId":"73","type":"bearer","token":"store-fixture","kind":"LONG","issuedAt":"2020-01-01T00:00:00Z","expiresAt":"2020-02-01T00:00:00Z","lastRefreshedAt":null,"scopes":null}' >"$legacy/token.json")
    cp "$legacy/config.json" "$home/old-config"
    cp "$legacy/token.json" "$home/old-token"
    expect_failure --profile legacy
    grep -q 'Threads token expired' "$home/err"
    cmp "$home/old-config" "$legacy/config.json"
    cmp "$home/old-token" "$legacy/token.json"
    echo "PASS Python delegation, explicit .env, default recreation and legacy v1 store"
fi
