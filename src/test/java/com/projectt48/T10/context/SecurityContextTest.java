package com.projectt48.T10.context;

import com.projectt48.T10.realm.T10;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The session/auth state machine every access check ultimately reads. */
@Tag("authentication")
class SecurityContextTest {

    private HttpSession session;
    private AppConfig realmA;
    private AppConfig realmB;

    @BeforeEach
    void setUp() {
        session = new FakeHttpSession();
        // Two distinct RealmDefinitions: realm ids are derived from the class (Definitions.idOf),
        // so two configs sharing one class would collide onto the same session key.
        realmA = new AppConfig(T10.class).withAppName("Realm A");
        realmB = new AppConfig(T11.class).withAppName("Realm B");
    }

    private SecurityContext ctx(AppConfig config) {
        return SecurityContext.getHttp(session, config, config.getRealmId());
    }

    @AfterEach
    void removeRealmListeners() {
        // Process-wide: a listener left behind would run on every later login or logout in this
        // JVM.
        SecurityContext.onRealmClosed(null);
        SecurityContext.onRealmOpened(null);
    }

    @Test
    @DisplayName("Logging in tells the realm-opened listener, with the realm")
    void loginNotifiesWithRealm() {
        List<String> told = new ArrayList<>();
        SecurityContext.onRealmOpened((openedSession, realmId) -> told.add(realmId));

        ctx(realmA).login(new UserId("user-1"), session);

        assertEquals(List.of(realmA.getRealmId()), told);
    }

    @Test
    @DisplayName("A password still owing its second factor opens nothing")
    void awaiting2FaOpensNothing() {
        List<String> told = new ArrayList<>();
        SecurityContext.onRealmOpened((openedSession, realmId) -> told.add(realmId));

        ctx(realmA).setAwaiting2Fa(new UserId("user-1"), session);

        assertEquals(List.of(), told);
    }

    @Test
    @DisplayName("A failing realm-opened listener does not undo the login")
    void failingOpenedListenerDoesNotUndoLogin() {
        SecurityContext.onRealmOpened((openedSession, realmId) -> {
            throw new IllegalStateException("listener failure");
        });

        ctx(realmA).login(new UserId("user-1"), session);

        assertTrue(ctx(realmA).isAuthenticated());
    }

    @Test
    @DisplayName("Logging out of an open realm tells the realm-closed listener, once")
    void logoutOfOpenRealmNotifies() {
        List<HttpSession> told = new ArrayList<>();
        SecurityContext.onRealmClosed(told::add);
        ctx(realmA).login(new UserId("user-1"), session);

        ctx(realmA).logout(session);

        assertEquals(List.of(session), told);
    }

    @Test
    @DisplayName("Logging out of a realm that was not open tells nobody")
    void logoutOfClosedRealmIsSilent() {
        List<HttpSession> told = new ArrayList<>();
        SecurityContext.onRealmClosed(told::add);

        ctx(realmA).logout(session);

        assertEquals(List.of(), told);
    }

    @Test
    @DisplayName("A failing listener does not undo the logout")
    void failingListenerDoesNotUndoLogout() {
        SecurityContext.onRealmClosed(closedSession -> {
            throw new IllegalStateException("listener failure");
        });
        ctx(realmA).login(new UserId("user-1"), session);

        ctx(realmA).logout(session);

        assertFalse(ctx(realmA).isAuthenticated());
    }

    @Test
    @DisplayName("A fresh context is anonymous")
    void freshContextIsAnonymous() {
        SecurityContext context = ctx(realmA);

        assertEquals(SecurityContext.AuthStatus.ANONYMOUS, context.getStatus());
        assertFalse(context.isAuthenticated());
        assertNull(context.getUser());
        assertNull(context.getUserId());
    }

    @Test
    @DisplayName("A null session is refused rather than silently degraded")
    void nullSessionIsRefused() {
        // The explicit contract since the move off VaadinSession: no implicit session resolution,
        // so a caller that lost its session gets an error instead of unpersisted auth state.
        assertThrows(IllegalArgumentException.class,
                () -> SecurityContext.getHttp(null, realmA, realmA.getRealmId()));
    }

    @Test
    @DisplayName("The same realm yields the same instance within one session")
    void sameRealmYieldsSameInstance() {
        assertSame(ctx(realmA), ctx(realmA), "The context must be remembered in the session");
    }

    @Test
    @DisplayName("Two realms get two independent contexts")
    void distinctRealmsAreIndependent() {
        assertNotSame(ctx(realmA), ctx(realmB));
        assertEquals(realmA.getRealmId(), ctx(realmA).getRealmId());
        assertEquals(realmB.getRealmId(), ctx(realmB).getRealmId());
    }

    @Test
    @DisplayName("Login moves the context to AUTHENTICATED")
    void loginAuthenticates() {
        SecurityContext context = ctx(realmA);
        context.login(new UserId("user-1"), session);

        assertTrue(context.isAuthenticated());
        assertEquals(SecurityContext.AuthStatus.AUTHENTICATED, context.getStatus());
        assertEquals("user-1", context.getUserId());
    }

