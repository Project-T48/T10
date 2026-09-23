package com.projectt48.T10.api;

import com.projectt48.T10.view.RealmSwitcherMenu;
import com.vaadin.flow.component.Component;

/**
 * The account menu: the realms the visitor is signed in to and those they can sign in to, the way
 * to the administration panel, and logging out.
 */
public final class T10Menu {

    private T10Menu() {
        // groupe statique, non instanciable
    }

    /** Turns T10's own floating menu on or off. */
    public static void setAutomaticPlacement(boolean enabled) {
        RealmSwitcherMenu.setAutomaticPlacement(enabled);
    }

    public static boolean isAutomaticPlacement() {
        return RealmSwitcherMenu.isAutomaticPlacement();
    }

    /**
     * A menu for the application to place in its own layout — a header, a side bar, its navigation.
     */
    public static Component create() {
        RealmSwitcherMenu menu = new RealmSwitcherMenu();
        menu.setEmbedded(true);
        return menu;
    }
}
