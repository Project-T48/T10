package com.projectt48.T10.enums;

/** The sections of the account menu. */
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
