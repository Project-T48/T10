package com.projectt48.T10.functions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.PropertyResourceBundle;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * A translation file the host declares (AppConfig#getTranslationFiles) against the one embedded:
 * the declared one wins whole, and what that hides or lacks is said, never silent.
 */
class I18nDeclaredSourceTest {

    private static PropertyResourceBundle bundle(String text) throws IOException {
        return new PropertyResourceBundle(new StringReader(text));
    }

    @Test
    @DisplayName("The keys a declared file lacks are the embedded keys it hides")
    void keysLacking() throws IOException {
        var embedded = bundle("a=1\nb=2\nc=3\n");
        assertEquals(Set.of("b", "c"), I18n.keysLacking(bundle("a=x\n"), embedded));
        assertEquals(Set.of(), I18n.keysLacking(null, embedded));
        assertEquals(Set.of(), I18n.keysLacking(bundle("a=x\n"), null));
        assertEquals(Set.of(), I18n.keysLacking(embedded, embedded));
    }

    @Test
    @DisplayName("A declared file wins whole: its keys are read, the embedded keys it lacks are not")
    void declaredFileWinsWhole(@TempDir Path dir) throws IOException {
        Files.writeString(dir.resolve("account_fr.properties"), "T10DeclaredOnly=déclaré\n", StandardCharsets.UTF_8);
        String source = dir.toString().replace('\\', '/') + "/account";

        assertEquals("déclaré", I18n.getInstance().get(source, "T10DeclaredOnly", Locale.FRENCH));
        assertFalse(I18n.getInstance().hasKey(source, "T10ButtonSave", Locale.FRENCH),
                "Hidden by the declared file — and reported once in the log");
    }

    @Test
    @DisplayName("A declared file that does not exist: the embedded one is used, and nothing is created")
    void missingDeclaredFileFallsBack(@TempDir Path dir) {
        Path absent = dir.resolve("absent");
        String source = absent.toString().replace('\\', '/') + "/account";

        assertTrue(I18n.getInstance().hasKey(source, "T10ButtonSave", Locale.FRENCH), "The embedded file answers");
        assertFalse(Files.exists(absent), "Loading translations creates no folder");
    }
}
