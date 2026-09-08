package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.logFacility.LogAPI;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * The one list of servlets exempt from the mandatory {@code @AccountRealm} rule (see
 * ServletRealmScanner), built once and shared by the whole installation.
 * <p>
 * <b>Global on purpose, and pushed rather than polled.</b> Realms contribute their declarations as
 * they register (see AppContext#registerAppConfig); nothing reads back from them afterwards. Three
 * things follow from that, all of them the point:
 * <ul>
 *   <li><b>It is decided once.</b> {@link #isExcluded} runs on every request through
 *       ServletSecurityFilter, and re-deriving the list from every registered realm on each call
 *       meant instantiating definitions and walking their sets in the request path.</li>
 *   <li><b>Exemptions are shared.</b> A servlet is reachable or it is not — there is no coherent
 *       meaning to "reachable when realm A is in play, guarded when realm B is". Whoever declares
 *       an exemption declares it for the installation.</li>
 *   <li><b>It no longer depends on when realms register.</b> Polling asked the realms at scan time
 *       and got whatever happened to be registered by then: under Quarkus, T10 initialises on a
 *       PLATFORM_BEFORE StartupEvent, and a host that had not yet registered produced an empty
 *       list — so the scan refused to start over the very servlets the host had exempted.</li>
 * </ul>
 * <p>
 * One exemption ships by default: {@code com.vaadin.flow.server.VaadinServlet}. It is not a hole.
 * That class lives in the Vaadin jar, so neither T10 nor the host can annotate it — and every route
 * it serves already goes through {@link AccountSecurityFilter}, which enforces the same mandatory
 * annotation on the view. The rule "nothing is reachable without a declared @AccountRealm" still
 * holds across the whole surface; it is enforced at the layer that has the information — the view
 * for Vaadin traffic, the servlet everywhere else.
 */
public final class UnguardedServlets {

    /**
     * Named, not referenced as a Class: this must not drag flow-server onto the classpath of a host
     * that packages Vaadin differently, and matching happens by name anyway — which is also what
     * makes it immune to the same class arriving from two classloaders under a dev-mode reload.
     */
    private static final String VAADIN_SERVLET = "com.vaadin.flow.server.VaadinServlet";

    private static final Set<String> CLASSES = new CopyOnWriteArraySet<>(Set.of(VAADIN_SERVLET));
    private static final Set<String> PACKAGES = new CopyOnWriteArraySet<>();

    private UnguardedServlets() {
        // utility class
    }

    /**
     * Folds one realm's declarations into the global list. Called as the realm registers, so the
     * list is complete before the startup scan reads it.
     * <p>
     * Idempotent: re-registering a realm (an admin edit re-runs registerAppConfig, and a dev-mode
     * reload replays every registration) adds nothing new.
     * <p>
     * A realm whose declarations throw is skipped with a warning rather than taking startup down.
     * Skipping is the SAFE direction — the servlets it would have exempted then still have to carry
     * the annotation, so a broken host method loses exemptions, it does not silently grant them.
     */
    public static void contribute(FullRealmDefinition definition, String realmId) {
        if (definition == null) {
            return;
        }
        try {
            Set<Class<?>> declaredClasses = definition.unguardedServlets();
            if (declaredClasses != null) {
                for (Class<?> servletClass : declaredClasses) {
                    if (servletClass != null && CLASSES.add(servletClass.getName())) {
                        LogAPI.warn("UnguardedServlets", "[T10] Servlet dispensé de @AccountRealm par le realm ["
                                + realmId + "] : " + servletClass.getName()
                                + " — joignable sans qu'aucune vérification T10 ne s'applique.");
                    }
                }
            }

            Set<String> declaredPackages = definition.unguardedServletPackages();
            if (declaredPackages != null) {
                for (String packageName : declaredPackages) {
                    if (packageName == null || packageName.isBlank()) {
                        continue;
                    }
                    if (PACKAGES.add(packageName.trim())) {
                        LogAPI.warn("UnguardedServlets", "[T10] Package entier dispensé de @AccountRealm par le realm ["
                                + realmId + "] : " + packageName.trim()
                                + ".* — tous ses servlets, présents et à venir, sont joignables sans vérification T10.");
                    }
                }
            }
        } catch (RuntimeException e) {
            LogAPI.warn("UnguardedServlets", "[T10] Déclaration des dispenses servlet en échec pour le realm ["
                    + realmId + "] : " + e.getMessage()
                    + " — ses dispenses sont ignorées, les servlets concernés devront porter @AccountRealm.");
        }
    }

    /**
     * Whether this servlet is exempt.
     * <p>
     * Class names match through the superclass chain, which is what lets the built-in entry cover
     * {@code QuarkusVaadinServlet} and any host subclass of VaadinServlet. Packages match only the
     * class's OWN package, deliberately not its ancestors': a host servlet extending a class from
     * an exempt package is host code, and exempting it because of what it inherits from would hand
     * out an exemption nobody asked for.
     */
    public static boolean isExcluded(Class<?> servletClass) {
        if (servletClass == null) {
            return false;
        }
        for (Class<?> current = servletClass; current != null; current = current.getSuperclass()) {
            if (CLASSES.contains(current.getName())) {
                return true;
            }
        }
        return inExcludedPackage(servletClass.getPackageName());
    }

    /**
     * Prefix match on a package boundary: "io.quarkus.undertow" covers
     * {@code io.quarkus.undertow.runtime} but never {@code io.quarkusfoo}.
     */
    private static boolean inExcludedPackage(String packageName) {
        if (packageName == null) {
            return false;
        }
        for (String declared : PACKAGES) {
            if (packageName.equals(declared) || packageName.startsWith(declared + ".")) {
                return true;
            }
        }
        return false;
    }

    /** Exempt class names currently in force — a copy, for diagnostics. */
    public static Set<String> classes() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(CLASSES));
    }

    /** Exempt package prefixes currently in force — a copy, for diagnostics. */
    public static Set<String> packages() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(PACKAGES));
    }
}
