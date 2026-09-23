package com.projectt48.T10.enums;

/** Application roles, scoped per realm (see com.projectt48.T10.service.RoleService). */
public enum Role {
    GUEST,
    USER,
    ADMIN,

    /** Whoever runs the installation, as opposed to whoever administers a realm inside it. */
    DEV
}
