package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.ServletDenial;

import java.util.Set;

/**
 * What a realm gets to decide about the servlet surface: which servlets are exempt from the
 * mandatory {@code @AccountRealm} rule, and what a refusal looks like on the wire.
 */
public interface ServletGuardSupport {

    /**
     * Servlet classes reachable without any T10 check — the exemptions to the mandatory
     * {@code @AccountRealm} rule enforced at startup (see ServletRealmScanner).
     */
    default Set<Class<?>> unguardedServlets() {
        return Set.of();
    }

    /** Whole packages whose servlets are reachable without any T10 check, as package names. */
    default Set<String> unguardedServletPackages() {
        return Set.of();
    }

    /**
     * Servlets reachable without any T10 check, by the name they are registered under — for one whose
     * class T10 cannot know (an instance made of a lambda, a class of another loader): it is refused
     * otherwise.
     */
    default Set<String> unguardedServletNames() {
        return Set.of();
    }

    /**
     * The JSON body returned when a protected servlet refuses a request — return null (the default)
     * to keep T10's own (application/problem+json, as T10-rest answers), or a complete JSON document to
     * match the rest of your API.
     *
     * @param denial why the request was refused
     */
    default String errorBody(ServletDenial denial) {
        return null;
    }
}
