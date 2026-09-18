package com.projectt48.T10.view;

import com.projectt48.T10.api.T10Menu;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.dom.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The two ways a page showed the account menu wrongly once an application placed its own: both menus
 * at once, and the placed one floating on top of the bar it was put in.
 * <p>
 * Not exercised here: the menus in a live page — the floating one stepping aside on attach and after a
 * navigation. That needs a running Vaadin UI, which this suite does not have. What is held is the rule
 * both of those apply, and the positioning the placed menu carries.
 */
class RealmSwitcherMenuTest {

    @Test
    @DisplayName("T10's floating menu recognises a menu the application placed, however deep in the page")
    void placedMenuIsFoundAnywhereInThePage() {
        // What decides whether the floating menu steps aside. The application's menu sits inside its
        // layout — here a bar inside a header — never as a direct child of the UI, which is all the
        // old check ever looked at.
        Div page = new Div();
        Div header = new Div();
        Div bar = new Div();
        page.add(new RealmSwitcherMenu(), header);
        header.add(bar);

        assertFalse(RealmSwitcherMenu.embeddedMenuAttached(page), "Seul le menu flottant de T10 : rien à céder");

        bar.add(T10Menu.create());

        assertTrue(RealmSwitcherMenu.embeddedMenuAttached(page));
    }

    @Test
    @DisplayName("A placed menu sits in the page flow; T10's floating one keeps the stylesheet's positioning")
    void placedMenuIsTakenBackIntoTheFlow() {
        // The stylesheet pins .menuT10 to a corner (position: fixed). Inside vaadinUi's navigation bar,
        // whose backdrop-filter makes it the reference for fixed, the placed menu covered the bar's links.
        Element placed = menuElement(T10Menu.create());
        assertEquals("relative", placed.getStyle().get("position"));
        assertEquals("auto", placed.getStyle().get("top"));
        assertEquals("auto", placed.getStyle().get("right"));

        assertNull(menuElement(new RealmSwitcherMenu()).getStyle().get("position"),
                "Le menu flottant de T10 doit garder le positionnement de la feuille de style");
    }

    /** The .menuT10 element: RealmSwitcherMenu's root holds MenuT10, whose root carries the class. */
    private static Element menuElement(Component menu) {
        Element menuT10 = menu.getElement().getChild(0);
        assertTrue(menuT10.getClassList().contains("menuT10"), "Structure inattendue : " + menuT10.getOuterHTML());
        return menuT10;
    }
}
