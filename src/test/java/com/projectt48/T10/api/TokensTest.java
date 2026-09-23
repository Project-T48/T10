package com.projectt48.T10.api;

import com.projectt48.T10.records.ApiTokenCheck;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the token façade checks on top of ApiTokenService: the account behind a token, not only the
 * token itself.
 */
@Tag("credentials")
@Tag("slow")
class TokensTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    private static String register() {
        return Accounts.registerAccount(HOST_REALM, "tokens-" + UUID.randomUUID() + "@example.com",
                        "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
    }

    @Test
    @DisplayName("A blocked account's token is refused, and works again once the block is lifted")
    void blockedAccountTokenIsRefused() {
        String idUser = register();
        String token = Tokens.issue(HOST_REALM, idUser, "ci", null, null).token();
        assertTrue(Tokens.verify(token).isPresent());

        Admin.blockAccount(HOST_REALM, idUser, "tokens-test", MINUTE);
        try {
            // Found on the runtime walkthrough: sessions and logins honoured the block, tokens did
            // not.
            assertTrue(Tokens.verify(token).isEmpty(), "Un compte bloqué ne doit plus rien ouvrir avec ses jetons");
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }

        assertTrue(Tokens.verify(token).isPresent());
    }

    @Test
    @DisplayName("A blocked account is told so before the secret is looked at")
    void blockIsToldBeforeTheSecret() {
        String idUser = register();
        String token = Tokens.issue(HOST_REALM, idUser, "ci", null, null).token();
        String wrongSecret = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        assertEquals(ApiTokenCheck.Status.INVALID, Tokens.check(wrongSecret).status());

        Admin.blockAccount(HOST_REALM, idUser, "tokens-test", MINUTE);
        try {
            // Told only after a right secret, "blocked" confirmed the secret.
            ApiTokenCheck check = Tokens.check(wrongSecret);
            assertEquals(ApiTokenCheck.Status.BLOCKED, check.status(), "Bloqué, quel que soit le secret présenté");
            assertEquals(HOST_REALM, check.info().realmId());
            assertEquals(ApiTokenCheck.Status.BLOCKED, Tokens.check(token).status());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }

        assertEquals(ApiTokenCheck.Status.VALID, Tokens.check(token).status());
    }

    @Test
    @DisplayName("A revoked token names nothing, its account blocked or not")
    void revokedTokenOfBlockedAccountIsInvalid() {
        String idUser = register();
        String token = Tokens.issue(HOST_REALM, idUser, "ci", null, null).token();
        Tokens.revokeAll(HOST_REALM, idUser);

        Admin.blockAccount(HOST_REALM, idUser, "tokens-test", MINUTE);
        try {
            assertEquals(ApiTokenCheck.Status.INVALID, Tokens.check(token).status());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
    }
}
