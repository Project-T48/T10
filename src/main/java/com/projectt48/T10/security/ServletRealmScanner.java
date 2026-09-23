package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.ServletContext;
import jakarta.servlet.ServletRegistration;

import java.util.ArrayList;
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
            LogAPI.config("ServletRealmScanner", "[T10] Scan des servlets différé : aucun realm hôte "
                    + "enregistré, la liste des dispenses serait incomplète.");
            return;
        }
        scan(context);
    }

    /** Whether a realm belonging to the HOST has registered — technical realms do not count. */
    private static boolean hostRealmRegistered() {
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
            LogAPI.config("ServletRealmScanner", "[T10] Aucun ServletContext : scan des servlets ignoré.");
            return;
        }

        Map<String, ? extends ServletRegistration> registrations = context.getServletRegistrations();
        if (registrations == null || registrations.isEmpty()) {
            return;
        }

        List<String> missing = new ArrayList<>();
        int checked = 0;

        for (Map.Entry<String, ? extends ServletRegistration> entry : registrations.entrySet()) {
            Class<?> servletClass = ServletTarget.byName(context, entry.getKey());

            // Unresolvable: a programmatically registered instance exposes no class name, and a
            // class the application loader cannot see is not one the host can annotate either.
            if (servletClass == null) {
                LogAPI.config("ServletRealmScanner", "[T10] Servlet [" + entry.getKey() + "] non résoluble en classe : ignoré par le scan.");
                continue;
            }

            if (UnguardedServlets.isExcluded(servletClass)) {
                LogAPI.config("ServletRealmScanner", "[T10] Servlet dispensé de @AccountRealm : "
                        + servletClass.getName() + " — joignable sans vérification T10.");
                continue;
            }

            checked++;
            if (!servletClass.isAnnotationPresent(AccountRealm.class)) {
                missing.add(entry.getKey() + " (" + servletClass.getName() + ")");
            }
        }

        if (!missing.isEmpty()) {
            throw new IllegalStateException(
                    "[T10] Démarrage refusé : " + missing.size() + " servlet(s) sans @AccountRealm — "
                            + String.join(", ", missing)
                            + ". Chaque servlet doit déclarer qui peut l'atteindre : @AccountRealm(access = PUBLIC) "
                            + "pour un endpoint ouvert, access = PRIVATE (avec requiredRole si besoin) pour un "
                            + "endpoint protégé. Un servlet d'une bibliothèque tierce, impossible à annoter, se "
                            + "déclare dans unguardedServlets() du realm.");
        }

        LogAPI.info("ServletRealmScanner", "[T10] Scan des servlets : " + checked
                + " servlet(s) vérifié(s), tous annotés @AccountRealm.");
    }
}
