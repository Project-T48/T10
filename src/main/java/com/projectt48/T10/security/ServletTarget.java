package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Answers "which servlet class is going to handle this?" — the question a Filter has to resolve
 * itself, since it runs before the container dispatches and is handed no target.
 * <p>
 * Resolution goes through the request's own mapping rather than by matching URL patterns: the
 * container has already decided which servlet wins, and re-deriving that decision from patterns
 * would mean reimplementing the spec's precedence rules and getting a different answer somewhere.
 */
public final class ServletTarget {

    private ServletTarget() {
        // utility class
    }

    /**
     * The servlet class that will handle this request, or null when it cannot be determined —
     * an unnamed mapping, a programmatically registered instance with no class name, or a class
     * the application loader cannot see.
     */
    public static Class<?> resolve(HttpServletRequest req) {
        HttpServletMapping mapping = req.getHttpServletMapping();
        if (mapping == null || mapping.getServletName() == null) {
            return null;
        }
        return byName(req.getServletContext(), mapping.getServletName());
    }

    /**
     * The class behind a registered servlet name, or null if unresolvable.
     */
    public static Class<?> byName(ServletContext context, String servletName) {
        if (context == null || servletName == null) {
            return null;
        }
        ServletRegistration registration = context.getServletRegistration(servletName);
        return registration == null ? null : load(registration.getClassName());
    }

    /**
     * Loads without initialising: this is asked about servlets purely to read an annotation, and
     * running a class's static initialisers as a side effect of a security check would be its own
     * problem.
     * <p>
     * The context classloader is what can see the application's classes — T10's own loader cannot,
     * and under a Quarkus dev-mode reload it sees a stale copy of them (the same trap
     * ClassTypeAdapter hit, where resolving through T10's loader threw ClassNotFoundException on
     * the host's own class).
     */
    private static Class<?> load(String className) {
        if (className == null || className.isBlank()) {
            return null;
        }
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        ClassLoader loader = context != null ? context : ServletTarget.class.getClassLoader();
        try {
            return Class.forName(className, false, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            LogAPI.warn("ServletTarget", "[T10] Classe de servlet introuvable : " + className
                    + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }
}
