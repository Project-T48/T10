package com.projectt48.T10.enums;

public enum GroupColor {
    GREEN("#10b981"),
    ORANGE("#f59e0b"),
    BLUE("#3b82f6"),
    RED("#ef4444");

    private final String hex;

    GroupColor(String hex) {
        this.hex = hex;
    }

    public String getHex() {
        return hex;
    }
}