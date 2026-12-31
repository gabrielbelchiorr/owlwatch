package dev.owlwatch.monitoring.infrastructure;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;

/**
 * Vencimento do domínio pelo RDAP, o sucessor do WHOIS. O servidor de cada extensão vem da lista
 * oficial da IANA; nenhum endereço fornecido pelo usuário é chamado, só o nome é consultado.
 */
@Component
public class DomainRegistry {
    private static final URI BOOTSTRAP = URI.create("https://data.iana.org/rdap/dns.json");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final int MAX_BYTES = 1024 * 1024;
    private final HttpClient client =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(4))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
    private Map<String, String> servers = Map.of();
    private Instant loadedAt = Instant.EPOCH;

    public record Registration(String domain, Instant expiresAt) {}

    /** Vazio quando a extensão não publica o vencimento ou o registro não respondeu. */
    public Optional<Registration> find(String host) {
        var labels = host.toLowerCase(Locale.ROOT).split("\\.");
        try {
            String server = servers().get(labels[labels.length - 1]);
            if (server == null) return Optional.empty();
            // De www.loja.com.br sobe até o nome registrado; no máximo quatro consultas.
            for (int i = Math.max(0, labels.length - 4); i <= labels.length - 2; i++) {
                String domain = String.join(".", Arrays.copyOfRange(labels, i, labels.length));
                var response = get(URI.create(server + "domain/" + domain));
                if (response.isEmpty()) continue;
                var expires = expiration(response.get());
                if (expires.isPresent())
                    // O registro.br responde também por www.; o nome oficial vem na resposta.
                    return Optional.of(
                            new Registration(
                                    response.get()
                                            .path("ldhName")
                                            .asString(domain)
                                            .toLowerCase(Locale.ROOT),
                                    expires.get()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception unavailable) {
            // Sem resposta hoje: a próxima consulta diária tenta de novo.
        }
        return Optional.empty();
    }

    static Optional<Instant> expiration(JsonNode domain) {
        for (JsonNode event : domain.path("events"))
            if ("expiration".equals(event.path("eventAction").asString("")))
                return Optional.of(
                        OffsetDateTime.parse(event.path("eventDate").asString("")).toInstant());
        return Optional.empty();
    }

    static Map<String, String> servers(JsonNode bootstrap) {
        var result = new HashMap<String, String>();
        for (JsonNode service : bootstrap.path("services"))
            for (JsonNode url : service.path(1))
                if (url.asString("").startsWith("https://"))
                    for (JsonNode tld : service.path(0))
                        result.putIfAbsent(tld.asString(""), url.asString(""));
        return result;
    }

    private synchronized Map<String, String> servers() throws Exception {
        if (servers.isEmpty() || loadedAt.isBefore(Instant.now().minus(Duration.ofDays(7)))) {
            var list = get(BOOTSTRAP);
            if (list.isPresent()) {
                servers = servers(list.get());
                loadedAt = Instant.now();
            }
        }
        return servers;
    }

    private Optional<JsonNode> get(URI uri) throws Exception {
        var request =
                HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(8))
                        .header("Accept", "application/rdap+json, application/json")
                        .build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        try (var body = response.body()) {
            if (response.statusCode() != 200) return Optional.empty();
            return Optional.of(JSON.readTree(body.readNBytes(MAX_BYTES)));
        }
    }
}
