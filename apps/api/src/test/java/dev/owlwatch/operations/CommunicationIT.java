package dev.owlwatch.operations;

import dev.owlwatch.dependencies.application.*;
import dev.owlwatch.dependencies.infrastructure.StatusFeed;
import dev.owlwatch.identity.domain.Role;
import dev.owlwatch.identity.infrastructure.SessionUser;
import dev.owlwatch.monitoring.application.ServiceCatalog;
import dev.owlwatch.notifications.application.NotificationService;
import dev.owlwatch.reporting.application.UptimeReports;
import dev.owlwatch.support.DatabaseTestSupport;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "owlwatch.monitor-public-internet=true")
@AutoConfigureMockMvc
class CommunicationIT extends DatabaseTestSupport {
    @Autowired JdbcTemplate db;
    @Autowired ServiceCatalog catalog;
    @Autowired UptimeReports reports;
    @Autowired Dependencies dependencies;
    @Autowired NotificationService notifications;
    @Autowired MockMvc mvc;
    @MockitoBean StatusFeed feed;
    SessionUser user;
    UUID service;

    @BeforeEach
    void fixture() {
        db.update("delete from dependency_watches");
        db.update("delete from provider_status");
        user = tenant();
        service =
                (UUID)
                        catalog.save(
                                        user,
                                        null,
                                        new ServiceCatalog.ServiceInput(
                                                "Loja & Cia",
                                                "",
                                                "https://loja.example.com/",
                                                "PRODUCTION",
                                                "",
                                                "",
                                                "HIGH",
                                                60,
                                                2000,
                                                500,
                                                200,
                                                "",
                                                "",
                                                99,
                                                true,
                                                true,
                                                null,
                                                null,
                                                null))
                                .get("id");
    }

    private SessionUser tenant() {
        UUID org = UUID.randomUUID(), id = UUID.randomUUID();
        db.update("insert into organizations(id,name) values (?,'Communication')", org);
        db.update(
                "insert into app_users(id,display_name,email,password_hash,email_verified) values (?,'Owner',?,'dummy',true)",
                id,
                id + "@example.test");
        db.update(
                "insert into memberships(id,organization_id,user_id,role) values (?,?,?,'ADMIN')",
                UUID.randomUUID(),
                org,
                id);
        return new SessionUser(id, org, "Owner", id + "@example.test", Role.ADMIN, "dummy", true);
    }

    private void hour(String ago, int total, int failures) {
        db.update(
                "insert into hourly_metrics(organization_id,service_id,hour,total,healthy,failures,latency_total,latency_count,latency_buckets) values (?,?,date_trunc('hour',now()-?::interval),?,?,?,1000,10,'[]')",
                user.organizationId(),
                service,
                ago,
                total,
                total - failures,
                failures);
    }

    private void check(String outcome, String ago) {
        db.update(
                "insert into check_results(id,organization_id,service_id,scheduled_at,checked_at,latency_ms,outcome) values (?,?,?,now()-?::interval,now()-?::interval,200,?)",
                UUID.randomUUID(),
                user.organizationId(),
                service,
                ago,
                ago,
                outcome);
    }

    private int count(String sql, Object... args) {
        return db.queryForObject(sql, Integer.class, args);
    }

