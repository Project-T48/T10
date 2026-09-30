package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.realm.T14;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.T10.view.AdminCenter;
import com.projectt48.T10.view.ResumeAccountView;
import com.vaadin.flow.component.UI;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The realm a page spanning realms opens on — Mon compte, the panels: one this session is logged
 * into, never a realm whose login is all the page could show.
 */
@Tag("access")
class AnyRealmPageTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final AccountRealm MON_COMPTE = ResumeAccountView.class.getAnnotation(AccountRealm.class);
    private static final AccountRealm ADMINISTRATION = AdminCenter.class.getAnnotation(AccountRealm.class);

    /** A host page spanning realms that still belongs to one: its tab follows that realm. */
    @AccountRealm(valueRealm = T14.class, anyRealm = true)
    private static final class BoundSpanningPage {
    }

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @AfterEach
    void noTabLeftCurrent() {
        UI.setCurrent(null);
    }

    private static String loginOn(String realmId, HttpSession session) {
        String email = "page-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué"));
        return assertInstanceOf(AuthResult.Success.class,
                Auth.login(realmId, email, PASSWORD, null, null, session)).idUser();
    }

    /** A tab that went to a page of the second realm: the realm it follows from then on. */
    private static UI tabSentToTheSecondRealm(HttpSession session) {
        UI ui = new UI();
        UI.setCurrent(ui);
        TabRealm.settle(ui, session, SECOND_HOST_REALM, HOST_REALM);
        return ui;
    }

    private static String open(AccountRealm page, UI ui, HttpSession session) {
        return AccountSecurityFilter.settleTabRealm(page, ui, session, HOST_REALM,
                Roles.authenticatedRealmsWithRole(session, page.requiredRoleForNoPublicAccess()));
    }

    @Test
    @DisplayName("Mon compte, opened in a tab sent to a realm the session is not logged into, shows the one it is (the reported case)")
    void aRealmNotLoggedIntoGivesWay() {
        HttpSession session = new FakeHttpSession();
        loginOn(HOST_REALM, session);
        // Sent to the second realm's login: the tab follows that realm, where nobody is logged in.
        UI ui = tabSentToTheSecondRealm(session);

        assertEquals(HOST_REALM, open(MON_COMPTE, ui, session));
        // What Mon compte reads, and what the tab follows from now on.
        assertEquals(HOST_REALM, Realms.getCurrentRealmId(session));
        assertEquals(Optional.of(HOST_REALM), TabRealm.realmOf(session, TabRealm.keyOf(ui)));
    }

    @Test
    @DisplayName("The tab's own realm stays when the session is logged into it (the Q70 case)")
    void aRealmLoggedIntoStays() {
        HttpSession session = new FakeHttpSession();
        loginOn(HOST_REALM, session);
        loginOn(SECOND_HOST_REALM, session);
        UI ui = tabSentToTheSecondRealm(session);

        assertEquals(SECOND_HOST_REALM, open(MON_COMPTE, ui, session));
    }

    @Test
    @DisplayName("A panel opens on a realm where the account holds its role, the tab following it")
    void aPanelOpensWhereTheRoleIs() {
        HttpSession session = new FakeHttpSession();
        String admin = loginOn(HOST_REALM, session);
        Roles.addRole(HOST_REALM, admin, Role.ADMIN);
        // Logged into the second realm too, without the role there.
        loginOn(SECOND_HOST_REALM, session);
        UI ui = tabSentToTheSecondRealm(session);

        assertEquals(HOST_REALM, open(ADMINISTRATION, ui, session));
    }

    @Test
    @DisplayName("Logged in nowhere, the tab keeps its realm: the page leads to that realm's login")
    void nowhereLoggedInKeepsTheTab() {
        HttpSession session = new FakeHttpSession();
        UI ui = tabSentToTheSecondRealm(session);

        assertEquals(SECOND_HOST_REALM, open(MON_COMPTE, ui, session));
    }

    @Test
    @DisplayName("A page that belongs to a realm keeps it, spanning realms or not")
    void aBoundPageKeepsItsRealm() {
        HttpSession session = new FakeHttpSession();
        loginOn(HOST_REALM, session);
        UI ui = new UI();
        UI.setCurrent(ui);
        AccountRealm bound = BoundSpanningPage.class.getAnnotation(AccountRealm.class);

        assertEquals(SECOND_HOST_REALM, AccountSecurityFilter.settleTabRealm(bound, ui, session, SECOND_HOST_REALM,
                Roles.authenticatedRealmsWithRole(session, bound.requiredRoleForNoPublicAccess())));
    }

    @Test
    @DisplayName("Otherwise the session's realm, then the first application realm, the technical one last")
    void theFallbackOrder() {
        assertEquals(SECOND_HOST_REALM, AccountSecurityFilter.anyRealmShown("autre", SECOND_HOST_REALM,
                List.of(HOST_REALM, SECOND_HOST_REALM)));
        assertEquals(HOST_REALM, AccountSecurityFilter.anyRealmShown("autre", "autre",
                List.of(TECHNICAL_REALM, HOST_REALM)));
        assertEquals(TECHNICAL_REALM, AccountSecurityFilter.anyRealmShown("autre", "autre",
                List.of(TECHNICAL_REALM)));
        assertEquals("autre", AccountSecurityFilter.anyRealmShown("autre", HOST_REALM, List.of()));
    }
}
