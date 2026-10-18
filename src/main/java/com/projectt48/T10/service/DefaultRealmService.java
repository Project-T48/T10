package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;

import java.util.Optional;

/**
 * The default realm an administrator chose, kept in the configuration database: chosen for the next
 * start (pending), then in force from that start on (chosen). Never applied while T10 runs: the
 * default realm changes only at a start (AppContext#resolveDefaultRealm).
 */
public class DefaultRealmService {

    /** Not a realm: what belongs to the whole installation. */
    private static final String INSTALLATION = "_installation";
    private static final String PENDING = "defaultRealm.pending";
    private static final String CHOSEN = "defaultRealm.chosen";

    private final RealmSettingDataBase settings;

    public DefaultRealmService(DbManager configuration) {
        this.settings = new RealmSettingDataBase(configuration);
    }

    /** The realm chosen for the next start, if one is. */
    public Optional<String> pending() {
        return settings.load(INSTALLATION, PENDING, String.class);
    }

    public void choose(String realmId) {
        settings.save(INSTALLATION, PENDING, realmId);
    }

    public void cancel() {
        settings.remove(INSTALLATION, PENDING);
    }

    /**
     * At a start: the realm chosen for it becomes the one in force.
     *
     * @return the realm in force from this start, if an administrator chose one
     */
    public Optional<String> takePending() {
        Optional<String> pending = pending();
        pending.ifPresent(realmId -> {
            settings.save(INSTALLATION, CHOSEN, realmId);
            settings.remove(INSTALLATION, PENDING);
        });
        return pending.or(() -> settings.load(INSTALLATION, CHOSEN, String.class));
    }

    /** Forgets both: the realm the code declares is the default again. */
    public void forget() {
        settings.remove(INSTALLATION, PENDING);
        settings.remove(INSTALLATION, CHOSEN);
    }
}
