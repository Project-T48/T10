package com.projectt48.T10.Service;

import com.projectt48.T10.functions.RealmConfigOverrideStore;
import com.projectt48.T10.records.RealmConfigOverride;

import java.util.Optional;

/**
 * Persistent, admin-editable override registry for the non-captcha AppConfig values — see
 * AppContext#setRealmConfigOverride/setDefaultRealm, the actual admin-facing entry points (they
 * also refresh the live registered AppConfig, not just the stored file).
 */
public class RealmConfigOverrideService {

    public void setOverride(RealmConfigOverride override) {
        RealmConfigOverrideStore.save(override);
    }

    public void removeOverride(String realmId) {
        RealmConfigOverrideStore.remove(realmId);
    }

    public Optional<RealmConfigOverride> getOverride(String realmId) {
        return RealmConfigOverrideStore.load(realmId);
    }
}
