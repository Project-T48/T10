package com.projectt48.T10.Service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountVerifiedDbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.AccountRequestPurge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountCheckVerif;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.models.ParameterImport;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A realm that validates its registrations, and what a request holds while it waits.
 * <p>
 * Two promises are checked here rather than described: the document carries no password — only the
 * vault's reference to its hash — and the delay the host sets is a maximum, past which the request
 * is deleted and can no longer become an account.
 */
class AccountVerificationTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @BeforeAll
    static void verifyingRealm() {
        registerVerifyingHostRealm();
    }

    private static AccountVerifiedService service() {
        return AppContext.get().getUserVerifiedService();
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
        assertInstanceOf(AuthResult.InvalidCredentials.class,
                Auth.login(VERIFYING_REALM, email, PASSWORD, null, null, new FakeHttpSession()),
                "Tant que la demande attend, il n'y a pas de compte à ouvrir");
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

        String blob = new AccountVerifiedDbManager(dbManager)
                .findWithBlob(request.idRequest(), email)
                .map(AccountCheckVerif::blobAccount)
                .orElseThrow();

        assertTrue(SecretCipher.isSealed(blob), "Le document est scellé en base");
        assertFalse(blob.contains(PASSWORD));
        PendingAccount pending = ModelUnify.importData(
                ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build());
        assertNotNull(pending);
        assertFalse(SecretCipher.unseal(blob).contains(PASSWORD), "Le document ouvert ne contient pas le mot de passe");
        assertNotNull(pending.passwordIdHash());
        assertTrue(new HashVaultDataBase(dbManager).load(pending.passwordIdHash()).isPresent(),
                "Le haché est au coffre dès le dépôt de la demande");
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

        assertTrue(service().getRecordNoBlob(email, request.idRequest()).isEmpty(), "La ligne est supprimée");
        assertTrue(new HashVaultDataBase(dbManager).load(idHash).isEmpty(),
                "Le haché du mot de passe part avec la demande");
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

        assertFalse(second.alreadyFiled(), "La demande expirée ne bloque plus l'adresse");
        assertFalse(second.idRequest().equals(first.idRequest()));
    }

    private static String passwordIdHashOf(String idRequest, String email) {
        String blob = new AccountVerifiedDbManager(dbManager).findWithBlob(idRequest, email)
                .map(AccountCheckVerif::blobAccount)
                .orElseThrow();
        return ModelUnify.importData(ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build())
                .passwordIdHash();
    }

    /** Moves the request back in time past its realm's delay — the clock is not ours to move. */
    private static void backdateBeyondTheDelay(String idRequest, String email) {
        long keptFor = AppContext.get().getConfig(VERIFYING_REALM).getAccountRequestMaxKeep().getMillis();
        com.projectt48.T10.db.JdbcSupport.executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET createdAt = ? WHERE idRequest = ? AND email = ?",
                "Impossible de vieillir la demande de test",
                System.currentTimeMillis() - keptFor - 1000, idRequest, email);
    }
}
