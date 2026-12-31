package dev.owlwatch.notifications.infrastructure;

import com.sun.net.httpserver.HttpServer;
import dev.owlwatch.notifications.application.AlertChannels;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

class ChannelSenderTest {
    private final ChannelSender sender = new ChannelSender();
    private final AtomicInteger status = new AtomicInteger(204);
    private final AtomicInteger redirected = new AtomicInteger();
    private final AtomicReference<String> body = new AtomicReference<>();
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext(
                "/hook",
                exchange -> {
                    body.set(
                            new String(
                                    exchange.getRequestBody().readAllBytes(),
                                    StandardCharsets.UTF_8));
                    exchange.getResponseHeaders().set("Retry-After", "7.2");
                    exchange.getResponseHeaders().set("Location", "/other");
                    exchange.sendResponseHeaders(status.get(), -1);
                    exchange.close();
                });
        server.createContext(
                "/other",
                exchange -> {
                    redirected.incrementAndGet();
                    exchange.sendResponseHeaders(204, -1);
                    exchange.close();
                });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private ChannelSender.Delivery send(int code) {
        status.set(code);
        var url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/hook");
        return sender.send(
                "DISCORD", url, "CRITICAL", "Título", "Mensagem", "http://x/incidents/1");
    }

    @Test
    void classifiesProviderAnswers() {
        assertThat(send(204).sent()).isTrue();
        assertThat(body.get()).contains("Título", "http://x/incidents/1");
        assertThat(send(404)).isEqualTo(new ChannelSender.Delivery(false, true, 0));
        assertThat(send(503)).isEqualTo(new ChannelSender.Delivery(false, false, 0));
        assertThat(send(429)).isEqualTo(new ChannelSender.Delivery(false, false, 8));
        assertThat(send(302).sent()).isFalse();
        assertThat(redirected.get()).isZero();
    }

    @Test
    void unreachableProviderIsRetried() {
        server.stop(0);
        assertThat(send(204)).isEqualTo(new ChannelSender.Delivery(false, false, 0));
    }

    @Test
    void retryAfterIsBoundedAndTolerant() {
        assertThat(ChannelSender.seconds(Optional.of("999999"))).isEqualTo(3600);
        assertThat(ChannelSender.seconds(Optional.of("amanhã"))).isEqualTo(1);
        assertThat(ChannelSender.seconds(Optional.empty())).isEqualTo(1);
    }

    @Test
    void mentionsInServiceNamesNotifyNobody() {
        assertThat(ChannelSender.payload("DISCORD", "", "WARNING", "@everyone", "m", ""))
                .contains("\"allowed_mentions\":{\"parse\":[]}");
        assertThat(ChannelSender.payload("SLACK", "", "WARNING", "<!channel> & co", "m", ""))
                .contains("&lt;!channel&gt; &amp; co")
                .doesNotContain("<!channel>");
    }

    @Test
    void acceptsOnlyOfficialWebhookAddresses() {
        String token = "a".repeat(68);
        String discord = "https://discord.com/api/webhooks/123456789012345678/" + token;
        assertThat(AlertChannels.validUrl("DISCORD", discord)).isTrue();
        assertThat(AlertChannels.validUrl("SLACK", discord)).isFalse();
        assertThat(AlertChannels.validUrl("OTHER", discord)).isFalse();
        assertThat(AlertChannels.validUrl("DISCORD", null)).isFalse();
        for (String url :
                new String[] {
                    discord.replace("https", "http"),
                    discord.replace("discord.com", "discord.com.evil.test"),
                    discord.replace("discord.com", "discord.com@127.0.0.1"),
                    discord.replace("discord.com", "discord.com:8080"),
                    discord + "?wait=true",
                    discord + "/../../x"
                }) assertThat(AlertChannels.validUrl("DISCORD", url)).as(url).isFalse();
    }

    @Test
    void phoneAndChatProvidersReceiveTheRecipientInTheBody() {
        var push = URI.create("https://ntfy.sh/owlwatch-0123456789");
        assertThat(ChannelSender.target("NTFY", push)).hasToString("https://ntfy.sh/");
        assertThat(
                        ChannelSender.payload(
                                "NTFY",
                                ChannelSender.recipient("NTFY", push),
                                "CRITICAL",
                                "Queda",
                                "m",
                                "http://x/1"))
                .contains("\"topic\":\"owlwatch-0123456789\"", "\"priority\":5", "\"click\"");
        String bot = "https://api.telegram.org/bot123456789:" + "a".repeat(35) + "/sendMessage";
        var telegram = URI.create(bot + "?chat_id=-100200");
        assertThat(ChannelSender.target("TELEGRAM", telegram)).hasToString(bot);
        assertThat(ChannelSender.recipient("TELEGRAM", telegram)).isEqualTo("-100200");
        assertThat(ChannelSender.payload("GOOGLE_CHAT", "", "WARNING", "<users/all>", "m", ""))
                .doesNotContain("<users/all>");
        assertThat(AlertChannels.validUrl("NTFY", push.toString())).isTrue();
        assertThat(AlertChannels.validUrl("NTFY", "https://ntfy.sh/curto")).isFalse();
        assertThat(AlertChannels.validUrl("NTFY", push + "/../x")).isFalse();
        assertThat(AlertChannels.validUrl("TELEGRAM", telegram.toString())).isTrue();
        assertThat(AlertChannels.validUrl("TELEGRAM", telegram + "&x=1")).isFalse();
        assertThat(
                        AlertChannels.validUrl(
                                "GOOGLE_CHAT",
                                "https://chat.googleapis.com/v1/spaces/AAAAbbbb/messages?key="
                                        + "k".repeat(39)
                                        + "&token="
                                        + "t".repeat(43)))
                .isTrue();
    }
}
