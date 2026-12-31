package dev.owlwatch.dependencies.infrastructure;

import dev.owlwatch.dependencies.application.Provider;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.*;

class StatusFeedTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void readsTheOfficialSummaryAndDropsUnsafeLinks() {
        var snapshot =
                StatusFeed.parse(
                                JSON.readTree(
                                        """
                                        {"status":{"indicator":"major","description":"Partial outage"},
                                        "incidents":[{"name":"API","status":"investigating","shortlink":"javascript:x","updated_at":"2026-12-31T10:00:00Z"}]}\
                                        """))
                        .orElseThrow();
        assertThat(snapshot.troubled()).isTrue();
        assertThat(snapshot.incidents()).contains("\"name\":\"API\"").doesNotContain("javascript");
    }

    @Test
    void toleratesMissingIncidentsAndRefusesOtherDocuments() {
        assertThat(StatusFeed.parse(JSON.readTree("{\"status\":{\"indicator\":\"none\"}}")))
                .hasValueSatisfying(s -> assertThat(s.incidents()).isEqualTo("[]"));
        assertThat(StatusFeed.parse(JSON.readTree("{\"error\":\"x\"}"))).isEmpty();
    }

    @Test
    void catalogHasUniqueIdsAndHttpsPages() {
        assertThat(Provider.ALL).extracting(Provider::id).doesNotHaveDuplicates();
        assertThat(Provider.ALL).allMatch(p -> p.page().matches("https://[a-z0-9.-]+"));
    }
}
