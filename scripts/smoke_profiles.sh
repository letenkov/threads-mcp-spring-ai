#!/usr/bin/env bash
# Exercise the packaged owner CLI with no Python, MCP client or host credentials.
set -euo pipefail
jar=${1:-target/threads-mcp-spring-ai.jar}
java_bin=$(command -v java)
home=$(mktemp -d)
home=$(cd "$home" && pwd -P)
trap 'rm -rf -- "$home"' EXIT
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
