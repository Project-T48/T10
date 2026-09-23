package com.projectt48.T10.enums;

import java.util.HashMap;

public enum Length {

    idShort(10),

    idMedium(15),

    idLong(30);

    private static final HashMap<Integer, Length> map = new HashMap<>();

    static {
        for (Length length : Length.values()) {
            map.put(length.value, length);
        }
    }

    private final int value;

    Length(int i) {
        this.value = i;
    }

    /**
     * Resolves by numeric value (distinct from {@link Enum#valueOf}, whose name this shadows —
     * don't confuse the two).
     *
     * @throws IllegalArgumentException if no {@link Length} constant matches
     */
    public static Length valueOf(int pageType) {
        Length result = map.get(pageType);
        if (result == null) {
            throw new IllegalArgumentException("Valeur Length inconnue : " + pageType);
        }
        return result;
    }

    public int getValue() {
        return value;
    }
}
