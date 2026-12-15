package dev.owlwatch.monitoring;

import com.sun.net.httpserver.HttpServer;
import dev.owlwatch.monitoring.infrastructure.SafeHttpProbe;
import org.junit.jupiter.api.*;
import org.springframework.mock.env.MockEnvironment;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

class SafeHttpProbeTest {
    HttpServer server;
    SafeHttpProbe probe;
    AtomicReference<String> mode = new AtomicReference<>("healthy");
    AtomicInteger secretHits = new AtomicInteger();
    ExecutorService executor;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        server.setExecutor(executor);
        server.createContext(
                "/probe",
                exchange -> {
                    try {
                        String current = mode.get();
                        if (current.equals("slow")) Thread.sleep(150);
                        if (current.equals("timeout")) Thread.sleep(2000);
                        byte[] body =
                                (current.equals("large")
                                                ? "x".repeat(40000)
                                                : "{\"status\":\"ok\"}")
                                        .getBytes(StandardCharsets.UTF_8);
                        if (current.equals("redirect"))
                            exchange.getResponseHeaders().set("Location", "/secret");
                        exchange.sendResponseHeaders(
                                current.equals("redirect") ? 302 : 200, body.length);
                        exchange.getResponseBody().write(body);
                    } catch (Exception ignored) {
                    } finally {
                        exchange.close();
                    }
                });
        server.createContext(
                "/secret",
                exchange -> {
                    secretHits.incrementAndGet();
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                });
        server.start();
        var env = new MockEnvironment();
        env.setActiveProfiles("demo");
        probe = new SafeHttpProbe("", "http://127.0.0.1:" + server.getAddress().getPort(), env);
    }

    @AfterEach
    void stop() throws Exception {
        server.stop(0);
        executor.shutdownNow();
        var method = SafeHttpProbe.class.getDeclaredMethod("close");
        method.setAccessible(true);
        method.invoke(probe);
    }

    @Test
    void measuresRealHttpAndContentMismatch() {
        assertThat(probe.check("demo:checkout", 1500, 1000, 200, "ok").outcome())
                .isEqualTo("HEALTHY");
        assertThat(probe.check("demo:checkout", 1500, 1000, 200, "missing").errorCode())
                .isEqualTo("CONTENT_MISMATCH");
    }

    @Test
    void classifiesLatencyAndBoundsTimeout() {
        mode.set("slow");
        assertThat(probe.check("demo:checkout", 1000, 20, 200, "").outcome()).isEqualTo("DEGRADED");
        mode.set("timeout");
        long start = System.nanoTime();
        assertThat(probe.check("demo:checkout", 500, 20, 200, "").errorCode()).isEqualTo("TIMEOUT");
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(1500);
    }

    @Test
    void neverFollowsRedirectAndLimitsBody() {
        mode.set("redirect");
        assertThat(probe.check("demo:checkout", 1000, 500, 200, "").httpStatus()).isEqualTo(302);
        assertThat(secretHits.get()).isZero();
        mode.set("large");
        assertThat(probe.check("demo:checkout", 1000, 500, 200, "").errorCode())
                .isEqualTo("BODY_LIMIT");
    }

    @Test
    void productionRefusesDemoEvenWhenDemoProfileIsAlsoSet() {
        var env = new MockEnvironment();
        env.setActiveProfiles("prod", "demo");
        var production =
                new SafeHttpProbe("", "http://127.0.0.1:" + server.getAddress().getPort(), env);
        try {
            assertThat(production.check("demo:checkout", 500, 200, 200, "").errorCode())
                    .isEqualTo("DESTINATION_BLOCKED");
        } finally {
            try {
                var method = SafeHttpProbe.class.getDeclaredMethod("close");
                method.setAccessible(true);
                method.invoke(production);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }
}
