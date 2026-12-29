package dev.owlwatch.notifications.infrastructure;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Formata e envia uma mensagem ao provedor. Não registra a URL, que é uma credencial. */
@Component
public class ChannelSender {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient client =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    /**
     * @param permanent repetir não adianta (webhook apagado ou requisição recusada)
     * @param retryAfterSeconds espera pedida pelo provedor em um 429; zero se não houver
     */
    public record Delivery(boolean sent, boolean permanent, long retryAfterSeconds) {}

    public Delivery send(
            String kind, URI url, String severity, String title, String message, String link) {
        try {
            var request =
                    HttpRequest.newBuilder(url)
                            .timeout(Duration.ofSeconds(5))
                            .header("Content-Type", "application/json")
                            .POST(
                                    HttpRequest.BodyPublishers.ofString(
                                            payload(kind, severity, title, message, link)))
                            .build();
            var response = client.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status >= 200 && status < 300) return new Delivery(true, false, 0);
            boolean retryable = status == 408 || status == 429 || status >= 500;
            return new Delivery(
                    false,
                    !retryable,
                    status == 429 ? seconds(response.headers().firstValue("Retry-After")) : 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Delivery(false, false, 0);
        } catch (java.io.IOException e) {
            return new Delivery(false, false, 0);
        }
    }

    static long seconds(Optional<String> header) {
        try {
            return header.map(v -> (long) Math.ceil(Double.parseDouble(v)))
                    .map(v -> Math.clamp(v, 1L, 3600L))
                    .orElse(1L);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    static String payload(String kind, String severity, String title, String message, String link) {
        String icon =
                switch (severity) {
                    case "CRITICAL" -> "🔴";
                    case "WARNING" -> "🟠";
                    case "RECOVERED" -> "🟢";
                    default -> "🦉";
                };
        String text = message + (link.isEmpty() ? "" : "\n" + link);
        if ("SLACK".equals(kind))
            return JSON.writeValueAsString(
                    Map.of(
                            "text",
                            icon + " *" + slack(title) + "*\n" + slack(text),
                            "unfurl_links",
                            false));
        int color =
                switch (severity) {
                    case "CRITICAL" -> 0xE5484D;
                    case "WARNING" -> 0xF5A524;
                    default -> 0x7DD3B0;
                };
        // allowed_mentions vazio: "@everyone" no nome de um serviço não notifica ninguém.
        return JSON.writeValueAsString(
                Map.of(
                        "username",
                        "Owlwatch",
                        "allowed_mentions",
                        Map.of("parse", List.of()),
                        "embeds",
                        List.of(
                                Map.of(
                                        "title",
                                        cut(icon + " " + title, 256),
                                        "description",
                                        cut(text, 4000),
                                        "color",
                                        color))));
    }

    /** Escape exigido pelo Slack; também neutraliza menções como {@code <!channel>}. */
    private static String slack(String text) {
        return cut(text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"), 3500);
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
