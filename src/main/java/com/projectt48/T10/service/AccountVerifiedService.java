package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.AccountVerifiedDataBase;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.db.JdbcSupport;
import com.projectt48.T10.internal.ConsumedDocument;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.exceptions.SelfRegistrationDisabledException;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.internal.StoredAccountRequest;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/** Accounts on their way to existing (confAccountBlobVerif). */
public class AccountVerifiedService {

    /** What {@link #blockedUntil} answers for a refusal: no date, because no date lifts it. */
    public static final long BLOCKED_UNTIL_LIFTED = Long.MAX_VALUE;

    private final DbManager dbManager;
    // The vault: the password hash and second-factor key a request holds until it becomes an
    // account
    private final DbManager vault;
    private final AccountVerifiedDataBase accountVerifiedRepository;

    public AccountVerifiedService(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
        this.accountVerifiedRepository = new AccountVerifiedDataBase(dbManager);
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }

    private AppConfig config(String realmId) {
        return AppContext.get().getConfig(realmId);
    }

    /** The delays that apply to rows already there: their realm may no longer be declared. */
    private static AppConfig configOfRows(String realmId) {
        return AppContext.get().getConfigOfRows(realmId);
    }

    // ===== Filing =====
    /**
     * Writes the document a registration becomes, and stops there: no account, whatever the realm's
     * rules — that decision belongs to {@link #commit}.
     *
     * @param role the role the account gets, {@code null} for {@link Role#USER}
     * @param browserContext what the browser declared, for the owner of the address to read later
     * (see BrowserContext)
     * @throws SelfRegistrationDisabledException the realm does not take sign-ups
     * @throws IllegalArgumentException missing username, one already taken on this realm, a
     * password the realm refuses, or this address already has an account there
     */
    public AccountRequest file(String realmId, String email, String username, String rawPassword,
                               @Nullable String verifiedSecret, @Nullable Role role,
                               @Nullable String browserContext) {
        return file(realmId, email, username, rawPassword, verifiedSecret, role, browserContext, false, null);
    }

    /**
     * @param byOwner filed by the owner of the address, proven: a refusal they wrote on that realm
     * answered somebody else's request and never holds them out
     * @param federated the provider identity filing it, linked to the account once it exists
     */
    private AccountRequest file(String realmId, String email, String username, String rawPassword,
                                @Nullable String verifiedSecret, @Nullable Role role,
                                @Nullable String browserContext, boolean byOwner,
                                @Nullable OidcIdentity federated) {
        AppConfig config = config(realmId);
        Role effectiveRole = (role != null) ? role : Role.USER;
        if (!config.isSelfRegistrationAllowed() && effectiveRole != Role.ADMIN) {
            throw new SelfRegistrationDisabledException("Public registration is disabled on this realm.");
        }
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            throw new IllegalArgumentException("An email address is required.");
        }

        UserDataBase users = new UserDataBase(dbManager, vault);
        Optional<String> existingIdUser = users.findIdUserByEmail(normalizedEmail);
        if (existingIdUser.isPresent() && users.isRegisteredOnRealm(config.getRealmId(), existingIdUser.get())) {
            throw new IllegalArgumentException("This email is already registered on this realm.");
        }
        boolean joinsExistingIdentity = existingIdUser.isPresent();

