package com.projectt48.T10.functions;

import com.projectt48.T10.enums.Length;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Tag("credentials")
class RandomTextTest {

    @Test
    @DisplayName("Every generator honours the requested length")
    void generatorsHonourLength() {
        for (Length length : Length.values()) {
            assertEquals(length.getValue(), RandomText.generate(length).length(),
                    "generate(" + length + ")");
            assertEquals(length.getValue(), RandomText.generateNumeric(length).length(),
                    "generateNumeric(" + length + ")");
            assertEquals(length.getValue(), RandomText.generateHex(length).length(),
                    "generateHex(" + length + ")");
            assertEquals(length.getValue(), RandomText.generateSecureRescueKey(length).length(),
                    "generateSecureRescueKey(" + length + ")");
        }
    }

    @Test
    @DisplayName("Rescue keys exclude visually confusable characters")
    void rescueKeysAvoidConfusableCharacters() {
        // Rescue keys are read off a screen and retyped by hand, often under stress (account
        // recovery).
        String forbidden = "O0Il1";

        for (int i = 0; i < 200; i++) {
            String key = RandomText.generateSecureRescueKey(Length.idMedium);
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
            assertTrue(RandomText.generateNumeric(Length.idMedium).matches("\\d+"),
                    "generateNumeric ne doit produire que des chiffres");
            assertTrue(RandomText.generateHex(Length.idMedium).matches("[0-9a-f]+"),
                    "generateHex ne doit produire que de l'hexadécimal minuscule");
        }
    }

    @Test
    @DisplayName("Generated values do not repeat in practice")
    void generatedValuesAreDistinct() {
        // Not a randomness proof
        int samples = 500;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < samples; i++) {
            seen.add(RandomText.generateSecureRescueKey(Length.idMedium));
        }
        assertEquals(samples, seen.size(), "Les clés générées doivent toutes être distinctes");
    }

    @Test
    @DisplayName("generate() inserts separators without breaking the requested length")
    void generateKeepsLengthDespiteSeparators() {
        // generate() inserts a dash every 5 chars: the total length must still be exactly the
        // requested one, separators included
        String id = RandomText.generate(Length.idLong);
        assertEquals(Length.idLong.getValue(), id.length());
        assertTrue(id.contains("-"), "generate() doit insérer des séparateurs sur une longueur suffisante");
    }
}
