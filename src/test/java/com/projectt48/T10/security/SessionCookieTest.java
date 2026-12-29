package com.projectt48.T10.security;

import jakarta.servlet.ServletContext;
import jakarta.servlet.SessionCookieConfig;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two applications of one machine never share the session's cookie; a name the host chose stays. */
class SessionCookieTest {

    /** What the container holds. */
    private static final class Cookie {
        private String name;
        private boolean httpOnly;
        private boolean closed;

        private Cookie(String name) {
            this.name = name;
        }
    }

    @Test
    void theContainersNameIsReplaced() {
        for (String byDefault : new String[]{null, "", "JSESSIONID"}) {
            Cookie cookie = new Cookie(byDefault);
            SessionCookie.name(context("", cookie), Set.of());
            assertTrue(cookie.name.matches("T10_SESSION_[0-9a-f]{16}"), cookie.name);
            assertTrue(cookie.httpOnly);
        }
    }

    @Test
    void theNameTheHostChoseStays() {
        Cookie cookie = new Cookie("MY_SESSION");
        SessionCookie.name(context("", cookie), Set.of());
        assertEquals("MY_SESSION", cookie.name);
        assertTrue(cookie.httpOnly);
    }

    @Test
    void theSameApplicationKeepsItsNameAnotherHasItsOwn() {
        assertEquals(nameOf("", Set.of(String.class, List.class)), nameOf("", Set.of(List.class, String.class)));
        assertEquals(nameOf("", Set.of(List.class)), nameOf("", Set.of(Set.class)), "a class added to a package");
        assertNotEquals(nameOf("", Set.of(String.class)), nameOf("", Set.of(List.class)));
        assertNotEquals(nameOf("/one", Set.of()), nameOf("/two", Set.of()));
        // Joined without a separator, these would be one.
        assertNotEquals(SessionCookie.fingerprint(List.of("ab", "c")), SessionCookie.fingerprint(List.of("a", "bc")));
    }

    @Test
    void theArgumentsOfTheProgramAreLeftOut() {
        assertEquals("com.shop.Main", SessionCookie.program("com.shop.Main 8080 --password=x"));
        assertEquals("C:/My shop/shop.jar", SessionCookie.program("C:/My shop/shop.jar --password=x"));
        assertEquals("com.shop.Main", SessionCookie.program("com.shop.Main --password=x --plugin=a.jar"));
        assertEquals("shop.jar", SessionCookie.program("shop.jar --password=x"));
        assertEquals("com.shop.Main", SessionCookie.program("com.shop.Main"));
        assertEquals("", SessionCookie.program(""));
    }

    @Test
    void aContainerThatRefusesStillStarts() {
        Cookie cookie = new Cookie("JSESSIONID");
        cookie.closed = true;
        assertDoesNotThrow(() -> SessionCookie.name(context("", cookie), null));
        assertEquals("JSESSIONID", cookie.name);
        assertDoesNotThrow(() -> SessionCookie.name(context("", null), null));
    }

    private static String nameOf(String contextPath, Set<Class<?>> classes) {
        Cookie cookie = new Cookie(null);
        SessionCookie.name(context(contextPath, cookie), classes);
        return cookie.name;
    }

    private static ServletContext context(String contextPath, Cookie cookie) {
        SessionCookieConfig config = cookie == null ? null : proxy(SessionCookieConfig.class, (method, args) -> {
            if (method.startsWith("set") && cookie.closed) {
                throw new IllegalStateException("already started");
            }
            switch (method) {
                case "setName" -> cookie.name = (String) args[0];
                case "setHttpOnly" -> cookie.httpOnly = (boolean) args[0];
                default -> {
                }
            }
            return "getName".equals(method) ? cookie.name : null;
        });
        return proxy(ServletContext.class, (method, args) -> switch (method) {
            case "getSessionCookieConfig" -> config;
            case "getContextPath" -> contextPath;
            default -> null;
        });
    }

    private interface Answer {
        Object to(String method, Object[] args);
    }

    private static <T> T proxy(Class<T> type, Answer answer) {
        return type.cast(Proxy.newProxyInstance(SessionCookieTest.class.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> answer.to(method.getName(), args)));
    }
}
