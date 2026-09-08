package com.projectt48.T10.enums;

/**
 * Application roles, scoped per realm (see com.projectt48.T10.Service.RoleService).
 * <p>
 * GUEST is never assigned or stored: it's the implicit value for a user with no role recorded
 * for this realm (or a visitor), mirroring RouteAccess.PUBLIC — just as a PUBLIC route needs no
 * authentication, a requiredRole() of GUEST needs no role beyond authentication.
 * <p>
 * Flat, non-hierarchical model: holding ADMIN does not imply USER. Each required role is
 * checked independently against the user's assigned roles for this realm (hence storage as a
 * list, since a user can hold multiple roles).
 */
public enum Role {
    GUEST,
    USER,
    ADMIN
}
