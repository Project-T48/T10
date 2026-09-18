package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;

/**
 * A second host realm, for the tests where one session is logged into two realms, or one identity
 * linked to both — see AppContextTestBase#registerSecondHostRealm.
 */
public class T14 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }
}
