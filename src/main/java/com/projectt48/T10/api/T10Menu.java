package com.projectt48.T10.api;

import com.projectt48.T10.view.RealmSwitcherMenu;
import com.vaadin.flow.component.Component;

/**
 * The account menu: the realms the visitor is signed in to and those they can sign in to, the way
 * to the administration panel, and logging out.
 **/
public final class T10Menu {

    private T10Menu() {
        // groupe statique, non instanciable
    }

    /**
     * Turns T10's own floating menu on or off. On by default, so an application that does nothing
     * keeps the menu it has always had.
     * Placing a menu with {@link #create()} does not need this: the floating menu already steps aside
     * wherever the page carries the placed one. What turning it off adds is the rest of T10's screens
     * — login, account, the panels — which sit outside the application's layout: on, the floating
     * menu shows there; off, they carry no menu. On a page already showing it, it takes effect at the
     * next navigation.
     */
    public static void setAutomaticPlacement(boolean enabled) {
        RealmSwitcherMenu.setAutomaticPlacement(enabled);
    }

    public static boolean isAutomaticPlacement() {
        return RealmSwitcherMenu.isAutomaticPlacement();
    }

    /**
     * A menu for the application to place in its own layout — a header, a side bar, its
     * navigation. A new instance on each call.
     * It keeps itself current: rebuilt when attached and after every navigation, so a layout that
     * survives navigation never shows a sign-in state that no longer holds. And it is the only menu on
     * the page: T10's floating one steps aside wherever this one is.
     * It sits where it is placed: T10 takes it back into the page flow, whatever the stylesheet says
     * about {@code .menuT10}. How it looks, open in particular, is the stylesheet's — it carries the
     * CSS class {@code is-embedded} on its {@code .menuT10} element for vaadinUi's
     * {@code menuT10Rule.css} to style.
     */
    public static Component create() {
        RealmSwitcherMenu menu = new RealmSwitcherMenu();
        menu.setEmbedded(true);
        return menu;
    }
}
