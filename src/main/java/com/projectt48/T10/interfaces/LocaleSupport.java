package com.projectt48.T10.interfaces;

import java.util.List;
import java.util.Locale;

public interface LocaleSupport {
    default List<Locale> getAvailableLocales() {
        return List.of(Locale.FRENCH, Locale.ENGLISH);
    }
    default Locale getDefaultLocale() {
        return Locale.FRENCH;
    }
}
