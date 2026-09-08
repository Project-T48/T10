package com.projectt48.T10.enums;

import java.util.HashMap;

public enum I18nName {
    account("account");
    private static final HashMap<String, I18nName> map = new HashMap<>();

    static {
        for (I18nName length : I18nName.values()) {
            map.put(length.value, length);
        }
    }

    private final String value;

    I18nName(String i) {
        this.value = i;
    }

    public static I18nName fromValue(String value) {
        I18nName result = map.get(value);
        if (result == null) {
            throw new IllegalArgumentException("Valeur I18nName inconnue : " + value);
        }
        return result;
    }

    public String getValue() {
        return value;
    }
}

