package com.github.vanroy.hooksfoundry.adapters.httpsender;

import com.github.vanroy.hooksfoundry.domain.exceptions.InvalidDestinationException;
import com.github.vanroy.hooksfoundry.domain.ports.DestinationPolicy;
import org.jspecify.annotations.Nullable;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * SSRF protection: webhooks only go to public addresses unless told otherwise.
 * <p>
 * The host is resolved and every address it resolves to must be public: not loopback, private
 * (RFC 1918, IPv6 unique local), link-local (cloud metadata endpoints such as 169.254.169.254),
 * carrier-grade NAT, multicast, or unspecified. A host that does not resolve is let through:
 * the attempt fails on its own and is retried. The JDK caches lookups (30 s by default), so the
 * HTTP client normally connects to the address checked here.
 */
public class NetworkDestinationPolicy implements DestinationPolicy {

    private final boolean allowPrivateNetworks;
    private final boolean requireHttps;
    private final Set<String> allowedHosts;
    private final Function<String, InetAddress[]> resolver;

    /**
     * @param allowPrivateNetworks let webhooks reach any address (development, trusted internal receivers)
     * @param requireHttps         reject {@code http://} destinations
     * @param allowedHosts         host names (case-insensitive) exempt from the network check
     */
    public NetworkDestinationPolicy(boolean allowPrivateNetworks, boolean requireHttps, Collection<String> allowedHosts) {
        this(allowPrivateNetworks, requireHttps, allowedHosts, NetworkDestinationPolicy::resolve);
    }

    NetworkDestinationPolicy(boolean allowPrivateNetworks, boolean requireHttps, Collection<String> allowedHosts,
                             Function<String, InetAddress[]> resolver) {
        this.allowPrivateNetworks = allowPrivateNetworks;
        this.requireHttps = requireHttps;
        this.allowedHosts = allowedHosts.stream()
                .map(host -> host.strip().toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
        this.resolver = resolver;
    }

    @Override
    public void check(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException e) {
            throw new InvalidDestinationException("Invalid URL: " + e.getMessage());
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("https") && !(scheme.equals("http") && !requireHttps)) {
            throw new InvalidDestinationException(requireHttps
                    ? "The URL must use https" : "The URL must use http or https");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new InvalidDestinationException("The URL has no host");
        }
        if (uri.getUserInfo() != null) {
            throw new InvalidDestinationException("The URL must not contain credentials");
        }
        host = host.toLowerCase(Locale.ROOT);
        if (allowPrivateNetworks || allowedHosts.contains(host)) {
            return;
        }
        // IPv6 literals come bracketed
        String lookup = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
        if (lookup.equals("localhost") || lookup.endsWith(".localhost")) {
            throw blocked(host, null);
        }
        for (InetAddress address : resolver.apply(lookup)) {
            if (isNonPublic(address)) {
                throw blocked(host, address);
            }
        }
    }

    private static InvalidDestinationException blocked(String host, @Nullable InetAddress address) {
        return new InvalidDestinationException("Destination " + host
                + (address == null || address.getHostAddress().equals(host) ? "" : " (" + address.getHostAddress() + ")")
                + " is on a private, loopback or link-local network");
    }

    private static InetAddress[] resolve(String host) {
        try {
            return InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            return new InetAddress[0];
        }
    }

    static boolean isNonPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return first == 0                                     // "this" network
                    || (first == 100 && second >= 64 && second < 128) // carrier-grade NAT (Alibaba metadata: 100.100.100.200)
                    || (first == 192 && second == 0 && (b[2] & 0xff) == 0) // IETF protocol assignments
                    || (first == 198 && (second == 18 || second == 19))   // benchmarking
                    || first >= 240;                              // reserved, broadcast
        }
        if (address instanceof Inet6Address) {
            int first = b[0] & 0xff;
            if ((first & 0xfe) == 0xfc) {
                return true; // unique local fc00::/7 (AWS IPv6 metadata: fd00:ec2::254)
            }
            if (first == 0x20 && (b[1] & 0xff) == 0x02) {
                return isNonPublicV4(b[2], b[3], b[4], b[5]); // 6to4 2002::/16 embeds an IPv4 address
            }
            if (first == 0x00 && (b[1] & 0xff) == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
                return isNonPublicV4(b[12], b[13], b[14], b[15]); // NAT64 64:ff9b::/96
            }
        }
        return false;
    }

    private static boolean isNonPublicV4(byte a, byte b, byte c, byte d) {
        try {
            return isNonPublic(InetAddress.getByAddress(new byte[]{a, b, c, d}));
        } catch (UnknownHostException e) {
            return true;
        }
    }
}
