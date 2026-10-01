package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.records.RealmConfigOverride;

import java.util.Optional;

/**
 * Persistent, admin-editable override registry for the non-captcha AppConfig values, kept in the
 * configuration database — see AppContext#setRealmConfigOverride/setDefaultRealm, the actual
 * admin-facing entry points (they also refresh the live registered AppConfig, not just the stored
 * value).
 */
public class RealmConfigOverrideService {

    private static final String SETTING = "realmConfig";

    private final RealmSettingDataBase settings;

    public RealmConfigOverrideService(DbManager configuration) {
        this.settings = new RealmSettingDataBase(configuration);
    }

    public void setOverride(RealmConfigOverride override) {
        settings.save(override.realmId(), SETTING, override);
    }

    public void removeOverride(String realmId) {
        settings.remove(realmId, SETTING);
    }

    public Optional<RealmConfigOverride> getOverride(String realmId) {
        return settings.load(realmId, SETTING, RealmConfigOverride.class);
    }
}
