package com.projectt48.T10.records;

import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.interfaces.AuthResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** A record logged by an application never writes the secret it holds. */
@Tag("secrets")
class MaskedSecretsTest {

    @Test
    @DisplayName("No record holding a secret writes it")
    void noSecretIsWritten() {
        String secret = "do-not-write-me";
        List<Object> holders = List.of(
                new CaptchaConfig("r", CaptchaProvider.TURNSTILE, "site", secret),
                new CaptchaSettings(CaptchaProvider.TURNSTILE, "site", secret),
                new OidcProviderConfig("p", "P", "client", secret, "a", "t", "j", "i", List.of("openid"), null, true),
                new BootstrapAdminInfo("u", "r", "a@example.com", secret),
                new DbCredentials(secret, secret),
                new ApiTokenIssued(secret, null),
                new PendingOrderBlob(List.of(secret)),
                new OidcSignIn("r", "p", "label", secret),
                new AuthResult.Success("u", secret),
                new AuthResult.ArrivalRequired("u", HandOffStep.PENDING_ORDERS, secret));

        holders.forEach(holder -> assertFalse(holder.toString().contains(secret), holder.getClass().getSimpleName()));
    }
}
