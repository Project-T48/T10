package com.projectt48.T10.view;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.records.MenuEntry;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.server.VaadinSession;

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
            throw new IllegalArgumentException("[T10] Déconnexion impossible : « " + entry.label()
                    + " » n'est pas un realm où le visiteur est connecté.");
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
        Auth.logoutAll(VaadinSession.getCurrent());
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
