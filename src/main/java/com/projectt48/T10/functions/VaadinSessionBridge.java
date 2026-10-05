package com.projectt48.T10.functions;

import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.WrappedHttpSession;
import com.vaadin.flow.server.WrappedSession;
import jakarta.servlet.http.HttpSession;

/**
 * Explicit bridge between Vaadin code (views, filters, listeners) and the low-level T10 engine,
 * which only accepts jakarta.servlet.http.HttpSession since the move off VaadinSession (see
 * SecurityContext / TargetUrlCache / UserSessionContext, and the api facade).
 */
public final class VaadinSessionBridge {

    private VaadinSessionBridge() {
        // utility class
    }

    /**
     * Extracts the underlying HttpSession from a VaadinSession.
     *
     * @throws IllegalStateException if session is null, its WrappedSession is null, this Vaadin
     * deployment isn't servlet-based (WrappedHttpSession expected), or the underlying HttpSession
     * is null.
     */
    public static HttpSession toHttpSession(VaadinSession session) {
        if (session == null) {
            throw new IllegalStateException(
                    "[T10] VaadinSession is null: unable to obtain the underlying HttpSession. "
                            + "Check that the call is made on the request-processing thread "
                            + "of Vaadin (otherwise UI.access()/session.access()).");
        }

        WrappedSession wrapped = session.getSession();
        if (wrapped == null) {
            throw new IllegalStateException("[T10] VaadinSession without an underlying WrappedSession (session possibly already invalidated).");
        }

        if (!(wrapped instanceof WrappedHttpSession)) {
            throw new IllegalStateException(
                    "[T10] Vaadin deployment not servlet-based: WrappedHttpSession expected, got "
                            + wrapped.getClass().getName() + ". The T10 engine (HttpSession) cannot be used "
                            + "as is in this context.");
        }

        HttpSession httpSession = ((WrappedHttpSession) wrapped).getHttpSession();
        if (httpSession == null) {
            throw new IllegalStateException("[T10] Underlying HttpSession is null.");
        }

        return httpSession;
    }

    /** Shortcut for toHttpSession(VaadinSession.getCurrent()) — same guarantees/exceptions. */
    public static HttpSession currentHttpSession() {
        return toHttpSession(VaadinSession.getCurrent());
    }
}
