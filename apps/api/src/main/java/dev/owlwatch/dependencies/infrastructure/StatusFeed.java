package dev.owlwatch.dependencies.infrastructure;

import dev.owlwatch.dependencies.application.Provider;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Lê o resumo publicado por uma página oficial de status. */
@Component
public class StatusFeed {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_INCIDENTS = 5;
    private static final Set<String> INDICATORS =
            Set.of("none", "minor", "major", "critical", "maintenance");
    private final HttpClient client =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(4))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();

    /** {@code incidents} é um array JSON com nome, estado, link e última atualização. */
    public record Snapshot(String indicator, String description, String incidents) {
        public boolean troubled() {
            return StatusFeed.troubled(indicator);
        }
    }

    public static boolean troubled(String indicator) {
        return Set.of("minor", "major", "critical").contains(indicator);
    }

    /** Vazio quando a página não respondeu: falta de notícia não é queda do provedor. */
    public Optional<Snapshot> read(Provider provider) {
        try {
            var request =
                    HttpRequest.newBuilder(URI.create(provider.page() + "/api/v2/summary.json"))
                            .timeout(Duration.ofSeconds(8))
                            .header("Accept", "application/json")
                            .build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var body = response.body()) {
                if (response.statusCode() != 200) return Optional.empty();
                return parse(JSON.readTree(body.readNBytes(MAX_BYTES)));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception unavailable) {
            return Optional.empty();
        }
    }

    static Optional<Snapshot> parse(JsonNode summary) {
        String indicator = summary.path("status").path("indicator").asString("");
        if (!INDICATORS.contains(indicator)) return Optional.empty();
        var incidents = new ArrayList<Map<String, String>>();
        for (JsonNode incident : summary.path("incidents")) {
            if (incidents.size() == MAX_INCIDENTS) break;
            String link = incident.path("shortlink").asString("");
            incidents.add(
                    Map.of(
                            "name",
                            cut(incident.path("name").asString("")),
                            "status",
                            cut(incident.path("status").asString("")),
                            "link",
                            link.startsWith("https://") ? cut(link) : "",
                            "updatedAt",
                            cut(incident.path("updated_at").asString(""))));
        }
        return Optional.of(
                new Snapshot(
                        indicator,
                        cut(summary.path("status").path("description").asString("")),
                        JSON.writeValueAsString(incidents)));
    }

    private static String cut(String text) {
        String clean = text.replace("\0", "");
        return clean.length() <= 300 ? clean : clean.substring(0, 299) + "…";
    }
}
