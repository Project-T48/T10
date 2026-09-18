package com.projectt48.T10.Service;

import com.bastiaanjansen.otp.HMACAlgorithm;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.testing.AppContextTestBase;
import org.apache.commons.codec.binary.Base32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A TOTP code completes one login. It stays valid for its whole 30-second step, and the same code —
 * read over a shoulder, or captured on its way — used to complete a second login within that step.
 */
class OtpReplayTest extends AppContextTestBase {

    @Test
    @DisplayName("A TOTP code opens the second factor once, not twice within its 30 seconds")
    void codeIsAcceptedOnceInItsStep() throws InterruptedException {
        User users = AppContext.get().getUserService();
        String secret = users.generateNew2FaSecret();
        String idUser = users.registerNewAccount(HOST_REALM, "otp-rejeu-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), "MotDePasse2024!", secret, Role.USER);

        // Away from the end of a step, so the code and both checks fall in the same one.
        long intoStep = Instant.now().getEpochSecond() % 30;
        if (intoStep >= 27) {
            Thread.sleep((30 - intoStep + 1) * 1000L);
        }
        String code = new TOTPGenerator.Builder(new Base32().decode(secret))
                .withHOTPGenerator(builder -> {
                    builder.withPasswordLength(6);
                    builder.withAlgorithm(HMACAlgorithm.SHA1);
                })
                .withPeriod(Duration.ofSeconds(30))
                .build()
                .now();

        assertEquals(secret, users.verify2FaCode(HOST_REALM, idUser, code),
                "Le code doit ouvrir le second facteur une première fois");
        assertNull(users.verify2FaCode(HOST_REALM, idUser, code),
                "Le même code, rejoué dans sa période, doit être refusé");
    }
}
