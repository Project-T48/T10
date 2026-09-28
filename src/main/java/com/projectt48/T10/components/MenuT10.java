package com.projectt48.T10.components;

import com.projectt48.T10.enums.GroupColor;
import com.projectt48.T10.enums.GroupType;
import com.projectt48.T10.records.MenuItem;
import com.projectt48.vaadinUi.interfaces.HasMenuT10Style;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.utils.T48Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.*;
import com.vaadin.flow.dom.Style;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The accounts menu: one group per account state, one row per account, and a footer logging every
 * realm out. Its look is vaadinUi's ({@code menuT10Rule.css}, loaded through HasMenuT10Style); the
 * {@code menuT10*} and {@code is-*} class names below are that stylesheet's structure, not styling
 * decided here.
 */
public class MenuT10 extends T48Composite<Div> implements HasMenuT10Style {

    private static final FontAwesomeIcon OPEN_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "bars");
    private static final FontAwesomeIcon CLOSE_ICON = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "xmark");

    private final Map<GroupType, GroupItem> groupMap = new HashMap<>();
    // Keyed by logical identity (group + name), not the MenuItem record itself: MenuItem holds
    // Runnables compared by reference, so rebuilt items with new lambdas (e.g.
    // RealmSwitcherMenu.buildMenu()) would never be found in a Map<MenuItem, ...>.
    private final Map<String, ItemEntry> itemComponentsMap = new HashMap<>();

    private record ItemEntry(MenuItem item, ListItem component) {
    }

    private final UnorderedList rootList;
    private final Span title;
    private final Button toggleBtn;
    private final Span toggleIcon;
    private boolean isOpen;
    private ListItem footerItem;
    private Button logoutTotalBtn;
    // Translation key -> text, supplied by whoever knows which realm and session to translate for
    // (see setTranslator).
    private Function<String, String> translator = key -> "";

    public MenuT10(Runnable disconnectAll) {
        getContent().addClassName("menuT10");

        // --- HEADER ---
        Div header = new Div();
        header.addClassName("menuT10header");

        title = new Span();
        title.addClassName("menuT10title");

        toggleIcon = new Span();
        OPEN_ICON.applyTo(toggleIcon);
        toggleIcon.setId("menuT10Icon");

        toggleBtn = new Button();
        toggleBtn.addClassName("menuT10toggle");
        toggleBtn.setIcon(toggleIcon);
        toggleBtn.addClickListener(e -> toggleMenu());

        header.add(title, toggleBtn);

        // --- BODY ---
        Div body = new Div();
        body.addClassName("menuT10body");

        rootList = new UnorderedList();
        rootList.addClassName("menuT10root-list");

        body.add(rootList);
        getContent().add(header, body);

        addFooter(disconnectAll);
    }

    /**
     * Sets how the menu's texts are translated and applies it to the header and footer at once;
     * groups and rows use it as they are added.
     */
    public void setTranslator(Function<String, String> translator) {
        this.translator = translator;
        title.setText(translator.apply("T10MenuTitle"));
        toggleBtn.getElement().setAttribute("aria-label", translator.apply("T10MenuToggle"));
        logoutTotalBtn.setText(translator.apply("T10MenuLogoutAll"));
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

    public void clear() {
        groupMap.clear();
        itemComponentsMap.clear();

        rootList.removeAll();
        if (footerItem != null) {
            rootList.add(footerItem);
            footerItem.setVisible(false);
        }
    }

    public void addItem(MenuItem item) {
        if (item == null) return;

        GroupItem group = groupMap.computeIfAbsent(
                item.groupName(),
                k -> createNewGroup(item.groupName(), item.groupColorHex())
        );

        ListItem accountItem = createAccountRow(item.username(),item.active(), item.mainAction(), item.subAction());

        itemComponentsMap.put(itemKey(item), new ItemEntry(item, accountItem));
        group.addAccount(accountItem);

        updateFooterVisibility();
    }

    /**
     * Logical identity of an item (group + username), independent of the record's Runnable
     * instances (see itemComponentsMap comment above).
     */
    private static String itemKey(MenuItem item) {
        return item.groupName().name() + "::" + item.username();
    }

    private void updateFooterVisibility() {
        if (footerItem == null) return;

        boolean hasActiveAccount = itemComponentsMap.values().stream()
                .map(ItemEntry::item)
                .anyMatch(item -> item.subAction() != null || item.groupName() == GroupType.ACTIFS);

        footerItem.setVisible(hasActiveAccount);
    }

    private GroupItem createNewGroup(GroupType groupName, GroupColor colorHex) {
        GroupItem group = new GroupItem(translator.apply(groupName.getLabelKey()), colorHex);

        int insertIndex = Math.max(0, rootList.getComponentCount() - 1);
        rootList.addComponentAtIndex(insertIndex, group);

        return group;
    }

    private void addFooter(Runnable disconnectAll) {
        footerItem = new ListItem();
        footerItem.setVisible(false);
        footerItem.addClassName("menuT10footer");

        logoutTotalBtn = new Button();
        logoutTotalBtn.addClassName("menuT10logout-total");

        Span logoutIcon = new Span();
        FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "right-from-bracket").applyTo(logoutIcon);

        logoutTotalBtn.setIcon(logoutIcon);
        logoutTotalBtn.addClickListener(e -> disconnectAll.run());

        footerItem.add(logoutTotalBtn);
        rootList.add(footerItem);
    }

    private void toggleMenu() {
        isOpen = !isOpen;
        getContent().setClassName("is-open", isOpen);
        (isOpen ? CLOSE_ICON : OPEN_ICON).applyTo(toggleIcon);
    }

    private ListItem createAccountRow(String username,boolean isActive, Runnable mainAction, Runnable subAction) {
        ListItem item = new ListItem();
        item.addClassName("menuT10sub-item");

        if (isActive) {
            item.addClassName("is-active");
        }

        Div row = new Div();
        row.addClassName("menuT10item-row");

        NativeButton accountBtn = new NativeButton();
        accountBtn.addClassName("menuT10account-btn");

        Span userIcon = new Span();
        FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user").applyTo(userIcon);

        accountBtn.add(userIcon, new Span(username));

        if (isActive) {
            Span activeBadge = new Span();
            // applyTo sets the whole class attribute: the stylesheet's class goes on after it.
            FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "check").applyTo(activeBadge);
            activeBadge.addClassName("menuT10active-badge");
            accountBtn.add(activeBadge);
        }

        if (mainAction != null) {
            accountBtn.addClickListener(e -> mainAction.run());
        }

        row.add(accountBtn);

        if (subAction != null) {
            NativeButton logoutBtn = new NativeButton();
            logoutBtn.addClassName("menuT10quick-logout");
            logoutBtn.getElement().setAttribute("title", translator.apply("T10MenuLogout"));

            Span powerIcon = new Span();
            FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "power-off").applyTo(powerIcon);

            logoutBtn.add(powerIcon);
            logoutBtn.addClickListener(e -> subAction.run());

            row.add(logoutBtn);
        }

        item.add(row);
        return item;
    }

    private static class GroupItem extends ListItem {
        private final UnorderedList subList = new UnorderedList();

        public GroupItem(String label, GroupColor colorHex) {
            addClassName("menuT10group");

            Span groupTitle = new Span();
            groupTitle.addClassName("menuT10group-title");

            Span dot = new Span();
            FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "circle").applyTo(dot);
            // The group's own colour, which only the data knows.
            dot.getStyle().set("color", colorHex.getHex()).set("font-size", "0.5rem");

            groupTitle.add(dot, new Span(" " + label));

            subList.addClassName("menuT10sub-list");
            add(groupTitle, subList);
        }

        public void addAccount(ListItem accountItem) {
            subList.add(accountItem);
            setVisible(true);
        }

    }
}
