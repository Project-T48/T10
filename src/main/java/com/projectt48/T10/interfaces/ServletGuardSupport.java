package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.ServletDenial;

import java.util.Set;

/**
 * What a realm gets to decide about the servlet surface: which servlets are exempt from the
 * mandatory {@code @AccountRealm} rule, and what a refusal looks like on the wire.
 * <p>
 * Both default to T10's behaviour, so a realm that ignores this interface keeps a strict guard and
 * T10's own error bodies.
 */
public interface ServletGuardSupport {

    /**
     * Servlet classes reachable without any T10 check — the exemptions to the mandatory
     * {@code @AccountRealm} rule enforced at startup (see ServletRealmScanner). Empty by default.
     * <p>
     * Every servlet an application declares must say what it is: {@code PUBLIC} for open,
     * {@code PRIVATE} with a role for guarded. There is deliberately no "open by omission" — that
     * is the point of making the annotation mandatory, and it is why exemptions are named one by
     * one here rather than waved through by URL pattern.
     * <p>
     * This exists for the servlets nobody can annotate: classes coming from a third-party jar. T10
     * already exempts {@code com.vaadin.flow.server.VaadinServlet} itself, and that one is not a
     * hole — every route it serves goes through AccountSecurityFilter, which enforces the very same
     * mandatory annotation on the view. Declare here only the equivalent cases in your own
     * dependencies.
     * <p>
     * Subclasses are covered: naming a class exempts everything extending it.
     * <p>
     * <b>Each entry states that the servlet answers without T10 checking anything</b>, which is why
     * they are logged at startup. A servlet you wrote yourself belongs in the annotation, not here.
     */
    default Set<Class<?>> unguardedServlets() {
        return Set.of();
    }

    /**
     * Whole packages whose servlets are reachable without any T10 check, as package names. Empty by
     * default.
     * <p>
     * Naming classes one by one stops being reasonable against a library that ships dozens or
     * hundreds of servlets — and worse, the list silently rots: the day that library adds one, the
     * application stops starting, over a class nobody wrote. Excluding the package covers what it
     * ships today and tomorrow.
     * <p>
     * Matching is a prefix on a package boundary, so {@code "io.quarkus.undertow"} covers
     * {@code io.quarkus.undertow.runtime} but never {@code io.quarkusfoo}. Only the servlet's OWN
     * package counts, never a superclass's: a servlet you wrote that extends a class from an exempt
     * package is still your code, and still needs its annotation.
     * <p>
     * <b>Wider than a class entry, so worth being narrower with the name.</b> Prefer the exact
     * package a library puts its servlets in over its root package — the root exempts every servlet
     * that library will ever ship anywhere in its tree.
     */
    default Set<String> unguardedServletPackages() {
        return Set.of();
    }

    /**
     * The JSON body returned when a protected servlet refuses a request — return null (the
     * default) to keep T10's own, or a complete JSON document to match the rest of your API.
     * <p>
     * Only the body is yours. The HTTP status stays {@link ServletDenial#getStatus()}, because it
     * is protocol semantics clients and proxies act on: 401 is what makes a client retry with
     * credentials, 503 what makes it retry later. Returning a body that contradicts the status
     * would mislead every caller that reads the status first — which is all of them.
     * <p>
     * Called on a request that has already been refused, so it must not leak what the refusal
     * deliberately withholds: no realm name, no username, and nothing distinguishing "unknown
     * account" from "wrong password" (see ServletDenial). Anything thrown here is caught and T10's
     * default body is sent instead — an error page must not be able to fail.
     * <p>
     * Later versions may add reasons, as 0.0.70 added INVALID_CREDENTIALS, CAPTCHA_REQUIRED and
     * TOO_MANY_ATTEMPTS: a switch over ServletDenial keeps a default branch.
     *
     * @param denial why the request was refused
     */
    default String errorBody(ServletDenial denial) {
        return null;
    }
}
