package com.projectt48.T10.enums;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;

/**
 * The screens of the administration area, and which of the two panels each belongs to.
 * <p>
 * The split follows blast radius, not convenience: {@link Role#DEV} covers what touches the
 * INSTALLATION — where the data lives, moving it wholesale, and how the realm itself is declared —
 * while {@link Role#ADMIN} covers what touches a realm's users and settings. Before it, repointing
 * the database sat one tab away from renaming the application, reachable by any administrator of
 * any realm.
 */
public enum AdminPageDisplay {
    dashboard("T10TitleAdminDashboardMain", Role.ADMIN),
    realmConf("T10TitleAdminDashboardRealm", Role.DEV),
    userManagement("T10TitleAdminDashboardUser", Role.ADMIN),
    dbConf("T10TitleAdminDashboardDataBaseGlobal", Role.DEV),
    dbTransfer("T10TitleAdminDashboardDatabaseTransfert", Role.DEV),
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

    private static final HashMap<String, AdminPageDisplay> map = new HashMap<>();

    static {
        for (AdminPageDisplay length : AdminPageDisplay.values()) {
            map.put(length.value, length);
        }
    }

    private final String value;
    private final Role requiredRole;

    AdminPageDisplay(String i, Role requiredRole) {
        this.value = i;
        this.requiredRole = requiredRole;
    }

    public static AdminPageDisplay fromValue(String value) {
        AdminPageDisplay result = map.get(value);
        if (result == null) {
            throw new IllegalArgumentException("Valeur CommonDir inconnue : " + value);
        }
        return result;
    }

    /** The pages of one panel, in declaration order. */
    public static List<AdminPageDisplay> forRole(Role role) {
        return Arrays.stream(values()).filter(page -> page.requiredRole == role).toList();
    }

    public String getValue() {
        return value;
    }

    /** Which panel this page belongs to — {@link Role#ADMIN} or {@link Role#DEV}. */
    public Role getRequiredRole() {
        return requiredRole;
    }
}
