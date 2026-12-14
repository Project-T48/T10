package com.projectt48.T10.enums;

import com.projectt48.T10.security.T10Permissions;
import jakarta.annotation.Nullable;

import java.util.Collection;
import java.util.Optional;

/**
 * The roles T10 ships, by name — the vocabulary of the basic mode (docs/PLAN-PERMISSIONS.md). Each
 * names a shipped role ({@link #id()}); its rights are that role's permissions. GUEST is an account
 * holding no role.
 */
public enum Role {
    GUEST(null),
    /** A member of the realm. */
    USER(T10Permissions.ROLE_MEMBER),
    /** Decides on registrations and follows what happens, without managing accounts. */
    MODERATOR(T10Permissions.ROLE_MODERATOR),
    /** Administers the realm: everything a moderator does, plus accounts, roles and the realm's security. */
    ADMIN(T10Permissions.ROLE_ADMIN),
    /** Whoever runs the installation, as opposed to whoever administers a realm inside it. */
    DEV(T10Permissions.ROLE_OPERATOR);

    private final @Nullable String id;

    Role(@Nullable String id) {
        this.id = id;
    }

    /** The id of the shipped role this names — null for GUEST, which is no role. */
    public @Nullable String id() {
        return id;
    }

    /** The shipped role of this id, or of this former name (USER, ADMIN, DEV…). */
    public static Optional<Role> of(@Nullable String idOrName) {
        if (idOrName == null || idOrName.isBlank()) {
            return Optional.empty();
        }
        for (Role role : values()) {
            if (role != GUEST && (idOrName.equals(role.id) || idOrName.equals(role.name()))) {
                return Optional.of(role);
            }
        }
        return Optional.empty();
    }

    /** Whether holding this role is enough where {@code required} is asked: it gives all its permissions. */
    public boolean satisfies(@Nullable Role required) {
        if (required == null || required == GUEST || required == this) {
            return true;
        }
        if (this == GUEST) {
            return false;
        }
        return T10Permissions.permissionsOfShipped(id).containsAll(T10Permissions.permissionsOfShipped(required.id));
    }

    /** Whether {@code held}, together, is enough where {@code required} is asked. */
    public static boolean anySatisfies(Collection<Role> held, @Nullable Role required) {
        if (required == null || required == GUEST) {
            return true;
        }
        if (held == null) {
            return false;
        }
        java.util.Set<String> permissions = new java.util.HashSet<>();
        held.stream().filter(role -> role != null && role != GUEST)
                .forEach(role -> permissions.addAll(T10Permissions.permissionsOfShipped(role.id)));
        return permissions.containsAll(T10Permissions.permissionsOfShipped(required.id));
    }
}
