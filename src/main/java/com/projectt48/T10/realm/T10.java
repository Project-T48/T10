package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fallback / generic realm.
 */
public final class T10 implements FullRealmDefinition {

    @Override
    public List<Locale> getAvailableLocales() {
        List<Locale> local = new ArrayList<>();
        local.add(Locale.ENGLISH);
        local.add(Locale.FRENCH);
        local.add(Locale.GERMAN);
        local.add(Locale.ITALIAN);
        return local;
    }
}