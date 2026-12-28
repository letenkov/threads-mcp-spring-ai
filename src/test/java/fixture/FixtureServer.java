package fixture;

import java.net.http.HttpTimeoutException;

import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

public class FixtureServer {
    public static void main(String[] args) {
        SpringApplication.run(new Class<?>[] {ThreadsMcpApplication.class, FixtureServer.class}, args);
    }

    @Bean
    @Primary
    ThreadsApiClient fixtureClient(ThreadsProperties properties) {
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        // A single profile tool call over either transport must recover from this gateway failure.
        String profile = "https://graph.threads.net/v1.0/me"
                + "?fields=id,username,name,threads_biography,threads_profile_picture_url";
        mock.expect(requestTo(profile))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fixture-secret"))
                .andRespond(withRawStatus(503));
        mock.expect(requestTo(profile))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer fixture-secret"))
                .andRespond(withSuccess(new ClassPathResource("fixtures/profile.json"), MediaType.APPLICATION_JSON));
        for (String file : new String[] {
            "search", "mentions", "posts", "post", "account", "demographics", "insights", "replies", "conversation"
        }) {
            mock.expect(anything())
                    .andExpect(header("Authorization", "Bearer fixture-secret"))
                    .andRespond(withSuccess(
                            new ClassPathResource("fixtures/" + file + ".json"), MediaType.APPLICATION_JSON));
        }
        mock.expect(requestTo("https://graph.threads.net/v1.0/999"
                        + "?fields=id,text,timestamp,permalink,media_type,has_replies,username"))
                .andRespond(withSuccess(new ClassPathResource("fixtures/post.json"), MediaType.APPLICATION_JSON));
        mock.expect(anything()).andRespond(withBadRequest().body(new ClassPathResource("fixtures/token.json")));
        mock.expect(requestTo(profile)).andRespond(withRawStatus(404));
        mock.expect(requestTo(profile)).andRespond(withRawStatus(404));
        for (String parent : new String[] {"", "&reply_to_id=123"}) {
            mock.expect(method(HttpMethod.POST))
                    .andExpect(content().string("media_type=TEXT&text=test" + parent))
                    .andRespond(
                            withSuccess(new ClassPathResource("fixtures/container.json"), MediaType.APPLICATION_JSON));
            mock.expect(method(HttpMethod.GET))
                    .andRespond(withSuccess(new ClassPathResource("fixtures/ready.json"), MediaType.APPLICATION_JSON));
            mock.expect(method(HttpMethod.POST))
                    .andExpect(content().string("creation_id=7001"))
                    .andRespond(
                            withSuccess(new ClassPathResource("fixtures/published.json"), MediaType.APPLICATION_JSON));
        }
        mock.expect(method(HttpMethod.POST))
                .andRespond(withSuccess(new ClassPathResource("fixtures/container.json"), MediaType.APPLICATION_JSON));
        mock.expect(method(HttpMethod.GET))
                .andRespond(withSuccess(new ClassPathResource("fixtures/ready.json"), MediaType.APPLICATION_JSON));
        mock.expect(method(HttpMethod.POST)).andRespond(withException(new HttpTimeoutException("fixture-secret")));
        return new ThreadsApiClient(properties, builder.build());
    }
}
