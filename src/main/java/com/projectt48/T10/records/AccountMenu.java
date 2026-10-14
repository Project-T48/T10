package com.projectt48.T10.records;

import com.projectt48.T10.enums.MenuSection;

import java.util.List;

/**
 * What the account menu shows a visitor, in their language: sections in a fixed order, each with
 * its rows in realm registration order, and the texts around them.
 *
 * @param title the menu's title
 * @param toggleLabel what the button opening and closing the menu is called, for assistive technology
 * @param groups the sections that have at least one row; none when there is nothing to offer
 * @param logoutLabel what logging out of one realm is called
 * @param logoutAllLabel what logging out of every realm is called
 */
public record AccountMenu(String title, String toggleLabel, List<Group> groups, String logoutLabel,
                          String logoutAllLabel) {

    /** One section of the menu. */
    public record Group(MenuSection section, String label, List<MenuEntry> entries) {

        public Group {
            entries = List.copyOf(entries);
        }
    }

    public AccountMenu {
        groups = List.copyOf(groups);
    }

    /** What a page gets before T10 is ready, or when no realm has anything to offer. */
    public static AccountMenu empty() {
        return new AccountMenu("", "", List.of(), "", "");
    }

    public boolean isEmpty() {
        return groups.isEmpty();
    }

    /** Whether VaadinMenu#logoutAll (T10-vaadin) has anything to log out of: some realm is signed in. */
    public boolean canLogoutAll() {
        return groups.stream().anyMatch(group -> group.section() == MenuSection.ACTIVE);
    }
}
