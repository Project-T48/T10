package com.projectt48.T10.functions;

import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.LocaleSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Locale resolution — the part that was quietly wrong. */
@Tag("platform")
class LocaleResolutionTest {

    /** The four languages T10 ships. */
    private static final List<String> SHIPPED = List.of("fr", "en", "de", "it");

    @ParameterizedTest
    @ValueSource(strings = {
            "fr=fr", "fr-FR=fr", "fr-CA=fr",
            "en=en", "en-US=en", "en-GB=en",
            "de=de", "de-DE=de", "de-AT=de",
            "it=it", "it-IT=it", "it-CH=it"
    })
    @DisplayName("A country variant resolves to its language's bundle")
    void countryVariantsResolveToTheirLanguage(String pair) {
        String[] parts = pair.split("=");
        Locale requested = Locale.forLanguageTag(parts[0]);

        assertEquals(Locale.of(parts[1]), I18n.normalize(requested), pair);
    }

    @Test
    @DisplayName("normalize tolerates null and a locale with no language")
    void normalizeHandlesEdgeCases() {
        assertNull(I18n.normalize(null));
        assertNull(I18n.normalize(Locale.ROOT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"fr", "en", "de", "it"})
    @DisplayName("Every shipped language has its own bundle, not the no-suffix one")
    void everyShippedLanguageHasItsOwnBundle(String language) {
        Locale locale = Locale.of(language);
        ResourceBundle bundle = ResourceBundle.getBundle("account", locale,
                I18n.class.getClassLoader(), noJvmFallback());

        assertEquals(locale, bundle.getLocale(),
                "account_" + language + ".properties must be served as is");
    }

    @Test
    @DisplayName("Each shipped language renders its own words, not another's")
    void shippedLanguagesRenderDistinctText() {
        // The regression this catches is silent by nature: every label still renders, just in the
        // wrong language.
        String fr = save("fr");
        String en = save("en");
        String de = save("de");
        String it = save("it");

        assertNotEquals(fr, en, "English must not fall back on French");
        assertNotEquals(fr, de, "German must not fall back on French");
        assertNotEquals(fr, it, "Italian must not fall back on French");
        assertNotEquals(en, de);
        assertNotEquals(de, it);
    }

    @Test
    @DisplayName("An unshipped language falls through to the no-suffix bundle, never to the JVM's locale")
    void unshippedLanguageDoesNotFollowTheServerLocale() {
        // Spanish ships with no bundle.
        ResourceBundle bundle = ResourceBundle.getBundle("account", Locale.of("es"),
                I18n.class.getClassLoader(), noJvmFallback());

        assertEquals(Locale.ROOT, bundle.getLocale(),
                "An absent language must fall back on the bundle without a suffix, not on the JVM's");
    }

    @Test
    @DisplayName("The T10 realm declares exactly the languages it ships")
    void realmDeclaresWhatItShips() {
        List<String> declared = new T10().getAvailableLocales().stream()
                .map(I18n::normalize)
                .map(Locale::getLanguage)
                .sorted()
                .toList();

        assertEquals(SHIPPED.stream().sorted().toList(), declared,
                "Italian lost, or language declared without a translation");
    }

    @Test
    @DisplayName("The default LocaleSupport declares only languages that are actually shipped")
    void defaultLocaleSupportIsUsable() {
        LocaleSupport byDefault = new LocaleSupport() { };

        for (Locale declared : byDefault.getAvailableLocales()) {
            Locale language = I18n.normalize(declared);
            assertTrue(SHIPPED.contains(language.getLanguage()),
                    "The default of LocaleSupport proposes " + language + ", which T10 cannot render");
        }
        assertTrue(SHIPPED.contains(I18n.normalize(byDefault.getDefaultLocale()).getLanguage()));
    }

    @Test
    @DisplayName("T10's own default locale carries no country")
    void defaultLocaleIsLanguageOnly() {
        // A country-bearing default would silently fail every equals() against the normalized
        // locales this class produces everywhere else
        assertEquals(I18n.DEFAULT_LOCALE, I18n.normalize(I18n.DEFAULT_LOCALE));
        assertTrue(I18n.DEFAULT_LOCALE.getCountry().isEmpty());
        assertTrue(SHIPPED.contains(I18n.DEFAULT_LOCALE.getLanguage()),
                "The ultimate fallback must be a language that T10 ships");
    }

    private static String save(String language) {
        return ResourceBundle.getBundle("account", Locale.of(language),
                I18n.class.getClassLoader(), noJvmFallback()).getString("T10ButtonSave");
    }

    /** Mirrors i18n's own Control: no consultation of Locale.getDefault(). */
    private static ResourceBundle.Control noJvmFallback() {
        return new ResourceBundle.Control() {
            @Override
            public Locale getFallbackLocale(String baseName, Locale locale) {
                return null;
            }
        };
    }
}
