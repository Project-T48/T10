package com.projectt48.T10.realm;

import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;

/**
 * A host realm declaring what it starts with on its class (RealmSettingsSupport) — for ConfigIdTest,
 * where each start of T10 applies its configId, or not.
 */
public class T20 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE);
    }

    @Override
    public String appName() {
        return "Vingt";
    }

    @Override
    public boolean darkTheme() {
        return true;
    }

    @Override
    public boolean selfRegistrationAllowed() {
        return false;
    }

    @Override
    public SessionTimeout sessionTimeout() {
        return SessionTimeout.FIVE_MINUTES;
    }
}
