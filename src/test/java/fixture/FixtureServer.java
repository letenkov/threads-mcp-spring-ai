package fixture;

import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

public class FixtureServer {
    public static void main(String[] args) {
        SpringApplication.run(new Class<?>[]{ThreadsMcpApplication.class, FixtureServer.class}, args);
    }

    @Bean @Primary
    ThreadsApiClient fixtureClient(ThreadsProperties properties) {
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        for (String file : new String[]{"profile","posts","post","account","insights","replies","conversation"}) {
            mock.expect(anything()).andExpect(header("Authorization", "Bearer fixture-secret"))
                    .andRespond(withSuccess(new ClassPathResource("fixtures/" + file + ".json"), MediaType.APPLICATION_JSON));
        }
        mock.expect(anything()).andRespond(withBadRequest().body(new ClassPathResource("fixtures/token.json")));
        return new ThreadsApiClient(properties, builder.build());
    }
}
