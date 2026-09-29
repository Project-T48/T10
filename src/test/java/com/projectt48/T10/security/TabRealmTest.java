package com.projectt48.T10.security;

import com.projectt48.T10.api.Realms;
import com.projectt48.T10.realm.T14;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.vaadin.flow.component.UI;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The realm a browser tab follows: set by the pages of that tab only, so that what happens in
 * another tab — a realm expiring there, its tab reloaded onto a login — never moves it.
 */
@Tag("access")
class TabRealmTest extends AppContextTestBase {

    private static final String TAB_A = "w:onglet-a";
    private static final String TAB_B = "w:onglet-b";

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @AfterEach
    void noTabLeftCurrent() {
        UI.setCurrent(null);
    }

    @Test
    @DisplayName("A realm expiring in another tab does not move this one (the Q28 case)")
    void anotherTabDoesNotMoveThisOne() {
        HttpSession session = new FakeHttpSession();
        // Tab A works on the second realm, tab B on the host realm.
        TabRealm.settle(session, TAB_A, true, SECOND_HOST_REALM, HOST_REALM);
        TabRealm.settle(session, TAB_B, true, HOST_REALM, HOST_REALM);

        // The host realm expires: tab B is reloaded onto one of its pages, then its login.
        TabRealm.settle(session, TAB_B, true, HOST_REALM, HOST_REALM);
        TabRealm.settle(session, TAB_B, false, null, HOST_REALM);

        // Tab A opens Mon compte, a page of no realm: still the second realm.
        assertEquals(SECOND_HOST_REALM, TabRealm.settle(session, TAB_A, false, null, HOST_REALM));
        // Reloaded (F5), a new page load of the same browser tab: still the second realm.
        assertEquals(SECOND_HOST_REALM, TabRealm.settle(session, TAB_A, true, null, HOST_REALM));
    }

    @Test
    @DisplayName("A tab seen for the first time starts from the session's realm, then keeps its own")
    void newTabStartsFromTheSession() {
        HttpSession session = new FakeHttpSession();

        assertEquals(HOST_REALM, TabRealm.settle(session, TAB_A, true, null, HOST_REALM));
        // The session moves on (another tab granted a page): this tab stays.
        assertEquals(HOST_REALM, TabRealm.settle(session, TAB_A, false, null, SECOND_HOST_REALM));
        assertEquals(Optional.of(HOST_REALM), TabRealm.realmOf(session, TAB_A));
        assertEquals(Optional.empty(), TabRealm.realmOf(session, TAB_B));
    }

    @Test
    @DisplayName("A realm chosen where no tab is at hand goes to the next page load, once")
    void pendingChoiceGoesToTheNextPageLoadOnly() {
        HttpSession session = new FakeHttpSession();
        TabRealm.settle(session, TAB_A, true, HOST_REALM, HOST_REALM);

        // The OIDC return: a servlet, no tab, then a redirect to the login page.
        TabRealm.choose(session, SECOND_HOST_REALM);

        // A navigation inside a tab already loaded does not take it...
        assertEquals(HOST_REALM, TabRealm.settle(session, TAB_A, false, null, HOST_REALM));
        // ...the next page load does, and only it.
        assertEquals(SECOND_HOST_REALM, TabRealm.settle(session, TAB_A, true, null, HOST_REALM));
        assertEquals(HOST_REALM, TabRealm.settle(session, TAB_B, true, null, HOST_REALM));
    }

    @Test
    @DisplayName("A realm switched in place follows the tab doing it, and that tab only")
    void choiceInATabFollowsThatTab() {
        HttpSession session = new FakeHttpSession();
        UI ui = new UI();
        UI.setCurrent(ui);
        String key = TabRealm.keyOf(ui);
        TabRealm.settle(session, key, true, null, HOST_REALM);
        TabRealm.settle(session, TAB_B, true, HOST_REALM, HOST_REALM);

        Realms.setRequestedRealm(SECOND_HOST_REALM, session);

        assertEquals(Optional.of(SECOND_HOST_REALM), TabRealm.current(session));
        assertEquals(SECOND_HOST_REALM, Realms.getCurrentRealmId(session));
        assertEquals(Optional.of(HOST_REALM), TabRealm.realmOf(session, TAB_B));
        // Nothing pending: the choice was the tab's own.
        assertEquals(HOST_REALM, TabRealm.settle(session, TAB_B, true, null, HOST_REALM));
    }

    @Test
    @DisplayName("With no tab asking, the realm is the session's, as before")
    void noTabReadsTheSession() {
        HttpSession session = new FakeHttpSession();
        TargetUrlCache.saveRequestedRealmClass(session, T14.class);
        TabRealm.settle(session, TAB_A, true, HOST_REALM, HOST_REALM);

        assertEquals(SECOND_HOST_REALM, Realms.getCurrentRealmId(session));
    }

    @Test
    @DisplayName("The tabs kept per session are bounded, the least recent forgotten first")
    void tabsAreBounded() {
        HttpSession session = new FakeHttpSession();
        TabRealm.settle(session, TAB_A, true, SECOND_HOST_REALM, HOST_REALM);
        for (int tab = 0; tab < TabRealm.MAX_TABS; tab++) {
            TabRealm.settle(session, "w:" + tab, true, HOST_REALM, HOST_REALM);
        }

        assertEquals(Optional.empty(), TabRealm.realmOf(session, TAB_A));
        assertEquals(Optional.of(HOST_REALM), TabRealm.realmOf(session, "w:" + (TabRealm.MAX_TABS - 1)));
    }
}
