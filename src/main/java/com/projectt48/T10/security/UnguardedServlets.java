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

    /** Folds one realm's declarations into the global list. */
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

    /** Whether this servlet is exempt. */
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