    @Test
    @SuppressWarnings("unchecked")
    void uptimeJoinsConsolidatedHoursWithTheCurrentOneWithoutCountingTwice() {
        hour("2 days", 90, 9);
        hour("10 days", 50, 25);
        hour("0 hours", 9, 0);
        check("FAILED", "1 second"); // hora já consolidada: não pode somar de novo
        var report = reports.summary(user.organizationId(), 7);
        var row = ((List<Map<String, Object>>) report.get("services")).getFirst();
        assertThat(((Number) row.get("total")).longValue()).isEqualTo(99);
        assertThat((Double) row.get("uptime")).isCloseTo(90.909, within(0.01));
        assertThat((Double) row.get("previousUptime")).isEqualTo(50.0);
        assertThat(((Number) row.get("meanLatencyMs")).doubleValue()).isEqualTo(100.0);
        db.update("delete from hourly_metrics where service_id=? and total=9", service);
        assertThat(((Number) reports.summary(user.organizationId(), 7).get("checks")).longValue())
                .isEqualTo(91);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> reports.summary(user.organizationId(), 8));
    }

    @Test
    @SuppressWarnings("unchecked")
    void downtimeCountsOnlyThePartInsideThePeriod() {
        db.update(
                "insert into incidents(id,organization_id,service_id,status,severity,title,opened_at,resolved_at) values (?,?,?,'RESOLVED','CRITICAL','x',now()-interval '7 days 1 hour',now()-interval '6 days 23 hours')",
                UUID.randomUUID(),
                user.organizationId(),
                service);
        var row =
                ((List<Map<String, Object>>)
                                reports.summary(user.organizationId(), 7).get("services"))
                        .getFirst();
        assertThat(((Number) row.get("downtimeSeconds")).longValue()).isBetween(3590L, 3610L);
        assertThat(((Number) row.get("incidents")).intValue()).isEqualTo(1);
    }

    @Test
    void weeklySummaryIsSentOnceAndCanBeTurnedOff() {
        hour("8 days", 100, 5);
        hour("5 days", 100, 5);
        hour("2 days", 100, 5);
        reports.weekly();
        reports.weekly();
        String mine =
                "select count(*) from notifications where user_id=? and event_key like 'weekly:%'";
        int sent = count(mine, user.id());
        assertThat(sent).isEqualTo(1);
        db.update("delete from notifications where user_id=?", user.id());
        notifications.preferences(user.organizationId(), user.id(), false, "WARNING", false);
        reports.weekly();
        assertThat(count(mine, user.id())).isZero();
    }

    @Test
    void publicPageShowsHistoryAndPostsButNoInternalText() throws Exception {
        String slug = "page-" + service;
        db.update(
                "insert into public_pages(organization_id,slug,title,enabled) values (?,?,'Status <Loja>',true)",
                user.organizationId(),
                slug);
        hour("1 day", 10, 1);
        db.update(
                "insert into incidents(id,organization_id,service_id,status,severity,title,evidence) values (?,?,?,'OPEN','CRITICAL','titulo interno','segredo interno')",
                UUID.randomUUID(),
                user.organizationId(),
                service);
        mvc.perform(
                        post("/api/v1/status-page/posts")
                                .with(user(user))
                                .with(csrf())
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"title\":\"Promoção\",\"message\":\"Voltamos <já>\"}"))
                .andExpect(status().isCreated());
        String view =
                mvc.perform(get("/api/v1/public/status/" + slug))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.services[0].uptime").value(90.0))
                        .andExpect(jsonPath("$.services[0].id").doesNotExist())
                        .andExpect(jsonPath("$.incidents[0].service").value("Loja & Cia"))
                        .andExpect(jsonPath("$.posts[0].title").value("Promoção"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String rss =
                mvc.perform(get("/api/v1/public/status/" + slug + "/feed.xml"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        assertThat(rss).contains("Loja &amp; Cia", "Voltamos &lt;já&gt;", "Status &lt;Loja&gt;");
        assertThat(view + rss).doesNotContain("interno", "loja.example.com");
        javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(
                        new java.io.ByteArrayInputStream(
                                rss.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        mvc.perform(get("/api/v1/public/status/" + slug + "/badge.svg"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("image/svg+xml"));
        mvc.perform(get("/api/v1/public/status/nao-existe/feed.xml"))
                .andExpect(status().isNotFound());
        var stranger = tenant();
        UUID post =
                db.queryForObject(
                        "select id from status_posts where organization_id=?",
                        UUID.class,
                        user.organizationId());
        mvc.perform(delete("/api/v1/status-page/posts/" + post).with(user(stranger)).with(csrf()))
                .andExpect(status().isNotFound());
    }

    @Test
    void dependencyChangesNotifyOnlyWhoWatchesAndOnlyOnTransitions() {
        when(feed.read(any())).thenReturn(Optional.of(new StatusFeed.Snapshot("none", "OK", "[]")));
        dependencies.watch(user, "github");
        var other = tenant();
        String sql =
                "select count(*) from notifications where user_id=? and link_path='/dependencies'";
        assertThat(count(sql, user.id())).isZero();
        for (String indicator : List.of("major", "critical", "none")) {
            when(feed.read(any()))
                    .thenReturn(Optional.of(new StatusFeed.Snapshot(indicator, "Texto", "[]")));
            db.update("update provider_status set checked_at=now()-interval '10 minutes'");
            dependencies.refreshDue();
        }
        assertThat(count(sql, user.id())).as("uma queda e uma volta").isEqualTo(2);
        assertThat(count(sql, other.id())).isZero();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> dependencies.watch(user, "http://10.0.0.1"));
        var github =
                dependencies.list(user.organizationId()).stream()
                        .filter(p -> p.get("id").equals("github"))
                        .findFirst()
                        .orElseThrow();
        assertThat(github).containsEntry("watched", true).containsEntry("indicator", "none");
        dependencies.unwatch(user, "github");
        assertThat(count("select count(*) from dependency_watches")).isZero();
    }
}
