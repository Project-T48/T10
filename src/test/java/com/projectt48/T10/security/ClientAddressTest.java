package com.projectt48.T10.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Whose address is counted, behind a proxy and without one. */
@Tag("access")
class ClientAddressTest {

    private static final List<ClientAddress.Block> TRUSTED = ClientAddress.parse("10.0.0.0/8, 2001:db8::/32,192.0.2.7");

    private static String of(String connection, String... forwarded) {
        return ClientAddress.of(connection, List.of(forwarded), TRUSTED);
    }

    @Test
    @DisplayName("A visitor's own header is never believed")
    void aStrangerIsNotBelieved() {
        assertEquals("203.0.113.5", of("203.0.113.5", "198.51.100.1"));
        assertEquals("203.0.113.5", ClientAddress.of("203.0.113.5", List.of("198.51.100.1"), List.of()));
    }

    @Test
    @DisplayName("Behind trusted proxies, the address is the last one they did not write themselves")
    void theVisitorBehindTheProxies() {
        assertEquals("203.0.113.5", of("10.1.2.3", "203.0.113.5"));
        // What the visitor claimed stands first, and counts for nothing.
        assertEquals("203.0.113.5", of("10.1.2.3", "1.1.1.1, 203.0.113.5, 192.0.2.7"));
        assertEquals("203.0.113.5", of("10.1.2.3", "1.1.1.1", "203.0.113.5:4711"));
        assertEquals("2a01:0:0:0:0:0:0:1", of("2001:db8::1", "[2a01::1]:443"));
    }

    @Test
    @DisplayName("Nothing readable from the proxy: its own address")
    void nothingReadable() {
        assertEquals("10.1.2.3", of("10.1.2.3"));
        assertEquals("10.1.2.3", of("10.1.2.3", "unknown"));
        assertEquals("10.1.2.3", of("10.1.2.3", "203.0.113.5, not-an-address.example.com"));
    }

    @Test
    @DisplayName("An IPv6 subscriber is counted once, whichever of its addresses it uses")
    void ipv6IsCountedPerSubscriber() {
        assertEquals(ClientAddress.countedAs("2a01:e0a:1:2::1"), ClientAddress.countedAs("2a01:e0a:1:2:ffff::9"));
        assertNotEquals(ClientAddress.countedAs("2a01:e0a:1:2::1"), ClientAddress.countedAs("2a01:e0a:1:3::1"));
        assertEquals("203.0.113.5", ClientAddress.countedAs("203.0.113.5"));
    }

    @Test
    @DisplayName("What is not an address nor a block trusts nobody, and names are never looked up")
    void unreadableEntriesTrustNobody() {
        assertTrue(ClientAddress.parse("proxy.example.com, 10.0.0.0/40, /8, ").isEmpty());
        assertTrue(ClientAddress.isLiteral("[::1]"));
        assertFalse(ClientAddress.isLiteral("localhost"));
    }
}
