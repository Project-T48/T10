package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.spi.Extensions;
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

    private static final Set<String> CLASSES = new CopyOnWriteArraySet<>();
    private static final Set<String> PACKAGES = new CopyOnWriteArraySet<>();
    private static final Set<String> NAMES = new CopyOnWriteArraySet<>();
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
                        LogAPI.warnFor("T10", "UnguardedServlets", "[T10] Servlet exempted from @AccountRealm by realm ["
                                + realmId + "]: " + servletClass.getName()
                                + " — reachable with no T10 verification applying.");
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
                        LogAPI.warnFor("T10", "UnguardedServlets", "[T10] Whole package exempted from @AccountRealm by realm ["
                                + realmId + "]: " + packageName.trim()
                                + ".* — all its servlets, present and future, are reachable without T10 verification.");
                    }
                }
            }

            Set<String> declaredNames = definition.unguardedServletNames();
            if (declaredNames != null) {
                for (String name : declaredNames) {
                    if (name != null && !name.isBlank() && NAMES.add(name)) {
                        LogAPI.warnFor("T10", "UnguardedServlets", "[T10] Servlet exempted from @AccountRealm by realm ["
                                + realmId + "], by its name: " + name + " — reachable with no T10 verification applying.");
                    }
                }
            }
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "UnguardedServlets", "[T10] Declaring the servlet exemptions failed for realm ["
                    + realmId + "]: " + e.getMessage()
                    + " — its exemptions are ignored, the servlets concerned will have to carry @AccountRealm.");
        }
    }

    /**
     * Whether this servlet is exempt — a front end's own servlet (FrontEnd#serves, RestFront#serves)
     * always is.
     */
    public static boolean isExcluded(Class<?> servletClass) {
        if (servletClass == null) {
            return false;
        }
        if (Extensions.frontEnd().map(frontEnd -> frontEnd.serves(servletClass)).orElse(false)
                || Extensions.restFront().map(rest -> rest.serves(servletClass)).orElse(false)) {
            return true;
        }
        for (Class<?> current = servletClass; current != null; current = current.getSuperclass()) {
            if (CLASSES.contains(current.getName())) {
                return true;
            }
        }
        return inExcludedPackage(servletClass.getPackageName());
    }

    /** Whether the servlet registered under this name is exempt — for one whose class cannot be known. */
    static boolean isNameExcluded(String servletName) {
        return servletName != null && NAMES.contains(servletName);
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
