package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.spi.FrontEnd;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterRegistration;
import jakarta.servlet.Servlet;
import jakarta.servlet.ServletContainerInitializer;
import jakarta.servlet.ServletContext;

import jakarta.servlet.annotation.HandlesTypes;
import java.lang.reflect.Modifier;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Installs the servlet-side guard and hands the ServletContext to the rest of T10.
 */
@HandlesTypes(AccountRealm.class)
public class T10ServletInitializer implements ServletContainerInitializer {

    private static final String FILTER_NAME = "T10ServletSecurityFilter";

    private static volatile ServletContext servletContext;

    @Override
    public void onStartup(Set<Class<?>> classes, ServletContext context) {
        if (context == null) {
            return;
        }
        servletContext = context;
        SessionCookie.name(context, classes);
        warnOfUnguarded(classes);
        // Whatever the filter's fate below: a session the container ends takes its connections out
        // of Mon compte's list (ConnectionRegistry).
        try {
            context.addListener(new ConnectionSessionListener());
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "T10ServletInitializer", "[T10] End-of-session listener not registered: " + e
                    + ". An expired session will stay listed in My account → Connections until it is read.");
        }

        // Already there: a host that declared it explicitly in web.xml keeps its own declaration,
        // rather than getting a second copy of the filter running on every request.
        if (context.getFilterRegistration(FILTER_NAME) != null) {
            LogAPI.infoFor("T10", "T10ServletInitializer", "[T10] Servlet filter already declared by the host: kept as is.");
            return;
        }

        FilterRegistration.Dynamic registration = context.addFilter(FILTER_NAME, new ServletSecurityFilter());
        if (registration == null) {
            // Never expected, but a guard that failed to install must say so loudly: the
            // alternative is protected endpoints answering unguarded in silence.
            LogAPI.errorFor("T10", "T10ServletInitializer",
                    "[T10] The servlet security filter could not be registered — PRIVATE servlets are NOT protected.");
            return;
        }
        registration.setAsyncSupported(true);
        registration.addMappingForUrlPatterns(EnumSet.of(DispatcherType.REQUEST), false, "/*");
        LogAPI.infoFor("T10", "T10ServletInitializer", "[T10] Servlet security filter registered on /*.");
    }

    /**
     * Says which classes bear {@code @AccountRealm} for nothing: only servlets and pages are guarded by it.
     * A JAX-RS resource, or a route of the server itself (Quarkus, Vert.x), may answer without its requests
     * ever going through T10's filter — and its author believes it protected.
     */
    static List<String> warnOfUnguarded(@Nullable Set<Class<?>> annotated) {
        if (annotated == null || annotated.isEmpty()) {
            return List.of();
        }
        Optional<FrontEnd> frontEnd = Extensions.frontEnd();
        List<String> unguarded = annotated.stream()
                .filter(type -> !type.isInterface() && !Modifier.isAbstract(type.getModifiers()))
                .filter(type -> !Servlet.class.isAssignableFrom(type))
                .filter(type -> frontEnd.isEmpty() || !frontEnd.get().isPage(type))
                .map(Class::getName).sorted().toList();
        for (String type : unguarded) {
            LogAPI.warnFor("T10", "T10ServletInitializer", "[T10] @AccountRealm guards nothing on " + type + ": it is neither a "
                    + "servlet nor a view. Check the caller in its own code (Auth.isAuthenticated, "
                    + "Permissions.has), or serve it from a servlet.");
        }
        return unguarded;
    }

    /**
     * The ServletContext of the running application, or null outside a servlet container (unit
     * tests, or an embedding where this initializer never ran).
     */
    public static ServletContext getServletContext() {
        return servletContext;
    }
}
