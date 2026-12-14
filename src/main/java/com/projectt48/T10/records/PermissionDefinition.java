package com.projectt48.T10.records;

import com.projectt48.T10.enums.PermissionScope;

import java.util.Objects;

/**
 * One permission: the translation key that names it on screen, and where it counts. A realm
 * declares its own (RolesSupport#permissions), always on the realm scope.
 *
 * @param labelKey its translation key, {@code <Project><Something>}, in the five languages
 */
public record PermissionDefinition(String labelKey, PermissionScope scope) {

    public PermissionDefinition {
        Objects.requireNonNull(labelKey, "labelKey");
        Objects.requireNonNull(scope, "scope");
    }

    /** A permission that counts on its realm — the only kind a realm declares. */
    public static PermissionDefinition realm(String labelKey) {
        return new PermissionDefinition(labelKey, PermissionScope.REALM);
    }
}
