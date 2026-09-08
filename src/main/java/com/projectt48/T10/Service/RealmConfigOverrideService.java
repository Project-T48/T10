package com.projectt48.T10.Service;

import com.projectt48.T10.functions.RealmConfigOverrideStore;
import com.projectt48.T10.records.RealmConfigOverride;

import java.util.Optional;

/**
 * Persistent, admin-editable override registry for the non-captcha AppConfig values — see
 * AppContext#setRealmConfigOverride/setDefaultRealm, the actual admin-facing entry points (they
 * also refresh the live registered AppConfig, not just the stored file).
 * <p>
 * Backed by local XML files (RealmConfigOverrideStore), not a DB table — no AccountDbManager
 * dependency, deliberately: this data must survive the application being pointed at a different
 * database (see RealmConfigOverrideStore's javadoc for why).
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
