package com.projectt48.T10.components;

import com.projectt48.T10.enums.MenuSection;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.MenuEntry;
import com.vaadin.flow.component.ClickEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.ComponentUtil;
import com.vaadin.flow.dom.Element;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** T10's drawing of the account menu: what it shows of the model, and what a click reports. */
@Tag("administration")
class MenuT10Test {

    private static final MenuEntry ALPHA = new MenuEntry(MenuSection.ACTIVE, "alpha", "Alpha", true);
    private static final MenuEntry BETA = new MenuEntry(MenuSection.AVAILABLE, "beta", "Beta", false);
    private static final MenuEntry ADMIN = new MenuEntry(MenuSection.ADMIN, "alpha", "Administration", false);

    private static AccountMenu menu(AccountMenu.Group... groups) {
        return new AccountMenu("Accounts", "Open the menu", List.of(groups), "Log out", "Log out everywhere");
    }

    private static AccountMenu.Group group(MenuSection section, MenuEntry... entries) {
        return new AccountMenu.Group(section, section.name().toLowerCase(), List.of(entries));
    }

    /** Every action the menu reported, in order. */
    private static final class Recorder implements MenuT10.Actions {
        final List<String> calls = new ArrayList<>();

        @Override
        public void open(MenuEntry entry) {
            calls.add("open " + entry.label());
        }

        @Override
        public void logout(MenuEntry entry) {
            calls.add("logout " + entry.label());
        }

        @Override
        public void logoutAll() {
            calls.add("logoutAll");
        }
    }

    private static List<Element> withClass(Element root, String className) {
        List<Element> found = new ArrayList<>();
        root.getChildren().forEach(child -> {
            if (child.getClassList().contains(className)) {
                found.add(child);
            }
            found.addAll(withClass(child, className));
        });
        return found;
    }

    private static void click(Element element) {
        Component component = element.getComponent().orElseThrow();
        ComponentUtil.fireEvent(component, new ClickEvent<>(component));
    }

    @Test
    @DisplayName("It draws a section per group, a row per entry, in the order of the model")
    void drawsTheModel() {
        MenuT10 menuT10 = new MenuT10(new Recorder());
        menuT10.render(menu(group(MenuSection.ADMIN, ADMIN), group(MenuSection.ACTIVE, ALPHA),
                group(MenuSection.AVAILABLE, BETA)));
        Element root = menuT10.getElement();

        assertEquals(List.of("admin", "active", "available"),
                withClass(root, "menuT10group-title").stream().map(title -> title.getTextRecursively().strip()).toList());
        assertEquals(List.of("Administration", "Alpha", "Beta"),
                withClass(root, "menuT10account-btn").stream().map(Element::getTextRecursively).toList());
        assertEquals("Accounts", withClass(root, "menuT10title").get(0).getTextRecursively());
        assertEquals("Open the menu", withClass(root, "menuT10toggle").get(0).getAttribute("aria-label"));
    }

    @Test
    @DisplayName("Only a signed-in realm has a logout button, and the footer exists only then")
    void logoutIsDrawnForSignedInRealmsOnly() {
        MenuT10 menuT10 = new MenuT10(new Recorder());
        menuT10.render(menu(group(MenuSection.AVAILABLE, BETA)));
        assertTrue(withClass(menuT10.getElement(), "menuT10quick-logout").isEmpty());
        assertTrue(withClass(menuT10.getElement(), "menuT10footer").isEmpty());

        menuT10.render(menu(group(MenuSection.ACTIVE, ALPHA), group(MenuSection.AVAILABLE, BETA)));
        List<Element> logouts = withClass(menuT10.getElement(), "menuT10quick-logout");
        assertEquals(1, logouts.size());
        assertEquals("Log out", logouts.get(0).getAttribute("title"));
        assertEquals(1, withClass(menuT10.getElement(), "menuT10footer").size());
    }

    @Test
    @DisplayName("A click reports the entry it was drawn for")
    void clicksReportTheirEntry() {
        Recorder actions = new Recorder();
        MenuT10 menuT10 = new MenuT10(actions);
        menuT10.render(menu(group(MenuSection.ACTIVE, ALPHA), group(MenuSection.AVAILABLE, BETA)));
        Element root = menuT10.getElement();

        click(withClass(root, "menuT10account-btn").get(1));
        click(withClass(root, "menuT10quick-logout").get(0));
        click(withClass(root, "menuT10logout-total").get(0));

        assertEquals(List.of("open Beta", "logout Alpha", "logoutAll"), actions.calls);
    }

    @Test
    @DisplayName("Drawing again replaces the rows, and keeps the menu open if it was")
    void drawingAgainReplacesAndKeepsOpenState() {
        MenuT10 menuT10 = new MenuT10(new Recorder());
        menuT10.render(menu(group(MenuSection.ACTIVE, ALPHA)));
        click(withClass(menuT10.getElement(), "menuT10toggle").get(0));
        assertTrue(menuT10.getContent().hasClassName("is-open"));

        menuT10.render(menu(group(MenuSection.AVAILABLE, BETA)));

        assertEquals(List.of("Beta"),
                withClass(menuT10.getElement(), "menuT10account-btn").stream().map(Element::getTextRecursively).toList());
        assertTrue(menuT10.getContent().hasClassName("is-open"), "A navigation must not fold the menu");
    }

    @Test
    @DisplayName("The row of the current realm says so to assistive technology, and no other does")
    void currentRowIsAnnounced() {
        MenuT10 menuT10 = new MenuT10(new Recorder());
        menuT10.render(menu(group(MenuSection.ACTIVE, ALPHA), group(MenuSection.AVAILABLE, BETA)));

        List<Element> buttons = withClass(menuT10.getElement(), "menuT10account-btn");
        assertEquals("true", buttons.get(0).getAttribute("aria-current"));
        assertNull(buttons.get(1).getAttribute("aria-current"));
    }

    @Test
    @DisplayName("A menu with nothing to offer is hidden, and shown again once it has rows")
    void emptyMenuIsHidden() {
        MenuT10 menuT10 = new MenuT10(new Recorder());

        menuT10.render(AccountMenu.empty());
        assertFalse(menuT10.isVisible());

        menuT10.render(menu(group(MenuSection.ACTIVE, ALPHA)));
        assertTrue(menuT10.isVisible());
    }
}
