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
 * Outside a Vaadin request — the OIDC return is a plain servlet — the registry can only be reached
 * through the servlet context, and sometimes not at all. T10 then <b>keeps</b> what was recorded.
 * This class asserted the opposite until 0.0.79, and that is exactly how the bug it now guards
 * against went unseen: every OIDC login landed on "homeAccount", because "I cannot check this path"
 * was written down as "this path does not exist".
 * <p>
 * What cannot be asserted here: the case where the registry IS reachable and the route is genuinely
 * gone. It needs a live route registry, which this test has no way to stand up — the check itself is
 * exercised by the login view, which runs inside a Vaadin request.
 */
class ReturnLocationTest {

    private static final String REALM = "T11";
    private static final String FALLBACK = "homeAccount";

    @Test
    @DisplayName("A destination nobody could check is kept, not thrown away")
    void uncheckableDestinationIsKept() {
        // The OIDC return, exactly: no Vaadin session on the thread, and no route registry reachable
        // from this session's servlet context either. The path was a live address seconds earlier —
        // the visitor asked for it, the filter served the redirect, the provider sent them back.
        // Answering "homeAccount" here loses the one thing the whole round-trip was carrying.
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, REALM, "files?essai=oidc");

        assertEquals("files?essai=oidc", TargetUrlCache.consumeLocation(session, REALM, FALLBACK),
                "Une destination invérifiable doit être suivie, pas remplacée");
    }

    @Test
    @DisplayName("A destination that is not even a location falls back")
    void anInvalidLocationStillFallsBack() {
        // Not a question of registry: this cannot be parsed, so it leads nowhere whoever asks.
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, REALM, "..");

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
        // This one keeps its old answer, and that is the point: resolvesToRoute is a plain yes/no
        // for callers that want a certainty, so "I could not ask" reads as no. What decides where a
        // visitor goes is consumeLocation, which tells the two apart — see the test above. What must
        // never happen either way is an exception on the path out of the login form.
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
