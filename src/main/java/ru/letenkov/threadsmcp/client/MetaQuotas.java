package ru.letenkov.threadsmcp.client;

import java.time.Clock;

/** Local guardrails, not estimates of Meta's remaining allowance. Zero means cooldown only. */
record MetaQuotas(MetaQuota threads, MetaQuota tokens, MetaQuota page) {
    MetaQuotas(Clock clock) {
        this(new MetaQuota(clock, 60), new MetaQuota(clock, 0), new MetaQuota(clock, 0));
    }
}
