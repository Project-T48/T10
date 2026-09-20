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
 * request is validated — and this class decides only WHAT validating does, never who is entitled to
 * it: that belongs to api.Accounts, which knows the session.
 * <p>
 * Three things follow from filing before creating:
 * <ul>
 *   <li>an address already known on another realm no longer joins that identity because somebody
 *       typed it — the request waits for its owner (see Accounts#approveAccountRequest);</li>
 *   <li>a realm can require every registration to be confirmed before it becomes an account
 *       ({@code AppConfig#withAccountVerification}) — the host confirms the address its own way and
 *       calls {@link #validate};</li>
 *   <li>nothing waits forever: the host sets how long a request may be kept at all
 *       (AutomaticDeleteVerifiedAccount), past which it is deleted with its vault entries (see
 *       AccountRequestPurge) and refused everywhere until it is.</li>
 * </ul>
 * A realm that asks for no confirmation, for an address nobody else uses, validates the request in
 * the same call — the visitor sees what they always saw, and the creation still left its trace here.
 */
public class AccountVerifiedService {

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

    /**
     * Files a registration, and validates it straight away when nothing has to be confirmed — see
     * the class javadoc for which of the two happens.
     * <p>
     * <b>An address registers once on a realm.</b> A second attempt files nothing at all: it
     * answers with the request already there, waiting or refused, and the screen says which (see
     * AccountRequest#alreadyFiled). Nobody retries with another username, nobody piles up documents
     * against an address that is not theirs, and the person whose address it is is asked once. What
     * lifts it is the delay: once the request is deleted, the address may register again.
     *
     * @param role the role the account gets, {@code null} for {@link Role#USER}
     * @throws SelfRegistrationDisabledException the realm does not take sign-ups
     * @throws IllegalArgumentException          missing username, one already taken on this realm, a
     *                                           password the realm refuses, or this address already
     *                                           has an account there
     */
    public AccountRequest submit(String realmId, String email, String username, String rawPassword,
                                 @Nullable String verifiedSecret, @Nullable Role role) {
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

        // Asked and answered — unless the delay has run out on it, in which case it no longer
        // exists: deleted here rather than waited for, so the address is free again exactly when
        // the setting says it is, not when the sweep next happens to run.
        Optional<AccountCheckVerif> alreadyFiled = accountVerifiedRepository
                .findLatestForRealmAndEmail(config.getRealmId(), normalizedEmail);
        if (alreadyFiled.isPresent()) {
            AccountCheckVerif previous = alreadyFiled.get();
            if (isExpired(previous)) {
                delete(previous.idRequest(), previous.email());
            } else {
                return new AccountRequest(previous.idRequest(), previous.realmId(), previous.email(),
                        previous.statusRequest(), null, previous.createdAt(), expiryOf(previous), true);
            }
        }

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
                seal(pending), StatusAccountInVerify.noVerified, now, null));

        if (joinsExistingIdentity || config.isAccountVerificationRequired()) {
            LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest
                    + " sur " + config.getRealmId() + " en attente de validation"
                    + (joinsExistingIdentity ? " par le propriétaire de l'identité." : "."));
            return new AccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                    StatusAccountInVerify.noVerified, null, now, expiryOf(config, now), false);
        }

        String idUser = validate(idRequest, normalizedEmail);
        return new AccountRequest(idRequest, config.getRealmId(), normalizedEmail,
                StatusAccountInVerify.verified, idUser, now, expiryOf(config, now), false);
    }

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
        AccountCheckVerif request = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Demande de création de compte introuvable."));
        if (!request.isPending()) {
            throw new IllegalArgumentException("Cette demande de création de compte a déjà été traitée.");
        }
        if (isExpired(request)) {
            // Deleted on the spot rather than left for the sweep: the delay has passed, so the row
            // must go, and it must not become an account on the way out.
            delete(idRequest, normalizedEmail);
            throw new IllegalArgumentException("Cette demande de création de compte a expiré.");
        }

        String blob = accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .orElseThrow(() -> new IllegalArgumentException("Cette demande de création de compte a déjà été traitée."));
        PendingAccount pending = unseal(blob);

        try {
            String idUser = AppContext.get().getUserService().createAccountFromRequest(pending);
            accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.verified);
            LogAPI.info("AccountVerifiedService", "[T10] Demande " + idRequest + " validée : compte créé sur "
                    + pending.realmId() + " pour l'identité " + idUser + ".");
            return idUser;
        } catch (RuntimeException failure) {
            accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
            // The document is gone, so its vault entries lead to nothing any more.
            releaseVaultEntries(pending);
            throw failure;
        }
    }

    /** Refuses a waiting request — by its owner, or by an administrator of the realm. */
    public void reject(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        AccountCheckVerif request = accountVerifiedRepository.findRecordNoBlob(normalizedEmail, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("Demande de création de compte introuvable."));
        if (!request.isPending()) {
            throw new IllegalArgumentException("Cette demande de création de compte a déjà été traitée.");
        }
        accountVerifiedRepository.selectAndDeleteBlob(idRequest, normalizedEmail)
                .map(this::unseal)
                .ifPresent(this::releaseVaultEntries);
        accountVerifiedRepository.updateStatut(idRequest, normalizedEmail, StatusAccountInVerify.rejected);
        LogAPI.info("AccountVerifiedService", "[T10] Demande de création de compte " + idRequest + " refusée.");
    }

    /**
     * Deletes a request and everything it put in the vaults.
     * <p>
     * Order, as everywhere in T10: the encryption key before the row it belongs to — the row's
     * document is the only thing naming that key — and the password hash after it, so a failure
     * midway never leaves a row pointing at a hash that is gone.
     */
    public void delete(String idRequest, String email) {
        String normalizedEmail = normalizeEmail(email);
        Optional<PendingAccount> pending = accountVerifiedRepository.findWithBlob(idRequest, normalizedEmail)
                .map(AccountCheckVerif::blobAccount)
                .map(this::unseal);
        pending.ifPresent(account -> GlobalEncryptCipher.deleteVaultEntry(dbManager, account.twoFactorSecret()));
        accountVerifiedRepository.deleteOneEntry(idRequest, normalizedEmail);
        pending.map(PendingAccount::passwordIdHash)
                .ifPresent(idHash -> new HashVaultDataBase(dbManager).delete(idHash));
    }

    /** Every request filed for this address — part of erasing what belongs to it (see Rgpd). */
    public void deleteAllVerificationRequestsForEmail(String email) {
        String normalizedEmail = normalizeEmail(email);
        for (AccountCheckVerif request : accountVerifiedRepository.findAllWithBlobForEmail(normalizedEmail)) {
            delete(request.idRequest(), request.email());
        }
    }

    /**
     * One request as screens and the API see it — without its document, and empty once its delay
     * has passed.
     * <p>
     * Every read below leaves an expired request out rather than waiting for the sweep to come
     * round: the delay says how long the request exists, so past it there is nothing to answer,
     * whichever of the two happens first.
     */
    public Optional<AccountCheckVerif> getRecordNoBlob(String email, String idRequest) {
        return accountVerifiedRepository.findRecordNoBlob(normalizeEmail(email), idRequest)
                .filter(request -> !isExpired(request));
    }

    public Optional<StatusAccountInVerify> getStatus(String email, String idRequest) {
        return getRecordNoBlob(email, idRequest).map(AccountCheckVerif::statusRequest);
    }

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

    private List<AccountCheckVerif> alive(List<AccountCheckVerif> requests) {
        return requests.stream().filter(request -> !isExpired(request)).toList();
    }

    /** When this request is deleted, validated or not — epoch millis. */
    public long expiryOf(AccountCheckVerif request) {
        return expiryOf(config(request.realmId()), request.createdAt());
    }

    private static long expiryOf(AppConfig config, long createdAt) {
        return createdAt + config.getAccountRequestMaxKeep().getMillis();
    }

    private boolean isExpired(AccountCheckVerif request) {
        return expiryOf(request) <= System.currentTimeMillis();
    }

    /**
     * Deletes every request of one realm past the delay its host set, documents and vault entries
     * included — what makes that delay a maximum rather than a wish. Returns how many were removed.
     * Called by the sweep (AccountRequestPurge), and by anything that wants it run now.
     */
    public int deleteExpired(String realmId) {
        AppConfig config = config(realmId);
        long threshold = System.currentTimeMillis() - config.getAccountRequestMaxKeep().getMillis();
        List<AccountCheckVerif> expired = accountVerifiedRepository.findExpired(config.getRealmId(), threshold);
        for (AccountCheckVerif request : expired) {
            delete(request.idRequest(), request.email());
        }
        if (!expired.isEmpty()) {
            LogAPI.info("AccountVerifiedService", "[T10] " + expired.size()
                    + " demande(s) de création de compte supprimée(s) sur " + config.getRealmId()
                    + " : durée maximale de conservation atteinte.");
        }
        return expired.size();
    }

    /** Every realm a request was ever filed for — including realms no longer registered. */
    public List<String> realmIdsWithRequests() {
        return accountVerifiedRepository.findAllRealmIds();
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
