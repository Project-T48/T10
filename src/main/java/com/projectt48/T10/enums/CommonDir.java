package com.projectt48.T10.enums;

import java.util.HashMap;

public enum CommonDir {

    i8nDir("I18N"),
    dbConf("DB"),
    configurationT10("configuration-file"),
    dataBaseConfName("dbConfiguration"),
    realmConfName("realmConfiguration"),
    adminAccountConf("configAccountAdmin"),
    dbTargetConf("dbTargetConfig"),
    realmConfigConf("realmConfig"),
    adminAuditLog("adminAudit");
    private static final HashMap<String, CommonDir> map = new HashMap<>();

    static {
        for (CommonDir length : CommonDir.values()) {
            map.put(length.value, length);
        }
    }

    private final String value;

    CommonDir(String i) {
        this.value = i;
    }

    /**
     * @throws IllegalArgumentException if no {@link CommonDir} matches the value
     */
    public static CommonDir fromValue(String value) {
        CommonDir result = map.get(value);
        if (result == null) {
            throw new IllegalArgumentException("Valeur CommonDir inconnue : " + value);
        }
        return result;
    }

    public String getValue() {
        return value;
    }

}
