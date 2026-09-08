package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.RealmConfigOverride;

import java.util.Optional;

/**
 * Persisted, admin-editable override of the non-captcha AppConfig values (appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm) — one local XML file per realmId, NOT a DB
 * table. Deliberately independent of AccountDbManager: these values are intrinsic to the realm
 * itself, not tied to a particular database instance — unlike OIDC provider registrations or
 * CAPTCHA site keys (both bound to an external service registered against a specific
 * domain/environment), losing them on a database target change would be a genuine, surprising
 * loss of the admin's own realm configuration, not just "the system falls back to unconfigured."
 * <p>
 * Read by AppContext#mergeRealmOverride at realm registration time — see
 * RealmConfigOverrideService, the only caller.
 */
public final class RealmConfigOverrideStore {

    private RealmConfigOverrideStore() {
        // utility class
    }

    public static void save(RealmConfigOverride override) {
        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, override.realmId(), override);
    }

    public static Optional<RealmConfigOverride> load(String realmId) {
        RealmConfigOverride override = (RealmConfigOverride) utilSave.readObjectFromModelXML(
                CommonDir.realmConfigConf, realmId, RealmConfigOverride.class);
        return Optional.ofNullable(override);
    }

    public static void remove(String realmId) {
        utilSave.deleteXML(CommonDir.realmConfigConf, realmId);
    }
}