    @Test
    @DisplayName("Authentication does not leak to another realm")
    void authenticationDoesNotLeakAcrossRealms() {
        ctx(realmA).login(new UserId("user-1"), session);

        // The core multi-realm guarantee: one browser session, independent authentications.
        assertTrue(ctx(realmA).isAuthenticated());
        assertFalse(ctx(realmB).isAuthenticated(),
                "Authenticating on one realm must never authenticate the other");
        assertNull(ctx(realmB).getUserId());
    }

    @Test
    @DisplayName("Awaiting 2FA is not authenticated")
    void awaiting2FaIsNotAuthenticated() {
        SecurityContext context = ctx(realmA);
        context.setAwaiting2Fa(new UserId("user-1"), session);

        assertEquals(SecurityContext.AuthStatus.AWAITING_2FA, context.getStatus());
        // Decisive: a half-finished login must never pass an access check.
        assertFalse(context.isAuthenticated(),
                "A login awaiting OTP must not count as authenticated");
        assertEquals("user-1", context.getUserId(), "The idUser awaiting stays known for verifyOtp");
    }

    @Test
    @DisplayName("Logout returns the context to anonymous")
    void logoutResetsTheContext() {
        SecurityContext context = ctx(realmA);
        context.login(new UserId("user-1"), session);
        context.logout(session);

        assertFalse(context.isAuthenticated());
        assertEquals(SecurityContext.AuthStatus.ANONYMOUS, context.getStatus());
        assertNull(context.getUserId());
    }

    @Test
    @DisplayName("Logging out of one realm keeps the other signed in")
    void logoutIsScopedToItsRealm() {
        ctx(realmA).login(new UserId("user-1"), session);
        ctx(realmB).login(new UserId("user-1"), session);

        ctx(realmA).logout(session);

        assertFalse(ctx(realmA).isAuthenticated());
        assertTrue(ctx(realmB).isAuthenticated(),
                "Logging out of one realm must not log out of the others");
    }

    @Test
    @DisplayName("isAnyRealmAuthenticated tracks the session-wide registry")
    void anyRealmAuthenticatedTracksRegistry() {
        assertFalse(SecurityContext.isAnyRealmAuthenticated(session));

        ctx(realmA).login(new UserId("user-1"), session);
        assertTrue(SecurityContext.isAnyRealmAuthenticated(session));

        ctx(realmA).logout(session);
        assertFalse(SecurityContext.isAnyRealmAuthenticated(session),
                "The registry must go back to false once the last realm is logged out");
    }

    @Test
    @DisplayName("The shared idUser survives while any realm is still signed in")
    void sharedUserIdClearsOnlyWhenFullyLoggedOut() {
        ctx(realmA).login(new UserId("user-1"), session);
        ctx(realmB).login(new UserId("user-1"), session);
        assertEquals("user-1", SecurityContext.getSharedUserId(session));

        ctx(realmA).logout(session);
        // Still signed in on B: cross-realm preferences (theme, language) must keep resolving.
        assertEquals("user-1", SecurityContext.getSharedUserId(session),
                "The shared identity must remain as long as a realm stays authenticated");

        ctx(realmB).logout(session);
        assertNull(SecurityContext.getSharedUserId(session),
                "The shared identity must disappear once all the realms are logged out");
    }

    @Test
    @DisplayName("A 2FA-pending realm does not keep the shared identity alive")
    void awaiting2FaDoesNotHoldSharedIdentity() {
        ctx(realmA).login(new UserId("user-1"), session);
        ctx(realmB).setAwaiting2Fa(new UserId("user-1"), session);

        ctx(realmA).logout(session);

        // Only AUTHENTICATED counts in the registry: a realm stuck at the OTP step must not keep a
        // session looking signed-in after the real login was dropped.
        assertNull(SecurityContext.getSharedUserId(session));
        assertFalse(SecurityContext.isAnyRealmAuthenticated(session));
    }

    @Test
    @DisplayName("State survives being re-read from the session")
    void stateSurvivesReRead() {
        ctx(realmA).login(new UserId("user-1"), session);

        // A later request rebuilds the context from the session attribute rather than the local
        // reference
        SecurityContext reread = SecurityContext.getHttp(session, realmA, realmA.getRealmId());
        assertTrue(reread.isAuthenticated());
        assertEquals("user-1", reread.getUserId());
    }

    @Test
    @DisplayName("Logging in twice replaces the identity rather than merging it")
    void secondLoginReplacesIdentity() {
        SecurityContext context = ctx(realmA);
        context.login(new UserId("user-1"), session);
        context.login(new UserId("user-2"), session);

        assertEquals("user-2", context.getUserId());
        assertEquals("user-2", SecurityContext.getSharedUserId(session));
    }

    @Test
    @DisplayName("Of two people in one session, the one who leaves is no longer its shared identity")
    void theOneWhoLeavesIsForgotten() {
        ctx(realmA).login(new UserId("user-1"), session);
        ctx(realmB).login(new UserId("user-2"), session);
        assertEquals("user-2", SecurityContext.getSharedUserId(session));

        ctx(realmB).logout(session);

        assertEquals("user-1", SecurityContext.getSharedUserId(session), "Whoever is still there");
    }
}
