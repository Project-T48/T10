package com.projectt48.T10.functions;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The line shown to the owner of an address about the machine that registered with it.
 * <p>
 * Two things are being checked here, and the second matters more than it looks: that the families
 * are read the right way round — every browser's User-Agent claims to be several others — and that
 * the line contains no word in any language. It is written to the database once and read later by
 * somebody whose language nobody knew then, so a sentence in it would be stored in one language for
 * good.
 */
class BrowserContextTest {

    private static final String FIREFOX_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:128.0) Gecko/20100101 Firefox/128.0";
    private static final String EDGE_WINDOWS =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko)"
                    + " Chrome/124.0.0.0 Safari/537.36 Edg/124.0.0.0";
    private static final String SAFARI_IOS =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko)"
                    + " Version/17.5 Mobile/15E148 Safari/604.1";

    @Test
    @DisplayName("Browser, system and language, separated and nothing else")
    void theLineIsTheThreeFamilies() {
        assertEquals("Firefox · Windows · fr-FR",
                BrowserContext.describe(FIREFOX_WINDOWS, "fr-FR,fr;q=0.9,en;q=0.8"));
    }

    @Test
    @DisplayName("Nothing in the line is a word of any language")
    void theLineCarriesNoTranslatableWord() {
        String line = BrowserContext.describe(FIREFOX_WINDOWS, "de-DE,de;q=0.9");
        assertTrue(line.matches("[A-Za-z0-9 ·-]+"), "La ligne est stockée telle quelle : " + line);
        assertFalse(line.contains(" sur "), line);
        assertFalse(line.contains(" on "), line);
        assertFalse(line.contains(" auf "), line);
    }

    @Test
    @DisplayName("A User-Agent claiming to be several browsers gives the most specific one")
    void theMostSpecificFamilyWins() {
        // Edge says Chrome, which says Safari: read the other way round, everybody is Safari.
        assertEquals("Edge · Windows", BrowserContext.describe(EDGE_WINDOWS, null));
        assertEquals("Safari · iOS", BrowserContext.describe(SAFARI_IOS, null));
    }

    @Test
    @DisplayName("What is missing is left out, and nothing at all gives nothing")
    void missingPartsAreSimplyAbsent() {
        assertEquals("Windows", BrowserContext.describe("Mozilla/5.0 (Windows NT 10.0)", null));
        assertEquals("fr", BrowserContext.describe(null, "fr"));
        assertNull(BrowserContext.describe(null, null));
        assertNull(BrowserContext.describe("", ""));
    }

    @Test
    @DisplayName("An Accept-Language that is not a language tag is dropped, not shown")
    void aDeclaredHeaderIsNotTrustedToBeOne() {
        // Declared by the client, so it is whatever the client wants it to be.
        assertEquals("Firefox · Windows",
                BrowserContext.describe(FIREFOX_WINDOWS, "<script>alert(1)</script>"));
        assertEquals("Firefox · Windows", BrowserContext.describe(FIREFOX_WINDOWS, "fr_FR"));
    }

    @Test
    @DisplayName("A User-Agent of any length gives a line that fits its column")
    void theLineNeverOverflowsItsColumn() {
        // Nothing of the header ends up in the line: the families are named here, the language tag
        // is bounded, so a 10 000-character User-Agent gives the same short line as an honest one.
        String flood = "Mozilla/5.0 (Windows NT 10.0) Firefox/128.0 " + "X".repeat(10_000);
        String line = BrowserContext.describe(flood, "a".repeat(8) + "-" + "b".repeat(8));
        assertEquals("Firefox · Windows · aaaaaaaa-bbbbbbbb", line);
        assertTrue(line.length() <= 255, "La colonne fait 255 (voir la migration V15)");
    }
}
