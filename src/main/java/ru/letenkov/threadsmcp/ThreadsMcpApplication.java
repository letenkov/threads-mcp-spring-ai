package ru.letenkov.threadsmcp;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.support.DefaultSingletonBeanRegistry;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
import ru.letenkov.threadsmcp.token.ProfileLaunch;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenLifecycleService;

/**
 * STDIO by default. The streamable-http profile enables authenticated HTTP.
 */
@SpringBootApplication
@EnableConfigurationProperties({ThreadsProperties.class, TokenLifecycleProperties.class})
public class ThreadsMcpApplication {

    @Bean
    ThreadsTokenProvider threadsTokenProvider(
            ThreadsProperties api,
            TokenLifecycleProperties settings,
            Environment env,
            Optional<ApplicationArguments> launch) {
        boolean desktop = launch.map(args -> DesktopImport.requested(args.getSourceArgs()))
                .orElse(false);
        return TokenProviderFactory.create(api, settings, env, desktop);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads", name = "desktop-import", havingValue = "true")
    DesktopImport.Permissions desktopPermissions(ThreadsProperties api, ThreadsTokenProvider tokens)
            throws IOException {
        // Resolve only after the importer has removed the one-time token and opened the shared store.
        if (!(tokens instanceof ManagedTokenProvider.Shared)) {
            throw new IllegalStateException("Expected shared tokens");
        }
        return DesktopImport.permissions(api.expectedUserId());
    }

    @Bean
    ThreadsApiClient threadsApiClient(
            ThreadsProperties properties,
            ThreadsTokenProvider tokens,
            @Value("${threads.resilience.concurrency.max-concurrent-reads:4}") int maxReads,
            @Value("${threads.resilience.retry.max-retries-per-minute:5}") int maxRetries) {
        return ThreadsApiClient.create(properties, tokens, maxReads, maxRetries);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    @ConditionalOnProperty(
            prefix = "threads.token",
            name = "shared-enabled",
            havingValue = "false",
            matchIfMissing = true)
    TokenLifecycleService tokenLifecycleService(
            ThreadsTokenProvider tokens,
            ThreadsApiClient client,
            ThreadsProperties api,
            TokenLifecycleProperties settings,
            Optional<ProfileLaunch> profile) {
        return ((ManagedTokenProvider) tokens)
                .start(
                        client,
                        api,
                        settings,
                        profile.isPresent()
                                ? key -> (String) profile.get().settings().get(key)
                                : System::getenv);
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "management-enabled", havingValue = "true")
    @ConditionalOnProperty(
            prefix = "threads.token",
            name = "shared-enabled",
            havingValue = "false",
            matchIfMissing = true)
    ThreadPoolTaskScheduler taskScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setDaemon(true); // STDIO must terminate on EOF.
        scheduler.setThreadNamePrefix("threads-token-");
        return scheduler;
    }

    @Bean
    @ConditionalOnProperty(prefix = "threads.token", name = "shared-enabled", havingValue = "true")
    InitializingBean sharedRenewal(
            ThreadsTokenProvider tokens, ThreadsApiClient client, Optional<DesktopImport.Permissions> desktop) {
        return () -> ((ManagedTokenProvider.Shared) tokens).startRenewal(client, desktop.isPresent());
    }

    public static void main(String[] args) {
        if (Arrays.stream(args).anyMatch(a -> a.startsWith("--profile"))) {
            if (args.length != 2 || !args[0].equals("--profile") || httpRequested()) {
                System.err.println("Use --profile NAME only for local STDIO.");
                System.exit(1);
                return;
            }
            launchProfile(args[1]);
        } else if (OwnerCommands.runIfRequested(args)) {
            return;
        } else if (args.length == 0 && !httpRequested()) {
            launchProfile("default");
        } else {
            SpringApplication.run(ThreadsMcpApplication.class, DesktopImport.arguments(args));
        }
    }

    private static boolean httpRequested() {
        String active = System.getProperty("spring.profiles.active", System.getenv("SPRING_PROFILES_ACTIVE"));
        return active != null
                && Arrays.stream(active.split(",")).map(String::trim).anyMatch("streamable-http"::equals);
    }

    private static void launchProfile(String name) {
        ProfileLaunch launch;
        try {
            launch = ProfileLaunch.open(Path.of(System.getProperty("user.home")), name, System.getenv());
        } catch (ProfileLaunch.Incomplete missing) {
            System.err.println("Finish ~/.threads-mcp/profiles/default/config.json before starting. "
                    + "Run profile update default and replace the example ID in {\"userId\":\"42\"}. "
                    + "Set THREADS_PROFILE_DEFAULT_ACCESS_TOKEN outside the file.");
            System.exit(1);
            return;
        } catch (IOException | RuntimeException failure) {
            System.err.println("Cannot start the selected profile. Check its private settings, lock and scoped token.");
            if (name.equals("default")) {
                System.err.println("Check ~/.threads-mcp/profiles/default/config.json. Run profile update default "
                        + "and enter your numeric userId as a JSON string. For manual mode set "
                        + "THREADS_PROFILE_DEFAULT_ACCESS_TOKEN outside the file.");
            }
            System.exit(1);
            return;
        }
        var environment = new StandardEnvironment();
        var sources = environment.getPropertySources();
        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        sources.addFirst(new MapPropertySource("localProfile", launch.settings()));
        var app = new SpringApplication(ThreadsMcpApplication.class);
        app.setEnvironment(environment);
        app.addInitializers(context -> {
            var registry = (DefaultSingletonBeanRegistry) context.getBeanFactory();
            registry.registerSingleton("profileLaunch", launch);
            registry.registerDisposableBean("profileLaunch", launch::close);
        });
        app.run("--spring.config.location=classpath:/application.yml");
    }
}
