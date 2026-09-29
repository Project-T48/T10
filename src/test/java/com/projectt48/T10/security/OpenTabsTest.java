package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What an open tab requires, and whether it still holds — the check ServletSecurityFilter runs on
 * every request of a tab.
 */
@Tag("access")
class OpenTabsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String SERVLET = "vaadinServlet";

    private static String loginOnHost(HttpSession session) {
        String email = "tab-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        return assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session)).idUser();
    }

    /** The technical realm refuses logins by design; its context is opened directly. */
    private static void openTechnicalRealm(HttpSession session) {
        SecurityContext.getHttp(session, AppContext.get().getConfig(TECHNICAL_REALM), TECHNICAL_REALM)
                .login(new UserId("u-" + UUID.randomUUID()), session);
    }

    @Test
    @DisplayName("A tab nobody declared is refused")
    void undeclaredTabIsRefused() {
        // No declaration means T10's navigation guard never saw this tab: refused, not guessed.
        assertFalse(OpenTabs.isAllowed(new FakeHttpSession(), SERVLET, 0, System.currentTimeMillis()));
    }

    @Test
    @DisplayName("A tab that requires nothing is usable without any login")
    void publicTabIsAllowed() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.NONE);

        assertTrue(OpenTabs.isAllowed(session, SERVLET, 0, System.currentTimeMillis()));
    }

    @Test
    @DisplayName("A realm's tab is usable while that realm is logged in, and refused once it is not")
    void realmTabFollowsItsRealm() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        long now = System.currentTimeMillis();

        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, now));
        loginOnHost(session);
        assertTrue(OpenTabs.isAllowed(session, SERVLET, 0, now));
        Auth.logout(HOST_REALM, session);
        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, now));
    }

    @Test
    @DisplayName("Another realm being logged in does not open a realm's tab")
    void anotherRealmDoesNotCount() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        openTechnicalRealm(session);

        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, System.currentTimeMillis()));
    }

    @Test
    @DisplayName("An any-realm tab needs one realm logged in, whichever it is")
    void anyRealmTabNeedsOneRealm() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.anyRealm(Role.GUEST));
        long now = System.currentTimeMillis();

        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, now));
        openTechnicalRealm(session);
        assertTrue(OpenTabs.isAllowed(session, SERVLET, 0, now));
    }

    @Test
    @DisplayName("A tab whose role the account lacks is refused")
    void missingRoleIsRefused() {
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.ADMIN));

        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, System.currentTimeMillis()));
    }

    @Test
    @DisplayName("A withdrawn role closes the tab once the minute's check runs again")
    void withdrawnRoleClosesTheTab() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        Roles.addRole(HOST_REALM, idUser, Role.ADMIN);
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.ADMIN));
        long now = System.currentTimeMillis();

        assertTrue(OpenTabs.isAllowed(session, SERVLET, 0, now));
        Roles.removeRole(HOST_REALM, idUser, Role.ADMIN);
        // Kept for the minute, like an admin block: the database is not asked on every request.
        assertTrue(OpenTabs.isAllowed(session, SERVLET, 0, now + 1_000));
        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, now + OpenTabs.ROLE_CHECK_INTERVAL_MS));
    }

    @Test
    @DisplayName("Tabs are told apart by servlet and id")
    void tabsAreKeyedByServletAndId() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        OpenTabs.declare(session, "otherServlet", 0, OpenTabs.Requirement.NONE);
        long now = System.currentTimeMillis();

        assertTrue(OpenTabs.isAllowed(session, "otherServlet", 0, now));
        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, now));
        assertFalse(OpenTabs.isAllowed(session, SERVLET, 1, now));
    }

    @Test
    @DisplayName("Activity in a tab counts for the realm of the page it shows, and no other")
    void activityCountsForThePageRealm() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        OpenTabs.declare(session, SERVLET, 1, OpenTabs.Requirement.publicPage(TECHNICAL_REALM));
        OpenTabs.declare(session, SERVLET, 2, OpenTabs.Requirement.NONE);

        assertEquals(HOST_REALM, OpenTabs.activityRealmOf(session, SERVLET, 0));
        assertEquals(TECHNICAL_REALM, OpenTabs.activityRealmOf(session, SERVLET, 1));
        assertNull(OpenTabs.activityRealmOf(session, SERVLET, 2), "Un onglet pas encore navigué ne compte pour aucun realm");
        assertNull(OpenTabs.activityRealmOf(session, SERVLET, 3), "Un onglet non déclaré non plus");
    }

    @Test
    @DisplayName("A page spanning realms counts for the realm the session works on")
    void anyRealmPageCountsForTheSessionsRealm() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.anyRealm(Role.GUEST));

        // Mon compte and the panels switch realms without navigating: read at each request.
        TargetUrlCache.saveRequestedRealmClass(session, T11.class);

        assertEquals(HOST_REALM, OpenTabs.activityRealmOf(session, SERVLET, 0));
    }

    @Test
    @DisplayName("A page spanning realms counts for its tab's realm, and follows it when switched in place")
    void anyRealmPageCountsForItsTabsRealm() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.anyRealm(Role.GUEST, SECOND_HOST_REALM));
        OpenTabs.declare(session, SERVLET, 1, OpenTabs.Requirement.realm(HOST_REALM, Role.GUEST));
        // Another tab moved the session: this one is not concerned.
        TargetUrlCache.saveRequestedRealmClass(session, T11.class);

        assertEquals(SECOND_HOST_REALM, OpenTabs.activityRealmOf(session, SERVLET, 0));

        // Mon compte switches realm without navigating.
        OpenTabs.followRealm(session, SERVLET, 0, HOST_REALM);
        OpenTabs.followRealm(session, SERVLET, 1, SECOND_HOST_REALM);

        assertEquals(HOST_REALM, OpenTabs.activityRealmOf(session, SERVLET, 0));
        assertEquals(HOST_REALM, OpenTabs.activityRealmOf(session, SERVLET, 1), "Une page d'un realm reste à son realm");
    }

    @Test
    @DisplayName("A forgotten tab is refused")
    void forgottenTabIsRefused() {
        HttpSession session = new FakeHttpSession();
        OpenTabs.declare(session, SERVLET, 0, OpenTabs.Requirement.NONE);
        OpenTabs.forget(session, SERVLET, 0);

        assertFalse(OpenTabs.isAllowed(session, SERVLET, 0, System.currentTimeMillis()));
    }
}
