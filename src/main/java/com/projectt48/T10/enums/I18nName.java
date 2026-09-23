package com.projectt48.T10.enums;

public enum I18nName {
    account("account");

    private final String value;

    I18nName(String i) {
        this.value = i;
    }

    public String getValue() {
        return value;
    }
}

