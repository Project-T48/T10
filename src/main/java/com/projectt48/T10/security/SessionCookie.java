package com.projectt48.T10.security;

import com.projectt48.T10.projectfiles.ProjectRoot;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.ServletContext;
import jakarta.servlet.SessionCookieConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Gives the session's cookie a name of this application's own. A browser keeps one set of cookies per host
 * name, whatever the port: two applications of the same machine, both on the container's JSESSIONID, erase
 * each other's session at every request, and their open pages reload, signed out.
 */
final class SessionCookie {

    static final String PREFIX = "T10_SESSION_";

    /** The container's own name, which Undertow reports even when nobody chose it. */
    private static final String CONTAINER_DEFAULT = "JSESSIONID";

    private SessionCookie() {
        // utility class
    }

    /**
     * Names the cookie, unless the host did, and keeps it from the page's scripts. To call while the
     * containers still accept it: before the application has started. A name the host gives later, from a
     * ServletContextListener or on Tomcat's Context, replaces this one.
     *
     * @param classes the classes the container found for T10, or null
     */
    static void name(ServletContext context, @Nullable Set<Class<?>> classes) {
        try {
            SessionCookieConfig cookie = context.getSessionCookieConfig();
            if (cookie == null) {
                return;
            }
            cookie.setHttpOnly(true);
            String given = cookie.getName();
            if (given != null && !given.isBlank() && !CONTAINER_DEFAULT.equals(given)) {
                return;
            }
            String name = PREFIX + fingerprint(ingredients(context.getContextPath(), classes));
            cookie.setName(name);
            LogAPI.infoFor("T10", "SessionCookie", "[T10] Session cookie: " + name + ", unless the application names its own.");
        } catch (IllegalStateException | UnsupportedOperationException refused) {
            LogAPI.warnFor("T10", "SessionCookie", "[T10] Session cookie left with the container's name: " + refused.getMessage()
                    + ". Another application on the same host name may then sign its visitors out.");
        }
    }

    /**
     * What tells this application from another of the machine, and stays the same from one start to the next.
     * The T10 instance would say it best, but is not known yet: Quarkus registers the realms once the name
     * can no longer change.
     */
    private static List<String> ingredients(@Nullable String contextPath, @Nullable Set<Class<?>> classes) {
        return List.of(
                System.getProperty("user.dir", ""),
                program(System.getProperty("sun.java.command", "")),
                ProjectRoot.isGiven() ? ProjectRoot.path().toString() : "",
                contextPath == null ? "" : contextPath,
                // Two applications in Docker often have all of the above in common. Packages rather than classes:
                // a page added by an update does not change the name.
                String.join(",", packages(classes)));
    }

    /** The main class or the jar, without the arguments: they may hold a secret. */
    static String program(String command) {
        String trimmed = command.strip();
        String first = trimmed.split(" ", 2)[0];
        int jar = trimmed.toLowerCase(Locale.ROOT).indexOf(".jar");
        // A jar's path may hold spaces; a class name holds no separator.
        boolean path = first.indexOf('/') >= 0 || first.indexOf('\\') >= 0;
        return path && jar >= 0 ? trimmed.substring(0, jar + 4) : first;
    }

    private static Collection<String> packages(@Nullable Set<Class<?>> classes) {
        TreeSet<String> names = new TreeSet<>();
        if (classes != null) {
            classes.forEach(type -> names.add(type.getPackageName()));
        }
        return names;
    }

    /** One way: a cookie's name is public, a path of the server is not. */
    static String fingerprint(List<String> ingredients) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            for (String one : ingredients) {
                sha.update(one.getBytes(StandardCharsets.UTF_8));
                sha.update((byte) 0);
            }
            return HexFormat.of().formatHex(sha.digest(), 0, 8);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
