package com.projectt48.T10.enums;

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

    private final String value;

    CommonDir(String i) {
        this.value = i;
    }

    public String getValue() {
        return value;
    }

}
