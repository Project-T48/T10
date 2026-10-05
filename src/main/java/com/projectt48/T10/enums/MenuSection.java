package com.projectt48.T10.enums;

/** The sections of the account menu, in the order they are listed. */
public enum MenuSection {
    /** The administration panel, offered once, from the first realm the visitor administers. */
    ADMIN("T10MenuGroupAdmin"),
    /** The developer panel, offered once, from the first realm the visitor develops on. */
    DEV("T10MenuGroupDev"),
    /** The realms the visitor is signed in to: open them, or log out of them. */
    ACTIVE("T10MenuGroupActive"),
    /** The realms the visitor can sign in to. */
    AVAILABLE("T10MenuGroupAvailable");

    private final String labelKey;

    MenuSection(String labelKey) {
        this.labelKey = labelKey;
    }

    /** The key, in the account bundle, of the section's title. */
    public String getLabelKey() {
        return labelKey;
    }
}
