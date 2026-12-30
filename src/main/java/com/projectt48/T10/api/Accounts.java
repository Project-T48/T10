package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.exceptions.AddressNotConfirmedException;
import com.projectt48.T10.exceptions.*;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.internal.StoredAccountRequest;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Locale;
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
     * Whether this account has answered everything its realm asks of it or offers it — the question
     * a host must be able to put to T10 rather than assume the answer to. It agrees with
     * {@link #pendingRegistrationStep}: complete exactly when no step is pending, an optional step
     * (answered, or skipped) included. T10 sends an account that is not complete to the completion
     * screen; only a required step also shuts it out of servlets and token endpoints.
     */
    public static boolean isRegistrationComplete(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        return !AppContext.get().getRegistrationStepService().hasUnansweredStep(realmId, idUser);
    }

    /** The same question about the account this session holds — false when nobody is signed in. */
    public static boolean isRegistrationComplete(String realmId, HttpSession session) {
        return isRegistrationComplete(realmId, ApiSupport.securityContext(realmId, session).getUserId());
    }

    /**
     * Whether this account may be used on its realm: every <em>required</em> step is answered. The
     * question the servlets and token endpoints put, and the one for a host whose callers never see
     * the completion screen. An optional step still to be offered does not change it — see
     * {@link #isRegistrationComplete} for the stricter question, which it does.
     */
    public static boolean isRegistrationUsable(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        return AppContext.get().getRegistrationStepService().isUsable(realmId, idUser);
    }

    /** The same question about the account this session holds — false when nobody is signed in. */
    public static boolean isRegistrationUsable(String realmId, HttpSession session) {
        return isRegistrationUsable(realmId, ApiSupport.securityContext(realmId, session).getUserId());
    }

    /**
     * The step this account still has to answer, if any, optional ones included — so a host can
     * name it in its own screens instead of only knowing that something is missing. It is present
     * exactly when {@link #isRegistrationComplete} is false.
     */
    public static Optional<RegistrationStep> pendingRegistrationStep(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return AppContext.get().getRegistrationStepService().nextStepOwedBy(realmId, idUser);
    }

    /**
     * Declares one registration step done elsewhere than in its view — an account the host's own
     * code created, or one that existed before the realm declared the step. T10 then stops asking
     * for it, as if it had been answered.
     *
     * @param view a view the realm declares in {@code registrationSteps()}
     * @return false when the identity has no account on this realm, nothing being recorded
     * @throws IllegalArgumentException if the realm does not declare that view
     */
    public static boolean completeRegistrationStep(String realmId, String idUser, Class<?> view) {
        if (!hasAccountOn(realmId, idUser)) {
            return false;
        }
        AppContext.get().getRegistrationStepService().markDoneElsewhere(realmId, idUser, view);
        return true;
    }

    /**
     * Declares every step the realm declares done elsewhere, optional ones included — for accounts
     * that must never be sent to the completion screen. Steps already answered are left as they are.
     *
     * @return how many steps this answered; zero when the account owed nothing, or does not exist on this realm
     */
    public static int completeRegistration(String realmId, String idUser) {
        if (!hasAccountOn(realmId, idUser)) {
            return 0;
        }
        return AppContext.get().getRegistrationStepService().markAllDoneElsewhere(realmId, idUser);
    }

    private static boolean hasAccountOn(String realmId, String idUser) {
        if (realmId == null || realmId.isBlank() || idUser == null || idUser.isBlank()) {
            return false;
        }
        boolean present = AppContext.get().getUserService().realmIds(idUser).contains(realmId);
        if (!present) {
            LogAPI.warnFor("T10", "Accounts", "[T10] No registration step recorded: identity " + idUser
                    + " has no account on the realm " + realmId + ".");
        }
        return present;
    }

    public static boolean isPasswordValid(String realmId, String password) {
        return Password.isValid(realmId, password);
    }

    public static String getPasswordRequirements(String realmId, HttpSession session) {
        return Password.requirementsMessage(realmId, session);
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
        setPasswordPolicyOverride(realmId, minLength, requireUppercase, requireLowercase, requireDigit, hashLevel,
                getPasswordPolicyOverride(realmId).map(PasswordPolicyOverride::rotation).orElse(PasswordRotation.NONE));
    }

    /**
     * The same, with how long a password lasts on this realm.
     *
     * @param rotation {@link PasswordRotation#NONE} to add none
     * @throws IllegalArgumentException a value looser than what the realm's code declares
     */
    public static void setPasswordPolicyOverride(String realmId, int minLength, boolean requireUppercase,
                                                 boolean requireLowercase, boolean requireDigit,
                                                 enumLevel hashLevel, PasswordRotation rotation) {
        PasswordPolicySupport declared = Password.declaredPolicyOf(realmId);
        if (minLength != PasswordPolicyOverride.MIN_LENGTH_UNSET && minLength < declared.passwordMinLength()) {
            throw new IllegalArgumentException("[T10] Minimum length " + minLength
                    + " lower than the one required by realm [" + realmId + "]: "
                    + declared.passwordMinLength() + ".");
        }
        if (hashLevel != null && hashLevel.ordinal() < declared.passwordHashLevel().ordinal()) {
            throw new IllegalArgumentException("[T10] Hash level " + hashLevel
                    + " lower than the one required by realm [" + realmId + "]: "
                    + declared.passwordHashLevel() + ".");
        }
        PasswordRotation added = rotation != null ? rotation : PasswordRotation.NONE;
        if (added != PasswordRotation.NONE && !added.atLeastAsStrictAs(declared.passwordRotation())) {
            throw new IllegalArgumentException("[T10] Password rotation " + added
                    + " longer than the one required by realm [" + realmId + "]: "
                    + declared.passwordRotation() + ".");
        }

        ConfigHistory.changeRealm(realmId, () -> AppContext.get().getPasswordPolicyOverrideService()
                .save(new PasswordPolicyOverride(realmId, minLength, requireUppercase, requireLowercase,
                        requireDigit, hashLevel != null ? hashLevel.name() : null, added.getDays())));
    }

    public static void resetPasswordPolicyOverride(String realmId) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().getPasswordPolicyOverrideService().remove(realmId));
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
     * request stays waiting when the realm asks somebody to confirm it. For the application's own code: a
     * realm asking for confirmed addresses is not listened to here — see {@link #commitRegistration}.
     */
    public static Optional<AccountRequest> commitRegistrationWithoutProof(String realmId, String email, String idRequest) {
        requireRequestOf(realmId, email, idRequest);
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        AccountRequest settled = AppContext.get().getAccountVerifiedService().commit(idRequest, email);
        // Here and not at filing: a host's listener is told an account was registered when one was,
        // which is this moment and no earlier.
        settled.idUserIfCreated().ifPresent(idUser ->
                ApiSupport.fireUserRegistered(realmId, idUser));
        return Optional.of(settled);
    }

    /**
     * Throws away a document nobody committed — what going back in a multi-step registration means.
     */
    public static void discardRegistration(String realmId, String email, String idRequest) {
        if (getAccountRequest(realmId, email, idRequest).isEmpty()) {
            return;
        }
        try {
            AppContext.get().getAccountVerifiedService().delete(idRequest, email);
        } catch (RuntimeException failure) {
            // Already gone, or settled meanwhile: said here, once.
            LogAPI.configFor("T10", "Accounts", "[T10] Registration document already removed: " + failure.getMessage());
            throw failure;
        }
    }

    /**
     * Makes the document real, and lets this session sign the new account in without asking again
     * for what was just typed (see signInAfterRegistration). On a realm that asks for confirmed addresses,
     * only once this session has confirmed this one (AddressConfirmation#confirmForRegistration).
     *
     * @throws AddressNotConfirmedException it has not: the document stays filed
     */
    public static Optional<AccountRequest> commitRegistration(String realmId, String email, String idRequest,
                                                              HttpSession session) {
        requireRequestOf(realmId, email, idRequest);
        if (AddressConfirmation.isProvenForRegistration(realmId, email, session)) {
            AppContext.get().getAccountVerifiedService().confirmAddress(idRequest, email);
        } else if (AddressConfirmation.isRequiredToRegister(realmId)) {
            throw new AddressNotConfirmedException(realmId);
        }
        Optional<AccountRequest> settled = commitRegistrationWithoutProof(realmId, email, idRequest);
        AddressConfirmation.forgetProven(realmId, session);
        settled.filter(AccountRequest::isCreated).ifPresent(created ->
                ApiSupport.rememberJustRegistered(session, realmId, created.idUser()));
        return settled;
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
                    ApiSupport.fireUserRegistered(realmId, idUser));
            return Optional.of(request);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /**
     * The registration of somebody arriving through an identity provider (see
     * Oidc#handleOidcCallback), settled as any other: created at once, or left waiting when the
     * address already belongs to an identity elsewhere, or when the realm validates its sign-ups.
     *
     * @param identity who the provider says it is, linked to the account once it exists
     * @return empty if the installation is switched off (KillSwitch) or the realm takes no sign-ups
     */
    static Optional<AccountRequest> registerFederatedAccount(String realmId, String email, String username,
                                                             String rawPassword, OidcIdentity identity) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        try {
            AccountRequest request = AppContext.get().getAccountVerifiedService()
                    .submit(realmId, email, username, rawPassword, null, null, BrowserContext.current(), identity);
            request.idUserIfCreated().ifPresent(idUser ->
                    ApiSupport.fireUserRegistered(realmId, idUser));
            return Optional.of(request);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    private static boolean refusedByKillSwitch(String realmId) {
        if (!KillSwitch.isEngaged()) {
            return false;
        }
        LogAPI.warnFor("T10", "Accounts", "[T10] Registration refused on " + realmId
                + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY
                + ") — reason: " + KillSwitch.reason());
        return true;
    }

    /**
     * The realm's agreement to a waiting request (requestApprovalAdmin) — for a realm that
     * validates its sign-ups.
     *
     * @return the identity the account belongs to
     * @throws AddressHasIdentityException the request waits for the owner of its address alone: the
     * realm has no say in it
     * @throws IllegalArgumentException no such request on this realm, one already handled, one past the
     * delay its realm allows, a username taken while it waited (the request is then deleted), or one that
     * does not wait for the realm
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        StoredAccountRequest request = requireRequestOf(realmId, email, idRequest);
        if (request.awaitsUser() && !request.awaitsAdmin()) {
            LogAPI.warnFor("T10", "Accounts", "[T10] Validation refused for request " + idRequest
                    + ": it is only waiting for the owner of the identity.");
            throw new AddressHasIdentityException("[T10] This address already belongs to an account: "
                    + "only the person who holds it can validate this request.");
        }
        // The account is created on the realm the request names, which is not always the one the
        // caller passed
        Optional<String> idUser = AppContext.get().getAccountVerifiedService().approveByAdmin(idRequest, email);
        idUser.ifPresent(created -> ApiSupport.fireUserRegistered(realmId, created));
        return idUser;
    }

    /**
     * The realm's refusal of a waiting request (requestApprovalAdmin) — see
     * {@link #validateAccountRequest}.
     *
     * @throws IllegalArgumentException no such request, one already handled, or one that does not
     * wait for the realm
     */
    public static void rejectAccountRequest(String realmId, String email, String idRequest) {
        requireRequestOf(realmId, email, idRequest);
        AppContext.get().getAccountVerifiedService().refuseByAdmin(idRequest, email);
    }

    /** One request filed on this realm, as it stands — empty once its delay has passed (it no longer exists). */
    public static Optional<AccountRequest> getAccountRequest(String realmId, String email, String idRequest) {
        return requestOf(realmId, email, idRequest).map(Accounts::describe);
    }

    private static Optional<StoredAccountRequest> requestOf(String realmId, String email, String idRequest) {
        requireOrder(email, idRequest);
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(request -> request.realmId().equals(realmId));
    }

    /** The request, provided it was filed on this realm: a request is never settled from another. */
    private static StoredAccountRequest requireRequestOf(String realmId, String email, String idRequest) {
        return requestOf(realmId, email, idRequest).orElseThrow(
                () -> new IllegalArgumentException("[T10] Account creation request not found on this realm."));
    }
    /** Two texts in the wrong order would compile, and find nothing: an address in place of the request's id. */
    private static void requireOrder(String email, String idRequest) {
        if (idRequest != null && idRequest.contains("@")) {
            throw new IllegalArgumentException("[T10] The address comes before the request's id.");
        }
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
    static void reopenAccountRequest(String realmId, String email, String idRequest) {
        requireRequestOf(realmId, email, idRequest);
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
        return new ConsumedRequest(AppContext.get().getAccountVerifiedService().consumeDetails(idRequest, email));
    }

    /**
     * Agrees, after all, to the request whose detail you have just read — the one move that undoes
     * the refusal {@link #consumeAccountRequestDetails} wrote.
     *
     * @return the identity
     * @throws IllegalArgumentException the account can no longer be created (its identifier was
     * taken while the request waited)
     */
    public static Optional<String> approveConsumedAccountRequest(String realmId, ConsumedRequest consumed,
                                                                  HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        if (consumed == null || !email.equals(consumed.email())) {
            throw new IllegalArgumentException("[T10] This request was not filed on your address.");
        }
        if (refusedByKillSwitch(consumed.realmId())) {
            return Optional.empty();
        }
        Optional<String> idUser = AppContext.get().getAccountVerifiedService().approveConsumed(consumed.document());
        idUser.ifPresent(created -> {
            LogAPI.infoFor("T10", "Accounts", "[T10] Identity [" + created + "] present on " + consumed.realmId()
                    + " at its owner's request, validated from " + realmId + ".");
            ApiSupport.fireUserRegistered(consumed.realmId(), created);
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
            AppContext.get().getAccountVerifiedService().rejectConsumed(consumed.document());
        }
    }

    /**
     * Agrees to a request filed on your address without reading its detail first — the same outcome
     * as reading it and approving, in one call, for a caller that has shown enough of it to decide
     * (the identifier it asks for, the realm, when it was filed).
     *
     * @return the identity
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
            LogAPI.infoFor("T10", "Accounts", "[T10] Identity [" + created + "] present on " + request.realmId()
                    + " at its owner's request, validated from " + realmId + ".");
            ApiSupport.fireUserRegistered(request.realmId(), created);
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
     *
     * @param realmId the realm this session is signed in to, not the one the request names
     */
    public static Optional<String> createAccountForConsumedRequest(String realmId, ConsumedRequest consumed,
                                                                   String username, String password,
                                                                   HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        if (consumed == null || !email.equals(consumed.email())) {
            throw new IllegalArgumentException("[T10] This request was not filed on your address.");
        }
        return createAccountFor(consumed.realmId(), requireOwnIdentity(realmId, session), username, password,
                null, realmId);
    }

    /**
     * Gives your identity an account on another realm, with an identifier and a password you choose
     * — what the screen offers next to a request you refused, and what somebody uses to hold an
     * account on one more realm without waiting for anybody.
     *
     * @param realmId the realm this session is signed in to, where the rescue key is spent
     * @param targetRealmId the realm the new account is on
     * @return the identity, or empty if the installation is switched off or the realm takes no sign-ups
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the realm takes no sign-ups, the identifier is taken, the
     * password is refused, or this identity already has an account there
     */
    public static Optional<String> joinRealm(String realmId, String targetRealmId, String username, String password,
                                             String twoFactorSecret, String rescueKey, HttpSession session) {
        String idUser = requireOwnIdentity(realmId, session);
        // What would refuse the account anyway is looked at before the key is spent on it.
        if (refusedByKillSwitch(targetRealmId)) {
            return Optional.empty();
        }
        requireKnownTarget(targetRealmId);
        AppContext.get().getUserService().requireAddable(targetRealmId, idUser, username, password);
        requireRescueKey(realmId, session, rescueKey);
        return createAccountFor(targetRealmId, idUser, username, password, twoFactorSecret, realmId);
    }

    /**
     * The account itself, once the caller has established who is asking and what it costs them — on
     * the identity the session proved, not on an address.
     */
    private static Optional<String> createAccountFor(String targetRealmId, String ownIdUser, String username,
                                                     String password, String twoFactorSecret, String fromRealmId) {
        if (refusedByKillSwitch(targetRealmId)) {
            return Optional.empty();
        }
        requireKnownTarget(targetRealmId);
        if (AppContext.get().getConfig(targetRealmId).isAccountVerificationRequired()) {
            // A realm that validates its sign-ups lets nobody in without its agreement, a known
            // identity included: the request is filed with the owner's agreement, and waits for the
            // realm's.
            try {
                AccountRequest filed = AppContext.get().getAccountVerifiedService().fileApprovedByUser(targetRealmId,
                        AppContext.get().getUserService().email(ownIdUser), username, password, twoFactorSecret,
                        BrowserContext.current());
                LogAPI.infoFor("T10", "Accounts", "[T10] Identity [" + ownIdUser + "]: request " + filed.idRequest()
                        + " filed on " + targetRealmId + " from " + fromRealmId
                        + ", awaiting the approval of an administrator of the realm.");
            } catch (SelfRegistrationDisabledException e) {
                return Optional.empty();
            }
            throw new AccountAwaitingValidationException("[T10] This realm validates its registrations: the request is waiting for"
                    + " the approval of one of its administrators.");
        }
        try {
            String idUser = AppContext.get().getUserService()
                    .addRealmToIdentity(targetRealmId, ownIdUser, username, password, twoFactorSecret, null);
            LogAPI.infoFor("T10", "Accounts", "[T10] Identity [" + idUser + "] present on " + targetRealmId
                    + " at its own request, from " + fromRealmId + ".");
            ApiSupport.fireUserRegistered(targetRealmId, idUser);
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    private static void requireKnownTarget(String targetRealmId) {
        if (!Realms.isRealmRegistered(targetRealmId)) {
            throw new UnknownRealmException(targetRealmId);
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
            throw new IllegalArgumentException("[T10] Request refused: the session is not signed in to realm "
                    + realmId + ".");
        }
        String email = AppContext.get().getUserService().email(idUser);
        if (email == null || email.isBlank()) {
            throw new IllegalArgumentException("[T10] Request refused: account without an email address.");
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
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Name change");
        if (newUsername == null || newUsername.isBlank()) {
            throw new IllegalArgumentException("[T10] A user name is required.");
        }
        if (AppContext.get().getUserService().isUsernameTaken(realmId, newUsername, idUser)) {
            // Checked before the key is spent: a name already taken is not the visitor's mistake to
            // pay for.
            throw new IllegalArgumentException("[T10] The user name is already used in this realm.");
        }
        requireRescueKey(realmId, session, rescueKey);
        return updateUsernameWithoutProof(realmId, idUser, newUsername);
    }

    /** The request, provided it was filed on this address — nobody settles somebody else's. */
    private static StoredAccountRequest requireOwnRequest(String email, String idRequest) {
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(StoredAccountRequest::awaitsUser)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] No request is waiting for your approval on this address for this identifier."));
    }

    /** The same, for the one order that applies to a request already settled — see reopen. */
    private static StoredAccountRequest requireOwnRefusedRequest(String email, String idRequest) {
        return AppContext.get().getAccountVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(StoredAccountRequest::refusedByUser)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] No request refused by you on this address for this identifier."));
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
        String guardKey = "register:" + realmId + ":" + (hostKey == null ? "" : hostKey.trim().toLowerCase(Locale.ROOT));
        BruteForceGuard.assertNotBlocked(guardKey);
        BruteForceGuard.recordFailure(guardKey);
    }

    /**
     * Replaces an account's password and closes its connections. For the application's own code: nobody is
     * asked anything — see {@link #rotatePassword} and PasswordRecovery for the holder of the account.
     *
     * @return false when the password and its confirmation differ, or are empty
     * @throws PasswordUnchangedException it is the one the account has
     * @throws IllegalArgumentException the realm's rule refuses it
     */
    public static boolean updatePasswordWithoutProof(String realmId, String idUser, String newPassword, String confirmPassword) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setPassword(newPassword);
        update.setConfirmPassword(confirmPassword);
        return AppContext.get().getUserService().updateConnectAccount(realmId, update);
    }

    /**
     * Whether this account's password has to go — the question for a caller that holds a password
     * and no session. It starts the clock of an account of unknown age.
     */
    public static boolean isPasswordExpired(String realmId, String idUser) {
        return AppContext.get().getUserService().isPasswordExpired(realmId, idUser);
    }

    /**
     * Whether this session logged in with a password that has to go: nothing else is open to it
     * until {@link #rotatePassword} — T10's arrival asks for it.
     */
    public static boolean isPasswordChangeDue(String realmId, HttpSession session) {
        return ApiSupport.isPasswordExpired(session, realmId)
                && ApiSupport.securityContext(realmId, session).isSignedIn();
    }

    /**
     * The proof a password change takes, as when a password is lost: a rescue key, spent now. A
     * stolen password is exactly what a rotation answers, so it never replaces itself alone.
     *
     * @return whether the key was right
     * @throws IllegalStateException no change is due on this session
     * @throws IllegalArgumentException the session is not signed in to this realm
     */
    public static boolean giveRotationKey(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Password rotation");
        requirePasswordChangeDue(realmId, session);
        if (rescueKey == null || rescueKey.isBlank()
                || !AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, rescueKey, true)) {
            return false;
        }
        ApiSupport.markRotationKeyGiven(session, realmId);
        return true;
    }

    /** Whether this session has spent the rescue key its password change takes. */
    public static boolean isRotationKeyGiven(String realmId, HttpSession session) {
        return ApiSupport.isRotationKeyGiven(session, realmId);
    }

    /**
     * Replaces the password that has to go, once {@link #giveRotationKey} has proved the account's
     * holder. Like every password change, it closes the account's other connections on the realm.
     *
     * @throws IdentityProofRefusedException no rescue key was given
     * @throws PasswordUnchangedException the new password is the one that has to go
     * @throws IllegalArgumentException the session is not signed in to this realm, the password is
     * refused or differs from its confirmation
     * @throws IllegalStateException no change is due on this session
     */
    public static void rotatePassword(String realmId, String newPassword, String confirmPassword, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Password rotation");
        requirePasswordChangeDue(realmId, session);
        if (!ApiSupport.isRotationKeyGiven(session, realmId)) {
            throw new IdentityProofRefusedException();
        }
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setPassword(newPassword);
        update.setConfirmPassword(confirmPassword);
        if (!AppContext.get().getUserService().updateConnectAccount(realmId, update, session)) {
            throw new IllegalArgumentException("[T10] The password and its confirmation differ.");
        }
        ApiSupport.markPasswordExpired(session, realmId, false);
        LogAPI.infoFor("T10", "Accounts", "[T10] Password replaced at the login of identity [" + idUser + "] on " + realmId + ".");
    }

    private static void requirePasswordChangeDue(String realmId, HttpSession session) {
        if (!ApiSupport.isPasswordExpired(session, realmId)) {
            throw new IllegalStateException("[T10] Password rotation refused on " + realmId
                    + ": this session owes no password change.");
        }
    }

    /** For the application's own code: nobody is asked anything — see {@link #updateUsername} for the holder of the account. */
    public static boolean updateUsernameWithoutProof(String realmId, String idUser, String newUsername) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setUsername(newUsername);
        return AppContext.get().getUserService().updateUsername(realmId, update);
    }

    public static String getUsername(String realmId, String idUser) {
        return AppContext.get().getUserService().username(realmId, idUser);
    }

    /**
     * Whether this is the password of the account this address has on this realm — to confirm an order of
     * somebody already signed in, <b>never to sign in</b>: neither a block, nor the second factor, nor
     * what the account owes, nor the kill switch is looked at here. A login goes through {@link Auth}.
     *
     * @return false too for an unknown address, and where the realm's login is closed
     * @throws TooManyAttemptsException too many wrong passwords on this account
     */
    public static boolean verifyPassword(String realmId, String email, String rawPassword) {
        try {
            return AppContext.get().getUserService().authenticate(realmId, email, rawPassword).isPresent();
        } catch (RealmLoginDisabledException e) {
            return false;
        } catch (TooManyAttemptsException e) {
            ApiSupport.fireAccountLocked(realmId,
                    LoginAttempt.password(idUserForRescue(realmId, email).map(UserId::idUser).orElse(null), email),
                    e.getRetryAfterSeconds());
            throw e;
        }
    }

    public static Optional<UserId> idUserForRescue(String realmId, String email) {
        return Optional.ofNullable(AppContext.get().getUserService().idUserForRescue(realmId, email));
    }
}
