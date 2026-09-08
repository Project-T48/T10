package com.projectt48.T10.realm;

import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Fallback / generic realm.
 */
public final class T10 implements FullRealmDefinition {
    /**
     * The four languages T10 ships, declared language-only to match the bundle names
     * (account_en, account_fr, account_de, account_it).
     * <p>
     * They used to be country locales — and Locale.ITALIAN is language-only while the others were
     * not, so Italian silently dropped out of the language picker even though its translation was
     * complete. i18n#normalize now makes the distinction harmless, but declaring the same form as
     * the files removes the trap rather than papering over it.
     */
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