package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.PasswordPolicyOverride;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Where an administrator's additions to a realm's password rule are kept: one local XML file per
 * realm, beside the realm configuration override and for the same reason (see
 * RealmConfigOverrideStore) — a password rule is intrinsic to the realm, not to whichever database
 * the application currently points at. Pointing at a fresh database must not quietly relax the rule
 * an administrator tightened.
 * <p>
 * <b>Read-through cache.</b> Unlike the realm configuration, which is read once at registration,
 * the password rule is consulted every time a form validates a keystroke. The file is therefore
 * read once per realm and kept, invalidated on write — the only writer being the admin screen, in
 * this JVM.
 */
public final class PasswordPolicyOverrideStore {

    /** Distinct from the realm configuration file, which is named by realmId alone. */
    private static final String FILE_PREFIX = "password-policy-";

    private static final Map<String, Optional<PasswordPolicyOverride>> CACHE = new ConcurrentHashMap<>();

    private PasswordPolicyOverrideStore() {
        // utility class
    }

    public static void save(PasswordPolicyOverride override) {
        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, fileName(override.realmId()), override);
        CACHE.put(override.realmId(), Optional.of(override));
    }

    public static Optional<PasswordPolicyOverride> load(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return Optional.empty();
        }
        return CACHE.computeIfAbsent(realmId, id -> Optional.ofNullable(
                (PasswordPolicyOverride) utilSave.readObjectFromModelXML(
                        CommonDir.realmConfigConf, fileName(id), PasswordPolicyOverride.class)));
    }

    public static void remove(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return;
        }
        utilSave.deleteXML(CommonDir.realmConfigConf, fileName(realmId));
        CACHE.remove(realmId);
    }

    private static String fileName(String realmId) {
        return FILE_PREFIX + realmId;
    }
}
