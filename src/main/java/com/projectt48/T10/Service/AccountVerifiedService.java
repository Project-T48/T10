package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.AccountVerifiedDbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.interfaces.SelfRegistrationDisabledException;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountCheckVerif;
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

/**
 * Accounts on their way to existing (confAccountBlobVerif).
 * <p>
 * A registration no longer writes an account: it files a request here, holding everything needed to
 * build that account later as one sealed document (see PendingAccount). The account appears when the
 * request is validated — and this class decides only WHAT each move does, never who is entitled to
 * it: that belongs to api.Accounts and api.Admin, which know the session.
 * <p>
 * <b>Kept, and deleted.</b> A request still waiting is deleted once it has spent the longest its
 * realm allows (AutomaticDeleteVerifiedAccount) — that delay is not a wish, the row must be gone.
 * A request that was settled, validated or refused, is <b>kept</b>: it is the trace of what happened
 * to an address on a realm, it holds nothing usable, and only an erasure of the address itself
 * (Rgpd) takes it away. Only a waiting request is ever deleted, which is also what keeps this rule
 * true of any status added later.
 * <p>
 * <b>Filing once.</b> An address files one request per realm, and what blocks a second one depends
 * on who has decided what. A <b>waiting</b> request blocks until its delay runs out: nobody has
 * decided anything, so time decides. A <b>refused</b> one blocks with no end date, and only the
 * owner of the address lifts it ({@link #reopen}): a delay would mean that filing against somebody's
 * address costs nothing but patience, while each refusal costs them a rescue key. A <b>validated</b>
 * one blocks nothing, since what stops a registration there is the account itself.
 * <p>
 * <b>Refusing first.</b> Showing a request's detail to the owner of the address ({@link
 * #consumeDetails}) writes the refusal and takes the document out of the table in the same move. The
 * only copy left is the one the screen holds, so everything that interrupts — a window closed, a
 * session lost, a server restarted — leaves the request refused. Nothing has to be remembered, and
 * no attention is relied on.
 */
public class AccountVerifiedService {

    /**
     * What {@link #blockedUntil} answers for a refusal: no date, because no date lifts it. Compared
     * against the clock like any other, so nothing has to know it is a special value — but nothing
     * should print it either, and callers branch on the status instead (see AccountRequest).
     */
    public static final long BLOCKED_UNTIL_LIFTED = Long.MAX_VALUE;

    private final AccountDbManager dbManager;
    private final AccountVerifiedDbManager accountVerifiedRepository;

    public AccountVerifiedService(AccountDbManager dbManager) {
        this.dbManager = dbManager;
        this.accountVerifiedRepository = new AccountVerifiedDbManager(dbManager);
    }

