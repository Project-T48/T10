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
                    "[T10] VaadinSession nulle : impossible d'obtenir la HttpSession sous-jacente. "
                            + "Vérifiez que l'appel se fait bien dans le thread de traitement d'une requête "
                            + "Vaadin (UI.access()/session.access() sinon).");
        }

        WrappedSession wrapped = session.getSession();
        if (wrapped == null) {
            throw new IllegalStateException("[T10] VaadinSession sans WrappedSession sous-jacente (session peut-être déjà invalidée).");
        }

        if (!(wrapped instanceof WrappedHttpSession)) {
            throw new IllegalStateException(
                    "[T10] Déploiement Vaadin non servlet-based : WrappedHttpSession attendu, obtenu "
                            + wrapped.getClass().getName() + ". Le moteur T10 (HttpSession) n'est pas utilisable "
                            + "tel quel dans ce contexte.");
        }

        HttpSession httpSession = ((WrappedHttpSession) wrapped).getHttpSession();
        if (httpSession == null) {
            throw new IllegalStateException("[T10] HttpSession sous-jacente nulle.");
        }

        return httpSession;
    }

    /** Shortcut for toHttpSession(VaadinSession.getCurrent()) — same guarantees/exceptions. */
    public static HttpSession currentHttpSession() {
        return toHttpSession(VaadinSession.getCurrent());
    }
}
