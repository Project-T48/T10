package com.projectt48.T10.security;

import com.projectt48.T10.testing.FakeHttpSession;
import com.vaadin.flow.router.Location;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Where a visitor lands once they have logged in — and what happens when the destination recorded
 * for them no longer leads anywhere.
 */
@Tag("access")
class ReturnLocationTest {

    private static final String REALM = "T11";
    private static final String FALLBACK = "homeAccount";

    @Test
    @DisplayName("A destination nobody could check is kept, not thrown away")
    void uncheckableDestinationIsKept() {
        // The OIDC return, exactly: no Vaadin session on the thread, and no route registry
        // reachable from this session's servlet context either.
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
        // captcha, OIDC callback).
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
    @DisplayName("The paths shown on the login page leave the destinations for the login to consume")
    void displayDoesNotConsume() {
        // The login page tells which realm leads back to the page asked for: reading it must not
        // spend it, or the login itself would land on the default page.
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, REALM, "notes");
        session.setAttribute("T10_AUTRE_CHOSE", "sans rapport");

        assertEquals(Map.of(REALM, "/notes"), TargetUrlCache.pendingPathsForDisplay(session));
        assertEquals(Map.of(REALM, "/notes"), TargetUrlCache.pendingPathsForDisplay(session));
        assertEquals("notes", TargetUrlCache.consumeLocation(session, REALM, FALLBACK));
        assertEquals(Map.of(), TargetUrlCache.pendingPathsForDisplay(session),
                "Une fois consommée, il n'y a plus rien à montrer");
        assertEquals(Map.of(), TargetUrlCache.pendingPathsForDisplay(null));
    }

    @Test
    @DisplayName("What the login page shows is a path: no query, no fragment, nothing to replay")
    void onlyThePathIsShown() {
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, "Alpha", "files?essai=oidc");
        // A parameter can carry a code or a token: it never reaches the screen.
        TargetUrlCache.saveLocation(session, "Beta", "retour?code=abc&token=xyz#fin");

        assertEquals(Map.of("Alpha", "/files", "Beta", "/retour"), TargetUrlCache.pendingPathsForDisplay(session));
        assertEquals("/page", TargetUrlCache.pathOnly("/page#section"));
        assertEquals("/notes", TargetUrlCache.pathOnly("notes"));
    }

    @Test
    @DisplayName("Giving up on the page asked for forgets it under every realm, not only the one shown")
    void forgettingClearsEveryRealm() {
        // /notes asked for under Alpha, the visitor switches to Beta's login, then goes back home:
        // Alpha's next login must not bring /notes back.
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, "Alpha", "notes");
        TargetUrlCache.saveLocation(session, "Beta", "beta");
        session.setAttribute("T10_AUTRE_CHOSE", "sans rapport");

        TargetUrlCache.forgetAllLocations(session);

        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(session, "Alpha", FALLBACK));
        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(session, "Beta", FALLBACK));
        assertEquals("sans rapport", session.getAttribute("T10_AUTRE_CHOSE"), "Le reste de la session n'est pas touché");
        TargetUrlCache.forgetAllLocations(null);
    }

    @Test
    @DisplayName("A page spanning realms is reached from a login on any realm, after that realm's own")
    void anyRealmDestinationFollowsAnyLogin() {
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveLocation(session, TargetUrlCache.ANY_REALM, "adminCenter");

        assertEquals(Map.of(TargetUrlCache.ANY_REALM, "/adminCenter"), TargetUrlCache.pendingPathsForDisplay(session));
        // Asked from Alpha's login, answered by Beta's: it leads there all the same.
        assertEquals("adminCenter", TargetUrlCache.consumeLocation(session, "Beta", FALLBACK));
        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(session, "Alpha", FALLBACK),
                "Une fois suivie, elle ne revient pas à la connexion suivante");

        // The realm's own destination comes first, and the one spanning realms is answered with it.
        TargetUrlCache.saveLocation(session, TargetUrlCache.ANY_REALM, "adminCenter");
        TargetUrlCache.saveLocation(session, "Alpha", "notes");
        assertEquals("notes", TargetUrlCache.consumeLocation(session, "Alpha", FALLBACK));
        assertEquals(FALLBACK, TargetUrlCache.consumeLocation(session, "Beta", FALLBACK));

        TargetUrlCache.saveLocation(session, TargetUrlCache.ANY_REALM, "adminCenter");
        TargetUrlCache.forgetAllLocations(session);
        assertEquals(Map.of(), TargetUrlCache.pendingPathsForDisplay(session));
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
        // for callers that want a certainty, so "I could not ask" reads as no.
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
