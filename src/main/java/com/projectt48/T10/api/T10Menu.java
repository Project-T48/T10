package com.projectt48.T10.api;

import com.projectt48.T10.records.AccountMenu;
import jakarta.servlet.http.HttpSession;

/**
 * The account menu as data: the realms the visitor is signed in to and those they can sign in to,
 * the way to the administration panel — for any front end to draw.
 * <p>
 * T10-vaadin draws it (VaadinMenu: its own floating menu, or placed in the application's layout)
 * and carries out each choice.
 */
public final class T10Menu {

    private T10Menu() {
    }

    /**
     * What the menu holds for this session: the sections that have rows, in the order ADMIN, DEV,
     * ACTIVE, AVAILABLE, each row labelled in the language of the realm the visitor is working in.
     * <p>
     * A snapshot — read it again after a navigation or a login, as the page it sits on changes.
     * {@link AccountMenu#empty()} while T10 is still starting, and when no realm has anything to
     * offer.
     */
    public static AccountMenu accountMenu(HttpSession session) {
        return MenuModel.of(session);
    }
}
