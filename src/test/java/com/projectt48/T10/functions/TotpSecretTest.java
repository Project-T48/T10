package com.projectt48.T10.functions;

import com.projectt48.T10.enums.OtpAlgorithm;
import org.apache.commons.codec.binary.Base32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Instant;
import java.util.OptionalLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A second factor's secret: how long it is, what computes its codes, and when a code is one of its own. */
@Tag("authentication")
class TotpSecretTest {

    /** The secrets of RFC 6238, appendix B, encoded as T10 stores them: twice. */
    private static TotpSecret ofRfc(OtpAlgorithm algorithm) {
        String ascii = "1234567890".repeat(7).substring(0, algorithm.getSecretBits() / 8);
        Base32 base32 = new Base32();
        return new TotpSecret(algorithm, base32.encodeAsString(base32.encode(ascii.getBytes())));
    }

    @Test
    @DisplayName("The codes are those of RFC 6238, in the three algorithms")
    void codesOfTheStandard() {
        assertEquals("287082", ofRfc(OtpAlgorithm.SHA1).generator().at(59));
        assertEquals("119246", ofRfc(OtpAlgorithm.SHA256).generator().at(59));
        assertEquals("693936", ofRfc(OtpAlgorithm.SHA512).generator().at(59));
    }

    @ParameterizedTest
    @EnumSource(OtpAlgorithm.class)
    @DisplayName("A new secret is as long as its algorithm asks, and comes back whole from its text")
    void newSecretsAreLongEnough(OtpAlgorithm algorithm) {
        TotpSecret secret = TotpSecret.generate(algorithm);
        Base32 base32 = new Base32();
        assertEquals(algorithm.getSecretBits() / 8, base32.decode(base32.decode(secret.encoded())).length);
        assertFalse(secret.isWeak());
        assertEquals(secret, TotpSecret.parse(secret.text()));
        assertFalse(secret.toString().contains(secret.encoded()), "Never in a log");
    }

    @Test
    @DisplayName("A secret stored before the choice existed is read in SHA-1; the two-byte ones are weak")
    void olderSecrets() {
        Base32 base32 = new Base32();
        String stored = base32.encodeAsString(base32.encode(new byte[]{12, 34}));
        assertEquals(OtpAlgorithm.SHA1, TotpSecret.parse(stored).algorithm());
        assertEquals(stored, TotpSecret.parse(stored).text(), "Stored as it was");
        assertTrue(TotpSecret.parse(stored).isWeak());
        assertThrows(IllegalArgumentException.class, () -> TotpSecret.parse("MD5:" + stored));
    }

    @Test
    @DisplayName("A code of the step before or after is accepted, as that step; one further away is not")
    void clocksALittleOff() {
        TotpSecret secret = TotpSecret.generate(OtpAlgorithm.SHA256);
        long step = 1_000_000;
        Instant now = Instant.ofEpochSecond(step * TotpSecret.PERIOD_SECONDS + 7);
        for (long offset = -1; offset <= 1; offset++) {
            String code = secret.generator().at((step + offset) * TotpSecret.PERIOD_SECONDS);
            assertEquals(OptionalLong.of(step + offset), secret.stepOf(code, now));
        }
        assertTrue(secret.stepOf(secret.generator().at((step - 3) * TotpSecret.PERIOD_SECONDS), now).isEmpty());
        assertTrue(secret.stepOf("", now).isEmpty());
    }
}
