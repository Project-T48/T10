package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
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

    private final AccountDbManager dbManager;
    private final AccountVerifiedDataBase accountVerifiedRepository;

    public AccountVerifiedService(AccountDbManager dbManager) {
        this.dbManager = dbManager;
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
        AppConfig config = config(realmId);
        Role effectiveRole = (role != null) ? role : Role.USER;
        if (!config.isSelfRegistrationAllowed() && effectiveRole != Role.ADMIN) {
            throw new SelfRegistrationDisabledException("L'inscription publique est désactivée sur ce realm.");
        }
        String normalizedEmail = normalizeEmail(email);
        if (normalizedEmail == null || normalizedEmail.isBlank()) {
            throw new IllegalArgumentException("Une adresse e-mail est requise.");
        }

        UserDataBase users = new UserDataBase(dbManager);
        Optional<String> existingIdUser = users.findIdUserByEmail(normalizedEmail);
        if (existingIdUser.isPresent() && users.isRegisteredOnRealm(config.getRealmId(), existingIdUser.get())) {
            throw new IllegalArgumentException("Cet email est déjà inscrit sur ce realm.");
        }
        boolean joinsExistingIdentity = existingIdUser.isPresent();

        Optional<StoredAccountRequest> blocking = accountVerifiedRepository
                .findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail)
                .filter(this::blocksNewRequest);
        if (blocking.isPresent()) {
            StoredAccountRequest previous = blocking.get();
            // blockedUntil, not expiryOf: what the visitor is owed is the date they may file again,
            // and for a refused request that is counted from the refusal, not from the filing.
            return new AccountRequest(previous.idRequest(), previous.realmId(), previous.email(),
                    previous.statusRequest(), null, previous.usernameRequested(), previous.browserContext(),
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
        String passwordIdHash = PasswordHasher.hash(dbManager, rawPassword,
                policy.passwordHashLevel(), policy.passwordHashType());
        String encryptedSecret = GlobalEncryptCipher.encrypt(dbManager, verifiedSecret,
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);

        PendingAccount pending = new PendingAccount(config.getRealmId(), normalizedEmail, username,
                passwordIdHash, encryptedSecret,
                encryptedSecret != null ? GlobalEncryptCipher.DEFAULT_LEVEL.name() : null,
                encryptedSecret != null ? GlobalEncryptCipher.DEFAULT_ALGO.name() : null,
                effectiveRole.name(), joinsExistingIdentity);

        String idRequest = RandomText.generate(Length.idMedium);
        long now = System.currentTimeMillis();
        accountVerifiedRepository.insert(new StoredAccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                seal(pending), StatusAccountInVerify.noVerified, username, browserContext,
                passwordIdHash, GlobalEncryptCipher.vaultRefOf(encryptedSecret), now, null));

        AccountRequest filed = new AccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                StatusAccountInVerify.noVerified, null, username, browserContext, now, expiryOf(config, now), false);
        if (joinsExistingIdentity || config.isAccountVerificationRequired()) {
            LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest
                    + " sur " + config.getRealmId() + " en attente de validation"
                    + (joinsExistingIdentity ? " par le propriétaire de l'identité." : "."));
        }
        return filed;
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
        AppConfig config = config(request.realmId());
        PendingAccount document = readDocument(idRequest, normalizedEmail);

        boolean waits = config.isAccountVerificationRequired()
                || (document != null && document.joinsExistingIdentity());
        if (waits) {
            return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                    StatusAccountInVerify.noVerified, null, request.usernameRequested(),
                    request.browserContext(), request.createdAt(), expiryOf(request), false);
        }

        String idUser = validate(idRequest, normalizedEmail);
        return new AccountRequest(idRequest, request.realmId(), normalizedEmail,
                StatusAccountInVerify.verified, idUser, request.usernameRequested(),
                request.browserContext(), request.createdAt(), expiryOf(request), false);
    }

    /**
     * The sealed document of a request still waiting, or {@code null} when it no longer holds one.
     */
    private PendingAccount readDocument(String idRequest, String normalizedEmail) {
        return accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail)
                .map(StoredAccountRequest::blobAccount)
                .map(this::unseal)
                .orElse(null);
    }

    // ===== Settling =====

    /**
     * Turns a waiting request into the account it describes, and returns the identity that account
     * belongs to.
     *
     * @throws IllegalArgumentException no such request, one already handled, or one that expired
     */
    public String validate(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);
        if (isExpired(request)) {
            // Deleted on the spot rather than left for the sweep: the delay has passed, so the row
            // must go, and it must not become an account on the way out.
            delete(idRequest, normalizedEmail);
            throw new IllegalArgumentException("Cette demande de création de compte a expiré.");
        }

        String blob = accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        return create(new ConsumedRequest(request, unseal(blob)));
    }

    /**
     * Shows a request's detail to the owner of the address, and refuses it in the same move: the
     * row becomes {@link StatusAccountInVerify#rejected} and its document leaves the table.
     *
     * @throws IllegalArgumentException no such request, or one already settled
     */
    public ConsumedRequest consumeDetails(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest request = requirePending(idRequest, normalizedEmail);
        // Refused and emptied in one statement: see the repository
        String blob = accountVerifiedRepository
                .selectAndSettleBlob(idRequest, normalizedEmail, StatusAccountInVerify.rejected)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        LogAPI.info("AccountVerifiedService", "[T10] Détail de la demande " + idRequest
                + " remis à son destinataire : demande refusée tant qu'elle n'est pas explicitement validée.");
        return new ConsumedRequest(request, unseal(blob));
    }

    /**
     * Creates the account of a request whose detail was read — the one move that undoes the refusal
     * {@link #consumeDetails} wrote.
     */
    public String validateConsumed(ConsumedRequest consumed) {
        return create(consumed);
    }

    /**
     * Refuses a waiting request, for good: the document and everything it put in the vaults go, the
     * row stays as the trace of the refusal.
     */
    public void reject(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        requirePending(idRequest, normalizedEmail);
        accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .map(this::unseal)
                .ifPresent(this::releaseVaultEntries);
        accountVerifiedRepository.clearVaultRefs(idRequest, normalizedEmail);
        accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
        LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest + " refusée.");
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

    /** The account a consumed request describes, plus the bookkeeping that follows from it. */
    private String create(ConsumedRequest consumed) {
        PendingAccount pending = consumed.document();
        try {
            String idUser = AppContext.get().getUserService().createAccountFromRequest(pending);
            accountVerifiedRepository.updateStatut(consumed.idRequest(), consumed.email(), StatusAccountInVerify.verified);
            // The vault material is the account's now: forgotten here, never deleted.
            accountVerifiedRepository.clearVaultRefs(consumed.idRequest(), consumed.email());
            LogAPI.info("AccountVerifiedService", "[T10] Demande " + consumed.idRequest()
                    + " validée : compte créé sur " + pending.realmId() + " pour l'identité " + idUser + ".");
            return idUser;
        } catch (RuntimeException failure) {
            accountVerifiedRepository.updateStatut(consumed.idRequest(), consumed.email(), StatusAccountInVerify.rejected);
            // The document is gone, so its vault entries lead to nothing any more.
            releaseVaultEntries(pending);
            accountVerifiedRepository.clearVaultRefs(consumed.idRequest(), consumed.email());
            throw failure;
        }
    }

    // ===== Deleting =====

    /**
     * Takes back a refusal, so that address may register on that realm again.
     *
     * @throws IllegalArgumentException the request is not one that was refused
     */
    public void reopen(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        StoredAccountRequest row = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte est introuvable."));
        if (!row.isRejected()) {
            throw new IllegalArgumentException("Seule une demande refusée peut être rouverte.");
        }
        accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        LogAPI.info("AccountVerifiedService", "[T10] Refus levé sur la demande " + idRequest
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
        document.ifPresent(account -> GlobalEncryptCipher.deleteVaultEntry(dbManager, account.twoFactorSecret()));
        if (document.isEmpty() && row.secretVaultRef() != null) {
            // Document already consumed: the reference on the row is what is left to find the key
            // by.
            GlobalEncryptCipher.deleteVaultKey(dbManager, row.secretVaultRef());
        }
        accountVerifiedRepository.deleteOneEntry(row.idRequest(), row.email());
        String idHash = document.map(PendingAccount::passwordIdHash).orElse(row.passwordHashRef());
        if (idHash != null) {
            new HashVaultDataBase(dbManager).delete(idHash);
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
            if (request.passwordHashRef() != null) {
                new HashVaultDataBase(dbManager).delete(request.passwordHashRef());
            }
            if (request.secretVaultRef() != null) {
                GlobalEncryptCipher.deleteVaultKey(dbManager, request.secretVaultRef());
            }
            accountVerifiedRepository.clearVaultRefs(request.idRequest(), request.email());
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

    /** The requests still waiting for this address, whichever realm they were filed on. */
    public List<StoredAccountRequest> getPendingForEmail(String email) {
        return alive(accountVerifiedRepository.findPendingForEmail(normalizeEmail(email)));
    }

    /** The requests still waiting on one realm — an administrator's list. */
    public List<StoredAccountRequest> getPendingForRealm(String realmId) {
        return alive(accountVerifiedRepository.findPendingForRealm(realmId));
    }

    /** The refusals holding an address out of one realm — they never expire on their own. */
    public List<StoredAccountRequest> getRefusedForRealm(String realmId) {
        return accountVerifiedRepository.findRefusedForRealm(realmId);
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
                .map(request -> PasswordHasher.verify(dbManager, rawPassword != null ? rawPassword : "",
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
        GlobalEncryptCipher.deleteVaultEntry(dbManager, pending.twoFactorSecret());
        if (pending.passwordIdHash() != null) {
            new HashVaultDataBase(dbManager).delete(pending.passwordIdHash());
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
