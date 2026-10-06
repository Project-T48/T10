package com.projectt48.T10.enums;

import java.util.Arrays;
import java.util.List;

/** The screens of the administration area, and which of the two panels each belongs to. */
public enum AdminPageDisplay {
    dashboard("T10TitleAdminDashboardMain", Role.ADMIN),
    realmConf("T10TitleAdminDashboardRealm", Role.DEV),
    userManagement("T10TitleAdminDashboardUser", Role.ADMIN),
    /**
     * The registrations filed on the realm: those waiting for a decision, and the refusals to lift.
     */
    accountRequests("T10TitleAdminDashboardAccountRequests", Role.ADMIN),
    /** The structure in force, read only: where each database is, and what says so. */
    dbSystem("T10TitleAdminDashboardDataBaseSystem", Role.DEV),
    /** A new structure: the three databases, then the archive and the move, in one action. */
    dbStructure("T10TitleAdminDashboardDataBaseStructure", Role.DEV),
    captchaConf("T10TitleAdminDashboardCaptcha", Role.ADMIN),
    oidcConf("T10TitleAdminDashboardOidc", Role.ADMIN),
    securityMonitor("T10TitleAdminDashboardSecurity", Role.ADMIN),
    auditLog("T10TitleAdminDashboardLog", Role.ADMIN),
    /**
     * Administration side even though the realm's own declaration is not: this screen can only
     * TIGHTEN the rule its realm declares in code (see EffectivePasswordPolicy), so nothing it can
     * save exceeds what the developer allowed.
     */
    passwordPolicy("T10TitleAdminDashboardPasswordPolicy", Role.ADMIN),
    docT10("T10TitleAdminDashboardDocumentation", Role.DEV);

    private final String value;
    private final Role requiredRole;

    AdminPageDisplay(String i, Role requiredRole) {
        this.value = i;
        this.requiredRole = requiredRole;
    }

    /** The pages of one panel, in declaration order. */
    public static List<AdminPageDisplay> forRole(Role role) {
        return Arrays.stream(values()).filter(page -> page.requiredRole == role).toList();
    }

    public String getValue() {
        return value;
    }

}
