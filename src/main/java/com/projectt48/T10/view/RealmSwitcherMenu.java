package com.projectt48.T10.view;

import com.projectt48.T10.api.T10Menu;
import com.projectt48.T10.components.MenuT10;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.MenuEntry;
import com.vaadin.flow.component.AttachEvent;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.router.AfterNavigationEvent;
import com.vaadin.flow.router.AfterNavigationObserver;
import com.vaadin.flow.server.VaadinSession;

/**
 * The account menu in a page, in two forms: T10's own floating menu, which AccountSecurityInitializer
 * adds to every page, and a menu the application places in its layout (T10Menu#create —
 * "embedded"). Both show T10Menu#accountMenu, drawn by MenuT10, and keep it current.
 */
public class RealmSwitcherMenu extends Composite<Div> implements AfterNavigationObserver {

    private final MenuT10 menuT10 = new MenuT10(new MenuT10.Actions() {
        @Override
        public void open(MenuEntry entry) {
            T10Menu.open(entry);
        }

        @Override
        public void logout(MenuEntry entry) {
            T10Menu.logout(entry);
        }

        @Override
        public void logoutAll() {
            T10Menu.logoutAll();
        }
    });
    // Placed by the application (T10Menu#create) rather than added by T10.
    private boolean embedded;

    public RealmSwitcherMenu() {
        menuT10.render(AccountMenu.empty());
        getContent().add(menuT10);
    }

    /**
     * See T10Menu#create: placed by the application, kept in the page flow, and never doubled by
     * T10's floating menu.
     */
    public void setEmbedded(boolean embedded) {
        this.embedded = embedded;
        menuT10.setEmbedded(embedded);
    }

    @Override
    protected void onAttach(AttachEvent attachEvent) {
        super.onAttach(attachEvent);
        UI ui = attachEvent.getUI();
        if (embedded) {
            // At once, not at the next navigation: an application builds the layout holding its
            // menu after T10 has already added the floating one to the page.
            ui.getChildren()
                    .filter(child -> child instanceof RealmSwitcherMenu menu && !menu.embedded)
                    .forEach(child -> child.setVisible(false));
        }
        refresh(ui);
    }

    @Override
    public void afterNavigation(AfterNavigationEvent event) {
        getUI().ifPresent(this::refresh);
    }

    /**
     * Draws the menu again — T10's floating one only where it is wanted: automatic placement still
     * on, and no menu placed by the application anywhere in the page.
     */
    private void refresh(UI ui) {
        if (!embedded) {
            boolean shown = T10Menu.isAutomaticPlacement() && !embeddedMenuAttached(ui);
            setVisible(shown);
            if (!shown) {
                return;
            }
        }
        refresh();
    }

    /** Draws the menu again from the session now current; nothing to show without one. */
    public void refresh() {
        VaadinSession session = VaadinSession.getCurrent();
        menuT10.render(session == null ? AccountMenu.empty() : T10Menu.accountMenu(session));
    }

    /**
     * Whether a menu placed by the application is anywhere under {@code root} — inside its layout,
     * never as a direct child of the UI.
     */
    static boolean embeddedMenuAttached(Component root) {
        return root.getChildren().anyMatch(child ->
                (child instanceof RealmSwitcherMenu menu && menu.embedded) || embeddedMenuAttached(child));
    }
}
