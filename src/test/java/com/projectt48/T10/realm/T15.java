package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;

/**
 * A host realm that validates every registration before it becomes an account — see
 * AppContextTestBase#registerVerifyingHostRealm.
 */
public class T15 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }
}
