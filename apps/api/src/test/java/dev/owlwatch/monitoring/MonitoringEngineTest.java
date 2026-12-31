package dev.owlwatch.monitoring;

import dev.owlwatch.monitoring.application.CheckCoordinator;
import dev.owlwatch.monitoring.domain.ProbeResult;
import dev.owlwatch.monitoring.infrastructure.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MonitoringEngineTest {
    private final CheckCoordinator.Task task =
            new CheckCoordinator.Task(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    Instant.now(),
                    "Payments",
                    "https://authorized.example/health",
                    2000,
                    500,
                    200,
                    "",
                    false);

    private final Connectivity connectivity = mock(Connectivity.class);

    private MonitoringEngine engine(
            CheckCoordinator coordinator, SafeHttpProbe probe, SimpleMeterRegistry registry) {
        when(coordinator.claim(anyInt())).thenReturn(List.of(task)).thenReturn(List.of());
        return new MonitoringEngine(coordinator, probe, registry, connectivity, true);
    }

    @Test
    void probeCapacityIsReleasedInsteadOfRecordedAsACustomerFailure() {
        var coordinator = mock(CheckCoordinator.class);
        var probe = mock(SafeHttpProbe.class);
        when(probe.check(anyString(), anyInt(), anyInt(), anyInt(), anyString(), anyBoolean()))
                .thenReturn(ProbeResult.failure("PROBE_CAPACITY"));
        var registry = new SimpleMeterRegistry();
        engine(coordinator, probe, registry).tick();
        verify(coordinator, timeout(2000)).release(task);
        verify(coordinator, never()).complete(any(), any());
        await(() ->
                registry.find("owlwatch.checks").tag("outcome", "INTERNAL_DISCARDED").counter()
                        != null);
    }

    @Test
    void realTargetFailureIsRecordedAndTimed() {
        var coordinator = mock(CheckCoordinator.class);
        var probe = mock(SafeHttpProbe.class);
        var failure = ProbeResult.failure("TIMEOUT");
        when(probe.check(anyString(), anyInt(), anyInt(), anyInt(), anyString(), anyBoolean()))
                .thenReturn(failure);
        when(coordinator.complete(task, failure)).thenReturn(true);
        var registry = new SimpleMeterRegistry();
        engine(coordinator, probe, registry).tick();
        verify(coordinator, timeout(2000)).complete(task, failure);
        verify(coordinator, never()).release(any());
        await(() ->
                registry.find("owlwatch.check.duration").tag("outcome", "FAILED").timer() != null);
    }

    @Test
    void localInternetOutageIsNotBlamedOnTheMonitoredSite() {
        var coordinator = mock(CheckCoordinator.class);
        var probe = mock(SafeHttpProbe.class);
        when(probe.check(anyString(), anyInt(), anyInt(), anyInt(), anyString(), anyBoolean()))
                .thenReturn(ProbeResult.failure("DNS_ERROR"));
        when(connectivity.offline()).thenReturn(true);
        engine(coordinator, probe, new SimpleMeterRegistry()).tick();
        verify(coordinator, timeout(2000)).release(task);
        verify(coordinator, never()).complete(any(), any());
    }

    private static void await(java.util.function.BooleanSupplier condition) {
        long deadline = System.currentTimeMillis() + 2000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) fail("condição não atingida em 2 s");
            Thread.onSpinWait();
        }
    }
}
