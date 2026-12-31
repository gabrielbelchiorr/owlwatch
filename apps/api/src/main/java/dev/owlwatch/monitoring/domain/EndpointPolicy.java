package dev.owlwatch.monitoring.domain;

import dev.owlwatch.shared.RuleViolation;
import java.net.*;
import java.util.*;

/**
 * A aprovação textual é só a primeira camada; o transporte usa os IPs retornados aqui.
 *
 * <p>Dois modos: allowlist exata (padrão) ou internet pública (opt-in do operador), em que qualquer
 * nome DNS é aceito no cadastro, mas cada checagem continua exigindo que todos os IPs resolvidos
 * sejam públicos ({@link #approve}) e conecta somente a esses IPs.
 */
public final class EndpointPolicy {
    /** Nomes que por convenção apontam para redes internas ou metadados de nuvem. */
    private static final List<String> INTERNAL_SUFFIXES =
            List.of(
                    ".localhost",
                    ".local",
                    ".internal",
                    ".lan",
                    ".home.arpa",
                    ".intranet",
                    ".corp");

    private static final java.util.regex.Pattern DNS_NAME =
            java.util.regex.Pattern.compile(
                    "(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z][a-z0-9-]{0,61}[a-z0-9]");

    private static final java.util.regex.Pattern TCP =
            java.util.regex.Pattern.compile("tcp://([a-z0-9.-]{1,253}):([0-9]{1,5})");
    private static final java.util.regex.Pattern DNS =
            java.util.regex.Pattern.compile("dns://([a-z0-9.-]{1,253})/(A|AAAA|CNAME|MX|NS|TXT)");

    private final Set<String> allowedHosts;
    private final boolean publicInternet;

    public EndpointPolicy(Set<String> allowedHosts) {
        this(allowedHosts, false);
    }

    public EndpointPolicy(Set<String> allowedHosts, boolean publicInternet) {
        this.allowedHosts = Set.copyOf(allowedHosts);
        this.publicInternet = publicInternet;
    }

    private boolean hostAllowed(String host) {
        String name = host.toLowerCase(Locale.ROOT);
        if (allowedHosts.contains(name)) return true;
        return publicInternet
                && DNS_NAME.matcher(name).matches()
                && !name.equals("localhost")
                && INTERNAL_SUFFIXES.stream().noneMatch(name::endsWith);
    }

    public URI validate(String endpoint) {
        if (endpoint == null
                || endpoint.length() > 2048
                || endpoint.contains("\\")
                || endpoint.split("\\?", 2)[0].contains("%")
                || endpoint.chars().anyMatch(c -> c <= 32 || c >= 127))
            throw new RuleViolation("Endpoint inválido.");
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (RuntimeException error) {
            throw new RuleViolation("Endpoint inválido.");
        }
        String host = uri.getHost();
        if (!Set.of("http", "https").contains(uri.getScheme())
                || host == null
                || uri.getRawUserInfo() != null
                || uri.getRawFragment() != null
                || uri.getPort() == 0
                || uri.getPort() > 65535
                || !validHost(host))
            throw new RuleViolation(
                    "Destino não autorizado. Use um endereço público http ou https, sem usuário e senha na URL. O operador pode restringir os hosts (ALLOWED_MONITOR_HOSTS).");
        // A porta e os parâmetros não mudam o host, que continua limitado a IPs públicos.
        return uri;
    }

    private boolean validHost(String host) {
        return host != null
                && !host.contains(":")
                && !host.matches("[0-9.]+")
                && !host.endsWith(".")
                && hostAllowed(host);
    }

    /** {@code tcp://host:porta}: só abre a conexão. */
    public HostPort validateTcp(String endpoint) {
        var match = TCP.matcher(endpoint);
        if (match.matches() && validHost(match.group(1))) {
            int port = Integer.parseInt(match.group(2));
            if (port >= 1 && port <= 65535) return new HostPort(match.group(1), port);
        }
        throw new RuleViolation(
                "Informe um host público e uma porta de 1 a 65535, como tcp://exemplo.com:443.");
    }

    /** {@code dns://host/TIPO}. */
    public DnsQuery validateDns(String endpoint) {
        var match = DNS.matcher(endpoint);
        if (match.matches() && validHost(match.group(1)))
            return new DnsQuery(match.group(1), match.group(2));
        throw new RuleViolation(
                "Informe um domínio público e o tipo de registro (A, AAAA, CNAME, MX, NS ou TXT), como dns://exemplo.com/MX.");
    }

    public record HostPort(String host, int port) {}

    public record DnsQuery(String host, String type) {}

    public InetAddress[] approve(InetAddress[] addresses) {
        if (addresses.length == 0 || addresses.length > 16)
            throw new RuleViolation("DNS não aprovado.");
        for (InetAddress address : addresses)
            if (!isPublic(address)) throw new RuleViolation("Rede não permitida.");
        return addresses.clone();
    }

    public static boolean isPublic(InetAddress address) {
        byte[] b = address.getAddress();
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) return false;
        if (b.length == 4) {
            int a = b[0] & 255, c = b[1] & 255, d = b[2] & 255;
            if (address.getHostAddress().equals("168.63.129.16")) return false;
            return !(a == 0
                    || a == 10
                    || a == 127
                    || a >= 224
                    || (a == 100 && c >= 64 && c <= 127)
                    || (a == 169 && c == 254)
                    || (a == 172 && c >= 16 && c <= 31)
                    || (a == 192
                            && (c == 168
                                    || c == 0
                                    || (c == 88 && d == 99)
                                    || (c == 31 && d == 196)
                                    || (c == 52 && d == 193)
                                    || (c == 175 && d == 48)))
                    || (a == 198 && (c == 18 || c == 19 || (c == 51 && d == 100)))
                    || (a == 203 && c == 0 && d == 113));
        }
        // IPv6: somente global unicast 2000::/3; demais classes falham fechado.
        if (b.length != 16 || (b[0] & 0xe0) != 0x20) return false;
        return !((b[0] & 255) == 0x20
                        && (b[1] & 255) == 0x01
                        && ((b[2] & 255) < 2 || ((b[2] & 255) == 0x0d && (b[3] & 255) == 0xb8)))
                && !((b[0] & 255) == 0x20 && (b[1] & 255) == 0x02)
                && !((b[0] & 255) == 0x3f
                        && (b[1] & 255) == 0xff
                        && (b[2] & 0xf0) == 0); // transição/teredo/documentação
    }
}
