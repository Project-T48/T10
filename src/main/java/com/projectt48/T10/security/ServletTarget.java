package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;
import jakarta.servlet.http.HttpServletMapping;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Answers "which servlet class is going to handle this?" — the question a Filter has to resolve
 * itself, since it runs before the container dispatches and is handed no target.
 */
public final class ServletTarget {

    private ServletTarget() {
        // utility class
    }

    /**
     * The servlet class that will handle this request, or null when it cannot be determined — an
     * unnamed mapping, a programmatically registered instance with no class name, or a class the
     * application loader cannot see.
     */
    public static Class<?> resolve(HttpServletRequest req) {
        HttpServletMapping mapping = req.getHttpServletMapping();
        if (mapping == null || mapping.getServletName() == null) {
            return null;
        }
        return byName(req.getServletContext(), mapping.getServletName());
    }

    /** The name of the servlet that will handle this request, or null when none will. */
    static String nameOf(HttpServletRequest req) {
        HttpServletMapping mapping = req.getHttpServletMapping();
        return mapping == null || mapping.getServletName() == null || mapping.getServletName().isBlank()
                ? null : mapping.getServletName();
    }

    /** The class behind a registered servlet name, or null if unresolvable. */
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
            LogAPI.warnFor("T10", "ServletTarget", "[T10] Servlet class not found: " + className
                    + " (" + e.getClass().getSimpleName() + ")");
            return null;
        }
    }
}
