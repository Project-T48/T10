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
 * <p>
 * A ServletContainerInitializer rather than {@code @WebFilter}: annotation scanning can be turned
 * off wholesale by a host's {@code metadata-complete} or absolute-ordering, and for an ordinary
 * component that means "the feature is missing" — for a security filter it means every protected
 * endpoint silently answers unguarded, with nothing anywhere saying so. Discovery through
 * {@code META-INF/services} is the mechanism a library can rely on, and it hands over the
 * ServletContext at the one moment it is needed.
 * <p>
 * The filter is mapped on {@code /*} with REQUEST only. Not FORWARD/INCLUDE: those are the
 * application dispatching to itself, already past the guard, and re-running it there would refuse
 * a forward made by an authorised servlet.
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

        // Already there: a host that declared it explicitly in web.xml keeps its own declaration,
        // rather than getting a second copy of the filter running on every request.
        if (context.getFilterRegistration(FILTER_NAME) != null) {
            LogAPI.info("T10ServletInitializer", "[T10] Filtre servlet déjà déclaré par l'hôte : conservé tel quel.");
            return;
        }

        FilterRegistration.Dynamic registration = context.addFilter(FILTER_NAME, new ServletSecurityFilter());
        if (registration == null) {
            // Never expected, but a guard that failed to install must say so loudly: the
            // alternative is protected endpoints answering unguarded in silence.
            LogAPI.error("T10ServletInitializer",
                    "[T10] Le filtre de sécurité servlet n'a pas pu être enregistré — les servlets PRIVATE ne sont PAS protégés.");
            return;
        }
        registration.setAsyncSupported(true);
        registration.addMappingForUrlPatterns(EnumSet.of(DispatcherType.REQUEST), false, "/*");
        LogAPI.info("T10ServletInitializer", "[T10] Filtre de sécurité servlet enregistré sur /*.");
    }

    /**
     * The ServletContext of the running application, or null outside a servlet container (unit
     * tests, or an embedding where this initializer never ran). Used by AppLifecycleObserver to
     * run the startup scan once realms are registered — see ServletRealmScanner for why the scan
     * cannot simply live in a ServletContextListener.
     */
    public static ServletContext getServletContext() {
        return servletContext;
    }
}
