package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;

import java.util.Optional;

/**
 * The address of the installation's auto-created administrator, for the realms whose code gives
 * none (RealmSettingsSupport#adminEmail), kept in the configuration database: derived once from the
 * default realm, then kept — a later default realm does not change it — until its holder replaces
 * it with a real one, once (AdminAccountBootstrap).
 */
public class BootstrapAdminService {

    /** Not a realm: what belongs to the whole installation. */
    private static final String INSTALLATION = "_installation";
    private static final String EMAIL = "bootstrapAdmin.email";

    private final RealmSettingDataBase settings;

    public BootstrapAdminService(DbManager configuration) {
        this.settings = new RealmSettingDataBase(configuration);
    }

    /** The address kept, if one was. */
    public Optional<String> email() {
        return settings.load(INSTALLATION, EMAIL, String.class);
    }

    /** Keeps this address: the first one derived, or the one its holder chose. */
    public void keep(String email) {
        settings.save(INSTALLATION, EMAIL, email);
    }
}
