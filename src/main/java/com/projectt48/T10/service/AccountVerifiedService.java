package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.AccountVerifiedDataBase;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.interfaces.SelfRegistrationDisabledException;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.StoredAccountRequest;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConsumedRequest;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;
import jakarta.annotation.Nullable;

import java.util.List;
import java.util.Optional;

/** Accounts on their way to existing (confAccountBlobVerif). */
public class AccountVerifiedService {

    /** What {@link #blockedUntil} answers for a refusal: no date, because no date lifts it. */
    public static final long BLOCKED_UNTIL_LIFTED = Long.MAX_VALUE;

    private final DbManager dbManager;
    // The coffre: the password hash and second-factor key a request holds until it becomes an account
    private final DbManager vault;
    private final AccountVerifiedDataBase accountVerifiedRepository;

    public AccountVerifiedService(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
        this.accountVerifiedRepository = new AccountVerifiedDataBase(dbManager);
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private AppConfig config(String realmId) {
        return AppContext.get().getConfig(realmId);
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
        return file(realmId, email, username, rawPassword, verifiedSecret, role, browserContext, false);
    }

    /**
     * @param byOwner filed by the owner of the address, proven: a refusal they wrote on that realm
     * answered somebody else's request and never holds them out — it stays as written
     */
    private AccountRequest file(String realmId, String email, String username, String rawPassword,
                                @Nullable String verifiedSecret, @Nullable Role role,
                                @Nullable String browserContext, boolean byOwner) {
        AppConfig config = config(realmId);
        Role effectiveRole = (role != null) ? role : Role.USER;
        if (!config.isSelfRegistrationAllowed() && effectiveRole != Role.ADMIN) {
            throw new SelfRegistrationDisabledException("L'inscription publique est désactivée sur ce realm.");
        }
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            throw new IllegalArgumentException("Une adresse e-mail est requise.");
        }

        UserDataBase users = new UserDataBase(dbManager, vault);
        Optional<String> existingIdUser = users.findIdUserByEmail(normalizedEmail);
        if (existingIdUser.isPresent() && users.isRegisteredOnRealm(config.getRealmId(), existingIdUser.get())) {
            throw new IllegalArgumentException("Cet email est déjà inscrit sur ce realm.");
        }
        boolean joinsExistingIdentity = existingIdUser.isPresent();

        Optional<StoredAccountRequest> blocking = accountVerifiedRepository
                .findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail)
                .filter(this::blocksNewRequest)
                .filter(latest -> !(byOwner && latest.refusedByUser() && !latest.refusedByAdmin()));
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
        accountVerifiedRepository.findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail)
                .filter(StoredAccountRequest::isPending)
                .ifPresent(expired -> delete(expired.idRequest(), expired.email()));

        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Un nom d'utilisateur est requis.");
        }
        UserService userService = AppContext.get().getUserService();
        if (userService.existsByUsername(config.getRealmId(), username)) {
            throw new IllegalArgumentException("Le nom d'utilisateur est déjà utilisé dans ce realm.");
        }
        if (!Password.isValid(config.getRealmId(), rawPassword)) {
            throw new IllegalArgumentException("Le mot de passe ne respecte pas les exigences de sécurité.");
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
                effectiveRole.name(), joinsExistingIdentity);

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
            LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest
                    + " sur " + config.getRealmId() + " en attente de l'accord "
                    + (joinsExistingIdentity && config.isAccountVerificationRequired()
                    ? "du propriétaire de l'identité et d'un administrateur du realm."
                    : joinsExistingIdentity ? "du propriétaire de l'identité." : "d'un administrateur du realm."));
        }
        return filed;
    }

    /**
     * Files a registration its owner has already agreed to — an identity asking, from a realm it is
     * logged into, for an account on a realm that validates its registrations: only an administrator
     * of that realm is then awaited. A refusal the owner wrote there — against somebody else's
     * request — does not stand in the way, and stays as written.
     *
     * @throws IllegalArgumentException as {@link #file}, or another request of this address waits on
     * that realm, or an administrator refused it there
     */
    public AccountRequest fileApprovedByUser(String realmId, String email, String username, String rawPassword,
                                             @Nullable String verifiedSecret, @Nullable String browserContext) {
        AccountRequest filed = file(realmId, email, username, rawPassword, verifiedSecret, null, browserContext, true);
        if (filed.alreadyFiled()) {
            throw new IllegalArgumentException(filed.refusedByAdmin()
                    ? "Un administrateur de ce realm a refusé cette adresse : lui seul peut lever ce refus."
                    : "Une demande est déjà en attente pour cette adresse sur ce realm : réglez-la d'abord dans"
                    + " les demandes de possession.");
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
        AccountRequest filed = file(realmId, email, username, rawPassword, verifiedSecret, role, browserContext);
        if (filed.alreadyFiled()) {
            // Nothing was filed: an earlier request is in the way and this answers with it.
            return filed;
        }
        return commit(filed.idRequest(), filed.email());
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

        // Who has to agree was settled at filing (see file): a request nobody has to agree to becomes
        // its account now.
        if (request.awaitsUser() || request.awaitsAdmin()) {
            return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                    StatusAccountInVerify.noVerified, request.requestApprovalUser(), request.requestApprovalAdmin(),
                    null, request.usernameRequested(), request.browserContext(), request.createdAt(),
                    expiryOf(request), false);
        }

        String idUser = createFrom(idRequest, normalizedEmail);
        return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                StatusAccountInVerify.verified, StatusAccountInVerify.verified, StatusAccountInVerify.verified,
                idUser, request.usernameRequested(), request.browserContext(), request.createdAt(),
                expiryOf(request), false);
    }

    // ===== Settling =====

    /**
     * The owner of the address agrees: {@code requestApprovalUser} becomes {@code verified}, and the
     * account is created if that was the last agreement awaited.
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
     * @return the identity the account belongs to, or empty while the owner of the address has still
     * to agree
     * @throws IllegalArgumentException no such request, one already settled or expired, or one that
     * does not wait for an administrator
     */
    public Optional<String> approveByAdmin(String idRequest, String email) {
        return approve(idRequest, email, false);
    }

    /**
     * The host's own provisioning (Admin.registerAdminAccount): the realm's agreement is the host's,
     * given here, and so is the owner's when {@code ownerAgreed} — T10 starting, when nobody can be
     * there to approve and no visitor can have caused the call (StartupWindow).
     *
     * @return the identity the account belongs to, or empty while the owner of the address has
     * still to agree
     */
    public Optional<String> approveByHost(String idRequest, String email, boolean ownerAgreed) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requireNotExpired(requirePending(idRequest, normalizedEmail));
        if (request.awaitsAdmin()) {
            accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.verified);
        }
        if (request.awaitsUser()) {
            if (!ownerAgreed) {
                return Optional.empty();
            }
            accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.verified);
        }
        return Optional.of(createFrom(idRequest, normalizedEmail));
    }

    private Optional<String> approve(String idRequest, String email, boolean byUser) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requireNotExpired(requirePending(idRequest, normalizedEmail));
        if (byUser ? !request.awaitsUser() : !request.awaitsAdmin()) {
            throw new IllegalArgumentException(byUser
                    ? "Cette demande n'attend pas l'accord du titulaire de l'adresse."
                    : "Cette demande n'attend pas l'accord d'un administrateur de ce realm.");
        }
        if (byUser) {
            accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.verified);
        } else {
            accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.verified);
        }

        // Read again: the other agreement may have been given at the same moment.
        StoredAccountRequest now = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Demande de création de compte introuvable."));
        if (now.awaitsUser() || now.awaitsAdmin()) {
            LogAPI.info("AccountVerifiedService", "[T10] Demande " + idRequest + " : accord "
                    + (byUser ? "du propriétaire de l'identité" : "d'un administrateur du realm")
                    + " enregistré, en attente de l'accord "
                    + (now.awaitsUser() ? "du propriétaire de l'identité." : "d'un administrateur du realm."));
            return Optional.empty();
        }
        try {
            return Optional.of(createFrom(idRequest, normalizedEmail));
        } catch (IllegalArgumentException alreadySettled) {
            // Both agreed at the same moment and the other one created the account: it is there.
            Optional<StoredAccountRequest> settled = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest);
            if (settled.isPresent() && settled.get().statusRequest() == StatusAccountInVerify.verified) {
                return new UserDataBase(dbManager, vault).findIdUserByEmail(normalizedEmail);
            }
            throw alreadySettled;
        }
    }

    /**
     * Turns a request every agreement was given to into the account it describes, and returns the
     * identity that account belongs to.
     *
     * @throws IllegalArgumentException no such request, one already handled, or one that expired
     */
    private String createFrom(String idRequest, String normalizedEmail) {
        StoredAccountRequest request = requireNotExpired(requirePending(idRequest, normalizedEmail));
        String blob = accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        return create(new ConsumedRequest(request, unseal(blob)));
    }

    /**
     * The request, unless its delay has passed — then it is deleted on the spot rather than left for
     * the sweep: the row must go, and it must not become an account on the way out.
     */
    private StoredAccountRequest requireNotExpired(StoredAccountRequest request) {
        if (isExpired(request)) {
            delete(request.idRequest(), request.email());
            throw new IllegalArgumentException("Cette demande de création de compte a expiré.");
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
    public ConsumedRequest consumeDetails(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);
        if (!request.awaitsUser()) {
            throw new IllegalArgumentException("Cette demande n'attend pas l'accord du titulaire de l'adresse.");
        }
        // Refused and emptied in one statement: see the repository
        String blob = accountVerifiedRepository.selectAndRefuseByUser(idRequest, normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        LogAPI.info("AccountVerifiedService", "[T10] Détail de la demande " + idRequest
                + " remis à son destinataire : demande refusée tant qu'elle n'est pas explicitement validée.");
        return new ConsumedRequest(request, unseal(blob));
    }

    /**
     * The owner agrees after all, from the detail they read — the one move that undoes the refusal
     * {@link #consumeDetails} wrote. The account is created now, unless an administrator of the realm
     * has still to agree: the request then waits again, with its owner's agreement.
     *
     * @return the identity the account belongs to, or empty while an administrator has still to
     * agree
     * @throws IllegalArgumentException the request is no longer the one the detail was read from
     */
    public Optional<String> approveConsumed(ConsumedRequest consumed) {
        StoredAccountRequest row = accountVerifiedRepository.findRecordNoBlob(consumed.email(), consumed.idRequest())
                .filter(StoredAccountRequest::refusedByUser)
                .filter(request -> !request.isPending())
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        if (row.requestApprovalAdmin() == StatusAccountInVerify.noVerified) {
            accountVerifiedRepository.restoreApprovedByUser(consumed.idRequest(), consumed.email(),
                    seal(consumed.document()));
            LogAPI.info("AccountVerifiedService", "[T10] Demande " + consumed.idRequest()
                    + " : accord du propriétaire de l'identité enregistré après lecture du détail, en attente de"
                    + " l'accord d'un administrateur du realm.");
            return Optional.empty();
        }
        accountVerifiedRepository.updateApprovalUser(consumed.idRequest(), consumed.email(), StatusAccountInVerify.verified);
        return Optional.of(create(consumed));
    }

    /**
     * The owner of the address refuses: the document and everything it put in the vaults go, the row
     * stays as the trace of the refusal, with {@code requestApprovalUser} {@code rejected}.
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
                    ? "Cette demande n'attend pas l'accord du titulaire de l'adresse."
                    : "Cette demande n'attend pas l'accord d'un administrateur de ce realm.");
        }
        accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .map(this::unseal)
                .ifPresent(this::releaseVaultEntries);
        accountVerifiedRepository.clearVaultRefs(idRequest, normalizedEmail);
        if (byUser) {
            accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
        } else {
            accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
        }
        LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest + " refusée par "
                + (byUser ? "le propriétaire de l'identité." : "un administrateur du realm."));
    }

    /**
     * Confirms the refusal already written by {@link #consumeDetails} — the screen says it is done
     * with the copy it held, so the material that copy named is deleted now rather than by the
     * sweep.
     */
    public void rejectConsumed(ConsumedRequest consumed) {
        releaseVaultEntries(consumed.document());
        accountVerifiedRepository.clearVaultRefs(consumed.idRequest(), consumed.email());
    }

    /**
     * The account a consumed request describes, plus the bookkeeping that follows from it — every
     * agreement it needed is already {@code verified} on its row.
     */
    private String create(ConsumedRequest consumed) {
        PendingAccount pending = consumed.document();
        try {
            String idUser = AppContext.get().getUserService().createAccountFromRequest(pending);
            // The vault material is the account's now: forgotten here, never deleted.
            accountVerifiedRepository.clearVaultRefs(consumed.idRequest(), consumed.email());
            LogAPI.info("AccountVerifiedService", "[T10] Demande " + consumed.idRequest()
                    + " validée : compte créé sur " + pending.realmId() + " pour l'identité " + idUser + ".");
            return idUser;
        } catch (RuntimeException failure) {
            // Nobody refused: the account can no longer be created (its identifier was taken while
            // it waited). The request goes, and the address may register again with another one —
            // a refusal here would hold it out of the realm until somebody lifted it.
            releaseVaultEntries(pending);
            accountVerifiedRepository.deleteOneEntry(consumed.idRequest(), consumed.email());
            LogAPI.warn("AccountVerifiedService", "[T10] Demande " + consumed.idRequest() + " supprimée : le compte"
                    + " n'a pas pu être créé sur " + pending.realmId() + " (" + failure.getMessage() + ").");
            throw failure;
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
     * An administrator of the realm takes back a refusal an administrator wrote — never the owner's.
     *
     * @throws IllegalArgumentException the request is not one an administrator refused
     */
    public void reopenByAdmin(String idRequest, String email) {
        reopen(idRequest, email, false);
    }

    private void reopen(String idRequest, String email, boolean byUser) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest row = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte est introuvable."));
        if (byUser ? !row.refusedByUser() : !row.refusedByAdmin()) {
            throw new IllegalArgumentException(byUser
                    ? "Seule une demande que vous avez refusée peut être rouverte par vous."
                    : "Seule une demande refusée par un administrateur de ce realm peut être rouverte ici.");
        }
        if (byUser) {
            accountVerifiedRepository.updateApprovalUser(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        } else {
            accountVerifiedRepository.updateApprovalAdmin(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        }
        LogAPI.info("AccountVerifiedService", "[T10] Refus levé sur la demande " + idRequest + " par "
                + (byUser ? "le propriétaire de l'identité" : "un administrateur du realm")
                + " : l'adresse peut à nouveau s'inscrire sur " + row.realmId() + ".");
    }

    /** Deletes a request still waiting, and everything it put in the vaults. */
    public void delete(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        Optional<StoredAccountRequest> row = accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail);
        if (row.isEmpty()) {
            return;
        }
        if (!row.get().isPending()) {
            throw new IllegalArgumentException("Une demande déjà traitée est conservée : elle ne se supprime pas.");
        }
        deleteRow(row.get());
    }

    /** Every request filed for this address — part of erasing what belongs to it (see Rgpd). */
    public void deleteAllVerificationRequestsForEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        for (StoredAccountRequest request : accountVerifiedRepository.findAllWithBlobForEmail(normalizedEmail)) {
            deleteRow(request);
        }
    }

    /** The row and its vault material, whatever its status — the callers above decide who may. */
    private void deleteRow(StoredAccountRequest row) {
        Optional<PendingAccount> document = Optional.ofNullable(row.blobAccount()).map(this::unseal);
        // The row first, then what it named in the coffre (read above): a failure between the two
        // leaves orphans there, which VaultOrphanSweep removes — never a row naming an entry gone.
        accountVerifiedRepository.deleteOneEntry(row.idRequest(), row.email());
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
    }

    /**
     * Deletes every request of one realm still waiting past the delay its host set, documents and
     * vault entries included — what makes that delay a maximum rather than a wish.
     */
    public int deleteExpired(String realmId) {
        AppConfig config = config(realmId);
        long threshold = System.currentTimeMillis() - config.getAccountRequestMaxKeep().getMillis();
        List<StoredAccountRequest> expired = accountVerifiedRepository.findExpiredPending(config.getRealmId(), threshold);
        for (StoredAccountRequest request : expired) {
            deleteRow(request);
        }
        if (!expired.isEmpty()) {
            LogAPI.info("AccountVerifiedService", "[T10] " + expired.size()
                    + " demande(s) de création de compte supprimée(s) sur " + config.getRealmId()
                    + " : durée maximale de conservation atteinte.");
        }
        return expired.size();
    }

    /**
     * Deletes the vault material of settled requests nobody came back to — a detail read and then
     * abandoned, whose only copy died with its session.
     */
    public int releaseAbandonedVaultMaterial(String realmId) {
        AppConfig config = config(realmId);
        long threshold = System.currentTimeMillis() - config.getSessionTimeout().getMillis();
        List<StoredAccountRequest> abandoned = accountVerifiedRepository
                .findAbandonedVaultMaterial(config.getRealmId(), threshold);
        for (StoredAccountRequest request : abandoned) {
            // The references first, then the entries: never a row naming an entry that is gone.
            accountVerifiedRepository.clearVaultRefs(request.idRequest(), request.email());
            if (request.passwordHashRef() != null) {
                new HashVaultDataBase(vault).delete(request.passwordHashRef());
            }
            if (request.secretVaultRef() != null) {
                GlobalEncryptCipher.deleteVaultKey(vault, request.secretVaultRef());
            }
        }
        if (!abandoned.isEmpty()) {
            LogAPI.info("AccountVerifiedService", "[T10] " + abandoned.size()
                    + " demande(s) réglée(s) sur " + config.getRealmId()
                    + " : matériel de coffre abandonné supprimé.");
        }
        return abandoned.size();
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

    /** The requests of one realm waiting for an administrator's agreement — an administrator's list. */
    public List<StoredAccountRequest> getAwaitingAdminForRealm(String realmId) {
        return alive(accountVerifiedRepository.findAwaitingAdminForRealm(realmId));
    }

    /**
     * The refusals an administrator wrote on one realm — they never expire on their own, and only an
     * administrator lifts them.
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
     * One hash pass, as a login on an unknown address costs.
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
        return expiryOf(config(request.realmId()), request.createdAt());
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
                .orElseThrow(() -> new IllegalArgumentException("Demande de création de compte introuvable."));
        if (!request.isPending()) {
            throw new IllegalArgumentException("Cette demande de création de compte a déjà été traitée.");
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
        return SecretCipher.seal(ModelUnify.exportModel(ParameterExport.builder(pending)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build()));
    }

    private PendingAccount unseal(String blob) {
        PendingAccount pending = ModelUnify.importData(
                ParameterImport.builder(SecretCipher.unseal(blob), PendingAccount.class).build());
        if (pending == null) {
            throw new IllegalStateException("[T10] Document de demande de création de compte illisible.");
        }
        return pending;
    }
}
