package com.projectt48.T10.composant;

import com.projectt48.T10.enums.GroupColor;
import com.projectt48.T10.enums.GroupType;
import com.projectt48.T10.interfaces.HasMenuT10Styles;
import com.projectt48.T10.records.MenuItem;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MenuT10 extends Composite<Div> implements HasMenuT10Styles {

    private final Map<GroupType, GroupItem> groupMap = new HashMap<>();
    // Keyed by logical identity (group + name), not the MenuItem record itself: MenuItem
    // holds Runnables compared by reference, so rebuilt items with new lambdas (e.g.
    // RealmSwitcherMenu.buildMenu()) would never be found in a Map<MenuItem, ...>.
    private final Map<String, ItemEntry> itemComponentsMap = new HashMap<>();

    private record ItemEntry(MenuItem item, ListItem component) {
    }

    private final UnorderedList rootList;
    private final Span toggleIcon;
    private boolean isOpen;
    private ListItem footerItem;

    public MenuT10(Runnable disconnectAll) {
        getContent().addClassName("menuT10");

        // --- HEADER ---
        Div header = new Div();
        header.addClassName("menuT10header");

        Span title = new Span("Comptes");
        title.addClassName("menuT10title");

        toggleIcon = new Span();
        toggleIcon.addClassNames("fa-solid", "fa-bars");
        toggleIcon.setId("menuT10Icon");

        NativeButton toggleBtn = new Button();
        toggleBtn.addClassName("menuT10toggle");
        toggleBtn.getElement().setAttribute("aria-label", "Menu Toggle");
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

    public void removeItem(MenuItem item) {
        if (item == null) return;

        ItemEntry entry = itemComponentsMap.remove(itemKey(item));
        if (entry != null) {
            GroupItem group = groupMap.get(item.groupName());
            if (group != null) {
                group.removeAccount(entry.component());
            }
        }

        updateFooterVisibility();
    }

    /**
     * Logical identity of an item (group + username), independent of the record's Runnable
     * instances (see itemComponentsMap comment above).
     */
    private static String itemKey(MenuItem item) {
        return item.groupName().name() + "::" + item.username();
    }

    public void addItems(List<MenuItem> items) {
        if (items != null && !items.isEmpty()) {
            for (MenuItem item : items) {
                addItem(item);
            }
        }
    }

    private void updateFooterVisibility() {
        if (footerItem == null) return;

        boolean hasActiveAccount = itemComponentsMap.values().stream()
                .map(ItemEntry::item)
                .anyMatch(item -> item.subAction() != null || item.groupName() == GroupType.ACTIFS);

        footerItem.setVisible(hasActiveAccount);
    }

    private GroupItem createNewGroup(GroupType groupName, GroupColor colorHex) {
        GroupItem group = new GroupItem(groupName, colorHex);

        int insertIndex = Math.max(0, rootList.getComponentCount() - 1);
        rootList.addComponentAtIndex(insertIndex, group);

        return group;
    }

    private void addFooter(Runnable disconnectAll) {
        footerItem = new ListItem();
        footerItem.setVisible(false);
        footerItem.addClassName("menuT10footer");

        Button logoutTotalBtn = new Button();
        logoutTotalBtn.addClassName("menuT10logout-total");

        Span logoutIcon = new Span();
        logoutIcon.addClassNames("fa-solid", "fa-right-from-bracket");

        logoutTotalBtn.setIcon(logoutIcon);
        logoutTotalBtn.setText("Quitter tout");
        logoutTotalBtn.addClickListener(e -> disconnectAll.run());

        footerItem.add(logoutTotalBtn);
        rootList.add(footerItem);
    }

    private void toggleMenu() {
        isOpen = !isOpen;
        if (isOpen) {
            getContent().addClassName("is-open");
            toggleIcon.setClassName("fa-solid fa-xmark");
        } else {
            getContent().removeClassName("is-open");
            toggleIcon.setClassName("fa-solid fa-bars");
        }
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
        userIcon.addClassNames("fa-solid", "fa-user");

        accountBtn.add(userIcon, new Span(username));

        if (isActive) {
            Span activeBadge = new Span();
            activeBadge.addClassNames("fa-solid", "fa-check", "menuT10active-badge");
            accountBtn.add(activeBadge);
        }

        if (mainAction != null) {
            accountBtn.addClickListener(e -> mainAction.run());
        }

        row.add(accountBtn);

        if (subAction != null) {
            NativeButton logoutBtn = new NativeButton();
            logoutBtn.addClassName("menuT10quick-logout");
            logoutBtn.getElement().setAttribute("title", "Déconnexion");

            Span powerIcon = new Span();
            powerIcon.addClassNames("fa-solid", "fa-power-off");

            logoutBtn.add(powerIcon);
            logoutBtn.addClickListener(e -> subAction.run());

            row.add(logoutBtn);
        }

        item.add(row);
        return item;
    }

    private static class GroupItem extends ListItem {
        private final UnorderedList subList = new UnorderedList();

        public GroupItem(GroupType groupName, GroupColor colorHex) {
            addClassName("menuT10group");

            Span groupTitle = new Span();
            groupTitle.addClassName("menuT10group-title");

            Span dot = new Span();
            dot.addClassNames("fa-solid", "fa-circle");
            dot.getStyle().set("color", colorHex.getHex()).set("font-size", "0.5rem");

            groupTitle.add(dot, new Span(" " + groupName.getLabel()));

            subList.addClassName("menuT10sub-list");
            add(groupTitle, subList);
        }

        public void addAccount(ListItem accountItem) {
            subList.add(accountItem);
            setVisible(true);
        }

        public void removeAccount(ListItem accountItem) {
            subList.remove(accountItem);
            if (subList.getComponentCount() == 0) {
                setVisible(false);
            }
        }
    }
}