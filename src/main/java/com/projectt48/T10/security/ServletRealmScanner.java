package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Refuses to let the application start while a declared servlet says nothing about who may reach
 * it.
 */
public final class ServletRealmScanner {

    private ServletRealmScanner() {
        // utility class
    }

    /**
     * Runs the scan if the ServletContext is known AND at least one HOST realm has registered — the
     * two conditions under which a verdict means anything.
     *
     * @throws IllegalStateException if a non-exempt servlet has no {@code @AccountRealm}
     */
    public static void scanIfReady() {
        ServletContext context = T10ServletInitializer.getServletContext();
        if (context == null) {
            return;
        }
        if (!hostRealmRegistered()) {
            LogAPI.configFor("T10", "ServletRealmScanner", "[T10] Servlet scan deferred: no host realm "
                    + "registered, the list of exemptions would be incomplete.");
            return;
        }
        scan(context);
    }

    /** Whether a realm belonging to the HOST has registered — technical realms do not count. */
    static boolean hostRealmRegistered() {
        if (!AppContext.isInitialized()) {
            return false;
        }
        return AppContext.get().getAllConfigs().values().stream()
                .anyMatch(config -> config != null && !config.isTechnicalRealm());
    }

    /**
     * Checks every registered servlet, throwing if any lacks the annotation.
     *
     * @throws IllegalStateException if a non-exempt servlet has no {@code @AccountRealm}
     */
    public static void scan(ServletContext context) {
        if (context == null) {
            // No servlet container (unit tests, or an embedding that never registered T10's
            // initializer).
            LogAPI.configFor("T10", "ServletRealmScanner", "[T10] No ServletContext: servlet scan skipped.");
            return;
        }

        Map<String, ? extends ServletRegistration> registrations = context.getServletRegistrations();
        if (registrations == null || registrations.isEmpty()) {
            return;
        }

        List<String> missing = new ArrayList<>();
        List<String> badPermissions = new ArrayList<>();
        int checked = 0;

        for (Map.Entry<String, ? extends ServletRegistration> entry : registrations.entrySet()) {
            Class<?> servletClass = ServletTarget.byName(context, entry.getKey());

            // Unresolvable: a programmatically registered instance exposes no class name, and a
            // class the application loader cannot see is not one the host can annotate either.
            if (servletClass == null) {
                if (!UnguardedServlets.isNameExcluded(entry.getKey())) {
                    LogAPI.warnFor("T10", "ServletRealmScanner", "[T10] Servlet [" + entry.getKey() + "] cannot be resolved to a "
                            + "class: it is refused to everybody, unless a realm names it in unguardedServletNames().");
                }
                continue;
            }

            if (UnguardedServlets.isExcluded(servletClass)) {
                LogAPI.configFor("T10", "ServletRealmScanner", "[T10] Servlet exempted from @AccountRealm: "
                        + servletClass.getName() + " — reachable without T10 verification.");
                continue;
            }

            checked++;
            if (!servletClass.isAnnotationPresent(AccountRealm.class)) {
                missing.add("  - " + servletClass.getName() + " (servlet \"" + entry.getKey() + "\""
                        + mappings(entry.getValue()) + ")");
            }
            String problem = RoleCatalogs.annotationProblem(servletClass);
            if (problem != null) {
                badPermissions.add("  - " + servletClass.getName() + " " + problem);
            }
        }

        if (!badPermissions.isEmpty()) {
            String refusal = "[T10] Startup refused: " + badPermissions.size() + " servlet(s) with a permission "
                    + "T10 cannot check (docs/PLAN-PERMISSIONS.md)." + System.lineSeparator()
                    + String.join(System.lineSeparator(), badPermissions);
            LogAPI.errorFor("T10", "ServletRealmScanner", refusal);
            throw new IllegalStateException(refusal);
        }

        if (!missing.isEmpty()) {
            String refusal = refusal(missing);
            // Logged by T10 before being thrown: a container may keep only its own line on the
            // console ("One or more listeners failed to start") and the cause in another file.
            LogAPI.errorFor("T10", "ServletRealmScanner", refusal);
            throw new IllegalStateException(refusal);
        }

        LogAPI.infoFor("T10", "ServletRealmScanner", "[T10] Servlet scan: " + checked
                + " servlet(s) checked, all annotated @AccountRealm.");
    }

    /** The refusal, one servlet per line, with what to do and the realms known at this point. */
    private static String refusal(List<String> missing) {
        String nl = System.lineSeparator();
        return "[T10] Startup refused: " + missing.size() + " servlet(s) without @AccountRealm." + nl
                + String.join(nl, missing) + nl
                + "Each servlet must say who may reach it: @AccountRealm(access = PUBLIC) for an open endpoint, "
                + "access = PRIVATE (with @RequiredPermission beside it if being a member is not enough) for a protected one. A servlet from a "
                + "third-party library, impossible to annotate, goes in a realm's unguardedServlets() or "
                + "unguardedServletPackages()." + nl
                + "Realms registered at this check: " + registeredRealms() + ". An exemption declared by a "
                + "realm registered later is not known yet: register that realm first.";
    }

    /** ", on /a, /b" — or nothing when the servlet is mapped nowhere. */
    private static String mappings(ServletRegistration registration) {
        Collection<String> mappings = registration == null ? null : registration.getMappings();
        return mappings == null || mappings.isEmpty() ? "" : ", on " + String.join(", ", mappings);
    }

    /** The host realms registered so far, T10's technical realm left out. */
    private static List<String> registeredRealms() {
        if (!AppContext.isInitialized()) {
            return List.of();
        }
        return AppContext.get().getAllConfigs().values().stream()
                .filter(config -> config != null && !config.isTechnicalRealm())
                .map(AppConfig::getRealmId)
                .sorted()
                .toList();
    }
}
