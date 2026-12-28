package com.projectt48.T10.internal;

import com.projectt48.T10.enums.Role;
import java.util.Arrays;
import java.util.List;
import java.util.function.Predicate;

import com.projectt48.T10.security.T10Permissions;

/**
 * The screens of the administration area: which of the two panels each belongs to (Role.ADMIN, the
 * realm's administration, opened to a moderator too; Role.DEV, the installation's), and the
 * permission it asks (docs/PLAN-PERMISSIONS.md).
 */
public enum AdminPageDisplay {
    dashboard("T10TitleAdminDashboardMain", Role.ADMIN, T10Permissions.MONITORING),
    realmConf("T10TitleAdminDashboardRealm", Role.DEV, T10Permissions.INSTALLATION_REALMS),
    /** Outgoing mail, for the whole installation: servers, the realms that carry them, words. */
    mail("T10TitleAdminDashboardMail", Role.DEV, T10Permissions.INSTALLATION_REALMS),
    userManagement("T10TitleAdminDashboardUser", Role.ADMIN, T10Permissions.ACCOUNTS_MANAGE),
    /**
     * The registrations filed on the realm: those waiting for a decision, and the refusals to lift.
     */
    accountRequests("T10TitleAdminDashboardAccountRequests", Role.ADMIN, T10Permissions.REQUESTS_VALIDATE),
    /** The structure in force, read only: where each database is, and what says so. */
    dbSystem("T10TitleAdminDashboardDataBaseSystem", Role.DEV, T10Permissions.INSTALLATION_DATABASES),
    /** A new structure: the three databases, then the archive and the move, in one action. */
    dbStructure("T10TitleAdminDashboardDataBaseStructure", Role.DEV, T10Permissions.INSTALLATION_STRUCTURE),
    captchaConf("T10TitleAdminDashboardCaptcha", Role.ADMIN, T10Permissions.REALM_SECURITY),
    oidcConf("T10TitleAdminDashboardOidc", Role.ADMIN, T10Permissions.REALM_SECURITY),
    securityMonitor("T10TitleAdminDashboardSecurity", Role.ADMIN, T10Permissions.MONITORING),
    auditLog("T10TitleAdminDashboardLog", Role.ADMIN, T10Permissions.LOG_READ),
    /**
     * Administration side even though the realm's own declaration is not: this screen can only
     * TIGHTEN the rule its realm declares in code (see EffectivePasswordPolicy), so nothing it can
     * save exceeds what the developer allowed.
     */
    passwordPolicy("T10TitleAdminDashboardPasswordPolicy", Role.ADMIN, T10Permissions.REALM_SECURITY),
    docT10("T10TitleAdminDashboardDocumentation", Role.DEV, T10Permissions.INSTALLATION_DOC);

    private final String value;
    private final Role panel;
    private final String requiredPermission;

    AdminPageDisplay(String i, Role panel, String requiredPermission) {
        this.value = i;
        this.panel = panel;
        this.requiredPermission = requiredPermission;
    }

    /** The pages of one panel, in declaration order. */
    public static List<AdminPageDisplay> forRole(Role panel) {
        return Arrays.stream(values()).filter(page -> page.panel == panel).toList();
    }

    /** The pages of one panel whose permission {@code holds} answers, in declaration order. */
    public static List<AdminPageDisplay> forPanel(Role panel, Predicate<String> holds) {
        return Arrays.stream(values()).filter(page -> page.panel == panel && holds.test(page.requiredPermission)).toList();
    }

    /** The permission this page asks. */
    public String requiredPermission() {
        return requiredPermission;
    }

    public String getValue() {
        return value;
    }

}
