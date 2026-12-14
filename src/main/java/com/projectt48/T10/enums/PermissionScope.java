package com.projectt48.T10.enums;

/** Where a permission counts (docs/PLAN-PERMISSIONS.md). */
public enum PermissionScope {
    /** On the realm the account holds it on, and nowhere else. */
    REALM,
    /**
     * Over the whole installation — T10's own only, never in a role a realm declares, and counted
     * only for a session on the default realm.
     */
    INSTALLATION
}
