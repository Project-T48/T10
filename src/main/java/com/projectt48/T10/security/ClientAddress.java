package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Where a request comes from. Behind a reverse proxy, the connection is the proxy's: every visitor would
 * share one address, and one of them could exhaust the login attempts of all. The proxies named in
 * {@code -Dt10.trustedProxies} (or the T10_TRUSTED_PROXIES variable) — addresses or CIDR blocks, separated
 * by commas — are believed when they say for whom they ask (X-Forwarded-For); anybody else's header is
 * ignored, or a visitor would choose its own address.
 */
public final class ClientAddress {

    public static final String PROPERTY = "t10.trustedProxies";
    public static final String VARIABLE = "T10_TRUSTED_PROXIES";

    private static final Pattern IPV4 = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]*:[0-9a-fA-F:.]*");
    /** What one subscriber is given in IPv6: an address inside it says nothing of who asks. */
    private static final int IPV6_SUBSCRIBER_BYTES = 8;

    private static final List<Block> TRUSTED = parse(configured());

    private ClientAddress() {
        // utility class
    }

    /** A block of addresses: those whose first {@code bits} bits are these. */
    record Block(byte[] network, int bits) {
        boolean contains(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != network.length) {
                return false;
            }
            for (int bit = 0; bit < bits; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((bytes[bit / 8] & mask) != (network[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }

    private static @Nullable String configured() {
        String property = System.getProperty(PROPERTY);
        return property != null ? property : System.getenv(VARIABLE);
    }

    /** The address this request comes from — the visitor's, as far as the proxies trusted say it. */
    public static @Nullable String of(@Nullable HttpServletRequest request) {
        return request == null ? null
                : of(request.getRemoteAddr(), Collections.list(headers(request)), TRUSTED);
    }

    private static java.util.Enumeration<String> headers(HttpServletRequest request) {
        java.util.Enumeration<String> found = TRUSTED.isEmpty() ? null : request.getHeaders("X-Forwarded-For");
        return found != null ? found : Collections.emptyEnumeration();
    }

    /**
     * Read from the end, where the nearest proxy wrote: the first address that is not a trusted proxy's
     * is the visitor's; what stands before it is what that visitor said.
     */
    static @Nullable String of(@Nullable String connection, List<String> forwarded, List<Block> trusted) {
        if (connection == null || !isTrusted(connection, trusted)) {
            return connection;
        }
        List<String> hops = new ArrayList<>();
        for (String header : forwarded) {
            hops.addAll(List.of(header.split(",")));
        }
        String nearest = connection;
        for (String hop : hops.reversed()) {
            InetAddress address = literal(withoutPort(hop.trim()));
            if (address == null) {
                // Not an address: whoever wrote it, nothing before it can be believed.
                return nearest;
            }
            nearest = address.getHostAddress();
            if (!isTrusted(nearest, trusted)) {
                return nearest;
            }
        }
        return nearest;
    }

    private static boolean isTrusted(String address, List<Block> trusted) {
        InetAddress parsed = literal(address);
        return parsed != null && trusted.stream().anyMatch(block -> block.contains(parsed));
    }

    /** What stands for this address when its attempts are counted: itself, or its subscriber's block in IPv6. */
    static String countedAs(String address) {
        InetAddress parsed = literal(address);
        return parsed instanceof Inet6Address
                ? HexFormat.of().formatHex(parsed.getAddress(), 0, IPV6_SUBSCRIBER_BYTES) + "/64" : address;
    }

    static List<Block> parse(@Nullable String text) {
        List<Block> blocks = new ArrayList<>();
        for (String entry : text == null ? new String[0] : text.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int slash = trimmed.indexOf('/');
            InetAddress address = literal(slash < 0 ? trimmed : trimmed.substring(0, slash));
            int length = address == null ? 0 : address.getAddress().length * 8;
            int bits = length;
            if (slash >= 0) {
                try {
                    bits = Integer.parseInt(trimmed.substring(slash + 1));
                } catch (NumberFormatException notANumber) {
                    bits = -1;
                }
            }
            if (address == null || bits < 0 || bits > length) {
                LogAPI.errorFor("T10", "ClientAddress", "[T10] -D" + PROPERTY + ": \"" + trimmed + "\" is neither an address nor "
                        + "a CIDR block — ignored, this proxy is not trusted.");
                continue;
            }
            blocks.add(new Block(address.getAddress(), bits));
        }
        return List.copyOf(blocks);
    }

    /** Whether this host is an address written as one, brackets included for IPv6. */
    public static boolean isLiteral(String host) {
        return literal(host) != null;
    }

    /** An address written as one — never a name, which would be looked up. */
    static @Nullable InetAddress literal(@Nullable String text) {
        if (text == null) {
            return null;
        }
        String bare = text.startsWith("[") && text.endsWith("]") ? text.substring(1, text.length() - 1) : text;
        int zone = bare.indexOf('%');
        String address = zone < 0 ? bare : bare.substring(0, zone);
        if (!IPV4.matcher(address).matches() && !IPV6.matcher(address).matches()) {
            return null;
        }
        try {
            return InetAddress.getByName(address);
        } catch (UnknownHostException notAnAddress) {
            return null;
        }
    }

    /** {@code 1.2.3.4:5678} and {@code [2001:db8::1]:5678}, as some proxies write them. */
    private static String withoutPort(String hop) {
        if (hop.startsWith("[") && hop.indexOf(']') > 0) {
            return hop.substring(0, hop.indexOf(']') + 1);
        }
        int colon = hop.indexOf(':');
        return colon > 0 && colon == hop.lastIndexOf(':') ? hop.substring(0, colon) : hop;
    }
}
