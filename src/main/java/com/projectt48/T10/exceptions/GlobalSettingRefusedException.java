package com.projectt48.T10.exceptions;

/**
 * A change to what belongs to the whole installation — the databases, the default realm — asked
 * from a realm other than the default realm (Realms#ownsGlobalSettings).
 */
public class GlobalSettingRefusedException extends IllegalStateException {

    private final String realmId;
    private final String defaultRealmId;

    public GlobalSettingRefusedException(String what, String realmId, String defaultRealmId) {
        super("[T10] " + what + " refused from realm [" + realmId + "]: it belongs to the whole installation, "
                + "changed only from the default realm [" + defaultRealmId + "].");
        this.realmId = realmId;
        this.defaultRealmId = defaultRealmId;
    }

    public String getRealmId() {
        return realmId;
    }

    public String getDefaultRealmId() {
        return defaultRealmId;
    }
}