    private static String normalizeEmail(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    private AppConfig config(String realmId) {
        return AppContext.get().getConfig(realmId);
    }

    // ===== Filing =====

    /**
     * Writes the document a registration becomes, and <b>stops there</b>: no account, whatever the
     * realm's rules — that decision belongs to {@link #commit}.
     * <p>
     * What it touches is the request row and the two vault entries the document names: the hash of
     * the password, and the key of the second-factor secret when one was set up. Both are referenced
     * on the row ({@code passwordHashRef}, {@code secretVaultRef}), which is what lets
     * {@link #delete} take them away with it. Nothing is written to {@code confUser},
     * {@code confUserRealm}, {@code confUserRole}, {@code userKey} or anything else an account owns.
     * <p>
     * That is what makes a registration composed over several steps take-backable: going back
     * destroys a document and its vault entries, and leaves no half-built account behind — not even
     * a second-factor secret sitting in the vault with nothing to belong to.
     *
     * @param role           the role the account gets, {@code null} for {@link Role#USER}
     * @param browserContext what the browser declared, for the owner of the address to read later
     *                       (see BrowserContext) — {@code null} for a registration made by code
     * @throws SelfRegistrationDisabledException the realm does not take sign-ups
     * @throws IllegalArgumentException          missing username, one already taken on this realm, a
     *                                           password the realm refuses, or this address already
     *                                           has an account there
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

        Optional<AccountCheckVerif> blocking = accountVerifiedRepository
                .findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail)
                .filter(this::blocksNewRequest);
        if (blocking.isPresent()) {
            AccountCheckVerif previous = blocking.get();
            // blockedUntil, not expiryOf: what the visitor is owed is the date they may file again,
            // and for a refused request that is counted from the refusal, not from the filing. The
            // two coincide only while a request is still waiting (see AccountRequest#expiresAt).
            return new AccountRequest(previous.idRequest(), previous.realmId(), previous.email(),
                    previous.statusRequest(), null, previous.usernameRequested(), previous.browserContext(),
                    previous.createdAt(), blockedUntil(previous), true);
        }
        // A waiting request that has run out of its delay is deleted here rather than waited for: the
        // address is free again exactly when the setting says it is, not when the sweep next runs.
        accountVerifiedRepository.findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail)
                .filter(AccountCheckVerif::isPending)
                .ifPresent(expired -> delete(expired.idRequest(), expired.email()));

        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Un nom d'utilisateur est requis.");
        }
        User userService = AppContext.get().getUserService();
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

        String idRequest = IdUtil.generate(Length.idMedium);
        long now = System.currentTimeMillis();
        accountVerifiedRepository.insert(new AccountCheckVerif(idRequest, config.getRealmId(), normalizedEmail,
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
     * <p>
     * Exactly {@link #file} followed by {@link #commit}, which is what this method always did: the
     * two halves are now separable, for a screen that composes a registration over several steps and
     * must be able to take it back before anything exists.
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
     * <p>
     * <b>The one place a registration becomes real.</b> Filing writes a document and nothing else
     * (see {@link #file}); this is where {@code confUser}, {@code confUserRealm} and the rest are
     * written, and it is the caller's to time. A screen that composes a registration over several
     * steps calls it once, at the end, so that going back destroys a document rather than trying to
     * unpick an account.
     * <p>
     * It decides nothing the filing did not already settle: a registration on an address that is
     * already an identity waits for its owner, a realm that confirms its sign-ups waits for an
     * administrator, and everything else becomes an account here. That is why the decision lives in
     * the service rather than in the screen — a screen guessing it would be a second opinion.
     *
     * @return what the request has become: {@code verified} with the identity, or {@code noVerified}
     *         and still waiting
     * @throws IllegalArgumentException no such request, one already settled, or one past its delay
     */
    public AccountRequest commit(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        AccountCheckVerif request = requirePending(idRequest, normalizedEmail);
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

    /** The sealed document of a request still waiting, or {@code null} when it no longer holds one. */
    private PendingAccount readDocument(String idRequest, String normalizedEmail) {
        return accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail)
                .map(AccountCheckVerif::blobAccount)
                .map(this::unseal)
                .orElse(null);
    }

    // ===== Settling =====

    /**
     * Turns a waiting request into the account it describes, and returns the identity that account
     * belongs to. The document is consumed on the way — a request becomes an account once.
     * <p>
     * A request that can no longer become an account (the username was taken while it waited, the
     * realm stopped taking sign-ups) is marked {@link StatusAccountInVerify#rejected} and the failure
     * is raised: its owner is told what happened instead of finding a request that stays there.
     *
     * @throws IllegalArgumentException no such request, one already handled, or one that expired
     */
    public String validate(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        AccountCheckVerif request = requirePending(idRequest, normalizedEmail);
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
     * Shows a request's detail to the owner of the address, and refuses it in the same move: the row
     * becomes {@link StatusAccountInVerify#rejected} and its document leaves the table. What comes
     * back is the only copy left — see {@link ConsumedRequest}, and the class javadoc for why this
     * order and not the other.
     *
     * @throws IllegalArgumentException no such request, or one already settled
     */
    public ConsumedRequest consumeDetails(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        AccountCheckVerif request = requirePending(idRequest, normalizedEmail);
        // Refused and emptied in one statement: see the repository — a document out of a row that
        // still says "waiting" would be a request nobody could ever settle.
        String blob = accountVerifiedRepository
                .selectAndSettleBlob(idRequest, normalizedEmail, StatusAccountInVerify.rejected)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        LogAPI.info("AccountVerifiedService", "[T10] Détail de la demande " + idRequest
                + " remis à son destinataire : demande refusée tant qu'elle n'est pas explicitement validée.");
        return new ConsumedRequest(request, unseal(blob));
    }

    /**
     * Creates the account of a request whose detail was read — the one move that undoes the refusal
     * {@link #consumeDetails} wrote. Only the screen holding that copy can call it.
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
     * with the copy it held, so the material that copy named is deleted now rather than by the sweep.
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
     * <p>
     * The one way a refusal is lifted, and it belongs to whoever wrote it — the owner of the
     * address. Time never lifts it: see the class javadoc for why that asymmetry matters.
     * <p>
     * The row is <b>kept</b>, with a status saying it was reopened: what was filed and refused there
     * stays readable, and a new registration files a new row beside it. There is nothing left to
     * release — a refused request gave up its document and its vault material when it was refused
     * ({@link #reject}, {@link #rejectConsumed}).
     *
     * @throws IllegalArgumentException the request is not one that was refused
     */
    public void reopen(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        AccountCheckVerif row = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte est introuvable."));
        if (!row.isRejected()) {
            throw new IllegalArgumentException("Seule une demande refusée peut être rouverte.");
        }
        accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.reopened);
        LogAPI.info("AccountVerifiedService", "[T10] Refus levé sur la demande " + idRequest
                + " : l'adresse peut à nouveau s'inscrire sur " + row.realmId() + ".");
    }

    /**
     * Deletes a request still waiting, and everything it put in the vaults.
     * <p>
     * Only a waiting request: a settled one is the trace of what happened and is kept (see the class
     * javadoc). An address erased entirely goes through
     * {@link #deleteAllVerificationRequestsForEmail} instead, which is not bound by that.
     * <p>
     * Order, as everywhere in T10: the encryption key before the row it belongs to — the row's
     * document is the only thing naming that key — and the password hash after it, so a failure
     * midway never leaves a row pointing at a hash that is gone.
     */
    public void delete(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        Optional<AccountCheckVerif> row = accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail);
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
        for (AccountCheckVerif request : accountVerifiedRepository.findAllWithBlobForEmail(normalizedEmail)) {
            deleteRow(request);
        }
    }

    /** The row and its vault material, whatever its status — the callers above decide who may. */
    private void deleteRow(AccountCheckVerif row) {
        Optional<PendingAccount> document = Optional.ofNullable(row.blobAccount()).map(this::unseal);
        document.ifPresent(account -> GlobalEncryptCipher.deleteVaultEntry(dbManager, account.twoFactorSecret()));
        if (document.isEmpty() && row.secretVaultRef() != null) {
            // Document already consumed: the reference on the row is what is left to find the key by.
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
     * vault entries included — what makes that delay a maximum rather than a wish. Returns how many
     * were removed.
     */
    public int deleteExpired(String realmId) {
        AppConfig config = config(realmId);
        long threshold = System.currentTimeMillis() - config.getAccountRequestMaxKeep().getMillis();
        List<AccountCheckVerif> expired = accountVerifiedRepository.findExpiredPending(config.getRealmId(), threshold);
        for (AccountCheckVerif request : expired) {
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
     * abandoned, whose only copy died with its session. The rows stay; what they still named in the
     * vaults does not.
     * <p>
     * The window is the realm's own session lifetime: the choice belongs to the session that opened
     * the detail, so once that session could no longer exist, neither can its copy.
     */
    public int releaseAbandonedVaultMaterial(String realmId) {
        AppConfig config = config(realmId);
        long threshold = System.currentTimeMillis() - config.getSessionTimeout().getMillis();
        List<AccountCheckVerif> abandoned = accountVerifiedRepository
                .findAbandonedVaultMaterial(config.getRealmId(), threshold);
        for (AccountCheckVerif request : abandoned) {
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
     * <p>
     * A waiting request past its delay is left out rather than waited for: the delay says how long it
     * exists. A settled one is always answered — it is kept for exactly that.
     */
    public Optional<AccountCheckVerif> getRecordNoBlob(String email, String idRequest) {
        return accountVerifiedRepository.findRecordNoBlob(normalizeEmail(email), idRequest)
                .filter(this::stillExists);
    }

    public Optional<StatusAccountInVerify> getStatus(String email, String idRequest) {
        return getRecordNoBlob(email, idRequest).map(AccountCheckVerif::statusRequest);
    }

    /** Every request of this address, settled ones included, newest first. */
    public List<AccountCheckVerif> getAllRecordsNoBlobForEmail(String email) {
        return alive(accountVerifiedRepository.findListRecordNoBlob(normalizeEmail(email)));
    }

    /** The requests still waiting for this address, whichever realm they were filed on. */
    public List<AccountCheckVerif> getPendingForEmail(String email) {
        return alive(accountVerifiedRepository.findPendingForEmail(normalizeEmail(email)));
    }

    /** The requests still waiting on one realm — an administrator's list. */
    public List<AccountCheckVerif> getPendingForRealm(String realmId) {
        return alive(accountVerifiedRepository.findPendingForRealm(realmId));
    }

    /** Every realm a request was ever filed for — including realms no longer registered. */
    public List<String> realmIdsWithRequests() {
        return accountVerifiedRepository.findAllRealmIds();
    }

    /** When a waiting request is deleted — epoch millis. */
    public long expiryOf(AccountCheckVerif request) {
        return expiryOf(config(request.realmId()), request.createdAt());
    }

    /**
     * Until when this request stops another registration of the same address on the same realm — see
     * the class javadoc. 0 for a request that blocks nothing.
     */
    public long blockedUntil(AccountCheckVerif request) {
        return switch (request.statusRequest()) {
            case noVerified -> expiryOf(request);
            // Waiting does not undo a refusal — see the class javadoc.
            case rejected -> BLOCKED_UNTIL_LIFTED;
            // The account exists: what stops a registration there is the account, not this row — and
            // an account since deleted must not keep its address out of the realm for good.
            case verified -> 0;
            // The refusal was taken back: the row is kept as a trace and stops standing in the way.
            case reopened -> 0;
        };
    }

    private boolean blocksNewRequest(AccountCheckVerif request) {
        return blockedUntil(request) > System.currentTimeMillis();
    }

    private static long expiryOf(AppConfig config, long createdAt) {
        return createdAt + config.getAccountRequestMaxKeep().getMillis();
    }

    private boolean isExpired(AccountCheckVerif request) {
        return request.isPending() && expiryOf(request) <= System.currentTimeMillis();
    }

    /** A settled request always exists; a waiting one only until its delay runs out. */
    private boolean stillExists(AccountCheckVerif request) {
        return !isExpired(request);
    }

    private List<AccountCheckVerif> alive(List<AccountCheckVerif> requests) {
        return requests.stream().filter(this::stillExists).toList();
    }

    private AccountCheckVerif requirePending(String idRequest, String normalizedEmail) {
        AccountCheckVerif request = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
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
