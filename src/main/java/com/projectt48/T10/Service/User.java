package com.projectt48.T10.Service;

import com.bastiaanjansen.otp.HMACAlgorithm;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.interfaces.SelfRegistrationDisabledException;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.RecordUserConnect;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.apache.commons.codec.binary.Base32;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public class User {

    private static final Base32 BASE32 = new Base32();
    private static final int TOTP_CODE_LENGTH = 6;
    private static final int TOTP_PERIOD_SECONDS = 30;
    private static final int QR_CODE_DIMENSION = 250;

    /**
     * The last TOTP step accepted per realm and account, keyed like the OTP guard — see
     * acceptStepOnce. Past STEP_MEMORY_PURGE_THRESHOLD entries, those older than the previous step are
     * dropped: they can no longer refuse anything.
     */
    private static final Map<String, Long> LAST_ACCEPTED_STEP = new ConcurrentHashMap<>();
    private static final int STEP_MEMORY_PURGE_THRESHOLD = 10_000;

    private final UserDataBase userRepository;

    /**
     * Config is fetched dynamically per call to support Multi-Realm safely.
     */
    public User(AccountDbManager dbManager) {
        this.userRepository = new UserDataBase(dbManager);
    }

    // --- Internal utility ---

    private static String normalizeGuardKey(String value) {
        return value == null ? "" : value.trim().toLowerCase();
    }

    // --- 2FA / QR code generation & validation ---

    private AppConfig getConfig(String realmId) {
        return AppContext.get().getConfig(realmId);
    }

    public String generateNew2FaSecret() {
        return BASE32.encodeAsString(SecretGenerator.generate(20));
    }

    public byte[] generateQrCodePng(String realmId, String username, String secret) {
        AppConfig config = getConfig(realmId);
        try {
            TOTPGenerator totp = buildTotpGenerator(secret);

            String appName = config.getRealmId();
            String otpAuthUrl = totp.getURI(appName, username).toString();

            QRCodeWriter qrCodeWriter = new QRCodeWriter();
            BitMatrix bitMatrix = qrCodeWriter.encode(otpAuthUrl, BarcodeFormat.QR_CODE, QR_CODE_DIMENSION, QR_CODE_DIMENSION);

            try (ByteArrayOutputStream pngOutputStream = new ByteArrayOutputStream()) {
                MatrixToImageWriter.writeToStream(bitMatrix, "PNG", pngOutputStream);
                return pngOutputStream.toByteArray();
            }

        } catch (Exception e) {
            LogAPI.error("User", "Erreur lors de la génération du QR Code 2FA pour l'utilisateur: " + username, e);
            throw new IllegalStateException("Erreur lors de la génération du QR Code 2FA", e);
        }
    }

    private boolean validateCode(String secret, String codeSaisi) {
        return validateCode(secret, codeSaisi, Instant.now());
    }

    /** Whether the code is the one this secret gives for the time step containing {@code at}. */
    private boolean validateCode(String secret, String codeSaisi, Instant at) {
        if (secret == null || secret.isBlank() || codeSaisi == null || codeSaisi.isBlank()) {
            return false;
        }

        try {
            TOTPGenerator totp = buildTotpGenerator(secret);
            return MessageDigest.isEqual(totp.at(at).getBytes(StandardCharsets.UTF_8),
                    codeSaisi.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            LogAPI.warn("User", "Échec lors de la validation du code TOTP : " + e);
            return false;
        }
    }

    private TOTPGenerator buildTotpGenerator(String secret) {
        byte[] decodedSecret = BASE32.decode(secret);
        return new TOTPGenerator.Builder(decodedSecret)
                .withHOTPGenerator(builder -> {
                    builder.withPasswordLength(TOTP_CODE_LENGTH);
                    builder.withAlgorithm(HMACAlgorithm.SHA1);
                })
                .withPeriod(Duration.ofSeconds(TOTP_PERIOD_SECONDS))
                .build();
    }

    public boolean update2FaActivation(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        AppConfig config = getConfig(realmId);
        if (updateAccount.getIdUser() == null || updateAccount.getIdUser().isBlank()) return false;

        userRepository.updateTwoFactorSecret(config.getRealmId(), updateAccount.getIdUser(), updateAccount.getTwoFactorSecret(),
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        return true;
    }

    public String verify2FaCode(String realmId, String idUser, String codeSaisi) {
        AppConfig config = getConfig(realmId);
        String guardKey = "otp:" + config.getRealmId() + ":" + normalizeGuardKey(idUser);

        // Serializes check-then-record against concurrent callers for this same key — otherwise
        // parallel guesses could all pass assertNotBlocked before any of them is recorded.
        try (BruteForceGuard.Guard ignored = BruteForceGuard.acquire(guardKey)) {
            BruteForceGuard.assertNotBlocked(guardKey);

            Optional<String> userOpt = userRepository.findTwoFactorByIdUser(config.getRealmId(), idUser);
            // One instant for both checks, so the step the code is judged in is the step recorded.
            Instant now = Instant.now();
            if (userOpt.isPresent() && validateCode(userOpt.get(), codeSaisi, now) && acceptStepOnce(guardKey, now)) {
                BruteForceGuard.recordSuccess(guardKey);
                return userOpt.get();
            }
            BruteForceGuard.recordFailure(guardKey);
            return null;
        }
    }

    /**
     * Records the time step a code was accepted in, refusing a step already used. A TOTP code stays
     * valid for its whole 30-second step: without this, the same code — read over a shoulder, or
     * captured on its way — completed a second login within that step. RFC 6238 §5.2 asks for exactly
     * this. Called under the account's guard lock, which serialises it per account.
     */
    private static boolean acceptStepOnce(String guardKey, Instant at) {
        long step = at.getEpochSecond() / TOTP_PERIOD_SECONDS;
        Long previous = LAST_ACCEPTED_STEP.get(guardKey);
        if (previous != null && previous >= step) {
            return false;
        }
        LAST_ACCEPTED_STEP.put(guardKey, step);
        if (LAST_ACCEPTED_STEP.size() > STEP_MEMORY_PURGE_THRESHOLD) {
            LAST_ACCEPTED_STEP.values().removeIf(accepted -> accepted < step - 1);
        }
        return true;
    }

    // --- Authentication & accounts ---

    public boolean verifyTemporary2FaCode(String secret, String codeSaisi) {
        return validateCode(secret, codeSaisi);
    }

    /**
     * Email + password authentication on a given realm. Email is the unique global identity
     * (shared across realms): resolves the global idUser first, then checks the password
     * against this realm's link. Username has no identifying value — a per-realm display
     * label only, not globally unique. Protected by BruteForceGuard.
     */
    public Optional<RecordUserConnect> authenticate(String realmId, String email, String rawPassword) {
        AppConfig config = getConfig(realmId);
        if (!config.isLoginAllowed()) {
            throw new RealmLoginDisabledException("La connexion est désactivée sur ce realm.");
        }
        String guardKey = "login:" + config.getRealmId() + ":" + normalizeGuardKey(email);

        // Serializes check-then-record against concurrent callers for this same key — otherwise
        // parallel guesses could all pass assertNotBlocked before any of them is recorded.
        try (BruteForceGuard.Guard ignored = BruteForceGuard.acquire(guardKey)) {
            BruteForceGuard.assertNotBlocked(guardKey);

            // Always resolve to an idUser (real or sentinel) before calling
            // findByIdUserRealmAndPassword, rather than short-circuiting on an unknown email —
            // otherwise a totally unknown email would skip PBKDF2 entirely and return near-
            // instantly, timing-leaking account existence exactly like the case that method's
            // own dummy-hash fallback exists to prevent.
            String resolvedIdUser = userRepository.findIdUserByEmail(email)
                    .orElse(UserDataBase.UNKNOWN_EMAIL_SENTINEL_ID_USER);
            Optional<RecordUserConnect> result = userRepository.findByIdUserRealmAndPassword(config.getRealmId(), resolvedIdUser, rawPassword);

            if (result.isPresent()) {
                BruteForceGuard.recordSuccess(guardKey);
            } else {
                BruteForceGuard.recordFailure(guardKey);
            }
            return result;
        }
    }

    public RecordIdUser idUser(String realmId, String username) {
        AppConfig config = getConfig(realmId);
        return userRepository.findIdUserByUsername(config.getRealmId(), username);
    }

    /**
     * Resolves the idUser for password recovery from the email (unique global identity) and
     * checks the account is registered on the requested realm. Null if the email is unknown
     * or not registered here. Username isn't used — it has no identifying value.
     */
    public RecordIdUser idUserForRescue(String realmId, String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        AppConfig config = getConfig(realmId);

        // Anti-enumeration: always run both queries, so response time/count can't reveal
        // whether the email exists (previously an unknown email skipped the second query).
        Optional<String> foundIdUser = userRepository.findIdUserByEmail(email);
        String idUserToCheck = foundIdUser.orElse("00000000-0000-0000-0000-000000000000");
        boolean registeredOnRealm = userRepository.isRegisteredOnRealm(config.getRealmId(), idUserToCheck);

        if (foundIdUser.isPresent() && registeredOnRealm) {
            return new RecordIdUser(foundIdUser.get());
        }
        return null;
    }

    public String username(String realmId, String idUser) {
        if (realmId == null || idUser == null || idUser.isBlank()) return idUser;
        AppConfig config = getConfig(realmId);
        Optional<String> usernameByIdUser = userRepository.findUsernameByIdUser(config.getRealmId(), idUser);
        return usernameByIdUser.orElse(idUser);
    }

    public String email(String idUser) {
        if (idUser == null || idUser.isBlank()) return "";
        Optional<String> usernameByIdUser = userRepository.findEmailByIdUser(idUser);
        return usernameByIdUser.orElse("");
    }

    /**
     * The identity this address belongs to, on any realm — empty for an address nobody has
     * registered with. Says whether an address is already somebody's, which is what decides who may
     * validate a request filed on it (see AccountVerifiedService).
     */
    public Optional<String> idUserByEmail(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return userRepository.findIdUserByEmail(email.trim().toLowerCase());
    }

    public List<String> realmIds(String idUser) {
        if (idUser == null || idUser.isBlank()) return Collections.emptyList();
        return userRepository.findAllRealmByIdUser(idUser);
    }

    public enumLevel level(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank() || realmId == null || realmId.isBlank())
            return PasswordHasher.DEFAULT_LEVEL;
        return userRepository.findLevelByIdUser(realmId, idUser);
    }

    public enumTypeHash algo(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank() || realmId == null || realmId.isBlank())
            return PasswordHasher.DEFAULT_TYPE_HASH;
        return userRepository.findTypeHashByIdUser(realmId, idUser);
    }

    /**
     * Deletes idUser's global identity (confUser) — the row every realm link points at by
     * idUser. Refuses (returns false, deletes nothing) unless idUser has NO remaining realm
     * link: checked via realmIds(idUser) (the allRealm system — see UserDataBase#
     * findAllRealmByIdUser) being null or empty. Deleting the global identity while a realm
     * link still exists would leave that link's idUser resolving to no email anywhere
     * (findEmailByIdUser/findIdUserByEmail), an invariant relied on throughout (e.g.
     * authenticate()'s email lookup) — callers must delete every realm first (see
     * Rgpd#eraseIdentity) before this can succeed.
     */
    public boolean deleteGlobalIdentity(String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        List<String> remainingRealms = realmIds(idUser);
        if (remainingRealms == null || !remainingRealms.isEmpty()) {
            return false;
        }
        userRepository.deleteGlobalUser(idUser);
        return true;
    }

    /**
     * Username is no longer a global unique key: this check stays local to the realm.
     */
    public boolean existsByUsername(String realmId, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        AppConfig config = getConfig(realmId);
        return userRepository.findIdUserByUsername(config.getRealmId(), username) != null;
    }

    /**
     * Whether the email is already known globally, regardless of realm.
     */
    public boolean existsByEmail(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        return userRepository.findIdUserByEmail(email).isPresent();
    }

    /**
     * Whether the email is already linked to this specific realm (prevents double
     * registration on the same realm while allowing registration on another).
     */
    public boolean isEmailAlreadyLinkedToRealm(String realmId, String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        AppConfig config = getConfig(realmId);
        return userRepository.findIdUserByEmail(email)
                .map(idUser -> userRepository.isRegisteredOnRealm(config.getRealmId(), idUser))
                .orElse(false);
    }

    /**
     * Registers an account on a realm: a new global identity for a new email, and an address already
     * known on another realm <b>joins the identity it already has</b>. Username and password stay
     * per-realm.
     * <p>
     * <b>Not the self-registration path.</b> The global identity is an email nobody verified, so
     * joining one by typing its address would hand whoever typed it the owner's identity. A visitor
     * filling in the registration form never gets here: {@code Accounts#registerAccount} files a
     * request, which only the owner of the address settles (see AccountVerifiedService).
     * <p>
     * What does get here has already established the address, each in its own way: an administrator
     * provisioned by the host (Admin#createAdminAccount), a login through an identity provider that
     * asserted it (ApiSupport#resolveOrCreateFederatedAccount), and an account somebody gives their
     * own identity on one more realm, already logged into it and one rescue key down
     * (Accounts#createAccountOnRealm). Host code calling this directly is making the same claim.
     *
     * @throws SelfRegistrationDisabledException the realm takes no sign-ups and the account is not an ADMIN
     * @throws IllegalArgumentException          a username taken on this realm, a password the realm
     *                                           refuses, or an address that already has an account there
     */
    public String registerNewAccount(String realmId, String email, String username, String rawPassword,
                                     @Nullable String verifiedSecret, @Nullable Role role) {
        AppConfig config = getConfig(realmId);
        if (role == null) role = Role.USER;
        if (!config.isSelfRegistrationAllowed() && role != Role.ADMIN)
            throw new SelfRegistrationDisabledException("L'inscription publique est désactivée sur ce realm.");
        if (existsByUsername(realmId, username)) {
            throw new IllegalArgumentException("Le nom d'utilisateur est déjà utilisé dans ce realm.");
        }

        if (!Password.isValid(config.getRealmId(), rawPassword)) {
            throw new IllegalArgumentException("Le mot de passe ne respecte pas les exigences de sécurité.");
        }

        Optional<String> existingIdUser = userRepository.findIdUserByEmail(email);
        String idUser;

        if (existingIdUser.isPresent()) {
            idUser = existingIdUser.get();
            if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
                throw new IllegalArgumentException("Cet email est déjà inscrit sur ce realm.");
            }
        } else {
            idUser = IdUtil.generate(Length.idLong);
            userRepository.createGlobalUser(idUser, email);
        }

        // Hash parameters from the realm's own policy, not T10's constants: every stored hash
        // carries the level and algorithm it was made with, so a realm can raise them without
        // invalidating a single existing password (see PasswordPolicySupport).
        PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
        RecordUserConnect newLink = new RecordUserConnect(idUser, username, rawPassword, verifiedSecret);
        userRepository.linkUserToRealm(config.getRealmId(), newLink,
                policy.passwordHashLevel(), policy.passwordHashType(),
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);

        AppContext.get().getRoleService().addRole(config.getRealmId(), idUser, role);
        firstKeysAtFirstConnection(config.getRealmId(), idUser);
        return idUser;
    }

    /**
     * Creates the account a validated request describes (see AccountVerifiedService — it owns the
     * rules about WHO may validate; this method only builds the account the document names).
     * <p>
     * The identity is resolved again here, from the address: an account whose address is already
     * known joins that identity — which is precisely what validating such a request means, since a
     * request on a known address is only ever validated by its owner — and an unknown address gets
     * a new one.
     * <p>
     * The password is not re-hashed and the second factor not re-encrypted: the request holds the
     * hash's vault reference and the ciphertext, never the password itself (see PendingAccount).
     *
     * @throws SelfRegistrationDisabledException if the realm stopped taking sign-ups since the request
     * @throws IllegalArgumentException          the account already exists on this realm, or the username
     *                                           was taken while the request was waiting
     */
    public String createAccountFromRequest(PendingAccount pending) {
        AppConfig config = getConfig(pending.realmId());
        Role role = (pending.role() != null) ? Role.valueOf(pending.role()) : Role.USER;
        if (!config.isSelfRegistrationAllowed() && role != Role.ADMIN) {
            throw new SelfRegistrationDisabledException("L'inscription publique est désactivée sur ce realm.");
        }
        if (pending.username() == null || pending.username().isBlank()) {
            throw new IllegalArgumentException("Un nom d'utilisateur est requis.");
        }
        if (existsByUsername(config.getRealmId(), pending.username())) {
            throw new IllegalArgumentException("Le nom d'utilisateur est déjà utilisé dans ce realm.");
        }

        Optional<String> existingIdUser = userRepository.findIdUserByEmail(pending.email());
        String idUser;
        if (existingIdUser.isPresent()) {
            idUser = existingIdUser.get();
            if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
                throw new IllegalArgumentException("Cet email est déjà inscrit sur ce realm.");
            }
        } else {
            idUser = IdUtil.generate(Length.idLong);
            userRepository.createGlobalUser(idUser, pending.email());
        }

        userRepository.linkUserToRealmPrepared(config.getRealmId(), idUser, pending.username(),
                pending.passwordIdHash(), pending.twoFactorSecret(),
                pending.twoFactorSecretLevel(), pending.twoFactorSecretAlgo());
        AppContext.get().getRoleService().addRole(config.getRealmId(), idUser, role);
        firstKeysAtFirstConnection(config.getRealmId(), idUser);
        return idUser;
    }

    /** Every new account gets its rescue keys at its first connection, however it was created. */
    private static void firstKeysAtFirstConnection(String realmId, String idUser) {
        AppContext.get().getPendingOrders().place(realmId, idUser, com.projectt48.T10.enums.PendingOrderType.addKey);
    }

    public boolean updateConnectAccount(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        AppConfig config = getConfig(realmId);

        String idUser = updateAccount.getIdUser();
        if (idUser == null || idUser.isBlank()) return false;

        String newPassword = updateAccount.getPassword();
        String confirmPassword = updateAccount.getConfirmPassword();

        if (newPassword != null && !newPassword.isEmpty() && newPassword.equals(confirmPassword)) {
            if (!Password.isValid(config.getRealmId(), newPassword)) {
                throw new IllegalArgumentException("Le mot de passe ne respecte pas les exigences de sécurité.");
            }
            PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
            userRepository.updatePasswordUser(config.getRealmId(), idUser, newPassword,
                    policy.passwordHashLevel(), policy.passwordHashType());
            return true;
        }
        return false;
    }

    /**
     * Deletes idUser's link to this realm (username/password/2FA) — NOT the global identity,
     * which may still be linked to other realms (see UserDataBase#deleteRealmLink).
     */
    public void deleteAccount(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) return;
        AppConfig config = getConfig(realmId);
        userRepository.deleteRealmLink(config.getRealmId(), idUser);
    }

    public boolean updateUsername(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        AppConfig config = getConfig(realmId);

        String idUser = updateAccount.getIdUser();
        if (idUser == null || idUser.isBlank()) return false;

        String newUsername = updateAccount.getUsername();
        if (newUsername != null && !newUsername.isBlank()) {
            userRepository.updateUsername(config.getRealmId(), idUser, newUsername);
            return true;
        }
        return false;
    }

    public boolean isFirstRun(String realmId) {
        AppConfig config = getConfig(realmId);
        return userRepository.isTableEmpty(config.getRealmId());
    }

    public boolean isUseOtp(String realmId, @Nullable String idUser) {
        AppConfig config = getConfig(realmId);
        if (idUser == null || idUser.isBlank()) return false;
        return userRepository.isUseOtp(config.getRealmId(), idUser);
    }

    /** Admin user-management search — see UserDataBase#searchUsers. */
    public List<UserSearchResult> searchUsers(@Nullable String idUserRequest,String realmId, String query, int limit) {
        return userRepository.searchUsers(idUserRequest,realmId, query, limit);
    }

    /** Total user count for this realm — for the admin dashboard. */
    public int countUsers(String realmId) {
        return userRepository.countUsers(realmId);
    }
}