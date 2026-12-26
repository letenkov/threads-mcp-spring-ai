package ru.letenkov.threadsmcp.config;

import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.SchedulingConfigurer;

import ru.letenkov.threadsmcp.token.TokenLifecycleService;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "threads.token", name = "shared-enabled", havingValue = "false", matchIfMissing = true)
@EnableScheduling
public class TokenLifecycleConfiguration {
    @Bean
    SchedulingConfigurer tokenChecks(
            ObjectProvider<TokenLifecycleService> services, ObjectProvider<MeterRegistry> meters) {
        // Resolve after the context has validated the configured token provider.
        return registrar -> {
            var lifecycle = services.getObject();
            meters.ifUnique(lifecycle::bindMetrics);
            registrar.addTriggerTask(
                    lifecycle::check,
                    context -> context.lastCompletion() == null
                            ? context.getClock().instant()
                            : lifecycle.nextCheck());
        };
    }
}
