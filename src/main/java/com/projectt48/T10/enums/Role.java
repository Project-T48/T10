package com.projectt48.T10.enums;

import java.util.Collection;

/**
 * Application roles, scoped per realm (see com.projectt48.T10.service.RoleService).
 * <p>
 * Ordered: ADMIN includes USER, USER includes GUEST. DEV stands apart — running the installation is
 * not administering a realm — and includes only itself.
 */
public enum Role {
    GUEST,
    USER,
    ADMIN,

    /** Whoever runs the installation, as opposed to whoever administers a realm inside it. */
    DEV;

    /**
     * Whether holding this role is enough where {@code required} is asked. GUEST (or nothing) is
     * asked of everyone.
     */
    public boolean satisfies(Role required) {
        if (required == null || required == GUEST || required == this) {
            return true;
        }
        return this == ADMIN && required == USER;
    }

    /** Whether one of {@code held} is enough where {@code required} is asked. */
    public static boolean anySatisfies(Collection<Role> held, Role required) {
        if (required == null || required == GUEST) {
            return true;
        }
        return held != null && held.stream().anyMatch(role -> role != null && role.satisfies(required));
    }
}
