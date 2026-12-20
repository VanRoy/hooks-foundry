package com.github.vanroy.hooksfoundry.adapters.httpsender;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NetworkDestinationPolicyTest {

    /** Fake DNS: no test depends on the network. */
    private static final Map<String, String> DNS = Map.of(
            "hooks.example.com", "93.184.215.14",
            "rebound.example.com", "10.1.2.3",
            "metadata.example.com", "169.254.169.254",
            "dual.example.com", "93.184.215.14,127.0.0.1");

    private static final Function<String, InetAddress[]> RESOLVER = host -> {
        try {
            String addresses = DNS.get(host);
            if (addresses == null) {
                // IP literals resolve to themselves, other names do not resolve
                return host.matches("[0-9.]+|.*:.*") ? new InetAddress[]{InetAddress.getByName(host)} : new InetAddress[0];
            }
            String[] parts = addresses.split(",");
            InetAddress[] result = new InetAddress[parts.length];
            for (int i = 0; i < parts.length; i++) {
                result[i] = InetAddress.getByName(parts[i]);
            }
            return result;
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    };

    private final NetworkDestinationPolicy policy = new NetworkDestinationPolicy(false, false, List.of(), RESOLVER);

    @ParameterizedTest
    @ValueSource(strings = {
            "https://hooks.example.com/webhooks",
            "http://hooks.example.com:8080/webhooks",
            "https://93.184.215.14/hook",
            "https://[2606:2800:21f:cb07:6820:80da:af6b:8b2c]/hook",
            "https://unresolvable.example.com/hook", // fails on its own when attempted
    })
    void allowsPublicDestinations(String url) {
        assertThatCode(() -> policy.check(url)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:8080/hook",
            "http://api.localhost/hook",
            "http://127.0.0.1/hook",
            "http://0.0.0.0/hook",
            "http://10.0.0.1/hook",
            "http://172.16.5.4/hook",
            "http://192.168.1.1/hook",
            "http://169.254.169.254/latest/meta-data/",
            "http://100.100.100.200/hook",
            "http://[::1]/hook",
            "http://[::]/hook",
            "http://[fe80::1]/hook",
            "http://[fd00:ec2::254]/hook",
            "http://[::ffff:127.0.0.1]/hook",
            "http://[2002:a00:1::]/hook",        // 6to4 of 10.0.0.1
            "http://[64:ff9b::a9fe:a9fe]/hook",  // NAT64 of 169.254.169.254
            "http://rebound.example.com/hook",
            "http://metadata.example.com/hook",
            "http://dual.example.com/hook",      // one non-public address is enough
    })
    void blocksNonPublicDestinations(String url) {
        assertThatThrownBy(() -> policy.check(url))
                .isInstanceOf(InvalidDestinationException.class)
                .hasMessageContaining("private, loopback or link-local");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ftp://hooks.example.com/x", "file:///etc/passwd", "hooks.example.com/x", "https:///x",
            "https://user:pass@hooks.example.com/x", "https://bad host/x"})
    void rejectsMalformedOrUnsupportedUrls(String url) {
        assertThatThrownBy(() -> policy.check(url)).isInstanceOf(InvalidDestinationException.class);
    }

    @Test
    void requiresHttpsWhenConfigured() {
        var httpsOnly = new NetworkDestinationPolicy(false, true, List.of(), RESOLVER);
        assertThatThrownBy(() -> httpsOnly.check("http://hooks.example.com/x"))
                .isInstanceOf(InvalidDestinationException.class)
                .hasMessageContaining("https");
        assertThatCode(() -> httpsOnly.check("https://hooks.example.com/x")).doesNotThrowAnyException();
    }

    @Test
    void allowedHostsAndPrivateNetworksBypassTheNetworkCheck() {
        var allowList = new NetworkDestinationPolicy(false, false, List.of("Rebound.example.com"), RESOLVER);
        assertThatCode(() -> allowList.check("http://rebound.example.com/hook")).doesNotThrowAnyException();
        assertThatThrownBy(() -> allowList.check("http://metadata.example.com/hook"))
                .isInstanceOf(InvalidDestinationException.class);

        var open = new NetworkDestinationPolicy(true, false, List.of(), RESOLVER);
        assertThatCode(() -> open.check("http://localhost:8888/hook")).doesNotThrowAnyException();
        // The scheme is still checked
        assertThatThrownBy(() -> open.check("file:///etc/passwd")).isInstanceOf(InvalidDestinationException.class);
    }
}
