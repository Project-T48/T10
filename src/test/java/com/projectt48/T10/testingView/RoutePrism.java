package com.projectt48.T10.testingView;

import com.projectt48.T10.enums.Role;

import static com.projectt48.T10.enums.Role.ADMIN;
import static com.projectt48.T10.enums.Role.GUEST;

public enum RoutePrism {
    clients("prismClients", ADMIN);

    private final String value;
    private final Role role;

    RoutePrism(String value, Role role) {
        this.value = value;
        this.role = role;
    }

    public String getValue() {
        return value;
    }

    public Role getRole() {
        return role;
    }
}