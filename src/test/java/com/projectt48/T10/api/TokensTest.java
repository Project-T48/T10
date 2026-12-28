package com.projectt48.T10.api;

import com.projectt48.T10.records.ApiTokenCheck;
import com.projectt48.T10.testing.AppContextTestBase;
import java.time.Duration;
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

    private static String register() {
        return Accounts.registerAccount(HOST_REALM, "tokens-" + UUID.randomUUID() + "@example.com",
                        "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
    }

    @Test
    @DisplayName("A blocked account's token is refused, and works again once the block is lifted")
    void blockedAccountTokenIsRefused() {
        String idUser = register();
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).token();
        assertTrue(Tokens.verify(token).isPresent());

        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "tokens-test", Duration.ofMinutes(1));
        try {
            // Found on the runtime walkthrough: sessions and logins honoured the block, tokens did
            // not.
            assertTrue(Tokens.verify(token).isEmpty(), "A blocked account must open nothing any more with its tokens");
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }

        assertTrue(Tokens.verify(token).isPresent());
    }

    @Test
    @DisplayName("A blocked account is told so only with the token's right secret")
    void blockIsToldOnlyWithTheSecret() {
        String idUser = register();
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).token();
        String wrongSecret = token.substring(0, token.length() - 1) + (token.endsWith("A") ? "B" : "A");
        assertEquals(ApiTokenCheck.Status.INVALID, Tokens.check(wrongSecret).status());

        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "tokens-test", Duration.ofMinutes(1));
        try {
            // Code review 0.0.155, the owner's choice: told before the secret, "blocked" named the
            // account behind a public id to whoever held it.
            assertEquals(ApiTokenCheck.Status.INVALID, Tokens.check(wrongSecret).status(),
                    "A wrong secret learns nothing, not even the block");
            ApiTokenCheck check = Tokens.check(token);
            assertEquals(ApiTokenCheck.Status.BLOCKED, check.status());
            assertEquals(HOST_REALM, check.info().realmId());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }

        assertEquals(ApiTokenCheck.Status.VALID, Tokens.check(token).status());
    }

    @Test
    @DisplayName("A revoked token names nothing, its account blocked or not")
    void revokedTokenOfBlockedAccountIsInvalid() {
        String idUser = register();
        String token = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).token();
        Tokens.revokeAllWithoutProof(HOST_REALM, idUser);

        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "tokens-test", Duration.ofMinutes(1));
        try {
            assertEquals(ApiTokenCheck.Status.INVALID, Tokens.check(token).status());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }
}
