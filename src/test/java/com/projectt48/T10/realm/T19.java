package com.projectt48.T10.realm;

import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.interfaces.FullRealmDefinition;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A host realm that declares REST, with a page for the passkey only — see RestAccessTest. */
public class T19 implements FullRealmDefinition {

    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE);
    }

    @Override
    public boolean restCapable() {
        return true;
    }

    @Override
    public Map<HandOffStep, String> handOffPages() {
        return Map.of(HandOffStep.PASSKEY, "/t10-code");
    }
}
