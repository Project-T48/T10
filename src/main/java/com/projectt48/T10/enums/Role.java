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
    ADMIN,

    /**
     * Whoever runs the installation, as opposed to whoever administers a realm inside it.
     * <p>
     * Separates the screens that touch the INSTALLATION — where the data lives (database target),
     * moving it wholesale (transfer), and the realm's own declaration — from those that touch a
     * realm's users and settings. Any ADMIN reaching the first group was a real gap: repointing the
     * database sat one tab away from renaming the application.
     * <p>
     * <b>What this is not.</b> It is not a stronger identity than ADMIN. A role is a row in a table,
     * granted to an account that logs in with the same kind of password as any other — whoever
     * phishes an administrator phishes a developer just as easily. It separates responsibilities
     * and accidents, not attackers. The boundary that does resist an attacker is elsewhere and
     * needs no role: the JVM flags (KillSwitch, {@code t10.testMode}, the bootstrap-admin switch)
     * require access to the machine, not to a browser.
     * <p>
     * <b>Only a DEV may grant DEV</b> (see Admin#updateRoles) — otherwise an administrator promotes
     * themselves in two clicks and the separation is decorative. The rule is enforced where a human
     * grants roles, not on {@code Roles.setRoles}: the host's own code is above the panel here as
     * everywhere else.
     * <p>
     * Flat like the others: holding DEV does not imply ADMIN. T10 grants both to the bootstrap
     * administrator, which is the account the person installing the application receives.
     */
    DEV
}
