package dev.owlwatch.monitoring.infrastructure;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import static org.assertj.core.api.Assertions.*;

class DomainRegistryTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void readsTheExpirationEvent() {
        assertThat(
                        DomainRegistry.expiration(
                                JSON.readTree(
                                        """
                                        {"events":[{"eventAction":"registration","eventDate":"2020-01-01T00:00:00Z"},
                                        {"eventAction":"expiration","eventDate":"2027-05-04T03:00:00-03:00"}]}\
                                        """)))
                .contains(Instant.parse("2027-05-04T06:00:00Z"));
        assertThat(DomainRegistry.expiration(JSON.readTree("{\"events\":[]}"))).isEmpty();
    }

    @Test
    void mapsEachExtensionToItsHttpsServer() {
        var servers =
                DomainRegistry.servers(
                        JSON.readTree(
                                """
                                {"services":[[["br"],["https://rdap.example/"]],[["com","net"],["http://plain.example/","https://safe.example/"]]]}\
                                """));
        assertThat(servers)
                .containsEntry("br", "https://rdap.example/")
                .containsEntry("net", "https://safe.example/");
    }
}
