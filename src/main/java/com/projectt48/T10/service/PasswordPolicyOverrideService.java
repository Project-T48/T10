package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.records.PasswordEmergency;
import com.projectt48.T10.records.PasswordPolicyOverride;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** An administrator's additions to a realm's password rule, kept in the configuration database. */
public class PasswordPolicyOverrideService {

    private static final String SETTING = "passwordPolicy";
    // Not part of the rule: an action, which neither a reset of the rule nor a configId takes back.
    private static final String EMERGENCY = "passwordEmergency";

    private final RealmSettingDataBase settings;
    private final Map<String, Optional<PasswordPolicyOverride>> cache = new ConcurrentHashMap<>();
    private final Map<String, Optional<PasswordEmergency>> emergencies = new ConcurrentHashMap<>();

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

    /** Every password of this realm written before this moment has to go. */
    public void declareEmergency(String realmId, long at) {
        PasswordEmergency emergency = new PasswordEmergency(at);
        settings.save(realmId, EMERGENCY, emergency);
        emergencies.put(realmId, Optional.of(emergency));
    }

    /** When this realm last declared an emergency rotation, 0 when it never did. */
    public long emergencyAt(String realmId) {
        return emergencies.computeIfAbsent(realmId, id -> settings.load(id, EMERGENCY, PasswordEmergency.class))
                .map(PasswordEmergency::demandedAt)
                .orElse(0L);
    }

    /** Forgets what was read: the configuration database was replaced (PendingRestore). */
    public void forgetCache() {
        cache.clear();
        emergencies.clear();
    }
}
