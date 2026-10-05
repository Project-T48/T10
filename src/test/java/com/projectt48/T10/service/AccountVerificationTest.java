package com.projectt48.T10.service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountVerifiedDataBase;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.AccountRequestPurge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.StoredAccountRequest;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.models.ParameterImport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A realm that validates its registrations, and what a request holds while it waits. */
@Tag("registration")
@Tag("slow")
class AccountVerificationTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @BeforeAll
    static void verifyingRealm() {
        registerVerifyingHostRealm();
    }

    private static AccountVerifiedService service() {
        return AppContext.get().getAccountVerifiedService();
    }

    private static String freshEmail() {
        return "validation-" + UUID.randomUUID() + "@example.com";
    }

    @Test
    @DisplayName("On a realm that validates, a registration creates no account and no login")
    void registrationWaitsForItsValidation() {
        String email = freshEmail();

        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();

        assertTrue(request.isPending());
        assertNull(request.idUser());
        // No session opened
        assertInstanceOf(AuthResult.AwaitingValidation.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()),
                "As long as the request waits, there is no account to open");
    }

    @Test
    @DisplayName("Validated, the request becomes the account it described")
    void validationCreatesTheAccount() {
        String email = freshEmail();
        String username = "u-" + UUID.randomUUID();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, username, PASSWORD).orElseThrow();

        String idUser = Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).orElseThrow();

        AuthResult.Success success = assertInstanceOf(AuthResult.Success.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()));
        assertEquals(idUser, success.idUser());
        assertEquals(username, Accounts.getUsername(VERIFYING_REALM, idUser));
        assertEquals(StatusAccountInVerify.verified,
                Accounts.getAccountRequest(email, request.idRequest()).orElseThrow().status());
    }

    @Test
    @DisplayName("A request becomes an account once")
    void validationHappensOnce() {
        String email = freshEmail();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()).orElseThrow();

        assertThrows(IllegalArgumentException.class,
                () -> Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()));
    }

    @Test
    @DisplayName("The waiting document holds no password, only the vault's reference to its hash")
    void theDocumentHoldsNoPassword() {
        String email = freshEmail();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();

        String blob = new AccountVerifiedDataBase(dbManager)
                .findWithBlob(request.idRequest(), email)
                .map(StoredAccountRequest::blobAccount)
                .orElseThrow();

        assertTrue(SecretCipher.isSealed(blob), "The document is sealed in the database");
        assertFalse(blob.contains(PASSWORD));
        PendingAccount pending = ModelUnify.importData(
                ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build());
        assertNotNull(pending);
        assertFalse(SecretCipher.unseal(blob).contains(PASSWORD), "The opened document does not contain the password");
        assertNotNull(pending.passwordIdHash());
        assertTrue(new HashVaultDataBase(vault).load(pending.passwordIdHash()).isPresent(),
                "The hash is in the vault as soon as the request is filed");
    }

    @Test
    @DisplayName("Past the delay its realm allows, the request is deleted with its vault entry")
    void therequestIsDeletedPastItsDelay() {
        String email = freshEmail();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        String idHash = passwordIdHashOf(request.idRequest(), email);
        backdateBeyondTheDelay(request.idRequest(), email);

        assertTrue(AccountRequestPurge.runOnce() >= 1);

        assertTrue(service().getRecordNoBlob(email, request.idRequest()).isEmpty(), "The row is deleted");
        assertTrue(new HashVaultDataBase(vault).load(idHash).isEmpty(),
                "The password's hash goes with the request");
    }

    @Test
    @DisplayName("A request past its delay is refused even before the sweep has run")
    void anExpiredRequestIsRefusedOnSight() {
        String email = freshEmail();
        AccountRequest request = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        backdateBeyondTheDelay(request.idRequest(), email);

        assertTrue(service().getRecordNoBlob(email, request.idRequest()).isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> Accounts.validateAccountRequest(VERIFYING_REALM, email, request.idRequest()));
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()));
    }

    @Test
    @DisplayName("Once the request is gone, the address registers again")
    void theAddressRegistersAgainOnceTheRequestIsGone() {
        String email = freshEmail();
        AccountRequest first = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();
        backdateBeyondTheDelay(first.idRequest(), email);

        AccountRequest second = Accounts.registerAccount(VERIFYING_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow();

        assertFalse(second.alreadyFiled(), "The expired request no longer blocks the address");
        assertFalse(second.idRequest().equals(first.idRequest()));
    }

    private static String passwordIdHashOf(String idRequest, String email) {
        String blob = new AccountVerifiedDataBase(dbManager).findWithBlob(idRequest, email)
                .map(StoredAccountRequest::blobAccount)
                .orElseThrow();
        return ModelUnify.importData(ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build())
                .passwordIdHash();
    }

    /** Moves the request back in time past its realm's delay — the clock is not ours to move. */
    private static void backdateBeyondTheDelay(String idRequest, String email) {
        long keptFor = AppContext.get().getConfig(VERIFYING_REALM).getAccountRequestMaxKeep().getMillis();
        com.projectt48.T10.db.JdbcSupport.executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET createdAt = ? WHERE idRequest = ? AND email = ?",
                "Unable to age the test request",
                System.currentTimeMillis() - keptFor - 1000, idRequest, email);
    }
}
