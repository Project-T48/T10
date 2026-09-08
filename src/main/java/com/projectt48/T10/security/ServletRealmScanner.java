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
 * <p>
 * Same rule as Vaadin views: {@code @AccountRealm} is mandatory, and {@code PUBLIC}/{@code GUEST}
 * are how a servlet declares itself open. What this adds over the view filter is WHEN it is
 * checked — the view filter can only throw when someone navigates, so a forgotten annotation on a
 * rarely-hit endpoint stays invisible until it is hit, in production, on the one route nobody
 * tested. Servlet registrations are all knowable at startup, so the invariant is checked at a
 * defined lifecycle moment instead: the failure lands on the deployment, not on a visitor.
 * <p>
 * The scan is deliberately NOT run from a ServletContextListener, even though that is where the
 * ServletContext naturally appears: it can only judge a servlet against the exemptions realms have
 * declared, so it has to run once realms are registered. It uses the context captured by
 * {@link T10ServletInitializer}.
 * <p>
 * <b>It refuses to judge a list it knows is incomplete.</b> Under Quarkus, T10 initialises on a
 * PLATFORM_BEFORE StartupEvent, which can fire before the host has registered anything — and a scan
 * run there saw zero realms, therefore zero exemptions, and refused to start over exactly the
 * servlets the host had exempted. With no realm registered there is nothing to check against, so
 * the scan stands down and says so rather than inventing a verdict. Being a pure check with no side
 * effect, it is safe to call again wherever realms may since have appeared; whichever call runs
 * last is the one that sees the complete list.
 */
public final class ServletRealmScanner {

    private ServletRealmScanner() {
        // utility class
    }

    /**
     * Runs the scan if the ServletContext is known AND at least one HOST realm has registered — the
     * two conditions under which a verdict means anything. Silent when they are not.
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

    /**
     * Whether a realm belonging to the HOST has registered — technical realms do not count.
     * <p>
     * "Is the config map non-empty" was the wrong question, and it is what let the failure through
     * a second time: T10's internal technical realm auto-registers from a static initialiser in
     * AccountModuleInitializer, so the map is never empty. Under Quarkus, the PLATFORM_BEFORE
     * StartupEvent found exactly that one realm, judged itself ready, and scanned with an exemption
     * list containing only T10's own built-in entry — refusing startup over the servlets the host
     * had declared in a realm that had not registered yet.
     * <p>
     * Exemptions can only come from a host realm, so a host realm is what the scan has to wait for.
     */
    private static boolean hostRealmRegistered() {
        if (!AppContext.isInitialized()) {
            return false;
        }
        return AppContext.get().getAllConfigs().values().stream()
                .anyMatch(config -> config != null && !config.isTechnicalRealm());
    }

    /**
     * Checks every registered servlet, throwing if any lacks the annotation.
     * <p>
     * All offenders are collected before throwing rather than failing on the first: someone who
     * forgot the annotation on one servlet has usually forgotten it on several, and a rebuild per
     * missing annotation is a miserable way to find that out.
     *
     * @throws IllegalStateException if a non-exempt servlet has no {@code @AccountRealm}
     */
    public static void scan(ServletContext context) {
        if (context == null) {
            // No servlet container (unit tests, or an embedding that never registered T10's
            // initializer). Nothing to scan, and nothing to conclude from that.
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
            // Refusing startup over something unnameable would be an unfixable failure.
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
