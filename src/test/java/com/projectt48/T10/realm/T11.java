package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fallback / generic realm.
 */
public final class T11 implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        List<Locale> local = new ArrayList<>();
        local.add(Locale.US);
        local.add(Locale.FRANCE);
        local.add(Locale.GERMANY);
        local.add(Locale.ITALIAN);
        return local;
    }
}