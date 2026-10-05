package com.projectt48.T10.components;

import com.projectt48.T10.enums.MenuSection;
import com.projectt48.T10.records.AccountMenu;
import com.projectt48.T10.records.MenuEntry;
import com.projectt48.vaadinUi.interfaces.HasMenuT10Style;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.utils.T48Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.*;
import com.vaadin.flow.dom.Style;

import java.util.List;
import java.util.Map;

/**
 * T10's own drawing of an {@link AccountMenu}: it shows what the model holds and reports clicks,
 * and decides nothing else.
 */
public class MenuT10 extends T48Composite<Div> implements HasMenuT10Style {

    /** What the menu's buttons do. */
    public interface Actions {
        void open(MenuEntry entry);

        void logout(MenuEntry entry);

        void logoutAll();
    }

    private static final FontAwesomeIcon OPEN_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "bars");
    private static final FontAwesomeIcon CLOSE_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "xmark");

    // The colour of each section's dot: a matter of drawing, which the model does not carry.
    private static final Map<MenuSection, String> SECTION_COLORS = Map.of(
            MenuSection.ADMIN, "#f59e0b",
            MenuSection.DEV, "#3b82f6",
            MenuSection.ACTIVE, "#10b981",
            MenuSection.AVAILABLE, "#ef4444");

    private final Actions actions;
    private final UnorderedList rootList = new UnorderedList();
    private final Span title = new Span();
    private final Button toggleBtn = new Button();
    private final Span toggleIcon = new Span();
    private boolean isOpen;

    public MenuT10(Actions actions) {
        this.actions = actions;
        getContent().addClassName("menuT10");

        Div header = new Div();
        header.addClassName("menuT10header");
        title.addClassName("menuT10title");
        OPEN_ICON.applyTo(toggleIcon);
        toggleIcon.setId("menuT10Icon");
        toggleBtn.addClassName("menuT10toggle");
        toggleBtn.setIcon(toggleIcon);
        toggleBtn.addClickListener(e -> toggleMenu());
        header.add(title, toggleBtn);

        Div body = new Div();
        body.addClassName("menuT10body");
        rootList.addClassName("menuT10root-list");
        body.add(rootList);

        getContent().add(header, body);
    }

    /**
     * Draws the menu again from the model — hidden when it has nothing to offer. Whether it is
     * open is kept.
     */
    public void render(AccountMenu menu) {
        setVisible(!menu.isEmpty());
        title.setText(menu.title());
        toggleBtn.getElement().setAttribute("aria-label", menu.toggleLabel());

        rootList.removeAll();
        for (AccountMenu.Group group : menu.groups()) {
            rootList.add(createGroup(group, menu.logoutLabel()));
        }
        if (menu.canLogoutAll()) {
            rootList.add(createFooter(menu.logoutAllLabel()));
        }
    }

    /**
     * Marks the menu as sitting inside the application's own layout rather than floating over the
     * page: the {@code is-embedded} class, for the stylesheet to style it, and the positioning
     * taken back into the page flow.
     */
    public void setEmbedded(boolean embedded) {
        getContent().setClassName("is-embedded", embedded);
        Style style = getContent().getStyle();
        for (String property : List.of("top", "right", "bottom", "left")) {
            if (embedded) {
                style.set(property, "auto");
            } else {
                style.remove(property);
            }
        }
        if (embedded) {
            style.set("position", "relative");
        } else {
            style.remove("position");
        }
    }

    private void toggleMenu() {
        isOpen = !isOpen;
        getContent().setClassName("is-open", isOpen);
        (isOpen ? CLOSE_ICON : OPEN_ICON).applyTo(toggleIcon);
    }

    private ListItem createGroup(AccountMenu.Group group, String logoutLabel) {
        ListItem item = new ListItem();
        item.addClassName("menuT10group");

        Span groupTitle = new Span();
        groupTitle.addClassName("menuT10group-title");
        Span dot = new Span();
        FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "circle").applyTo(dot);
        dot.getStyle().set("color", SECTION_COLORS.get(group.section())).set("font-size", "0.5rem");
        groupTitle.add(dot, new Span(" " + group.label()));

        UnorderedList entries = new UnorderedList();
        entries.addClassName("menuT10sub-list");
        group.entries().forEach(entry -> entries.add(createRow(entry, logoutLabel)));

        item.add(groupTitle, entries);
        return item;
    }

    private ListItem createRow(MenuEntry entry, String logoutLabel) {
        ListItem item = new ListItem();
        item.addClassName("menuT10sub-item");

        Div row = new Div();
        row.addClassName("menuT10item-row");

        NativeButton accountBtn = new NativeButton();
        accountBtn.addClassName("menuT10account-btn");
        Span userIcon = new Span();
        FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user").applyTo(userIcon);
        accountBtn.add(userIcon, new Span(entry.label()));
        if (entry.current()) {
            accountBtn.getElement().setAttribute("aria-current", "true");
        }
        accountBtn.addClickListener(e -> actions.open(entry));
        row.add(accountBtn);

        if (entry.canLogout()) {
            NativeButton logoutBtn = new NativeButton();
            logoutBtn.addClassName("menuT10quick-logout");
            logoutBtn.getElement().setAttribute("title", logoutLabel);
            Span powerIcon = new Span();
            FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "power-off").applyTo(powerIcon);
            logoutBtn.add(powerIcon);
            logoutBtn.addClickListener(e -> actions.logout(entry));
            row.add(logoutBtn);
        }

        item.add(row);
        return item;
    }

    private ListItem createFooter(String logoutAllLabel) {
        ListItem footer = new ListItem();
        footer.addClassName("menuT10footer");

        Button logoutAll = new Button(logoutAllLabel);
        logoutAll.addClassName("menuT10logout-total");
        Span logoutIcon = new Span();
        FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "right-from-bracket").applyTo(logoutIcon);
        logoutAll.setIcon(logoutIcon);
        logoutAll.addClickListener(e -> actions.logoutAll());

        footer.add(logoutAll);
        return footer;
    }
}
