#!/bin/bash
set -eu
check() {
    local protocol status rest
    exec 3<>/dev/tcp/127.0.0.1/8080
    printf '%s %s HTTP/1.1\r\nHost: localhost\r\nContent-Length: 0\r\nConnection: close\r\n\r\n' "$1" "$2" >&3
    read -r protocol status rest <&3
    exec 3>&-
    test "$status" = "$3"
}
check GET /.well-known/oauth-protected-resource/mcp 200
if [[ $1 == ready ]]; then
    check POST /mcp 401
fi
