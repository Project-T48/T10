package com.projectt48.T10.functions;

import com.projectt48.T10.enums.Length;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdUtilTest {

    @Test
    @DisplayName("Every generator honours the requested length")
    void generatorsHonourLength() {
        for (Length length : Length.values()) {
            assertEquals(length.getValue(), IdUtil.generate(length).length(),
                    "generate(" + length + ")");
            assertEquals(length.getValue(), IdUtil.generateNumeric(length).length(),
                    "generateNumeric(" + length + ")");
            assertEquals(length.getValue(), IdUtil.generateHex(length).length(),
                    "generateHex(" + length + ")");
            assertEquals(length.getValue(), IdUtil.generateSecureRescueKey(length).length(),
                    "generateSecureRescueKey(" + length + ")");
        }
    }

    @Test
    @DisplayName("Rescue keys exclude visually confusable characters")
    void rescueKeysAvoidConfusableCharacters() {
        // Rescue keys are read off a screen and retyped by hand, often under stress (account
        // recovery). O/0 and I/l/1 confusion would look like a wrong key to the user.
        String forbidden = "O0Il1";

        for (int i = 0; i < 200; i++) {
            String key = IdUtil.generateSecureRescueKey(Length.idMedium);
            for (char c : forbidden.toCharArray()) {
                assertFalse(key.indexOf(c) >= 0,
                        "La clé de secours \"" + key + "\" contient le caractère ambigu '" + c + "'");
            }
        }
    }

    @Test
    @DisplayName("Numeric and hex generators stay within their alphabets")
    void generatorsStayWithinTheirAlphabet() {
        for (int i = 0; i < 100; i++) {
            assertTrue(IdUtil.generateNumeric(Length.idMedium).matches("\\d+"),
                    "generateNumeric ne doit produire que des chiffres");
            assertTrue(IdUtil.generateHex(Length.idMedium).matches("[0-9a-f]+"),
                    "generateHex ne doit produire que de l'hexadécimal minuscule");
        }
    }

    @Test
    @DisplayName("Generated values do not repeat in practice")
    void generatedValuesAreDistinct() {
        // Not a randomness proof — a smoke test that would catch a generator accidentally reduced
        // to a constant or seeded identically per call (e.g. a `new Random(0)` regression).
        int samples = 500;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < samples; i++) {
            seen.add(IdUtil.generateSecureRescueKey(Length.idMedium));
        }
        assertEquals(samples, seen.size(), "Les clés générées doivent toutes être distinctes");
    }

    @Test
    @DisplayName("generate() inserts separators without breaking the requested length")
    void generateKeepsLengthDespiteSeparators() {
        // generate() inserts a dash every 5 chars: the total length must still be exactly the
        // requested one, separators included — an off-by-one here would break every column sized
        // against Length (idShort=10 in VARCHAR(100), etc.).
        String id = IdUtil.generate(Length.idLong);
        assertEquals(Length.idLong.getValue(), id.length());
        assertTrue(id.contains("-"), "generate() doit insérer des séparateurs sur une longueur suffisante");
    }
}