        Optional<StoredAccountRequest> latest = accountVerifiedRepository
                .findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail);
        Optional<StoredAccountRequest> blocking = latest
                .filter(this::blocksNewRequest)
                .filter(last -> !(byOwner && last.refusedByUser() && !last.refusedByAdmin()));
        if (blocking.isPresent()) {
            StoredAccountRequest previous = blocking.get();
            // blockedUntil, not expiryOf: what the visitor is owed is the date they may file again,
            // and for a refused request that is counted from the refusal, not from the filing.
            return new AccountRequest(previous.idRequest(), previous.realmId(), previous.email(),
                    previous.statusRequest(), previous.requestApprovalUser(), previous.requestApprovalAdmin(),
                    null, previous.usernameRequested(), previous.browserContext(),
                    previous.createdAt(), blockedUntil(previous), true);
        }
        // A waiting request that has run out of its delay is deleted here rather than waited for:
        // the address is free again exactly when the setting says it is, not when the sweep next
        // runs.
        latest.filter(StoredAccountRequest::isPending)
                .ifPresent(expired -> delete(expired.idRequest(), expired.email()));

        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("A user name is required.");
        }
        UserService userService = AppContext.get().getUserService();
        if (userService.existsByUsername(config.getRealmId(), username)) {
            throw new IllegalArgumentException("The user name is already used in this realm.");
        }
        if (!Password.isValid(config.getRealmId(), rawPassword)) {
            throw new IllegalArgumentException("The password does not meet the security requirements.");
        }

        // Hashed here, exactly as an existing account's password is, and the password is not kept:
        // what travels in the document is the vault's reference to the hash (see PendingAccount).
        PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
        String passwordIdHash = PasswordHasher.hash(vault, rawPassword,
                policy.passwordHashLevel(), policy.passwordHashType());
        String encryptedSecret = GlobalEncryptCipher.encrypt(vault, verifiedSecret,
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);

        PendingAccount pending = new PendingAccount(config.getRealmId(), normalizedEmail, username,
                passwordIdHash, encryptedSecret,
                encryptedSecret != null ? GlobalEncryptCipher.DEFAULT_LEVEL.name() : null,
                encryptedSecret != null ? GlobalEncryptCipher.DEFAULT_ALGO.name() : null,
                effectiveRole.name(), joinsExistingIdentity,
                federated != null ? federated.issuer() : null, federated != null ? federated.subject() : null,
                federated != null ? federated.providerId() : null, false);
        // Decided now, by the rule in force now: an agreement not needed is filed as given.
        StatusAccountInVerify userApproval = joinsExistingIdentity
                ? StatusAccountInVerify.noVerified : StatusAccountInVerify.verified;
        StatusAccountInVerify adminApproval = config.isAccountVerificationRequired()
                ? StatusAccountInVerify.noVerified : StatusAccountInVerify.verified;

        String idRequest = RandomText.generate(Length.idMedium);
        long now = System.currentTimeMillis();
        accountVerifiedRepository.insert(new StoredAccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                seal(pending), userApproval, adminApproval, true, username, browserContext,
                passwordIdHash, GlobalEncryptCipher.vaultRefOf(encryptedSecret), now, null));

        AccountRequest filed = new AccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                StatusAccountInVerify.noVerified, userApproval, adminApproval, null, username, browserContext,
                now, expiryOf(config, now), false);
        if (joinsExistingIdentity || config.isAccountVerificationRequired()) {
            LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Account creation request " + idRequest
                    + " on " + config.getRealmId() + " is waiting for the approval of "
                    + (joinsExistingIdentity && config.isAccountVerificationRequired()
                    ? "the identity owner and a realm administrator."
                    : joinsExistingIdentity ? "the identity owner." : "a realm administrator."));
        }
        return filed;
    }

    /**
     * Files a registration its owner has already agreed to — an identity asking, from a realm it is
     * logged into, for an account on a realm that validates its registrations: only an
     * administrator of that realm is then awaited.
     *
     * @throws IllegalArgumentException as {@link #file}, or another request of this address waits
     * on that realm, or an administrator refused it there
     */
    public AccountRequest fileApprovedByUser(String realmId, String email, String username, String rawPassword,
                                             @Nullable String verifiedSecret, @Nullable String browserContext) {
        AccountRequest filed = file(realmId, email, username, rawPassword, verifiedSecret, null, browserContext, true, null);
        if (filed.alreadyFiled()) {
            throw new IllegalArgumentException(filed.refusedByAdmin()
                    ? "A realm administrator has refused this address: only they can lift this refusal."
                    : "A request is already pending for this address on this realm: settle it first in"
                    + " the ownership requests.");
        }
        if (filed.awaitsUser()) {
            accountVerifiedRepository.updateApprovalUser(filed.idRequest(), filed.email(), StatusAccountInVerify.verified);
        }
        return new AccountRequest(filed.idRequest(), filed.realmId(), filed.email(), filed.status(),
                StatusAccountInVerify.verified, filed.requestApprovalAdmin(), null, filed.usernameRequested(),
                filed.browserContext(), filed.createdAt(), filed.expiresAt(), false);
    }

    /**
     * Files a registration and settles it in the same breath — what a caller wants when the whole
     * thing happens in one call ({@code Accounts.registerAccount}, a host's own code, a servlet).
     */
    public AccountRequest submit(String realmId, String email, String username, String rawPassword,
                                 @Nullable String verifiedSecret, @Nullable Role role,
                                 @Nullable String browserContext) {
        return submit(realmId, email, username, rawPassword, verifiedSecret, role, browserContext, null);
    }

    /**
     * Same, filed by a provider's identity: it keeps that identity until the account exists, then
     * links it — at once, or when the request is validated.
     */
    public AccountRequest submit(String realmId, String email, String username, String rawPassword,
                                 @Nullable String verifiedSecret, @Nullable Role role,
                                 @Nullable String browserContext, @Nullable OidcIdentity federated) {
        AccountRequest filed = file(realmId, email, username, rawPassword, verifiedSecret, role, browserContext,
                false, federated);
        if (filed.alreadyFiled()) {
            // Nothing was filed: an earlier request is in the way and this answers with it.
            return filed;
        }
        return commit(filed.idRequest(), filed.email());
    }

    /** The address of this waiting registration was proven: its account, whenever it comes, has it confirmed. */
    public void confirmAddress(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail)
                .filter(StoredAccountRequest::isPending)
                .orElseThrow(() -> new IllegalArgumentException("Account creation request not found."));
        accountVerifiedRepository.updateDocument(idRequest, normalizedEmail,
                seal(unseal(request.blobAccount()).withAddressConfirmed()));
    }

    /**
     * Turns a filed document into the account it describes — or leaves it waiting, when waiting is
     * what its realm asks for.
     *
     * @return what the request has become: {@code verified} with the identity, or
     * {@code noVerified} and still waiting
     * @throws IllegalArgumentException no such request, one already settled, or one past its delay
     */
    public AccountRequest commit(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);

        // Who has to agree was settled at filing (see file): a request nobody has to agree to
        // becomes its account now.
        if (request.awaitsUser() || request.awaitsAdmin()) {
            return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                    StatusAccountInVerify.noVerified, request.requestApprovalUser(), request.requestApprovalAdmin(),
                    null, request.usernameRequested(), request.browserContext(), request.createdAt(),
                    expiryOf(request), false);
        }

        requireNotExpired(request);
        String idUser = settle(idRequest, normalizedEmail, () -> Optional.of(takeDocument(idRequest, normalizedEmail)))
                .orElseThrow();
        return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                StatusAccountInVerify.verified, StatusAccountInVerify.verified, StatusAccountInVerify.verified,
                idUser, request.usernameRequested(), request.browserContext(), request.createdAt(),
                expiryOf(request), false);
    }

    // ===== Settling =====

    /**
     * The owner of the address agrees: {@code requestApprovalUser} becomes {@code verified}, and
     * the account is created if that was the last agreement awaited.
     *
     * @return the identity the account belongs to, or empty while an administrator of the realm has
     * still to agree
     * @throws IllegalArgumentException no such request, one already settled or expired, or one that
     * does not wait for its owner
     */
    public Optional<String> approveByUser(String idRequest, String email) {
        return approve(idRequest, email, true);
    }

    /**
     * An administrator of the realm agrees: {@code requestApprovalAdmin} becomes {@code verified},
     * and the account is created if that was the last agreement awaited.
     *
     * @return the identity the account belongs to, or empty while the owner of the address has
     * still to agree
     * @throws IllegalArgumentException no such request, one already settled or expired, or one that
     * does not wait for an administrator
     */
    public Optional<String> approveByAdmin(String idRequest, String email) {
        return approve(idRequest, email, false);
    }

    /**
     * The host's own provisioning (Admin.registerAdminAccount): the realm's agreement is the
     * host's, given here, and so is the owner's when {@code ownerAgreed} — T10 starting, when
     * nobody can be there to approve and no visitor can have caused the call (StartupWindow).
     *
     * @return the identity the account belongs to, or empty while the owner of the address has
     * still to agree
     */
    public Optional<String> approveByHost(String idRequest, String email, boolean ownerAgreed) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requireNotExpired(requirePending(idRequest, normalizedEmail));
        return settle(idRequest, normalizedEmail, () -> {
            if (request.awaitsAdmin()) {
                accountVerifiedRepository.agree(idRequest, normalizedEmail, false);
            }
            if (request.awaitsUser()) {
                if (!ownerAgreed) {
                    return Optional.empty();
                }
                accountVerifiedRepository.agree(idRequest, normalizedEmail, true);
            }
            return Optional.of(takeDocument(idRequest, normalizedEmail));
        });
    }

    private Optional<String> approve(String idRequest, String email, boolean byUser) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requireNotExpired(requirePending(idRequest, normalizedEmail));
        if (byUser ? !request.awaitsUser() : !request.awaitsAdmin()) {
            throw new IllegalArgumentException(byUser
                    ? "This request is not waiting for the agreement of the address holder."
                    : "This request is not waiting for the agreement of a realm administrator.");
        }
        return settle(idRequest, normalizedEmail, () -> {
            if (!accountVerifiedRepository.agree(idRequest, normalizedEmail, byUser)) {
                throw alreadyProcessed();
            }
            // Read after the agreement, which holds the row: the other one is either written, or waits
            // for this transaction and will find both.
            StoredAccountRequest now = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                    .orElseThrow(AccountVerifiedService::alreadyProcessed);
            if (now.awaitsUser() || now.awaitsAdmin()) {
                LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Request " + idRequest + ": approval by "
                        + (byUser ? "the identity owner" : "a realm administrator")
                        + " recorded, waiting for the approval of "
                        + (now.awaitsUser() ? "the identity owner." : "a realm administrator."));
                return Optional.empty();
            }
            return Optional.of(takeDocument(idRequest, normalizedEmail));
        });
    }

    /** What a refusal of the account carries out of the transaction, once nothing of it was kept. */
    private static final class AccountRefused extends RuntimeException {
        private final transient PendingAccount pending;
        private final RuntimeException reason;

        private AccountRefused(PendingAccount pending, RuntimeException reason) {
            super(reason);
            this.pending = pending;
            this.reason = reason;
        }
    }

    private record Created(PendingAccount pending, String idUser) {
    }

    /**
     * Settles a request in one transaction: what {@code agreed} writes on its row, the account its document
     * describes, and the row forgetting the vault entries that are that account's from then on. Stopped
     * anywhere, nothing of it happened and the request is as it was.
     *
     * @param agreed writes the agreement and takes the document — empty when another agreement is awaited
     * @return the identity the account belongs to, or empty while another agreement is awaited
     * @throws IllegalArgumentException the account can no longer be created (its identifier was taken
     * while the request waited): the request is then deleted
     */
    private Optional<String> settle(String idRequest, String email, Supplier<Optional<PendingAccount>> agreed) {
        Optional<Created> created;
        try {
            created = JdbcSupport.inTransaction(dbManager, () -> agreed.get().map(pending -> {
                try {
                    String idUser = AppContext.get().getUserService().createAccountFromRequest(pending);
                    accountVerifiedRepository.clearVaultRefs(idRequest, email);
                    return new Created(pending, idUser);
                } catch (IllegalArgumentException | SelfRegistrationDisabledException refused) {
                    throw new AccountRefused(pending, refused);
                }
            }));
        } catch (AccountRefused refused) {
            // Nobody refused the person: the account cannot be, and the request with it.
            accountVerifiedRepository.findRecordNoBlob(email, idRequest)
                    .filter(row -> refused.pending.passwordIdHash().equals(row.passwordHashRef()))
                    .filter(accountVerifiedRepository::deleteAsRead)
                    .ifPresent(row -> releaseVaultEntries(refused.pending));
            LogAPI.warnFor("T10", "AccountVerifiedService", "[T10] Request " + idRequest + " deleted: the account could not be"
                    + " created on " + refused.pending.realmId() + " (" + refused.reason.getMessage() + ").");
            throw refused.reason;
        }
        created.ifPresent(account -> {
            LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Request " + idRequest + " validated: account created on "
                    + account.pending().realmId() + " for identity " + account.idUser() + ".");
            linkFederatedIdentity(account.pending(), account.idUser());
        });
        return created.map(Created::idUser);
    }

    /** The document of a waiting request, which leaves the table — for one caller only. */
    private PendingAccount takeDocument(String idRequest, String normalizedEmail) {
        return accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .map(this::unseal)
                .orElseThrow(AccountVerifiedService::alreadyProcessed);
    }

    private static IllegalArgumentException alreadyProcessed() {
        return new IllegalArgumentException("This account creation request has already been processed.");
    }

    /**
     * The request, unless its delay has passed — then it is deleted on the spot rather than left
     * for the sweep: the row must go, and it must not become an account on the way out.
     */
    private StoredAccountRequest requireNotExpired(StoredAccountRequest request) {
        if (isExpired(request)) {
            delete(request.idRequest(), request.email());
            throw new IllegalArgumentException("This account creation request has expired.");
        }
        return request;
    }

    /**
     * Shows a request's detail to the owner of the address, and refuses it in the same move:
     * {@code requestApprovalUser} becomes {@code rejected} and the document leaves the table.
     *
     * @throws IllegalArgumentException no such request, one already settled, or one that does not
     * wait for its owner
     */
    public ConsumedDocument consumeDetails(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);
        if (!request.awaitsUser()) {
            throw new IllegalArgumentException("This request is not waiting for the agreement of the address holder.");
        }
        // Refused and emptied in one statement: see the repository
        String blob = accountVerifiedRepository.selectAndRefuseByUser(idRequest, normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("This account creation request has already been processed."));
        LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Details of request " + idRequest
                + " handed to its recipient: request refused until it is explicitly validated.");
        return new ConsumedDocument(request, unseal(blob));
    }

    /**
     * The owner agrees after all, from the detail they read — the one move that undoes the refusal
     * {@link #consumeDetails} wrote.
     *
     * @return the identity the account belongs to, or empty while an administrator has still to
     * agree
     * @throws IllegalArgumentException the request is no longer the one the detail was read from
     */
    public Optional<String> approveConsumed(ConsumedDocument consumed) {
        String idRequest = consumed.idRequest();
        String email = consumed.email();
        String passwordHashRef = consumed.document().passwordIdHash();
        StoredAccountRequest row = accountVerifiedRepository.findRecordNoBlob(email, idRequest)
                .orElseThrow(AccountVerifiedService::alreadyProcessed);
        if (row.requestApprovalAdmin() == StatusAccountInVerify.noVerified) {
            if (!accountVerifiedRepository.restoreApprovedByUser(idRequest, email, seal(consumed.document()),
                    passwordHashRef)) {
                throw alreadyProcessed();
            }
            LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Request " + idRequest
                    + ": approval by the identity owner recorded after the details were read, waiting for"
                    + " the approval of a realm administrator.");
            return Optional.empty();
        }
        return settle(idRequest, email, () -> {
            if (!accountVerifiedRepository.agreeAfterReading(idRequest, email, passwordHashRef)) {
                throw alreadyProcessed();
            }
            return Optional.of(consumed.document());
        });
    }

    /**
     * The owner of the address refuses: the document and everything it put in the vaults go, the
     * row stays as the trace of the refusal, with {@code requestApprovalUser} {@code rejected}.
     *
     * @throws IllegalArgumentException no such request, one already settled, or one that does not
     * wait for its owner
     */
    public void refuseByUser(String idRequest, String email) {
        refuse(idRequest, email, true);
    }

    /**
     * An administrator of the realm refuses — same as {@link #refuseByUser}, with
     * {@code requestApprovalAdmin} {@code rejected}.
     *
     * @throws IllegalArgumentException no such request, one already settled, or one that does not
     * wait for an administrator
     */
    public void refuseByAdmin(String idRequest, String email) {
        refuse(idRequest, email, false);
    }

    private void refuse(String idRequest, String email, boolean byUser) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);
        if (byUser ? !request.awaitsUser() : !request.awaitsAdmin()) {
            throw new IllegalArgumentException(byUser
                    ? "This request is not waiting for the agreement of the address holder."
                    : "This request is not waiting for the agreement of a realm administrator.");
        }
        PendingAccount refused = JdbcSupport.inTransaction(dbManager, () -> {
            PendingAccount pending = takeDocument(idRequest, normalizedEmail);
            accountVerifiedRepository.clearVaultRefs(idRequest, normalizedEmail);
            if (byUser) {
                accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
            } else {
                accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
            }
            return pending;
        });
        releaseVaultEntries(refused);
        LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Account creation request " + idRequest + " refused by "
                + (byUser ? "the identity owner." : "a realm administrator."));
    }

    /**
     * Confirms the refusal already written by {@link #consumeDetails} — the screen says it is done
     * with the copy it held, so the material that copy named is deleted now rather than by the
     * sweep.
     */
    public void rejectConsumed(ConsumedDocument consumed) {
        if (accountVerifiedRepository.takeVaultRefsOfRefused(consumed.idRequest(), consumed.email(),
                consumed.document().passwordIdHash())) {
            releaseVaultEntries(consumed.document());
        }
    }

    /**
     * The provider identity that filed the request now signs in to the account — the account stands
     * even if that fails: its holder can still link it from Mon compte.
     */
    private static void linkFederatedIdentity(PendingAccount pending, String idUser) {
        OidcIdentity identity = pending.oidcIdentity();
        if (identity == null) {
            return;
        }
        try {
            if (AppContext.get().getOidcLinkService().link(pending.realmId(), idUser, identity)
                    == OidcLinkService.Outcome.OTHER_ACCOUNT) {
                LogAPI.warnFor("T10", "AccountVerifiedService", "[T10] Account " + idUser + " created on " + pending.realmId()
                        + " without its provider identity: " + identity.issuer() + " already signs in to another account.");
            }
        } catch (RuntimeException failure) {
            LogAPI.warnFor("T10", "AccountVerifiedService", "[T10] Account " + idUser + " created on " + pending.realmId()
                    + " without its provider identity (" + failure.getMessage() + ").");
        }
    }

    // ===== Deleting =====

    /**
     * The owner of the address takes back their refusal, so that address may register on that realm
     * again: {@code requestApprovalUser} becomes {@code reopened}.
     *
     * @throws IllegalArgumentException the request is not one its owner refused
     */
    public void reopenByUser(String idRequest, String email) {
        reopen(idRequest, email, true);
    }

    /**
     * An administrator of the realm takes back a refusal an administrator wrote — never the
     * owner's.
     *
     * @throws IllegalArgumentException the request is not one an administrator refused
     */
    public void reopenByAdmin(String idRequest, String email) {
        reopen(idRequest, email, false);
    }

    private void reopen(String idRequest, String email, boolean byUser) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest row = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("This account creation request cannot be found."));
        if (byUser ? !row.refusedByUser() : !row.refusedByAdmin()) {
            throw new IllegalArgumentException(byUser
                    ? "Only a request that you refused can be reopened by you."
                    : "Only a request refused by an administrator of this realm can be reopened here.");
        }
        if (byUser) {
            accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        } else {
            accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        }
        LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] Refusal lifted on request " + idRequest + " by "
                + (byUser ? "the identity owner" : "a realm administrator")
                + ": the address can register again on " + row.realmId() + ".");
    }

    /** Deletes a request still waiting, and everything it put in the vaults. */
    public void delete(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        Optional<StoredAccountRequest> row = accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail);
        if (row.isEmpty()) {
            return;
        }
        if (!row.get().isPending()) {
            throw new IllegalArgumentException("A request that has been processed is kept: it cannot be deleted.");
        }
        deleteRow(row.get());
    }

    /** Every request filed for this address — part of erasing what belongs to it (see Rgpd). */
    public void deleteAllVerificationRequestsForEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        // Again when one was settled meanwhile: its row is no longer as it was read.
        for (int attempt = 0; attempt < 3; attempt++) {
            List<StoredAccountRequest> requests = accountVerifiedRepository.findAllWithBlobForEmail(normalizedEmail);
            if (requests.isEmpty()) {
                return;
            }
            requests.forEach(this::deleteRow);
        }
    }

    /**
     * The row and its vault material, whatever its status — the callers above decide who may.
     *
     * @return whether it was deleted: not when it changed since it was read
     */
    private boolean deleteRow(StoredAccountRequest row) {
        Optional<PendingAccount> document = Optional.ofNullable(row.blobAccount()).map(this::unseal);
        // The row first, then what it named in the vault (read above): a failure between the two
        // leaves orphans there, which VaultOrphanSweep removes
        if (!accountVerifiedRepository.deleteAsRead(row)) {
            return false;
        }
        if (row.statusRequest() == StatusAccountInVerify.verified) {
            // It became an account: whatever the row still named is that account's.
            return true;
        }
        document.ifPresent(account -> GlobalEncryptCipher.deleteVaultEntry(vault, account.twoFactorSecret()));
        if (document.isEmpty() && row.secretVaultRef() != null) {
            // Document already consumed: the reference on the row is what is left to find the key
            // by.
            GlobalEncryptCipher.deleteVaultKey(vault, row.secretVaultRef());
        }
        String idHash = document.map(PendingAccount::passwordIdHash).orElse(row.passwordHashRef());
        if (idHash != null) {
            new HashVaultDataBase(vault).delete(idHash);
        }
        return true;
    }

    /**
     * Deletes every request of one realm still waiting past the delay its host set, documents and
     * vault entries included — what makes that delay a maximum rather than a wish.
     */
    public int deleteExpired(String realmId) {
        long threshold = System.currentTimeMillis() - configOfRows(realmId).getAccountRequestMaxKeep().getMillis();
        int deleted = 0;
        for (StoredAccountRequest request : accountVerifiedRepository.findExpiredPending(realmId, threshold)) {
            if (deleteRow(request)) {
                deleted++;
            }
        }
        if (deleted > 0) {
            LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] " + deleted + " account creation request(s) deleted on "
                    + realmId + ": maximum retention period reached.");
        }
        return deleted;
    }

    /**
     * Deletes the vault material of settled requests nobody came back to — a detail read and then
     * abandoned, whose only copy died with its session.
     */
    public int releaseAbandonedVaultMaterial(String realmId) {
        long threshold = System.currentTimeMillis() - configOfRows(realmId).getSessionTimeout().getMillis();
        int released = 0;
        for (StoredAccountRequest request : accountVerifiedRepository.findAbandonedVaultMaterial(realmId, threshold)) {
            // The references first, then the entries: never a row naming an entry that is gone.
            if (!accountVerifiedRepository.takeVaultRefsOfRefused(request.idRequest(), request.email(),
                    request.passwordHashRef())) {
                continue;
            }
            if (request.passwordHashRef() != null) {
                new HashVaultDataBase(vault).delete(request.passwordHashRef());
            }
            if (request.secretVaultRef() != null) {
                GlobalEncryptCipher.deleteVaultKey(vault, request.secretVaultRef());
            }
            released++;
        }
        if (released > 0) {
            LogAPI.infoFor("T10", "AccountVerifiedService", "[T10] " + released + " request(s) settled on " + realmId
                    + ": abandoned vault material deleted.");
        }
        return released;
    }

    // ===== Reading =====

    /**
     * One request as screens and the API see it — without its document, and empty once a waiting
     * request has run out of its delay.
     */
    public Optional<StoredAccountRequest> getRecordNoBlob(String email, String idRequest) {
        return accountVerifiedRepository.findRecordNoBlob(normalizeEmail(email), idRequest)
                .filter(this::stillExists);
    }

    public Optional<StatusAccountInVerify> getStatus(String email, String idRequest) {
        return getRecordNoBlob(email, idRequest).map(StoredAccountRequest::statusRequest);
    }

    /** Every request of this address, settled ones included, newest first. */
    public List<StoredAccountRequest> getAllRecordsNoBlobForEmail(String email) {
        return alive(accountVerifiedRepository.findListRecordNoBlob(normalizeEmail(email)));
    }

    /**
     * The requests on this address waiting for its owner's agreement, whichever realm they were
     * filed on — the ones only that person can settle.
     */
    public List<StoredAccountRequest> getAwaitingUserForEmail(String email) {
        return alive(accountVerifiedRepository.findAwaitingUserForEmail(normalizeEmail(email)));
    }

    /** The requests still waiting on one realm, whoever they wait for — the host's own screens. */
    public List<StoredAccountRequest> getPendingForRealm(String realmId) {
        return alive(accountVerifiedRepository.findPendingForRealm(realmId));
    }

    /**
     * The requests of one realm waiting for an administrator's agreement — an administrator's list.
     */
    public List<StoredAccountRequest> getAwaitingAdminForRealm(String realmId) {
        return alive(accountVerifiedRepository.findAwaitingAdminForRealm(realmId));
    }

    /**
     * The refusals an administrator wrote on one realm — they never expire on their own, and only
     * an administrator lifts them.
     */
    public List<StoredAccountRequest> getRefusedByAdminForRealm(String realmId) {
        return accountVerifiedRepository.findRefusedByAdminForRealm(realmId);
    }

    /** Every realm a request was ever filed for — including realms no longer registered. */
    public List<String> realmIdsWithRequests() {
        return accountVerifiedRepository.findAllRealmIds();
    }

    /**
     * Whether the registration still waiting on this realm under this address was filed with this
     * password — so a login can answer "waiting" rather than "wrong", and only to whoever knows it.
     *
     * @return empty when nothing waits there
     */
    public Optional<Boolean> waitingRequestFiledWith(String realmId, String email, String rawPassword) {
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            return Optional.empty();
        }
        return accountVerifiedRepository.findLatestForRealmAndEmail(config(realmId).getRealmId(), normalizedEmail)
                .filter(StoredAccountRequest::isPending)
                .filter(this::stillExists)
                .filter(request -> request.passwordHashRef() != null)
                .map(request -> PasswordHasher.verify(vault, rawPassword != null ? rawPassword : "",
                        request.passwordHashRef()));
    }

    /** When a waiting request is deleted — epoch millis. */
    public long expiryOf(StoredAccountRequest request) {
        return expiryOf(configOfRows(request.realmId()), request.createdAt());
    }

    /**
     * Until when this request stops another registration of the same address on the same realm —
     * see the class javadoc.
     */
    public long blockedUntil(StoredAccountRequest request) {
        return switch (request.statusRequest()) {
            case noVerified -> expiryOf(request);
            // Waiting does not undo a refusal
            case rejected -> BLOCKED_UNTIL_LIFTED;
            // The account exists: what stops a registration there is the account, not this row
            case verified -> 0;
            // The refusal was taken back: the row is kept as a trace and stops standing in the way.
            case reopened -> 0;
        };
    }

    private boolean blocksNewRequest(StoredAccountRequest request) {
        return blockedUntil(request) > System.currentTimeMillis();
    }

    private static long expiryOf(AppConfig config, long createdAt) {
        return createdAt + config.getAccountRequestMaxKeep().getMillis();
    }

    private boolean isExpired(StoredAccountRequest request) {
        return request.isPending() && expiryOf(request) <= System.currentTimeMillis();
    }

    /** A settled request always exists; a waiting one only until its delay runs out. */
    private boolean stillExists(StoredAccountRequest request) {
        return !isExpired(request);
    }

    private List<StoredAccountRequest> alive(List<StoredAccountRequest> requests) {
        return requests.stream().filter(this::stillExists).toList();
    }

    private StoredAccountRequest requirePending(String idRequest, String normalizedEmail) {
        StoredAccountRequest request = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Account creation request not found."));
        if (!request.isPending()) {
            throw new IllegalArgumentException("This account creation request has already been processed.");
        }
        return request;
    }

    /**
     * The vault entries a document named, once that document is gone: the encryption key of the
     * second factor, and the password's hash.
     */
    private void releaseVaultEntries(PendingAccount pending) {
        GlobalEncryptCipher.deleteVaultEntry(vault, pending.twoFactorSecret());
        if (pending.passwordIdHash() != null) {
            new HashVaultDataBase(vault).delete(pending.passwordIdHash());
        }
    }

    private String seal(PendingAccount pending) {
        return SecretCipher.seal(GlobalModel.exportModel(ParameterExport.builder(pending)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build()));
    }

    private PendingAccount unseal(String blob) {
        PendingAccount pending = GlobalModel.importData(
                ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build());
        if (pending == null) {
            throw new IllegalStateException("[T10] Account creation request document unreadable.");
        }
        return pending;
    }
}
