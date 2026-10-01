package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.StoredAccountRequest;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.RegistrationStep;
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
    }

    // ===== User account =====

    /**
     * FAMILY 1: "not logged in" is a frequent, legitimate case (public page, anonymous visitor).
     */
    public static Optional<PublicUserInfo> getCurrentUser(String realmId, HttpSession session) {
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        if (idUser == null) {
            return Optional.empty();
        }
        return Optional.of(ApiSupport.buildPublicUserInfo(realmId, idUser));
    }

    /**
     * Whether this account has answered everything its realm asks of it — the question a host must
     * be able to put to T10 rather than assume the answer to.
     */
    public static boolean isRegistrationComplete(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        return AppContext.get().getRegistrationStepService().isUsable(realmId, idUser);
    }

    /** The same question about the account this session holds — false when nobody is signed in. */
    public static boolean isRegistrationComplete(String realmId, HttpSession session) {
        return isRegistrationComplete(realmId, ApiSupport.securityContext(realmId, session).getUserId());
    }

    public static boolean isRegistrationComplete(String realmId, VaadinSession session) {
        return isRegistrationComplete(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * The step this account still owes, if any — so a host can name it in its own screens instead
     * of only knowing that something is missing.
     */
    public static Optional<RegistrationStep> pendingRegistrationStep(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return AppContext.get().getRegistrationStepService().nextStepOwedBy(realmId, idUser);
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

        AppContext.get().getPasswordPolicyOverrideService().save(new PasswordPolicyOverride(realmId, minLength,
                requireUppercase, requireLowercase, requireDigit,
                hashLevel != null ? hashLevel.name() : null));
    }

    public static void resetPasswordPolicyOverride(String realmId) {
        AppContext.get().getPasswordPolicyOverrideService().remove(realmId);
    }

    public static Optional<PasswordPolicyOverride> getPasswordPolicyOverride(String realmId) {
        return AppContext.get().getPasswordPolicyOverrideService().load(realmId).filter(override -> !override.isEmpty());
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

    /** Writes the document a registration becomes, and stops there — no account yet. */
    public static Optional<AccountRequest> fileRegistration(String realmId, String email, String username,
                                                            String rawPassword, String verifiedTwoFactorSecret) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        try {
            return Optional.of(AppContext.get().getAccountVerifiedService()
                    .file(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null,
                            BrowserContext.current()));
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /**
     * Makes the filed document real: the account exists when this answers {@code verified}, and the
     * request stays waiting when the realm asks somebody to confirm it.
     */
    public static Optional<AccountRequest> commitRegistration(String realmId, String idRequest, String email) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        AccountRequest settled = AppContext.get().getAccountVerifiedService().commit(idRequest, email);
        // Here and not at filing: a host's listener is told an account was registered when one was,
        // which is this moment and no earlier.
        settled.idUserIfCreated().ifPresent(idUser ->
                ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser)));
        return Optional.of(settled);
    }

    /**
     * Throws away a document nobody committed — what going back in a multi-step registration means.
     */
    public static void discardRegistration(String idRequest, String email) {
        AppContext.get().getAccountVerifiedService().delete(idRequest, email);
    }

    /**
     * Makes the document real, and lets this session sign the new account in without asking again
     * for what was just typed (see signInAfterRegistration).
     */
    public static Optional<AccountRequest> commitRegistration(String realmId, String idRequest, String email,
                                                              HttpSession session) {
        Optional<AccountRequest> settled = commitRegistration(realmId, idRequest, email);
        settled.filter(AccountRequest::isCreated).ifPresent(created ->
                ApiSupport.rememberJustRegistered(session, realmId, created.idUser()));
        return settled;
    }

    public static Optional<AccountRequest> commitRegistration(String realmId, String idRequest, String email,
                                                              VaadinSession session) {
        return commitRegistration(realmId, idRequest, email, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Opens the session of the account this session has just committed, when the person asks to.
     *
     * @return whether the session was opened
     */
    public static boolean signInAfterRegistration(String realmId, HttpSession session) {
        return ApiSupport.takeJustRegistered(session, realmId)
                .map(idUser -> Auth.openSessionAfterRegistration(realmId, idUser, session))
                .orElse(false);
    }

    public static boolean signInAfterRegistration(String realmId, VaadinSession session) {
        return signInAfterRegistration(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** The same, and opens the session when an account came out of it. */
    public static Optional<AccountRequest> registerAccountAndOpenSession(String realmId, String email, String username,
                                                                         String rawPassword, String verifiedTwoFactorSecret,
                                                                         HttpSession session) {
        Optional<AccountRequest> answer = registerAccount(realmId, email, username, rawPassword, verifiedTwoFactorSecret);
        answer.filter(AccountRequest::isCreated)
                .ifPresent(created -> Auth.openSessionAfterRegistration(realmId, created.idUser(), session));
        return answer;
    }

    public static Optional<AccountRequest> registerAccountAndOpenSession(String realmId, String email, String username,
                                                                         String rawPassword, HttpSession session) {
        return registerAccountAndOpenSession(realmId, email, username, rawPassword, null, session);
    }

    public static Optional<AccountRequest> registerAccountAndOpenSession(String realmId, String email, String username,
                                                                         String rawPassword, String verifiedTwoFactorSecret,
                                                                         VaadinSession session) {
        return registerAccountAndOpenSession(realmId, email, username, rawPassword, verifiedTwoFactorSecret,
                VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<AccountRequest> registerAccountAndOpenSession(String realmId, String email, String username,
                                                                         String rawPassword, VaadinSession session) {
        return registerAccountAndOpenSession(realmId, email, username, rawPassword, null, session);
    }

    /**
     * Files a registration on this realm — and creates the account right away when nothing has to
     * be validated first (see AccountVerifiedService, which decides between the two).
     *
     * @return empty if the installation is switched off (KillSwitch) or the realm takes no sign-ups
     * @throws CaptchaRequiredException this realm puts a captcha in front of its forms and this
     * request has not solved it
     * @throws IllegalArgumentException a username already taken on this realm, a password the realm
     * refuses, or an address that already has an account there
     */
    public static Optional<AccountRequest> registerAccount(String realmId, String email, String username, String rawPassword, String verifiedTwoFactorSecret) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        try {
            AccountRequest request = AppContext.get().getAccountVerifiedService()
                    .submit(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null, BrowserContext.current());
            request.idUserIfCreated().ifPresent(idUser ->
                    ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser)));
            return Optional.of(request);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /**
     * The registration of somebody arriving through an identity provider (see
     * Oidc#handleOidcCallback), settled as any other: created at once, or left waiting when the
     * address already belongs to an identity elsewhere, or when the realm validates its sign-ups. A
     * provider vouches for an address, not for the right to join the identity behind it. No captcha:
     * there is no guessable secret here.
     *
     * @return empty if the installation is switched off (KillSwitch) or the realm takes no sign-ups
     */
    static Optional<AccountRequest> registerFederatedAccount(String realmId, String email, String username,
                                                             String rawPassword) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        try {
            AccountRequest request = AppContext.get().getAccountVerifiedService()
                    .submit(realmId, email, username, rawPassword, null, null, BrowserContext.current());
            request.idUserIfCreated().ifPresent(idUser ->
                    ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser)));
            return Optional.of(request);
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
     * The realm's agreement to a waiting request (requestApprovalAdmin) — for a realm that validates
     * its sign-ups. The account is created when that was the last agreement awaited: a request on an
     * address that already belongs to an identity also waits for its owner (approveAccountRequest),
     * whichever of the two agrees first.
     *
     * @return the identity the account belongs to; empty while the owner of the address has still to
     * agree, or if the installation is switched off (KillSwitch)
     * @throws AddressHasIdentityException the request waits for the owner of its address alone: the
     * realm has no say in it
     * @throws IllegalArgumentException no such request, one already handled, one past the delay its
     * realm allows, a username taken while it waited (the request is then deleted), or one that does
     * not wait for the realm
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        StoredAccountRequest request = AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("[T10] Demande de création de compte introuvable."));
        if (request.awaitsUser() && !request.awaitsAdmin()) {
            LogAPI.warn("Accounts", "[T10] Validation refusée pour la demande " + idRequest
                    + " : elle n'attend que le propriétaire de l'identité.");
            throw new AddressHasIdentityException("[T10] Cette adresse appartient déjà à un compte : "
                    + "seule la personne qui le détient peut valider cette demande.");
        }
        // The account is created on the realm the request names, which is not always the one the
        // caller passed
        Optional<String> idUser = AppContext.get().getAccountVerifiedService().approveByAdmin(idRequest, email);
        idUser.ifPresent(created -> ApiSupport.fireUserRegistered(request.realmId(),
                ApiSupport.buildPublicUserInfo(request.realmId(), created)));
        return idUser;
    }

    /**
     * The realm's refusal of a waiting request (requestApprovalAdmin) — see
     * {@link #validateAccountRequest}.
     *
     * @throws IllegalArgumentException no such request, one already handled, or one that does not
     * wait for the realm
     */
    public static void rejectAccountRequest(String idRequest, String email) {
        AppContext.get().getAccountVerifiedService().refuseByAdmin(idRequest, email);
    }

    /** One request as it stands, empty once its delay has passed (it no longer exists). */
    public static Optional<AccountRequest> getAccountRequest(String email, String idRequest) {
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .map(Accounts::describe);
    }

    /** Every request still waiting on this realm, oldest first — for the host's own screens. */
    public static List<AccountRequest> listAccountRequests(String realmId) {
        return AppContext.get().getAccountVerifiedService().getPendingForRealm(realmId).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * The requests of this realm waiting for the realm's agreement, oldest first — what its
     * administrators have to decide.
     */
    public static List<AccountRequest> listAccountRequestsAwaitingAdmin(String realmId) {
        return AppContext.get().getAccountVerifiedService().getAwaitingAdminForRealm(realmId).stream()
                .map(Accounts::describe)
                .toList();
    }

    /** Every refusal the realm wrote and has not taken back, most recent first. */
    public static List<AccountRequest> listRefusedAccountRequests(String realmId) {
        return AppContext.get().getAccountVerifiedService().getRefusedByAdminForRealm(realmId).stream()
                .map(Accounts::describe)
                .toList();
    }

    /** Lifts a refusal the realm wrote: the address may register there again. */
    static void reopenAccountRequest(String idRequest, String email) {
        AppContext.get().getAccountVerifiedService().reopenByAdmin(idRequest, email);
    }

    /**
     * The requests on the address of the account this session is logged into that wait for its
     * owner's agreement — the ones only that person can settle.
     *
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static List<AccountRequest> myPendingAccountRequests(String realmId, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        return AppContext.get().getAccountVerifiedService().getAwaitingUserForEmail(email).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * Every request filed on your address, settled ones included, newest first — what the table in
     * "Mon compte" lists next to the accounts you already hold.
     */
    public static List<AccountRequest> myAccountRequests(String realmId, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        return AppContext.get().getAccountVerifiedService().getAllRecordsNoBlobForEmail(email).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * Reads the detail of a request filed on your address — and refuses it in the same move.
     *
     * @throws IllegalArgumentException the session is not logged into this realm, or there is no
     * such waiting request on your address
     */
    public static ConsumedRequest consumeAccountRequestDetails(String realmId, String idRequest, String rescueKey,
                                                               HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        return AppContext.get().getAccountVerifiedService().consumeDetails(idRequest, email);
    }

    /**
     * Agrees, after all, to the request whose detail you have just read — the one move that undoes
     * the refusal {@link #consumeAccountRequestDetails} wrote. The account is created now, unless the
     * realm validates its sign-ups and has not agreed yet: the request then waits for it again, with
     * your agreement (see AccountRequest#awaitsAdmin).
     *
     * @return the identity; empty while the realm has still to agree, or if the installation is
     * switched off
     * @throws IllegalArgumentException the account can no longer be created (its identifier was
     * taken while the request waited)
     */
    public static Optional<String> approveConsumedAccountRequest(String realmId, ConsumedRequest consumed,
                                                                  HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        if (consumed == null || !email.equals(consumed.email())) {
            throw new IllegalArgumentException("[T10] Cette demande n'a pas été déposée sur votre adresse.");
        }
        if (refusedByKillSwitch(consumed.realmId())) {
            return Optional.empty();
        }
        Optional<String> idUser = AppContext.get().getAccountVerifiedService().approveConsumed(consumed);
        idUser.ifPresent(created -> {
            LogAPI.info("Accounts", "[T10] Identité [" + created + "] présente sur " + consumed.realmId()
                    + " à la demande de son propriétaire, validée depuis " + realmId + ".");
            ApiSupport.fireUserRegistered(consumed.realmId(), ApiSupport.buildPublicUserInfo(consumed.realmId(), created));
        });
        return idUser;
    }

    /**
     * Says the copy handed out by {@link #consumeAccountRequestDetails} is done with: the request
     * was already refused, and what it still held in the vaults is deleted now rather than by the
     * sweep.
     */
    public static void dismissConsumedAccountRequest(ConsumedRequest consumed) {
        if (consumed != null) {
            AppContext.get().getAccountVerifiedService().rejectConsumed(consumed);
        }
    }

    /**
     * Agrees to a request filed on your address without reading its detail first — the same outcome
     * as reading it and approving, in one call, for a caller that has shown enough of it to decide
     * (the identifier it asks for, the realm, when it was filed). Your agreement is recorded
     * (requestApprovalUser); the account is created unless the realm validates its sign-ups and has
     * not agreed yet.
     *
     * @return the identity; empty while the realm has still to agree, or if the installation is
     * switched off
     */
    public static Optional<String> approveAccountRequest(String realmId, String idRequest, String rescueKey,
                                                         HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        StoredAccountRequest request = requireOwnRequest(email, idRequest);
        if (refusedByKillSwitch(request.realmId())) {
            return Optional.empty();
        }
        requireRescueKey(realmId, session, rescueKey);
        Optional<String> idUser = AppContext.get().getAccountVerifiedService().approveByUser(idRequest, email);
        idUser.ifPresent(created -> {
            LogAPI.info("Accounts", "[T10] Identité [" + created + "] présente sur " + request.realmId()
                    + " à la demande de son propriétaire, validée depuis " + realmId + ".");
            ApiSupport.fireUserRegistered(request.realmId(), ApiSupport.buildPublicUserInfo(request.realmId(), created));
        });
        return idUser;
    }

    /** Refuses a request filed on your address, for good (requestApprovalUser). */
    public static void refuseAccountRequest(String realmId, String idRequest, String rescueKey, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        AppContext.get().getAccountVerifiedService().refuseByUser(idRequest, email);
    }

    /**
     * Takes back a refusal you wrote, so that address may register on that realm again — never one
     * the realm wrote.
     */
    public static void reopenRefusedRequest(String realmId, String idRequest, String rescueKey, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRefusedRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        AppContext.get().getAccountVerifiedService().reopenByUser(idRequest, email);
    }

    /**
     * Gives your identity an account on the realm a request you have just read named, with an
     * identifier and a password of your own choosing — what the detail screen offers next to the
     * refusal it wrote.
     */
    public static Optional<String> createAccountForConsumedRequest(ConsumedRequest consumed, String username,
                                                                   String password, String realmId,
                                                                   HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        if (consumed == null || !email.equals(consumed.email())) {
            throw new IllegalArgumentException("[T10] Cette demande n'a pas été déposée sur votre adresse.");
        }
        return createAccountFor(consumed.realmId(), requireOwnIdentity(realmId, session), username, password,
                null, realmId);
    }

    /**
     * Gives your identity an account on another realm, with an identifier and a password you choose
     * — what the screen offers next to a request you refused, and what somebody uses to hold an
     * account on one more realm without waiting for anybody.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the realm takes no sign-ups, the identifier is taken, the
     * password is refused, or this identity already has an account there
     */
    public static Optional<String> createAccountOnRealm(String targetRealmId, String username, String password,
                                                        String twoFactorSecret, String realmId, String rescueKey,
                                                        HttpSession session) {
        String idUser = requireOwnIdentity(realmId, session);
        requireRescueKey(realmId, session, rescueKey);
        return createAccountFor(targetRealmId, idUser, username, password, twoFactorSecret, realmId);
    }

    /**
     * The account itself, once the caller has established who is asking and what it costs them —
     * on the identity the session proved, not on an address.
     */
    private static Optional<String> createAccountFor(String targetRealmId, String ownIdUser, String username,
                                                     String password, String twoFactorSecret, String fromRealmId) {
        if (refusedByKillSwitch(targetRealmId)) {
            return Optional.empty();
        }
        if (!Realms.isRealmRegistered(targetRealmId)) {
            throw new IllegalArgumentException("[T10] Création refusée : realm inconnu.");
        }
        if (AppContext.get().getConfig(targetRealmId).isAccountVerificationRequired()) {
            // A realm that validates its sign-ups lets nobody in without its agreement, a known
            // identity included: the request is filed with the owner's agreement, and waits for the
            // realm's.
            try {
                AccountRequest filed = AppContext.get().getAccountVerifiedService().fileApprovedByUser(targetRealmId,
                        AppContext.get().getUserService().email(ownIdUser), username, password, twoFactorSecret,
                        BrowserContext.current());
                LogAPI.info("Accounts", "[T10] Identité [" + ownIdUser + "] : demande " + filed.idRequest()
                        + " déposée sur " + targetRealmId + " depuis " + fromRealmId
                        + ", en attente de l'accord d'un administrateur du realm.");
            } catch (SelfRegistrationDisabledException e) {
                return Optional.empty();
            }
            throw new AccountAwaitingValidationException("[T10] Ce realm valide ses inscriptions : la demande attend"
                    + " l'accord d'un de ses administrateurs.");
        }
        try {
            String idUser = AppContext.get().getUserService()
                    .addRealmToIdentity(targetRealmId, ownIdUser, username, password, twoFactorSecret, null);
            LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] présente sur " + targetRealmId
                    + " à sa propre demande, depuis " + fromRealmId + ".");
            ApiSupport.fireUserRegistered(targetRealmId, ApiSupport.buildPublicUserInfo(targetRealmId, idUser));
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /** The identity of the account this session is logged into on this realm. */
    private static String requireOwnIdentity(String realmId, HttpSession session) {
        requireOwnEmail(realmId, session);
        return ApiSupport.securityContext(realmId, session).getUserId();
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

    /** See {@link ApiSupport#requireRescueKey} — every order on the requests screen spends one. */
    private static void requireRescueKey(String realmId, HttpSession session, String rescueKey) {
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Ordre");
    }

    /**
     * Changes the identifier this account is known by on this realm — one rescue key.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static boolean updateUsername(String realmId, String newUsername, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Changement de nom");
        if (newUsername == null || newUsername.isBlank()) {
            throw new IllegalArgumentException("[T10] Un nom d'utilisateur est requis.");
        }
        if (!newUsername.equals(getUsername(realmId, idUser)) && existsByUsername(realmId, newUsername)) {
            // Checked before the key is spent: a name already taken is not the visitor's mistake to
            // pay for.
            throw new IllegalArgumentException("[T10] Le nom d'utilisateur est déjà utilisé dans ce realm.");
        }
        requireRescueKey(realmId, session, rescueKey);
        return updateUsername(realmId, idUser, newUsername);
    }

    /** VaadinSession overload of {@link #updateUsername(String, String, String, HttpSession)}. */
    public static boolean updateUsername(String realmId, String newUsername, String rescueKey, VaadinSession session) {
        return updateUsername(realmId, newUsername, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    /** The request, provided it was filed on this address — nobody settles somebody else's. */
    private static StoredAccountRequest requireOwnRequest(String email, String idRequest) {
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(StoredAccountRequest::awaitsUser)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] Aucune demande n'attend votre accord sur cette adresse pour cet identifiant."));
    }

    /** The same, for the one order that applies to a request already settled — see reopen. */
    private static StoredAccountRequest requireOwnRefusedRequest(String email, String idRequest) {
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(StoredAccountRequest::refusedByUser)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] Aucune demande refusée par vous sur cette adresse pour cet identifiant."));
    }

    private static AccountRequest describe(StoredAccountRequest request) {
        return new AccountRequest(request.idRequest(), request.realmId(), request.email(),
                request.statusRequest(), request.requestApprovalUser(), request.requestApprovalAdmin(),
                null, request.usernameRequested(), request.browserContext(),
                request.createdAt(), AppContext.get().getAccountVerifiedService().blockedUntil(request), true);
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

    public static Optional<UserId> idUserForRescue(String realmId, String email) {
        return Optional.ofNullable(AppContext.get().getUserService().idUserForRescue(realmId, email));
    }

    public static Optional<PublicUserInfo> getCurrentUser(String realmId, VaadinSession session) {
        return getCurrentUser(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static List<AccountRequest> myPendingAccountRequests(String realmId, VaadinSession session) {
        return myPendingAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static List<AccountRequest> myAccountRequests(String realmId, VaadinSession session) {
        return myAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static ConsumedRequest consumeAccountRequestDetails(String realmId, String idRequest, String rescueKey,
                                                               VaadinSession session) {
        return consumeAccountRequestDetails(realmId, idRequest, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> approveConsumedAccountRequest(String realmId, ConsumedRequest consumed,
                                                                  VaadinSession session) {
        return approveConsumedAccountRequest(realmId, consumed, VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> createAccountForConsumedRequest(ConsumedRequest consumed, String username,
                                                                   String password, String realmId,
                                                                   VaadinSession session) {
        return createAccountForConsumedRequest(consumed, username, password, realmId,
                VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> approveAccountRequest(String realmId, String idRequest, String rescueKey,
                                                         VaadinSession session) {
        return approveAccountRequest(realmId, idRequest, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static void reopenRefusedRequest(String realmId, String idRequest, String rescueKey,
                                            VaadinSession session) {
        reopenRefusedRequest(realmId, idRequest, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static void refuseAccountRequest(String realmId, String idRequest, String rescueKey,
                                            VaadinSession session) {
        refuseAccountRequest(realmId, idRequest, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> createAccountOnRealm(String targetRealmId, String username, String password,
                                                        String twoFactorSecret, String realmId, String rescueKey,
                                                        VaadinSession session) {
        return createAccountOnRealm(targetRealmId, username, password, twoFactorSecret, realmId, rescueKey,
                VaadinSessionBridge.toHttpSession(session));
    }
}
