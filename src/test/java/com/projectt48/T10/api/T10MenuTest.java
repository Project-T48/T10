package com.projectt48.T10.api;

import com.projectt48.T10.view.RealmSwitcherMenu;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.dom.Element;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Handing the account menu's placement over to the application.
 * <p>
 * Not exercised here: the menu in a live page — added by T10, attached, rebuilt after a navigation.
 * That needs a running Vaadin UI, which this suite does not have. What these tests hold is what
 * does not need one: the default every existing application relies on without knowing it, the
 * marker a stylesheet will key on, and a menu that has nothing to build staying quiet.
 */
class T10MenuTest {

    @AfterEach
    void restoreDefault() {
        // Process-wide switch with no reset of its own: leaving it off would take the menu away
        // from every test class that runs after this one.
        T10Menu.setAutomaticPlacement(true);
    }

    @Test
    @DisplayName("T10 places the menu itself unless told otherwise")
    void automaticPlacementIsOnByDefault() {
        // An application that has never heard of AccountMenu must keep the menu it always had.
        assertTrue(T10Menu.isAutomaticPlacement());

        T10Menu.setAutomaticPlacement(false);
        assertFalse(T10Menu.isAutomaticPlacement());
    }

    @Test
    @DisplayName("Only the menu the application places carries the in-flow style hook")
    void onlyTheApplicationsMenuIsMarkedEmbedded() {
        // The class is what a stylesheet will key on to stop the menu floating. T10's own menu must
        // not carry it, or that style would pull the floating menu of every existing application
        // into the page flow.
        assertTrue(menuElement(T10Menu.create()).getClassList().contains("is-embedded"));
        assertFalse(menuElement(new RealmSwitcherMenu()).getClassList().contains("is-embedded"));
    }

    @Test
    @DisplayName("A menu asked to build with no session to read stays empty rather than failing")
    void buildingWithoutASessionIsQuiet() {
        // The guard this reaches also covers a menu attached before T10 finished starting: a page
        // can be served first, and a menu that threw there would break the page it sits on.
        RealmSwitcherMenu menu = (RealmSwitcherMenu) T10Menu.create();

        assertDoesNotThrow(menu::buildMenu);
    }

    /** The .menuT10 element: RealmSwitcherMenu's root holds MenuT10, whose root carries the class. */
    private static Element menuElement(Component menu) {
        Element menuT10 = menu.getElement().getChild(0);
        assertTrue(menuT10.getClassList().contains("menuT10"), "Structure inattendue : " + menuT10.getOuterHTML());
        return menuT10;
    }
}
