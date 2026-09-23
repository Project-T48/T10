package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.RealmConfigOverride;

import java.util.Optional;

/**
 * Persisted, admin-editable override of the non-captcha AppConfig values (appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm) — one local XML file per realmId, NOT a DB
 * table.
 */
public final class RealmConfigOverrideStore {

    private RealmConfigOverrideStore() {
        // utility class
    }

    public static void save(RealmConfigOverride override) {
        LocalFiles.writeObjectFormatXML(CommonDir.realmConfigConf, override.realmId(), override);
    }

    public static Optional<RealmConfigOverride> load(String realmId) {
        RealmConfigOverride override = (RealmConfigOverride) LocalFiles.readObjectFromModelXML(
                CommonDir.realmConfigConf, realmId, RealmConfigOverride.class);
        return Optional.ofNullable(override);
    }

    public static void remove(String realmId) {
        LocalFiles.deleteXML(CommonDir.realmConfigConf, realmId);
    }
}
