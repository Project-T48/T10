package com.projectt48.T10.records;

import com.projectt48.T10.enums.MenuSection;
import jakarta.annotation.Nullable;

/**
 * One row of the account menu.
 *
 * @param section where it is listed, which also decides what opening it does (VaadinMenu#open, T10-vaadin)
 * @param realmId the realm it concerns — for a panel, the one the visitor reaches it through
 * @param label what to show: the application's name, or the panel's name
 * @param current whether it is the realm of the page the visitor is on; never true for a panel
 * @param icon what stands for the realm next to its name, null for none — and for a panel
 */
public record MenuEntry(MenuSection section, String realmId, String label, boolean current,
                        @Nullable RealmIcon icon) {

    /** A row without an icon. */
    public MenuEntry(MenuSection section, String realmId, String label, boolean current) {
        this(section, realmId, label, current, null);
    }

    /** Only a realm the visitor is signed in to can be logged out of. */
    public boolean canLogout() {
        return section == MenuSection.ACTIVE;
    }
}
