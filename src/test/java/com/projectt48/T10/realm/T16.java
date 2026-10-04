package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;

/**
 * A host realm whose registration settings a test changes from the DevCenter's side — used by
 * AccountVerificationSettingTest alone: its settings are written to a file every test JVM shares,
 * and no other test may depend on them.
 */
public class T16 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }
}
