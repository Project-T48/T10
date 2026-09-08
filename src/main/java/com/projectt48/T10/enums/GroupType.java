package com.projectt48.T10.enums;

public enum GroupType {
    ACTIFS("Actifs"),
    DISPO("Dispo"), ADMIN("Admin");

    private final String label;

    GroupType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}