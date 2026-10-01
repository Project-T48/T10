package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.records.PasswordPolicyOverride;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An administrator's additions to a realm's password rule, kept in the configuration database. Read
 * at every password checked: kept in memory, and refreshed when written here.
 */
public class PasswordPolicyOverrideService {

    private static final String SETTING = "passwordPolicy";

    private final RealmSettingDataBase settings;
    private final Map<String, Optional<PasswordPolicyOverride>> cache = new ConcurrentHashMap<>();

    public PasswordPolicyOverrideService(DbManager configuration) {
        this.settings = new RealmSettingDataBase(configuration);
    }

    public void save(PasswordPolicyOverride override) {
        settings.save(override.realmId(), SETTING, override);
        cache.put(override.realmId(), Optional.of(override));
    }

    public Optional<PasswordPolicyOverride> load(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return Optional.empty();
        }
        return cache.computeIfAbsent(realmId, id -> settings.load(id, SETTING, PasswordPolicyOverride.class));
    }

    public void remove(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return;
        }
        settings.remove(realmId, SETTING);
        cache.remove(realmId);
    }

    /** Forgets what was read: the configuration database was replaced (PendingRestore). */
    public void forgetCache() {
        cache.clear();
    }
}
