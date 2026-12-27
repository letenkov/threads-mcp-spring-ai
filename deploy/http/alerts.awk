# Feed one minute of unprefixed proxy logs. Never echo log input.
$1 == "mcp" && $2 ~ /^status=[0-9][0-9][0-9]$/ {
    seen++
    if ($2 == "status=401" || $2 == "status=403") auth++
    if ($2 == "status=413") large++
    if ($2 == "status=408") slow++
    if ($4 == "rate=REJECTED") rate++
    if ($5 == "conn=REJECTED") active++
    if ($2 == "status=502" || $2 == "status=504") {
        gateway++
    } else if ($3 ~ /^upstream=5[0-9][0-9]$/) {
        upstream++
    }
}

END {
    if (!seen) {
        print "NO_DATA"
        exit 2
    }

    if (auth >= 5) print "AUTH", auth
    if (large >= 1) print "BODY_SIZE", large
    if (slow >= 3) print "TIMEOUT", slow
    if (rate >= 3) print "RATE", rate
    if (active >= 1) print "CONCURRENCY", active
    if (gateway >= 1) print "GATEWAY", gateway
    if (upstream >= 1) print "UPSTREAM", upstream
}
