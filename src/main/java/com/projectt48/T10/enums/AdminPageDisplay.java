package com.projectt48.T10.enums;

import java.util.HashMap;

public enum AdminPageDisplay {
    dashboard("T10TitleAdminDashboardMain"),
    realmConf("T10TitleAdminDashboardRealm"),
    userManagement("T10TitleAdminDashboardUser"),
    dbConf("T10TitleAdminDashboardDataBaseGlobal"),
    dbTransfer("T10TitleAdminDashboardDatabaseTransfert"),
    captchaConf("T10TitleAdminDashboardCaptcha"),
    oidcConf("T10TitleAdminDashboardOidc"),
    securityMonitor("T10TitleAdminDashboardSecurity"),
    auditLog("T10TitleAdminDashboardLog"),
    docT10("T10TitleAdminDashboardDocumentation");

    private static final HashMap<String, AdminPageDisplay> map = new HashMap<>();

    static {
        for (AdminPageDisplay length : AdminPageDisplay.values()) {
            map.put(length.value, length);
        }
    }

    private final String value;

    AdminPageDisplay(String i) {
        this.value = i;
    }

    public static AdminPageDisplay fromValue(String value) {
        AdminPageDisplay result = map.get(value);
        if (result == null) {
            throw new IllegalArgumentException("Valeur CommonDir inconnue : " + value);
        }
        return result;
    }

    public String getValue() {
        return value;
    }
    }
