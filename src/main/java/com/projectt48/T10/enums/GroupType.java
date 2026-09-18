package com.projectt48.T10.enums;

/**
 * The sections of the account menu. Each carries the translation key of its title rather than the
 * title itself: the menu speaks the visitor's language like every other T10 screen.
 */
public enum GroupType {
    ACTIFS("T10MenuGroupActive"),
    DISPO("T10MenuGroupAvailable"),
    ADMIN("T10MenuGroupAdmin"),
    DEV("T10MenuGroupDev");

    private final String labelKey;

    GroupType(String labelKey) {
        this.labelKey = labelKey;
    }

    public String getLabelKey() {
        return labelKey;
    }
}
