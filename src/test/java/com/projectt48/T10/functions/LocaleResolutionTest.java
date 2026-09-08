package com.projectt48.T10.functions;

import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.LocaleSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Locale resolution — the part that was quietly wrong.
 * <p>
 * Before the rework, bundles were named by country (account_fr_FR) while realms and browsers
 * routinely speak in languages (fr, de-AT). ResourceBundle's default lookup papered over the
 * mismatch by falling back to <b>the server's own JVM locale</b>, so a French-configured machine
 * answered German, Italian and Spanish visitors in French — and the same build on an
 * English-configured machine would have behaved differently, with nothing in the code to show it.
 * <p>
 * These tests pin the two properties that failure violated: resolution must depend only on what
 * is asked and what exists, and a language whose translation is complete must never disappear.
 */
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

        assertEquals(Locale.of(parts[1]), i18n.normalize(requested), pair);
    }

    @Test
    @DisplayName("normalize tolerates null and a locale with no language")
    void normalizeHandlesEdgeCases() {
        assertNull(i18n.normalize(null));
        assertNull(i18n.normalize(Locale.ROOT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"fr", "en", "de", "it"})
    @DisplayName("Every shipped language has its own bundle, not the no-suffix one")
    void everyShippedLanguageHasItsOwnBundle(String language) {
        Locale locale = Locale.of(language);
        ResourceBundle bundle = ResourceBundle.getBundle("account", locale,
                i18n.class.getClassLoader(), noJvmFallback());

        assertEquals(locale, bundle.getLocale(),
                "account_" + language + ".properties doit être servi tel quel");
    }

    @Test
    @DisplayName("Each shipped language renders its own words, not another's")
    void shippedLanguagesRenderDistinctText() {
        // The regression this catches is silent by nature: every label still renders, just in the
        // wrong language. Comparing the four against each other is what makes it visible.
        String fr = save("fr");
        String en = save("en");
        String de = save("de");
        String it = save("it");

        assertNotEquals(fr, en, "l'anglais ne doit pas retomber sur le français");
        assertNotEquals(fr, de, "l'allemand ne doit pas retomber sur le français");
        assertNotEquals(fr, it, "l'italien ne doit pas retomber sur le français");
        assertNotEquals(en, de);
        assertNotEquals(de, it);
    }

    @Test
    @DisplayName("An unshipped language falls through to the no-suffix bundle, never to the JVM's locale")
    void unshippedLanguageDoesNotFollowTheServerLocale() {
        // Spanish ships with no bundle. What matters is not WHICH text comes back but that the
        // lookup stopped at the no-suffix file instead of consulting Locale.getDefault() — which
        // is what made the answer depend on how the server happened to be configured.
        ResourceBundle bundle = ResourceBundle.getBundle("account", Locale.of("es"),
                i18n.class.getClassLoader(), noJvmFallback());

        assertEquals(Locale.ROOT, bundle.getLocale(),
                "Une langue absente doit tomber sur le bundle sans suffixe, pas sur celui de la JVM");
    }

    @Test
    @DisplayName("The T10 realm declares exactly the languages it ships")
    void realmDeclaresWhatItShips() {
        List<String> declared = new T10().getAvailableLocales().stream()
                .map(i18n::normalize)
                .map(Locale::getLanguage)
                .sorted()
                .toList();

        assertEquals(SHIPPED.stream().sorted().toList(), declared,
                "Italien perdu, ou langue déclarée sans traduction");
    }

    @Test
    @DisplayName("The default LocaleSupport declares only languages that are actually shipped")
    void defaultLocaleSupportIsUsable() {
        LocaleSupport byDefault = new LocaleSupport() { };

        for (Locale declared : byDefault.getAvailableLocales()) {
            Locale language = i18n.normalize(declared);
            assertTrue(SHIPPED.contains(language.getLanguage()),
                    "Le défaut de LocaleSupport propose " + language + ", que T10 ne sait pas rendre");
        }
        assertTrue(SHIPPED.contains(i18n.normalize(byDefault.getDefaultLocale()).getLanguage()));
    }

    @Test
    @DisplayName("T10's own default locale carries no country")
    void defaultLocaleIsLanguageOnly() {
        // A country-bearing default would silently fail every equals() against the normalized
        // locales this class produces everywhere else — the original defect in miniature.
        assertEquals(i18n.DEFAULT_LOCALE, i18n.normalize(i18n.DEFAULT_LOCALE));
        assertTrue(i18n.DEFAULT_LOCALE.getCountry().isEmpty());
        assertTrue(SHIPPED.contains(i18n.DEFAULT_LOCALE.getLanguage()),
                "Le repli ultime doit être une langue que T10 embarque");
    }

    private static String save(String language) {
        return ResourceBundle.getBundle("account", Locale.of(language),
                i18n.class.getClassLoader(), noJvmFallback()).getString("T10ButtonSave");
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
