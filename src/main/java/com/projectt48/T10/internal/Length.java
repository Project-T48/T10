package com.projectt48.T10.internal;

public enum Length {

    idShort(10),

    idMedium(15),

    idLong(30);

    private final int value;

    Length(int i) {
        this.value = i;
    }

    public int getValue() {
        return value;
    }
}
