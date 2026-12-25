package com.projectt48.T10.enums;

import com.projectt48.T10.projectfiles.ProjectFiles;

/** The folders of an instance (T10Instance). */
public enum CommonDir implements ProjectFiles.Folder {

    i8nDir("I18N"),
    dbConf("DB"),
    configurationT10("configuration-file"),
    realmConfName("realmConfiguration"),
    adminAccountConf("configAccountAdmin"),
    dbTargetConf("dbTargetConfig"),
    dbRestorePending("dbRestorePending"),
    adminAuditLog("adminAudit");

    private final String value;

    CommonDir(String i) {
        this.value = i;
    }

    @Override
    public String getValue() {
        return value;
    }

}
