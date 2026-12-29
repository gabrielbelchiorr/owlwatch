package dev.owlwatch.monitoring.infrastructure;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.monitoring.domain.*;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.util.Timeout;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;

@Component
public class SafeHttpProbe {
    /** Parte do corpo analisada; o conteúdo esperado precisa aparecer aqui. */
    static final int BODY_LIMIT = 32 * 1024;

    private final EndpointPolicy policy;
    private final URI demoBase;
    private final ExecutorService io =
            new ThreadPoolExecutor(
                    8,
                    8,
                    0L,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(16),
                    new ThreadPoolExecutor.AbortPolicy());
    private final ScheduledExecutorService cancellation = Executors.newScheduledThreadPool(1);

    public SafeHttpProbe(String hosts, String demo, Environment environment) {
        this(hosts, demo, false, environment);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SafeHttpProbe(
            @Value("${owlwatch.allowed-hosts:}") String hosts,
            @Value("${owlwatch.demo-base-url:}") String demo,
            @Value("${owlwatch.monitor-public-internet:false}") boolean publicInternet,
            Environment environment) {
        this.policy =
                new EndpointPolicy(
                        new HashSet<>(
                                Arrays.stream(hosts.toLowerCase(Locale.ROOT).split(","))
                                        .map(String::strip)
                                        .filter(h -> !h.isEmpty())
                                        .toList()),
                        publicInternet);
        boolean localDemo =
                Arrays.asList(environment.getActiveProfiles()).contains("demo")
                        && !Arrays.asList(environment.getActiveProfiles()).contains("prod");
        this.demoBase = localDemo && !demo.isBlank() ? URI.create(demo) : null;
    }

    public void validate(String endpoint) {
        if (endpoint.equals("demo:checkout")) {
            if (demoBase == null) throw new RuleViolation("Simulador não habilitado.");
        } else policy.validate(endpoint);
    }

    public boolean demoEnabled() {
        return demoBase != null;
    }

    public ProbeResult check(
            String endpoint, int timeout, int threshold, int expected, String content) {
        Future<ProbeResult> task;
        try {
            task = io.submit(() -> execute(endpoint, timeout, threshold, expected, content));
        } catch (RejectedExecutionException error) {
            return ProbeResult.failure("PROBE_CAPACITY");
        }
        try {
            return task.get(timeout + 250L, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            return ProbeResult.failure("TIMEOUT");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            task.cancel(true);
            return ProbeResult.failure("CANCELLED");
        } catch (Exception e) {
            return ProbeResult.failure("CONNECTION_ERROR");
        }
    }

    private ProbeResult execute(
            String endpoint, int timeout, int threshold, int expected, String expectedContent) {
        var deadlineReached = new java.util.concurrent.atomic.AtomicBoolean(false);
        try {
            boolean demo = endpoint.equals("demo:checkout");
            if (demo && demoBase == null) throw new RuleViolation("Simulador.");
            URI uri = demo ? demoBase.resolve("/probe") : policy.validate(endpoint);
            InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
            if (!demo) addresses = policy.approve(addresses);
            if (Thread.currentThread().isInterrupted()) return ProbeResult.failure("CANCELLED");
            final InetAddress[] pinned = addresses.clone();
            DnsResolver resolver =
                    new DnsResolver() {
                        public InetAddress[] resolve(String host) throws UnknownHostException {
                            if (!host.equalsIgnoreCase(uri.getHost()))
                                throw new UnknownHostException("Unexpected host");
                            return pinned.clone();
                        }

                        public String resolveCanonicalHostname(String host)
                                throws UnknownHostException {
                            if (!host.equalsIgnoreCase(uri.getHost()))
                                throw new UnknownHostException("Unexpected host");
                            return uri.getHost();
                        }
                    };
            var manager =
                    PoolingHttpClientConnectionManagerBuilder.create()
                            .setDnsResolver(resolver)
                            .setMaxConnTotal(1)
                            .setMaxConnPerRoute(1)
                            .setDefaultConnectionConfig(
                                    ConnectionConfig.custom()
                                            .setConnectTimeout(
                                                    Timeout.ofMilliseconds(Math.min(2000, timeout)))
                                            .setSocketTimeout(Timeout.ofMilliseconds(timeout))
                                            .build())
                            .build();
            try (CloseableHttpClient client =
                    HttpClients.custom()
                            .setConnectionManager(manager)
                            .disableRedirectHandling()
                            .disableAutomaticRetries()
                            .disableCookieManagement()
                            .disableAuthCaching()
                            .setDefaultRequestConfig(
                                    RequestConfig.custom()
                                            .setResponseTimeout(Timeout.ofMilliseconds(timeout))
                                            .setConnectionRequestTimeout(
                                                    Timeout.ofMilliseconds(500))
                                            .build())
                            .build()) {
                var get = new HttpGet(uri);
                get.setHeader("User-Agent", "Owlwatch/0.2 (authorized monitoring)");
                var stop =
                        cancellation.schedule(
                                () -> {
                                    deadlineReached.set(true);
                                    get.cancel();
                                },
                                timeout,
                                TimeUnit.MILLISECONDS);
                long started = System.nanoTime();
                var context = HttpClientContext.create();
                try {
                    return client.execute(
                            get,
                            context,
                            response -> {
                                byte[] bytes =
                                        response.getEntity() == null
                                                ? new byte[0]
                                                : response.getEntity()
                                                        .getContent()
                                                        .readNBytes(BODY_LIMIT + 1);
                                long ms =
                                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
                                Instant expires = null;
                                var ssl = context.getSSLSession();
                                if (ssl != null
                                        && ssl.getPeerCertificates().length > 0
                                        && ssl.getPeerCertificates()[0]
                                                instanceof X509Certificate certificate)
                                    expires = certificate.getNotAfter().toInstant();
                                boolean truncated = bytes.length > BODY_LIMIT;
                                boolean found =
                                        expectedContent.isEmpty()
                                                || new String(bytes, StandardCharsets.UTF_8)
                                                        .contains(expectedContent);
                                // Página grande não é falha: basta não ler o resto. Sem descartar a
                                // entidade, o cliente baixaria o corpo inteiro ao fechar.
                                if (truncated) response.setEntity(null);
                                String error =
                                        response.getCode() != expected
                                                ? "HTTP_STATUS"
                                                : found
                                                        ? null
                                                        : truncated
                                                                ? "BODY_LIMIT"
                                                                : "CONTENT_MISMATCH";
                                return new ProbeResult(
                                        response.getCode(),
                                        ms,
                                        error != null
                                                ? "FAILED"
                                                : ms > threshold ? "DEGRADED" : "HEALTHY",
                                        error,
                                        expires);
                            });
                } finally {
                    stop.cancel(false);
                }
            }
        } catch (IllegalArgumentException e) {
            return ProbeResult.failure("DESTINATION_BLOCKED");
        } catch (java.net.SocketTimeoutException e) {
            return ProbeResult.failure("TIMEOUT");
        } catch (javax.net.ssl.SSLException e) {
            return ProbeResult.failure("TLS_ERROR");
        } catch (Exception e) {
            if (deadlineReached.get()) return ProbeResult.failure("TIMEOUT");
            // Interrupção da thread vem do desligamento do Owlwatch, não do destino. Não usar
            // InterruptedIOException: ConnectTimeoutException herda dela e é falha real do alvo.
            if (Thread.currentThread().isInterrupted()) return ProbeResult.failure("CANCELLED");
            return ProbeResult.failure("CONNECTION_ERROR");
        }
    }

    public Map<String, Object> controlDemo(String mode) {
        if (demoBase == null
                || mode == null
                || !Set.of(
                                "healthy",
                                "degraded",
                                "down",
                                "timeout",
                                "intermittent",
                                "scenario",
                                "burst")
                        .contains(mode)) throw new RuleViolation("Cenário inválido.");
        // Controle de destino fixo; nenhuma URL ou header fornecido pelo visitante é usado.
        try {
            var client =
                    java.net.http.HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(2))
                            .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                            .build();
            var request =
                    java.net.http.HttpRequest.newBuilder(demoBase.resolve("/control/" + mode))
                            .timeout(Duration.ofSeconds(3))
                            .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
                            .build();
            int status =
                    client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding())
                            .statusCode();
            if (status != 200) throw new RuleViolation("Simulador indisponível.");
            return Map.of("mode", mode);
        } catch (Exception e) {
            throw new RuleViolation("Simulador indisponível.");
        }
    }

    @jakarta.annotation.PreDestroy
    void close() {
        io.shutdownNow();
        cancellation.shutdownNow();
    }
}
