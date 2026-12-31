package dev.owlwatch.monitoring;

import dev.owlwatch.monitoring.domain.EndpointPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class EndpointPolicyTest {
    private final EndpointPolicy policy = new EndpointPolicy(Set.of("authorized.example"));

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://127.0.0.1/",
                "http://169.254.169.254/",
                "file:///etc/passwd",
                "http://authorized.example@127.0.0.1/",
                "https://authorized.example.evil.test/",
                "http://authorized.example\\@evil.test/",
                "http://authorized.example/%2f%2fevil.test",
                "http://authorized.example:70000/",
                "http://authorized.example/#fragment",
                "http://[::1]/"
            })
    void refusesAmbiguousOrUnauthorizedDestinations(String value) {
        assertThatIllegalArgumentException().isThrownBy(() -> policy.validate(value));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "127.0.0.1",
                "10.1.2.3",
                "172.31.0.1",
                "192.168.1.1",
                "169.254.169.254",
                "100.100.100.200",
                "0.0.0.0",
                "224.0.0.1",
                "198.18.0.1",
                "192.0.2.1",
                "198.51.100.1",
                "203.0.113.1",
                "::1",
                "::",
                "fc00::1",
                "fe80::1",
                "2001:db8::1",
                "2002:7f00:1::",
                "::ffff:127.0.0.1"
            })
    void refusesNonPublicDnsAnswers(String ip) throws Exception {
        assertThat(EndpointPolicy.isPublic(InetAddress.getByName(ip))).isFalse();
    }

    @Test
    void refusesMixedPublicPrivateDnsAndDefensivelyCopiesApprovedAnswers() throws Exception {
        var pub = InetAddress.getByName("93.184.216.34");
        var local = InetAddress.getByName("127.0.0.1");
        assertThatIllegalArgumentException()
                .isThrownBy(() -> policy.approve(new InetAddress[] {pub, local}));
        var original = new InetAddress[] {pub};
        var approved = policy.approve(original);
        original[0] = local;
        assertThat(approved[0]).isEqualTo(pub);
        assertThat(policy.validate("https://authorized.example/health").getHost())
                .isEqualTo("authorized.example");
    }

    private final EndpointPolicy open = new EndpointPolicy(Set.of(), true);

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://status.example.com/health",
                "http://api.example.org/v1/ping",
                "https://Status.Example.com/health",
                "https://example.com:8443/health",
                "https://example.com/busca?q=a%20b"
            })
    void publicInternetModeAcceptsOrdinaryDnsNames(String value) {
        assertThat(open.validate(value)).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://localhost/",
                "http://metadata.google.internal/computeMetadata/v1/",
                "http://printer.local/",
                "http://router.home.arpa/",
                "http://intranet/",
                "http://0x7f000001/",
                "http://127.0.0.1/",
                "http://user@example.com/"
            })
    void publicInternetModeStillRefusesInternalNamesAndCredentials(String value) {
        assertThatIllegalArgumentException().isThrownBy(() -> open.validate(value));
    }

    @Test
    void tcpAndDnsTargetsFollowTheSameHostRules() {
        assertThat(open.validateTcp("tcp://mail.example.com:587"))
                .isEqualTo(new EndpointPolicy.HostPort("mail.example.com", 587));
        assertThat(open.validateDns("dns://example.com/MX"))
                .isEqualTo(new EndpointPolicy.DnsQuery("example.com", "MX"));
        for (String target :
                List.of(
                        "tcp://127.0.0.1:22",
                        "tcp://localhost:5432",
                        "tcp://db.internal:5432",
                        "tcp://example.com:0",
                        "tcp://example.com:70000",
                        "tcp://example.com"))
            assertThatIllegalArgumentException().isThrownBy(() -> open.validateTcp(target));
        for (String target :
                List.of("dns://example.com", "dns://example.com/ANY", "dns://router.local/A"))
            assertThatIllegalArgumentException().isThrownBy(() -> open.validateDns(target));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> policy.validateTcp("tcp://other.example:443"));
    }

    @Test
    void publicInternetModeStillRequiresEveryResolvedAddressToBePublic() throws Exception {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                open.approve(
                                        new InetAddress[] {
                                            InetAddress.getByName("93.184.216.34"),
                                            InetAddress.getByName("10.0.0.5")
                                        }));
    }
}
