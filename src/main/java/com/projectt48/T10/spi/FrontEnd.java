package com.projectt48.T10.spi;

import com.projectt48.T10.internal.T10Step;
import jakarta.annotation.Nullable;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.util.Optional;

/**
 * The front end T10's own pages are served by (T10-vaadin), found through ServiceLoader: what the
 * core needs to ask it, never how it draws. Without one, T10 serves its API and its servlets alone.
 */
public interface FrontEnd {

    /** What a front end could establish about a path — including that it could not ask. */
    enum RouteCheck { EXISTS, MISSING, UNKNOWN }

    /**
     * Whether requests to this servlet class are the front end's own traffic: it then decides them
     * ({@link #filter}), and the servlet needs no {@code @AccountRealm}.
     */
    boolean serves(@Nullable Class<?> servletClass);

    /** Whether this class is one of its pages, which it guards itself. */
    default boolean isPage(Class<?> type) {
        return false;
    }

    /**
     * Decides one request to a servlet it {@link #serves}: the session rules have already run
     * (SessionRules), the request is held for the thread (CurrentHttpRequest).
     */
    void filter(HttpServletRequest request, HttpServletResponse response, FilterChain chain,
                @Nullable HttpSession session, long now) throws IOException, ServletException;

    /** The realm the browser tab running this request follows, when the request comes from a tab. */
    Optional<String> currentTabRealm(@Nullable HttpSession session);

    /**
     * A realm chosen on purpose (a realm switch, a panel, an OIDC return): the tab doing it follows
     * it, and so does the next page load when no tab was at hand.
     */
    void realmChosen(@Nullable HttpSession session, String realmId);

    /**
     * Whether this path (query string allowed) leads to one of its pages.
     *
     * @param session the session being served, for a caller outside the front end's own requests
     */
    RouteCheck checkRoute(String location, @Nullable HttpSession session);

    /** Where to send a visitor nothing else is waiting for. */
    String defaultLandingPath(@Nullable HttpSession session);

    /**
     * The page that takes one of T10's own steps (T10Step) — a RegistrationStepView, as a realm's
     * steps are. Without one, T10 does not ask that step.
     */
    default Optional<Class<?>> stepView(T10Step step) {
        return Optional.empty();
    }
}
