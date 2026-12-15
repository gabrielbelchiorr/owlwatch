package dev.owlwatch.identity;

import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import java.net.*;
import java.net.http.*;
import java.util.UUID;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.*;

/**
 * Regressão: atrás do nginx, todo tráfego chegava do mesmo IP e compartilhava um único balde de
 * rate limit. Com {@code native}, o Tomcat só aceita X-Forwarded-For de proxies internos.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.forward-headers-strategy=native")
class ForwardedClientAddressIT extends DatabaseTestSupport {
    @LocalServerPort int port;

    private final HttpClient client =
            HttpClient.newBuilder()
                    .cookieHandler(new CookieManager())
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    private String[] csrf() throws Exception {
        var response =
                client.send(
                        HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/csrf")).build(),
                        HttpResponse.BodyHandlers.ofString());
        var header = Pattern.compile("\"headerName\":\"([^\"]+)\"").matcher(response.body());
        var token = Pattern.compile("\"token\":\"([^\"]+)\"").matcher(response.body());
        assertThat(header.find() && token.find()).isTrue();
        return new String[] {header.group(1), token.group(1)};
    }

    private int login(String forwardedFor, String[] csrf) throws Exception {
        // E-mail aleatório: isola o limite por origem do limite por conta.
        String body =
                "email=" + UUID.randomUUID() + "%40example.test&password=wrong-password-123456";
        return client.send(
                        HttpRequest.newBuilder(URI.create(base() + "/api/v1/auth/login"))
                                .header("Content-Type", "application/x-www-form-urlencoded")
                                .header("X-Forwarded-For", forwardedFor)
                                .header(csrf[0], csrf[1])
                                .POST(HttpRequest.BodyPublishers.ofString(body))
                                .build(),
                        HttpResponse.BodyHandlers.discarding())
                .statusCode();
    }

    private String base() {
        return "http://127.0.0.1:" + port;
    }

    @Test
    void eachClientBehindTheProxyHasItsOwnLoginBucket() throws Exception {
        var csrf = csrf();
        for (int i = 0; i < 10; i++) assertThat(login("203.0.113.10", csrf)).isEqualTo(401);
        assertThat(login("203.0.113.10", csrf)).isEqualTo(429);
        // Outro cliente atrás do mesmo proxy não é penalizado pelo primeiro.
        assertThat(login("203.0.113.11", csrf)).isEqualTo(401);
    }
}
