package com.projectt48.T10.api;

import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.AccountCheckVerif;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.RecordIdUser;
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


    /**
     * Whether this account has answered everything its realm asks of it — the question a host must
     * be able to put to T10 rather than assume the answer to.
     * <p>
     * <b>An account can exist and not be usable.</b> It comes into being before the realm's own
     * registration steps are walked (see RegistrationStepsSupport), and until they are, T10 refuses
     * it every private page and every servlet of that realm. A host that keeps its own tables, or
     * decides anything on its side from "there is an account", has to ask this before deciding —
     * otherwise it grants on its own what T10 is refusing on its side.
     * <p>
     * True for a realm that declares no step: there is nothing to owe. See
     * {@link #pendingRegistrationStep(String, String)} to name what is missing.
     */
    public static boolean isRegistrationComplete(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        return AppContext.get().getRegistrationSteps().isUsable(realmId, idUser);
    }

    /** The same question about the account this session holds — false when nobody is signed in. */
    public static boolean isRegistrationComplete(String realmId, HttpSession session) {
        return isRegistrationComplete(realmId, ApiSupport.securityContext(realmId, session).getUserId());
    }

    public static boolean isRegistrationComplete(String realmId, VaadinSession session) {
        return isRegistrationComplete(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * The step this account still owes, if any — so a host can name it in its own screens instead of
     * only knowing that something is missing. Empty when nothing is owed.
     */
    public static Optional<RegistrationStep> pendingRegistrationStep(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return AppContext.get().getRegistrationSteps().nextStepOwedBy(realmId, idUser);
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
     * Writes the document a registration becomes, and stops there — no account yet.
     * <p>
     * For a screen that composes a registration over several steps and must be able to take it back:
     * what exists between {@code fileRegistration} and {@link #commitRegistration} is one row and the
     * vault entries it names, and {@link #discardRegistration} removes both. Nothing an account owns
     * is written in between, so going back has nothing to unpick.
     * <p>
     * Everything else calls {@link #registerAccount}, which is this followed by the commit.
     */
    public static Optional<AccountRequest> fileRegistration(String realmId, String email, String username,
                                                            String rawPassword, String verifiedTwoFactorSecret) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        try {
            return Optional.of(AppContext.get().getUserVerifiedService()
                    .file(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null,
                            BrowserContext.current()));
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }

    /**
     * Makes the filed document real: the account exists when this answers {@code verified}, and the
     * request stays waiting when the realm asks somebody to confirm it.
     * <p>
     * The decision is the service's, not the caller's — see {@code AccountVerifiedService#commit}.
     * A screen that guessed it would be giving a second opinion on a rule it does not own.
     */
    public static Optional<AccountRequest> commitRegistration(String realmId, String idRequest, String email) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        AccountRequest settled = AppContext.get().getUserVerifiedService().commit(idRequest, email);
        // Here and not at filing: a host's listener is told an account was registered when one was,
        // which is this moment and no earlier.
        settled.idUserIfCreated().ifPresent(idUser ->
                ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser)));
        return Optional.of(settled);
    }

    /**
     * Throws away a document nobody committed — what going back in a multi-step registration means.
     * <p>
     * Takes the vault entries with it: the password hash, and the second-factor secret if one was
     * set up. Only a document still waiting can be discarded, which is the same rule that protects a
     * settled request from being erased (see {@code AccountVerifiedService#delete}).
     */
    public static void discardRegistration(String idRequest, String email) {
        AppContext.get().getUserVerifiedService().delete(idRequest, email);
    }

    /**
     * Makes the document real and, when an account came out of it, opens its session and orders its
     * first set of rescue keys.
     * <p>
     * The three in this order, and the order matters: the keys are <b>ordered before the session
     * opens</b>, so the session that opens sees the order waiting and the screen can hand them over
     * on the spot. Reversed, the keys would wait for a connection that has already happened.
     * <p>
     * They are ordered rather than minted because minting means showing, and whatever shows them has
     * to be looking at somebody. An order waits for a connection instead — which is how the four
     * ways an account is born all end up with keys the same way, including the one that never had
     * any: an arrival through an identity provider, which no screen accompanies.
     * <p>
     * Only this shape opens a session: the account is the one <i>this call</i> just made real, and
     * there is no version taking an idUser somebody names.
     */
    public static Optional<AccountRequest> commitRegistrationAndOpenSession(String realmId, String idRequest,
                                                                            String email, VaadinSession session) {
        Optional<AccountRequest> settled = commitRegistration(realmId, idRequest, email);
        settled.filter(AccountRequest::isCreated).ifPresent(created -> {
            AppContext.get().getPendingOrders().place(realmId, created.idUser(), PendingOrderType.addKey);
            Auth.openSessionAfterRegistration(realmId, created.idUser(), session);
        });
        return settled;
    }

    /**
     * The same, and <b>opens the session</b> when an account came out of it.
     * <p>
     * Only this shape may: the session is opened for the identity <i>this very call</i> just
     * created, from credentials the caller supplied in this request. There is no version taking an
     * idUser, because a method that opens a session for an identity somebody names is an
     * authentication bypass with a polite signature.
     * <p>
     * Nothing is taken on trust — see {@link Auth#openSessionAfterRegistration}.
     * <p>
     * <b>Only a {@code verified} outcome opens anything</b>, which {@link AccountRequest#isCreated()}
     * is: an account exists and this call made it. A registration that filed a request instead —
     * {@code noVerified}, waiting for the owner of the address or for the realm to confirm it, or
     * {@code rejected} — opens nothing and must not, and the two stages stay separate as they were:
     * the registration answers, and somebody else decides later. There is no session to open because
     * there is no account, and chaining anything onto it would be pretending otherwise.
     */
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
                    .submit(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null, BrowserContext.current());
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
                    .registerNewAccount(realmId, email, username, rawPassword, null, null);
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
        // The account is created on the realm the request names, which is not always the one the
        // caller passed — read it before the document is consumed, or the callback would describe
        // the new account on a realm it is not on (no username, no roles, no useful answer).
        String targetRealm = AppContext.get().getUserVerifiedService().getRecordNoBlob(email, idRequest)
                .map(AccountCheckVerif::realmId)
                .orElse(realmId);
        String idUser = AppContext.get().getUserVerifiedService().validate(idRequest, email);
        ApiSupport.fireUserRegistered(targetRealm, ApiSupport.buildPublicUserInfo(targetRealm, idUser));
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
     * Every request filed on your address, settled ones included, newest first — what the table in
     * "Mon compte" lists next to the accounts you already hold.
     */
    public static List<AccountRequest> myAccountRequests(String realmId, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        return AppContext.get().getUserVerifiedService().getAllRecordsNoBlobForEmail(email).stream()
                .map(Accounts::describe)
                .toList();
    }

    /**
     * Reads the detail of a request filed on your address — and refuses it in the same move.
     * <p>
     * The refusal is written before you are asked anything, and the document leaves the table: what
     * comes back is the only copy left, and it lives in your screen. Close the window, lose the
     * session, restart the server, and the request stays refused. Nothing to undo, nothing relying on
     * anyone paying attention.
     * <p>
     * Hand that copy back to {@link #approveConsumedAccountRequest} to create the account after all,
     * or to {@link #dismissConsumedAccountRequest} to say you are done with it.
     *
     * @throws IllegalArgumentException the session is not logged into this realm, or there is no such
     *                                  waiting request on your address
     */
    public static ConsumedRequest consumeAccountRequestDetails(String realmId, String idRequest, String rescueKey,
                                                               HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        return AppContext.get().getUserVerifiedService().consumeDetails(idRequest, email);
    }

    /**
     * Creates the account a request asked for, from its detail you have just read — the one move that
     * undoes the refusal {@link #consumeAccountRequestDetails} wrote.
     * <p>
     * No rescue key: reading that detail was the order, and the order was paid. Charging again here
     * would make one request cost two keys.
     *
     * @throws IllegalArgumentException the account can no longer be created (its identifier was taken
     *                                  while the request waited)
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
        String idUser = AppContext.get().getUserVerifiedService().validateConsumed(consumed);
        LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] présente sur " + consumed.realmId()
                + " à la demande de son propriétaire, validée depuis " + realmId + ".");
        ApiSupport.fireUserRegistered(consumed.realmId(), ApiSupport.buildPublicUserInfo(consumed.realmId(), idUser));
        return Optional.of(idUser);
    }

    /**
     * Says the copy handed out by {@link #consumeAccountRequestDetails} is done with: the request was
     * already refused, and what it still held in the vaults is deleted now rather than by the sweep.
     * No rescue key: reading that detail was the order, and the order was paid.
     */
    public static void dismissConsumedAccountRequest(ConsumedRequest consumed) {
        if (consumed != null) {
            AppContext.get().getUserVerifiedService().rejectConsumed(consumed);
        }
    }

    /**
     * Approves a request filed on your address without reading its detail first — the same outcome as
     * reading it and approving, in one call, for a caller that has shown enough of it to decide
     * (the identifier it asks for, the realm, when it was filed).
     * <p>
     * One rescue key per request: every order on the requests screen spends one, whichever it is.
     * Settling what somebody else filed on your address is a decision, and this library asks a
     * single-use key for a decision, as it does for exporting or erasing your data. Running out is
     * not a corner — regenerating a set asks only for the session that is already open.
     */
    public static Optional<String> approveAccountRequest(String realmId, String idRequest, String rescueKey,
                                                         HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        AccountCheckVerif request = requireOwnRequest(email, idRequest);
        if (refusedByKillSwitch(request.realmId())) {
            return Optional.empty();
        }
        requireRescueKey(realmId, session, rescueKey);
        String idUser = AppContext.get().getUserVerifiedService().validate(idRequest, email);
        LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] présente sur " + request.realmId()
                + " à la demande de son propriétaire, validée depuis " + realmId + ".");
        ApiSupport.fireUserRegistered(request.realmId(), ApiSupport.buildPublicUserInfo(request.realmId(), idUser));
        return Optional.of(idUser);
    }

    /**
     * Refuses a request filed on your address, for good. One rescue key, as by every order: settling
     * what somebody filed on your address is a decision either way.
     */
    public static void refuseAccountRequest(String realmId, String idRequest, String rescueKey, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        AppContext.get().getUserVerifiedService().reject(idRequest, email);
    }

    /**
     * Takes back a refusal you wrote, so that address may register on that realm again.
     * <p>
     * A refusal has no end date — waiting never lifts it, because filing against somebody's address
     * would otherwise cost nothing but patience while each refusal costs them a rescue key. This is
     * the one way out, and it is yours. One rescue key, as by every order.
     * <p>
     * The refused request is <b>kept</b>, marked reopened: what was filed there stays readable.
     */
    public static void reopenRefusedRequest(String realmId, String idRequest, String rescueKey, HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireOwnRefusedRequest(email, idRequest);
        requireRescueKey(realmId, session, rescueKey);
        AppContext.get().getUserVerifiedService().reopen(idRequest, email);
    }

    /**
     * Gives your identity an account on the realm a request you have just read named, with an
     * identifier and a password of your own choosing — what the detail screen offers next to the
     * refusal it wrote.
     * <p>
     * No rescue key: reading that detail was the order, and the order was paid. The copy of the
     * request is what says so, and it only exists in the screen that asked for it.
     */
    public static Optional<String> createAccountForConsumedRequest(ConsumedRequest consumed, String username,
                                                                   String password, String realmId,
                                                                   HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        if (consumed == null || !email.equals(consumed.email())) {
            throw new IllegalArgumentException("[T10] Cette demande n'a pas été déposée sur votre adresse.");
        }
        return createAccountFor(consumed.realmId(), email, username, password, null, realmId);
    }

    /**
     * Gives your identity an account on another realm, with an identifier and a password you choose
     * — what the screen offers next to a request you refused, and what somebody uses to hold an
     * account on one more realm without waiting for anybody.
     * <p>
     * One rescue key is spent, as by every order — see {@link #approveAccountRequest}. The new
     * account gets the role USER and no second factor unless one is passed; its own rescue keys are
     * generated by the caller, as at any creation.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException      the realm takes no sign-ups, the identifier is taken, the
     *                                       password is refused, or this identity already has an
     *                                       account there
     */
    public static Optional<String> createAccountOnRealm(String targetRealmId, String username, String password,
                                                        String twoFactorSecret, String realmId, String rescueKey,
                                                        HttpSession session) {
        String email = requireOwnEmail(realmId, session);
        requireRescueKey(realmId, session, rescueKey);
        return createAccountFor(targetRealmId, email, username, password, twoFactorSecret, realmId);
    }

    /** The account itself, once the caller has established who is asking and what it costs them. */
    private static Optional<String> createAccountFor(String targetRealmId, String email, String username,
                                                     String password, String twoFactorSecret, String fromRealmId) {
        if (refusedByKillSwitch(targetRealmId)) {
            return Optional.empty();
        }
        if (!Realms.isRealmRegistered(targetRealmId)) {
            throw new IllegalArgumentException("[T10] Création refusée : realm inconnu.");
        }
        try {
            String idUser = AppContext.get().getUserService()
                    .registerNewAccount(targetRealmId, email, username, password, twoFactorSecret, null);
            LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] présente sur " + targetRealmId
                    + " à sa propre demande, depuis " + fromRealmId + ".");
            ApiSupport.fireUserRegistered(targetRealmId, ApiSupport.buildPublicUserInfo(targetRealmId, idUser));
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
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
     * <p>
     * It is the name other people see and the one its owner types to log in: changing it from a
     * session left open is a way of taking an account over quietly, and of impersonating somebody
     * on a realm where names are how people recognise each other.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException      the session is not logged into this realm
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
    private static AccountCheckVerif requireOwnRequest(String email, String idRequest) {
        return AppContext.get().getUserVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(AccountCheckVerif::isPending)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] Aucune demande en attente sur cette adresse pour cet identifiant."));
    }

    /** The same, for the one order that applies to a request already settled — see reopen. */
    private static AccountCheckVerif requireOwnRefusedRequest(String email, String idRequest) {
        return AppContext.get().getUserVerifiedService().getRecordNoBlob(email, idRequest)
                .filter(AccountCheckVerif::isRejected)
                .orElseThrow(() -> new IllegalArgumentException(
                        "[T10] Aucune demande refusée sur cette adresse pour cet identifiant."));
    }

    private static AccountRequest describe(AccountCheckVerif request) {
        return new AccountRequest(request.idRequest(), request.realmId(), request.email(),
                request.statusRequest(), null, request.usernameRequested(), request.browserContext(),
                request.createdAt(), AppContext.get().getUserVerifiedService().blockedUntil(request), true);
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
