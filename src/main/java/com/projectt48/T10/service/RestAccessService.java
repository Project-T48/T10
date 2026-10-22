package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Which realms REST clients may reach (RestSupport#restCapable), kept in the configuration database:
 * the realm's code brings the value once, T10's screen changes it afterwards — a restart never puts
 * the code's value back.
 */
public class RestAccessService {

    private static final String SETTING = "restOpen";

    private final RealmSettingDataBase settings;
    /** What was read or written, per realm: asked on every REST call. */
    private final Map<String, Boolean> open = new ConcurrentHashMap<>();

    public RestAccessService(DbManager configuration) {
        this.settings = new RealmSettingDataBase(configuration);
    }

    /**
     * The value this realm keeps: the stored one, or — never stored yet — the code's, stored now.
     *
     * @param declared what the realm's code says (false for a technical realm)
     */
    public boolean settle(String realmId, boolean declared) {
        boolean value = settings.load(realmId, SETTING, Boolean.class).orElseGet(() -> {
            settings.save(realmId, SETTING, declared);
            return declared;
        });
        open.put(realmId, value);
        return value;
    }

    /** The stored value, read without settling anything — empty when none is stored. */
    public Optional<Boolean> stored(String realmId) {
        return settings.load(realmId, SETTING, Boolean.class);
    }

    /** Whether REST clients may reach this realm — false for a realm never settled. */
    public boolean isOpen(String realmId) {
        return realmId != null && open.getOrDefault(realmId, false);
    }

    /** T10's screen: opens or closes this realm to REST clients. */
    public void set(String realmId, boolean value) {
        settings.save(realmId, SETTING, value);
        open.put(realmId, value);
    }

    /** Forgets the stored value: the realm's code brings it again at its next settle. */
    public void forget(String realmId) {
        settings.remove(realmId, SETTING);
        open.remove(realmId);
    }
}
