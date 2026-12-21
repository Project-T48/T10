package com.projectt48.T10.interfaces;

import com.projectt48.T10.records.PermissionDefinition;
import com.projectt48.T10.records.RoleDefinition;

import java.util.Map;
import java.util.Set;

/**
 * The expert mode of the rights (docs/PLAN-PERMISSIONS.md): a realm class implementing this declares
 * its own permissions and its own roles, beside the roles T10 ships (Role). A realm that does not
 * implement it stays in the basic mode — T10's roles only, named by the Role enum.
 *
 * <ul>
 *   <li>every id is the realm's own, under its prefix ({@code hif.message.supprimer}), never {@code t10.};</li>
 *   <li>a role holds only the realm's own permissions, and includes only the realm's own roles or
 *       {@code t10.membre} — T10's rights are granted apart, by its shipped roles;</li>
 *   <li>anything else is refused at startup, with what to change.</li>
 * </ul>
 */
public interface RolesSupport {

    /** The realm's permissions, by id. */
    default Map<String, PermissionDefinition> permissions() {
        return Map.of();
    }

    /** The realm's roles, by id. */
    Map<String, RoleDefinition> roles();

    /**
     * The realm's roles the installation's account receives (AdminAccountBootstrap): without them,
     * no one holds the realm's own permissions, so no one may grant its roles (no escalation) and its
     * pages stay closed to all. At each start, a role here that no account of the realm holds is given
     * to the installation's account — once someone holds it, T10 leaves it alone. Each must be one of
     * {@link #roles()}.
     */
    default Set<String> initialRoles() {
        return Set.of();
    }
}
