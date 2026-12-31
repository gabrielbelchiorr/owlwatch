package dev.owlwatch.monitoring.infrastructure;

import dev.owlwatch.shared.RuleViolation;
import dev.owlwatch.monitoring.domain.*;
import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.*;
import org.apache.hc.client5.http.impl.classic.*;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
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

    /** O serviço avisa que está vivo; não há destino para chamar. */
    public static final String HEARTBEAT = "heartbeat";

    /** Aceita qualquer resposta abaixo de 400 (verificação avulsa, sem status configurado). */
    public static final int ANY_SUCCESS = -1;

    private static final int EVIDENCE_LIMIT = 1500;

    /** Cabeçalhos úteis no diagnóstico. Cookies e afins nunca são guardados. */
    private static final List<String> EVIDENCE_HEADERS =
            List.of(
                    "server",
                    "content-type",
                    "location",
                    "retry-after",
                    "x-powered-by",
                    "cf-ray",
                    "x-vercel-id",
                    "x-vercel-error");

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
        if (endpoint.equals(HEARTBEAT)) return;
        if (endpoint.startsWith("tcp:")) policy.validateTcp(endpoint);
        else if (endpoint.startsWith("dns:")) policy.validateDns(endpoint);
        else if (endpoint.equals("demo:checkout")) {
            if (demoBase == null) throw new RuleViolation("Simulador não habilitado.");
        } else policy.validate(endpoint);
    }

    public boolean demoEnabled() {
        return demoBase != null;
    }

    public ProbeResult check(
            String endpoint, int timeout, int threshold, int expected, String content) {
        return check(endpoint, timeout, threshold, expected, content, false);
    }

    /**
     * @param absent o conteúdo informado não pode aparecer na resposta
     */
    public ProbeResult check(
            String endpoint,
            int timeout,
            int threshold,
            int expected,
            String content,
            boolean absent) {
        // Só chega aqui um heartbeat atrasado: o sinal recebido grava o próprio resultado.
        if (endpoint.equals(HEARTBEAT)) return ProbeResult.failure("HEARTBEAT_MISSED");
        Future<ProbeResult> task;
        try {
            task =
                    io.submit(() ->
                            endpoint.startsWith("tcp:")
                                    ? tcp(endpoint, timeout, threshold)
                                    : endpoint.startsWith("dns:")
                                            ? dns(endpoint, timeout, threshold, content, absent)
                                            : execute(
                                                    endpoint,
                                                    timeout,
                                                    threshold,
                                                    expected,
                                                    content,
                                                    absent));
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

    private ProbeResult tcp(String endpoint, int timeout, int threshold) {
        try {
            var target = policy.validateTcp(endpoint);
            long started = System.nanoTime();
            InetAddress address = policy.approve(InetAddress.getAllByName(target.host()))[0];
            int dns = millis(started);
            long connecting = System.nanoTime();
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress(address, target.port()), timeout);
            }
            int connect = millis(connecting);
            return new ProbeResult(
                    null,
                    (long) connect,
                    connect > threshold ? "DEGRADED" : "HEALTHY",
                    null,
                    null,
                    new ProbeResult.Details(
                            dns, connect, null, null, address.getHostAddress(), null, ""));
        } catch (Exception e) {
            return ProbeResult.failure(code(e));
        }
    }

    private ProbeResult dns(
            String endpoint, int timeout, int threshold, String expected, boolean absent) {
        try {
            var query = policy.validateDns(endpoint);
            long started = System.nanoTime();
            var records = lookup(query, timeout);
            int ms = millis(started);
            String answer = String.join("\n", records);
            String error =
                    records.isEmpty()
                            ? "DNS_ERROR"
                            : expected.isEmpty() || answer.contains(expected) != absent
                                    ? null
                                    : absent ? "CONTENT_FORBIDDEN" : "CONTENT_MISMATCH";
            return new ProbeResult(
                    null,
                    (long) ms,
                    error != null ? "FAILED" : ms > threshold ? "DEGRADED" : "HEALTHY",
                    error,
                    null,
                    new ProbeResult.Details(
                            ms,
                            null,
                            null,
                            null,
                            null,
                            null,
                            query.type() + " " + query.host() + "\n" + cut(answer)));
        } catch (Exception e) {
            return ProbeResult.failure(code(e));
        }
    }

    private static List<String> lookup(EndpointPolicy.DnsQuery query, int timeout)
            throws javax.naming.NamingException {
        var settings = new Hashtable<String, String>();
        settings.put(
                javax.naming.Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
        settings.put("com.sun.jndi.dns.timeout.initial", Integer.toString(timeout / 2));
        settings.put("com.sun.jndi.dns.timeout.retries", "1");
        var context = new javax.naming.directory.InitialDirContext(settings);
        try {
            var attribute =
                    context.getAttributes(query.host(), new String[] {query.type()})
                            .get(query.type());
            var records = new TreeSet<String>();
            if (attribute != null)
                for (int i = 0; i < attribute.size(); i++) records.add(attribute.get(i).toString());
            return List.copyOf(records);
        } finally {
            context.close();
        }
    }

    private static int millis(long started) {
        return (int) TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    /** O PostgreSQL recusa o caractere nulo em texto. */
    private static String cut(String text) {
        String clean = text.replace("\0", "");
        return clean.length() <= EVIDENCE_LIMIT ? clean : clean.substring(0, EVIDENCE_LIMIT) + "…";
    }

    static String code(Exception error) {
        return switch (error) {
            case IllegalArgumentException e -> "DESTINATION_BLOCKED";
            case SocketTimeoutException e -> "TIMEOUT";
            case UnknownHostException e -> "DNS_ERROR";
            case javax.naming.CommunicationException e -> "TIMEOUT";
            case javax.naming.NamingException e -> "DNS_ERROR";
            case javax.net.ssl.SSLException e -> "TLS_ERROR";
            case ConnectException e -> "CONNECTION_REFUSED";
            default -> "CONNECTION_ERROR";
        };
    }

    /** Marcos de uma requisição, preenchidos pela mesma thread que a executa. */
    private static final class Marks {
        Integer dns;
        Integer connect;
        Integer tls;
        Integer firstByte;
        String address;

        ProbeResult.Details details(String location, String evidence) {
            return new ProbeResult.Details(
                    dns, connect, tls, firstByte, address, location, evidence);
        }
    }

    private static String evidence(
            org.apache.hc.core5.http.ClassicHttpResponse response, String body) {
        var text = new StringBuilder("HTTP ").append(response.getCode()).append('\n');
        for (String name : EVIDENCE_HEADERS) {
            var header = response.getFirstHeader(name);
            if (header != null)
                text.append(name).append(": ").append(cut(header.getValue())).append('\n');
        }
        return text.append('\n').append(cut(body)).toString().strip();
    }

    private ProbeResult execute(
            String endpoint,
            int timeout,
            int threshold,
            int expected,
            String expectedContent,
            boolean absent) {
        var marks = new Marks();
        var deadlineReached = new java.util.concurrent.atomic.AtomicBoolean(false);
        try {
            boolean demo = endpoint.equals("demo:checkout");
            if (demo && demoBase == null) throw new RuleViolation("Simulador.");
            URI uri = demo ? demoBase.resolve("/probe") : policy.validate(endpoint);
            long resolving = System.nanoTime();
            InetAddress[] addresses = InetAddress.getAllByName(uri.getHost());
            marks.dns = millis(resolving);
            if (!demo) addresses = policy.approve(addresses);
            marks.address = addresses[0].getHostAddress();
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
            long[] clock = {System.nanoTime()};
            var tls = DefaultClientTlsStrategy.createDefault();
            var manager =
                    PoolingHttpClientConnectionManagerBuilder.create()
                            .setDnsResolver(resolver)
                            .setTlsSocketStrategy((socket, target, port, attachment, context) -> {
                                marks.connect = millis(clock[0]);
                                long handshake = System.nanoTime();
                                var secure =
                                        tls.upgrade(socket, target, port, attachment, context);
                                marks.tls = millis(handshake);
                                return secure;
                            })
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
                            .setRequestExecutor(
                                    new org.apache.hc.core5.http.impl.io.HttpRequestExecutor() {
                                        @Override
                                        public org.apache.hc.core5.http.ClassicHttpResponse execute(
                                                org.apache.hc.core5.http.ClassicHttpRequest request,
                                                org.apache.hc.core5.http.io.HttpClientConnection
                                                        connection,
                                                org.apache.hc.core5.http.io
                                                                .HttpResponseInformationCallback
                                                        informational,
                                                org.apache.hc.core5.http.protocol.HttpContext
                                                        context)
                                                throws java.io.IOException,
                                                        org.apache.hc.core5.http.HttpException {
                                            if (marks.connect == null)
                                                marks.connect = millis(clock[0]);
                                            long sent = System.nanoTime();
                                            var response =
                                                    super.execute(
                                                            request,
                                                            connection,
                                                            informational,
                                                            context);
                                            marks.firstByte = millis(sent);
                                            return response;
                                        }
                                    })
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
                clock[0] = started;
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
                                String body = new String(bytes, StandardCharsets.UTF_8);
                                boolean found =
                                        expectedContent.isEmpty()
                                                || body.contains(expectedContent) != absent;
                                boolean accepted =
                                        expected == ANY_SUCCESS
                                                ? response.getCode() < 400
                                                : response.getCode() == expected;
                                // Página grande não é falha: basta não ler o resto. Sem descartar a
                                // entidade, o cliente baixaria o corpo inteiro ao fechar.
                                if (truncated) response.setEntity(null);
                                String error =
                                        !accepted
                                                ? "HTTP_STATUS"
                                                : found
                                                        ? null
                                                        : absent
                                                                ? "CONTENT_FORBIDDEN"
                                                                : truncated
                                                                        ? "BODY_LIMIT"
                                                                        : "CONTENT_MISMATCH";
                                var location = response.getFirstHeader("location");
                                return new ProbeResult(
                                        response.getCode(),
                                        ms,
                                        error != null
                                                ? "FAILED"
                                                : ms > threshold ? "DEGRADED" : "HEALTHY",
                                        error,
                                        expires,
                                        marks.details(
                                                location == null ? null : cut(location.getValue()),
                                                error == null ? "" : evidence(response, body)));
                            });
                } finally {
                    stop.cancel(false);
                }
            }
        } catch (Exception e) {
            String code = code(e);
            if (code.equals("CONNECTION_ERROR") && deadlineReached.get()) code = "TIMEOUT";
            // Interrupção da thread vem do desligamento do Owlwatch, não do destino. Não usar
            // InterruptedIOException: ConnectTimeoutException herda dela e é falha real do alvo.
            if (Thread.currentThread().isInterrupted() && code.equals("CONNECTION_ERROR"))
                return ProbeResult.failure("CANCELLED");
            return new ProbeResult(null, null, "FAILED", code, null, marks.details(null, ""));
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
