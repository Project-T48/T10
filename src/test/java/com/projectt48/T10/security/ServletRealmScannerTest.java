package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.AccountRealm;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;
import jakarta.servlet.http.HttpServlet;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The refusal names each servlet, its addresses and what to do, one per line. */
class ServletRealmScannerTest {

    @AccountRealm
    public static class Guarded extends HttpServlet {
    }

    public static class Forgotten extends HttpServlet {
    }

    @Test
    void refusalNamesTheServletItsAddressesAndTheRealmsKnown() {
        ServletContext context = context(Map.of(
                "guarded", registration(Guarded.class, List.of("/guarded")),
                "notes", registration(Forgotten.class, List.of("/api/notes", "/api/notes/*"))));

        IllegalStateException refusal = assertThrows(IllegalStateException.class, () -> ServletRealmScanner.scan(context));

        String message = refusal.getMessage();
        assertTrue(message.contains("1 servlet(s) without @AccountRealm"), message);
        assertTrue(message.contains(Forgotten.class.getName() + " (servlet \"notes\", on /api/notes, /api/notes/*)"), message);
        assertFalse(message.contains(Guarded.class.getName()), message);
        assertTrue(message.contains("unguardedServlets()"), message);
        assertTrue(message.contains("Realms registered at this check:"), message);
        assertTrue(message.contains("register that realm first"), message);
    }

    @Test
    void everyServletAnnotatedPasses() {
        ServletContext context = context(Map.of("guarded", registration(Guarded.class, List.of("/guarded"))));
        assertDoesNotThrow(() -> ServletRealmScanner.scan(context));
    }

    private static ServletRegistration registration(Class<?> servletClass, List<String> mappings) {
        return (ServletRegistration) Proxy.newProxyInstance(ServletRealmScannerTest.class.getClassLoader(),
                new Class<?>[]{ServletRegistration.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getClassName" -> servletClass.getName();
                    case "getMappings" -> mappings;
                    case "getName" -> servletClass.getSimpleName();
                    default -> null;
                });
    }

    private static ServletContext context(Map<String, ServletRegistration> registrations) {
        Map<String, ServletRegistration> ordered = new LinkedHashMap<>(registrations);
        return (ServletContext) Proxy.newProxyInstance(ServletRealmScannerTest.class.getClassLoader(),
                new Class<?>[]{ServletContext.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getServletRegistrations" -> ordered;
                    case "getServletRegistration" -> ordered.get((String) args[0]);
                    default -> null;
                });
    }
}
