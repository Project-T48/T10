package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.AccountCheckVerif;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Accounts {
    private Accounts() {
        // groupe statique, non instanciable
    }


    // ===== User account =====

    /**
     * FAMILY 1: "not logged in" is a frequent, legitimate case (public page, anonymous
     * visitor). Public view of the user authenticated on this realm for this session, empty
     * if not authenticated.
     */
    public static Optional<PublicUserInfo> getCurrentUser(String realmId, HttpSession session) {
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        if (idUser == null) {
            return Optional.empty();
        }
        return Optional.of(ApiSupport.buildPublicUserInfo(realmId, idUser));
    }


    public static boolean isPasswordValid(String realmId, String password) {
        return Password.isValid(realmId, password);
    }

    public static String getPasswordRequirements(String realmId, HttpSession session) {
        return Password.requirementsMessage(realmId, session);
    }


    public static String getPasswordRequirements(String realmId, VaadinSession session) {
        return Password.requirementsMessage(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static PasswordPolicySupport getPasswordPolicy(String realmId) {
        return Password.policyOf(realmId);
    }

    public static PasswordPolicySupport getDeclaredPasswordPolicy(String realmId) {
        return Password.declaredPolicyOf(realmId);
    }

    public static void setPasswordPolicyOverride(String realmId, int minLength, boolean requireUppercase,
                                                 boolean requireLowercase, boolean requireDigit,
                                                 enumLevel hashLevel) {
        PasswordPolicySupport declared = Password.declaredPolicyOf(realmId);
        if (minLength != PasswordPolicyOverride.MIN_LENGTH_UNSET && minLength < declared.passwordMinLength()) {
            throw new IllegalArgumentException("[T10] Longueur minimale " + minLength
                    + " inférieure à celle imposée par le realm [" + realmId + "] : "
                    + declared.passwordMinLength() + ".");
        }
        if (hashLevel != null && hashLevel.ordinal() < declared.passwordHashLevel().ordinal()) {
            throw new IllegalArgumentException("[T10] Niveau de hachage " + hashLevel
                    + " inférieur à celui imposé par le realm [" + realmId + "] : "
                    + declared.passwordHashLevel() + ".");
        }

        PasswordPolicyOverrideStore.save(new PasswordPolicyOverride(realmId, minLength,
                requireUppercase, requireLowercase, requireDigit,
                hashLevel != null ? hashLevel.name() : null));
    }

    public static void resetPasswordPolicyOverride(String realmId) {
        PasswordPolicyOverrideStore.remove(realmId);
    }


    public static Optional<PasswordPolicyOverride> getPasswordPolicyOverride(String realmId) {
        return PasswordPolicyOverrideStore.load(realmId).filter(override -> !override.isEmpty());
    }

    public static Optional<PublicUserInfo> getUserInfo(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(ApiSupport.buildPublicUserInfo(realmId, idUser));
    }

    public static Optional<AccountRequest> registerAccount(String realmId, String email, String username, String rawPassword) {
        return registerAccount(realmId, email, username, rawPassword, null);
    }

    /**
     * Files a registration on this realm — and creates the account right away when nothing has to be
     * validated first (see AccountVerifiedService, which decides between the two).
     * <p>
     * What comes back says which of the two happened: {@link AccountRequest#isCreated()} carries the
     * identity of an account that exists, {@link AccountRequest#isPending()} a request waiting for
     * somebody to validate it — the address is already known on another realm, so its owner is
     * asked, or the realm confirms every registration itself
     * ({@code AppConfig#withAccountVerification}).
     * <p>
     * An address registers <b>once</b> per realm: a second call answers with the request already
     * there ({@link AccountRequest#alreadyFiled()}), whether it is waiting or was refused, and files
     * nothing. It may register again once that request has been deleted — see
     * {@link com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount}.
     * <p>
     * Rescue keys belong to an account, so a caller generates them once one exists
     * ({@link RescueKeys#regenerateRescueKeys}) — on this call for an account created here, on the
     * validation for a request that waited.
     *
     * @return empty if the installation is switched off (KillSwitch) or the realm takes no sign-ups
     * @throws CaptchaRequiredException      this realm puts a captcha in front of its forms and this
     *                                       request has not solved it
     * @throws IllegalArgumentException      a username already taken on this realm, a password the
     *                                       realm refuses, or an address that already has an account
     *                                       there
     */
    public static Optional<AccountRequest> registerAccount(String realmId, String email, String username, String rawPassword, String verifiedTwoFactorSecret) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        try {
            AccountRequest request = AppContext.get().getUserVerifiedService()
                    .submit(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null);
            request.idUserIfCreated().ifPresent(idUser ->
                    ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser)));
            return Optional.of(request);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /**
     * The account of somebody arriving through an identity provider (see Oidc#handleOidcCallback).
     * <p>
     * Created on the spot, not filed as a request: the provider is what the realm trusts to say who
     * this is, and there would be nobody to validate a request. The address joins an identity it
     * already belongs to — what the provider asserted is that address.
     */
    static Optional<String> registerFederatedAccount(String realmId, String email, String username, String rawPassword) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        try {
            String idUser = AppContext.get().getUserService()
                    .registerNewAccount(realmId, email, username, rawPassword, null, null, true);
            ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }


    private static boolean refusedByKillSwitch(String realmId) {
        if (!KillSwitch.isEngaged()) {
            return false;
        }
        LogAPI.warn("Accounts", "[T10] Inscription refusée sur " + realmId
                + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY
                + ") — raison : " + KillSwitch.reason());
        return true;
    }

    /**
     * Turns a waiting request into the account it describes, and returns the identity that account
     * belongs to.
     * <p>
     * For the host's own code: T10 sends nothing and confirms nothing — the host confirms the
     * address its own way (a message it sends, a check of its own) and calls this with the request's
     * id. A screen that offers this to somebody must have established who they are first: an
     * administrator goes through {@link Admin#validateAccountRequest}, the owner of the address
     * through {@link #approveAccountRequest}.
     * <p>
     * The account exists when this returns, with the username and the password the registration was
     * filed with — so this is where its rescue keys are generated and handed over
     * ({@link RescueKeys#regenerateRescueKeys}).
     *
     * @return empty if the installation is switched off (KillSwitch)
     * @throws IllegalArgumentException no such request, one already handled, one past the delay its
     *                                  realm allows, a username taken while it waited, or a realm
     *                                  that stopped taking sign-ups
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        String idUser = AppContext.get().getUserVerifiedService().validate(idRequest, email);
        ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
        return Optional.of(idUser);
    }

    /**
     * Refuses a waiting request. It never becomes an account, and what it put in the vaults goes
     * with it; the row itself stays until its delay has passed, so whoever registered is told their
     * request was refused rather than finding no trace of it.
     */
    public static void rejectAccountRequest(String idRequest, String email) {
        AppContext.get().getUserVerifiedService().reject(idRequest, email);
    }

    /** One request as it stands, empty once its delay has passed (it no longer exists). */
    public static Optional<AccountRequest> getAccountRequest(String email, String idRequest) {
        return AppContext.get().getUserVerifiedService().getRecordNoBlob(email, idRequest)
                .map(Accounts::describe);
    }

    /** Every request still waiting on this realm, oldest first — for the host's own screens. */
    public static List<AccountRequest> listAccountRequests(String realmId) {
        return AppContext.get().getUserVerifiedService().getPendingForRealm(realmId).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * The requests waiting on the address of the account this session is logged into — the ones only
     * its owner can settle.
     * <p>
     * This is what replaced joining an identity by typing its address: somebody registering on
     * another realm with an address that is already yours files a request, and it appears here,
     * where you approve or refuse it.
     *
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static List<AccountRequest> myPendingAccountRequests(String realmId, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        return AppContext.get().getUserVerifiedService().getPendingForEmail(email).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * Approves a request filed on your address, from an account you hold: the account is created on
     * the realm the request names, for your identity.
     * <p>
     * The password of the account you are logged into is asked again — the proof that the person in
     * front of the screen is the owner of the address, not somebody sitting at a session left open.
     * Rescue keys belong to the new account: the caller shows them, as at any other creation.
     *
     * @throws IdentityProofRefusedException the password of the current account is wrong
     * @throws IllegalArgumentException      no such request on your address, or one already handled
     */
    public static Optional<String> approveAccountRequest(String realmId, String currentPassword, String idRequest,
                                                         HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        AccountCheckVerif request = requireOwnRequest(email, idRequest);
        if (!verifyPassword(realmId, email, currentPassword)) {
            LogAPI.warn("Accounts", "[T10] Validation de la demande " + idRequest + " refusée : mot de passe"
                    + " du compte connecté sur " + realmId + " incorrect.");
            throw new IdentityProofRefusedException();
        }
        if (refusedByKillSwitch(request.realmId())) {
            return Optional.empty();
        }
        String idUser = AppContext.get().getUserVerifiedService().validate(idRequest, email);
        LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] présente sur " + request.realmId()
                + " à la demande de son propriétaire, validée depuis " + realmId + ".");
        ApiSupport.fireUserRegistered(request.realmId(), ApiSupport.buildPublicUserInfo(request.realmId(), idUser));
        return Optional.of(idUser);
    }

    /**
     * Refuses a request filed on your address. No password: refusing creates nothing, and somebody
     * who could use a session left open to refuse it already holds the account.
     */
    public static void refuseAccountRequest(String realmId, String idRequest, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRequest(email, idRequest);
        AppContext.get().getUserVerifiedService().reject(idRequest, email);
    }

    /** The address of the account this session is logged into on this realm. */
    private static String requireOwnEmail(String realmId, HttpSession session) {
        SecurityContext context = ApiSupport.securityContext(realmId, session);
        String idUser = context.getUserId();
        if (!context.isAuthenticated() || idUser == null) {
            throw new IllegalArgumentException("[T10] Demande refusée : la session n'est pas connectée au realm "
                    + realmId + ".");
        }
        String email = AppContext.get().getUserService().email(idUser);
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("[T10] Demande refusée : compte sans adresse e-mail.");
        }
        return email;
    }

    /** The request, provided it was filed on this address — nobody settles somebody else's. */
    private static AccountCheckVerif requireOwnRequest(String email, String idRequest) {
        return AppContext.get().getUserVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(AccountCheckVerif::isPending)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] Aucune demande en attente sur cette adresse pour cet identifiant."));
    }

    private static AccountRequest describe(AccountCheckVerif request) {
        return new AccountRequest(request.idRequest(), request.realmId(), request.email(),
                request.statusRequest(), null, request.createdAt(),
                AppContext.get().getUserVerifiedService().expiryOf(request), true);
    }


    public static boolean existsByUsername(String realmId, String username) {
        return AppContext.get().getUserService().existsByUsername(realmId, username);
    }

    public static boolean isFirstRun(String realmId) {
        return AppContext.get().getUserService().isFirstRun(realmId);
    }

    public static void checkRegistrationAllowed(String realmId, String hostKey) {
        String guardKey = "register:" + realmId + ":" + (hostKey == null ? "" : hostKey.trim().toLowerCase());
        BruteForceGuard.assertNotBlocked(guardKey);
        BruteForceGuard.recordFailure(guardKey);
    }


    public static boolean updatePassword(String realmId, String idUser, String newPassword, String confirmPassword) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setPassword(newPassword);
        update.setConfirmPassword(confirmPassword);
        return AppContext.get().getUserService().updateConnectAccount(realmId, update);
    }

    public static boolean updateUsername(String realmId, String idUser, String newUsername) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setUsername(newUsername);
        return AppContext.get().getUserService().updateUsername(realmId, update);
    }

    public static String getUsername(String realmId, String idUser) {
        return AppContext.get().getUserService().username(realmId, idUser);
    }

    public static boolean verifyPassword(String realmId, String email, String rawPassword) {
        try {
            return AppContext.get().getUserService().authenticate(realmId, email, rawPassword).isPresent();
        } catch (RealmLoginDisabledException e) {
            return false;
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId, email, e.getRetryAfterSeconds());
            throw e;
        }
    }

    public static Optional<RecordIdUser> idUserForRescue(String realmId, String email) {
        return Optional.ofNullable(AppContext.get().getUserService().idUserForRescue(realmId, email));
    }

    public static Optional<PublicUserInfo> getCurrentUser(String realmId, VaadinSession session) {
        return getCurrentUser(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static List<AccountRequest> myPendingAccountRequests(String realmId, VaadinSession session) {
        return myPendingAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> approveAccountRequest(String realmId, String currentPassword, String idRequest,
                                                         VaadinSession session) {
        return approveAccountRequest(realmId, currentPassword, idRequest, VaadinSessionBridge.toHttpSession(session));
    }

    public static void refuseAccountRequest(String realmId, String idRequest, VaadinSession session) {
        refuseAccountRequest(realmId, idRequest, VaadinSessionBridge.toHttpSession(session));
    }
}
