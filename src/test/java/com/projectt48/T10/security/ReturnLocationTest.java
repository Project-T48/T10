package com.projectt48.T10.security;

import com.projectt48.T10.testing.FakeHttpSession;
import com.vaadin.flow.router.Location;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Where a visitor lands once they have logged in — and what happens when the destination recorded
 * for them no longer leads anywhere.
 * <p>
 * The value is a path kept in a session that outlives redeployments and route changes, consumed at
 * the one moment the visitor must not be left stranded. Handing it back unchecked sent them to the
 * "route not found" page right after a successful login, which reads as the login having done
 * nothing at all.
 * <p>
 * Outside a Vaadin request there is no route registry to ask, and this asserts the answer T10 gives
 * then: the fallback, never the unverified path, and never an exception thrown at a caller who was
 * only asking where to go next.
 */
class ReturnLocationTest {

    private static final String REALM = "T11";
    private static final String FALLBACK = "homeAccount";

    @Test
    @DisplayName("An unresolvable destination falls back instead of being handed back")
    void unresolvableDestinationFallsBack() {
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, REALM, "route-qui-n-existe-plus");

        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(session, REALM, FALLBACK));
    }

    @Test
    @DisplayName("Consuming clears the destination, valid or not")
    void consumingAlwaysClears() {
        // One-shot in both branches: a destination kept after a failed attempt would follow the
        // visitor around, and a stale one is exactly what this guards against.
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, REALM, "route-qui-n-existe-plus");

        TargetUrlCache.consumeLocation(session, REALM, FALLBACK);

        assertEquals("autre-defaut", TargetUrlCache.consumeLocation(session, REALM, "autre-defaut"));
    }

    @Test
    @DisplayName("A destination keeps its query string between being recorded and being replayed")
    void queryStringSurvivesTheRoundTrip() {
        // The contract the six call sites share: recorded with getPathWithQueryParameters
        // (AccountSecurityFilter, RealmSwitcherMenu), replayed through new Location(...) (login,
        // captcha, OIDC callback). Recording getPath() was the bug — "parametres?code=setting"
        // came back as "parametres".
        Location requested = new Location("parametres?code=setting&tag=a&tag=b&suivant=%2Fa%20b");

        Location replayed = new Location(requested.getPathWithQueryParameters());

        assertEquals("parametres", replayed.getPath(), "Seule la route sert à la résolution");
        assertEquals(requested.getQueryParameters(), replayed.getQueryParameters());
        assertEquals(List.of("setting"), replayed.getQueryParameters().getParameters().get("code"));
        assertEquals(List.of("a", "b"), replayed.getQueryParameters().getParameters().get("tag"),
                "Un paramètre répété garde toutes ses valeurs");
        assertEquals(List.of("/a b"), replayed.getQueryParameters().getParameters().get("suivant"),
                "Une valeur encodée revient décodée, pas encodée deux fois");
    }

    @Test
    @DisplayName("No session, no destination, no exception")
    void noSessionIsNoDestination() {
        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(null, REALM, FALLBACK));
    }

    @Test
    @DisplayName("Asked with no Vaadin context, route resolution answers false rather than throwing")
    void routeResolutionOutsideVaadinIsFalse() {
        // "I cannot tell" and "it does not exist" lead to the same safe fallback — what must never
        // happen is an exception on the path a visitor takes out of the login form.
        assertFalse(TargetUrlCache.resolvesToRoute("homeAccount"));
        assertFalse(TargetUrlCache.resolvesToRoute(null));
        assertFalse(TargetUrlCache.resolvesToRoute("/"));
    }

    @Test
    @DisplayName("With no Vaadin context, the landing path is T10's own always-public view")
    void landingPathWithoutContext() {
        assertEquals(FALLBACK, TargetUrlCache.defaultLandingPath());
    }
}
