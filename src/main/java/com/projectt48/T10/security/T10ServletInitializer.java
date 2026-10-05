package com.projectt48.T10.security;

import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterRegistration;
import jakarta.servlet.ServletContainerInitializer;
import jakarta.servlet.ServletContext;

import java.util.EnumSet;
import java.util.Set;

/**
 * Installs the servlet-side guard, fills in the Vaadin settings T10 relies on (VaadinDefaults), and
 * hands the ServletContext to the rest of T10.
 */
public class T10ServletInitializer implements ServletContainerInitializer {

    private static final String FILTER_NAME = "T10ServletSecurityFilter";

    private static volatile ServletContext servletContext;

    @Override
    public void onStartup(Set<Class<?>> classes, ServletContext context) {
        if (context == null) {
            return;
        }
        servletContext = context;

        // Before any servlet starts: Vaadin reads its settings when its servlet does.
        VaadinDefaults.fillGaps(context);

        // Whatever the filter's fate below: a session the container ends takes its connections out
        // of Mon compte's list (ConnectionRegistry).
        try {
            context.addListener(new ConnectionSessionListener());
        } catch (RuntimeException e) {
            LogAPI.warn("T10ServletInitializer", "[T10] End-of-session listener not registered: " + e
                    + ". An expired session will stay listed in My account → Connections until it is read.");
        }

        // Already there: a host that declared it explicitly in web.xml keeps its own declaration,
        // rather than getting a second copy of the filter running on every request.
        if (context.getFilterRegistration(FILTER_NAME) != null) {
            LogAPI.info("T10ServletInitializer", "[T10] Servlet filter already declared by the host: kept as is.");
            return;
        }

        FilterRegistration.Dynamic registration = context.addFilter(FILTER_NAME, new ServletSecurityFilter());
        if (registration == null) {
            // Never expected, but a guard that failed to install must say so loudly: the
            // alternative is protected endpoints answering unguarded in silence.
            LogAPI.error("T10ServletInitializer",
                    "[T10] The servlet security filter could not be registered — PRIVATE servlets are NOT protected.");
            return;
        }
        registration.setAsyncSupported(true);
        registration.addMappingForUrlPatterns(EnumSet.of(DispatcherType.REQUEST), false, "/*");
        LogAPI.info("T10ServletInitializer", "[T10] Servlet security filter registered on /*.");
    }

    /**
     * The ServletContext of the running application, or null outside a servlet container (unit
     * tests, or an embedding where this initializer never ran).
     */
    public static ServletContext getServletContext() {
        return servletContext;
    }
}
