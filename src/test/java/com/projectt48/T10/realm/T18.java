package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;

/**
 * A host realm nobody registers in — for AdminAccountBootstrapTest, where a realm without users must
 * get no administrator while the databases are not established.
 */
public class T18 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE);
    }
}
