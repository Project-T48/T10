package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.MenuEntry;
import com.projectt48.T10.records.OidcSignIn;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;

/**
 * What choosing a row of the account menu does, for T10's menu and for an application's own alike
 * (see T10Menu). Everything here runs in a Vaadin request, on behalf of the visitor who clicked.
 */
public final class MenuActions {

    private MenuActions() {
    }

    public static void open(MenuEntry entry) {
        VaadinSession session = VaadinSession.getCurrent();
        // Naming the realm first: every page reached below reads it from the session.
        Realms.setRequestedRealm(entry.realmId(), session);
        switch (entry.section()) {
            case ADMIN -> navigate(AdminCenter.class);
            case DEV -> navigate(DevCenter.class);
            case ACTIVE -> UI.getCurrent().navigate("resumeAccount");
            case AVAILABLE -> {
                Realms.setReturnLocation(entry.realmId(), whereTheVisitorIs(), session);
                UI.getCurrent().navigate("login");
            }
        }
    }

    /**
     * @throws IllegalArgumentException the entry is not a realm the visitor is signed in to
     */
    public static void logout(MenuEntry entry) {
        if (!entry.canLogout()) {
            throw new IllegalArgumentException("[T10] Cannot log out: '" + entry.label()
                    + "' is not a realm where the visitor is signed in.");
        }
        VaadinSession session = VaadinSession.getCurrent();
        boolean leavingTheCurrentPage = entry.realmId().equals(Realms.getCurrentRealmId(session));
        Auth.logout(entry.realmId(), session);
        if (leavingTheCurrentPage) {
            Landing.go();
        } else {
            // Another realm's page: it is still this session's to read, and a reload keeps the
            // visitor where they were, with the menu simply showing one realm less.
            UI.getCurrent().getPage().reload();
        }
    }

    public static void logoutAll() {
        HttpSession session = VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent());
        // Read before the sign-out, as /logout does: which providers signed this browser in, and
        // whether one of them is set to end its own session too.
        List<OidcSignIn> signIns = Oidc.signInsOf(session);
        Optional<Oidc.EndSession> endSession = Optional.empty();
        try {
            endSession = Oidc.endSessions(signIns, RequestOrigin.absoluteUrl("/login"));
        } catch (RuntimeException unavailable) {
            // T10's own sign-out never depends on the provider's.
            LogAPI.warn("MenuActions", "[T10] Sign-out at the provider skipped: " + unavailable.getMessage());
        }
        Auth.logoutAll(session);
        Oidc.rememberAfterSignOut(session, signIns, endSession);
        if (endSession.isPresent()) {
            UI.getCurrent().getPage().setLocation(endSession.get().url());
            return;
        }
        // Nothing private is reachable any more, whichever page this was. A page load, not a
        // navigation: the new page must build its own context rather than inherit the one of the
        // page being left (see LoginView, same move).
        Landing.go();
    }

    private static void navigate(Class<? extends Component> panel) {
        UI.getCurrent().navigate(panel);
    }

    /** Where the visitor is now, query string included — it is where login sends them back. */
    private static String whereTheVisitorIs() {
        return UI.getCurrent().getInternals().getActiveViewLocation().getPathWithQueryParameters();
    }
}
