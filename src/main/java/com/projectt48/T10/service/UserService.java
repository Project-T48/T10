package com.projectt48.T10.service;

import com.bastiaanjansen.otp.HMACAlgorithm;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.interfaces.AccountAwaitingValidationException;
import com.projectt48.T10.interfaces.AddressHasIdentityException;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.interfaces.SelfRegistrationDisabledException;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.ConnectionRegistry;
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

public class UserService {

    /** What the login page of a connection cut by a password change says. */
    public static final String CLOSED_BY_PASSWORD_CHANGE = "T10ConnectionClosedPasswordChanged";

    private static final Base32 BASE32 = new Base32();
    private static final int TOTP_CODE_LENGTH = 6;
    private static final int TOTP_PERIOD_SECONDS = 30;
    private static final int QR_CODE_DIMENSION = 250;

    /**
     * The last TOTP step accepted per realm and account, keyed like the OTP guard — see
     * acceptStepOnce.
     */
    private static final Map<String, Long> LAST_ACCEPTED_STEP = new ConcurrentHashMap<>();
    private static final int STEP_MEMORY_PURGE_THRESHOLD = 10_000;

    private final UserDataBase userRepository;

    /** Config is fetched dynamically per call to support Multi-Realm safely. */
    public UserService(DbManager dbManager, DbManager vault) {
        this.userRepository = new UserDataBase(dbManager, vault);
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
            LogAPI.error("User", "[T10] Erreur lors de la génération du QR Code 2FA pour l'utilisateur: " + username, e);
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
            LogAPI.warn("User", "[T10] Échec lors de la validation du code TOTP : " + e);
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

        // Serializes check-then-record against concurrent callers for this same key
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

    /** Records the time step a code was accepted in, refusing a step already used. */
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

    /** Email + password authentication on a given realm. */
    public Optional<UserCredentials> authenticate(String realmId, String email, String rawPassword) {
        AppConfig config = getConfig(realmId);
        if (!config.isLoginAllowed()) {
            throw new RealmLoginDisabledException("La connexion est désactivée sur ce realm.");
        }
        String guardKey = "login:" + config.getRealmId() + ":" + normalizeGuardKey(email);

        // Serializes check-then-record against concurrent callers for this same key
        try (BruteForceGuard.Guard ignored = BruteForceGuard.acquire(guardKey)) {
            BruteForceGuard.assertNotBlocked(guardKey);

            // Always resolve to an idUser (real or sentinel) before calling
            // findByIdUserRealmAndPassword, rather than short-circuiting on an unknown email
            String resolvedIdUser = userRepository.findIdUserByEmail(email)
                    .orElse(UserDataBase.UNKNOWN_EMAIL_SENTINEL_ID_USER);

            // No account here, perhaps a registration waiting for one: its password is answered
            // "waiting" rather than "wrong", to whoever knows it only. Its hash pass stands in for
            // the dummy one an unknown account costs, so both answers take the same time.
            if (!userRepository.isRegisteredOnRealm(config.getRealmId(), resolvedIdUser)) {
                Optional<Boolean> waiting = AppContext.get().getAccountVerifiedService()
                        .waitingRequestFiledWith(config.getRealmId(), email, rawPassword);
                if (waiting.isPresent()) {
                    if (!waiting.get()) {
                        BruteForceGuard.recordFailure(guardKey);
                        return Optional.empty();
                    }
                    BruteForceGuard.recordSuccess(guardKey);
                    throw new AccountAwaitingValidationException("L'inscription de ce compte attend sa validation.");
                }
            }

            Optional<UserCredentials> result = userRepository.findByIdUserRealmAndPassword(config.getRealmId(), resolvedIdUser, rawPassword);

            if (result.isPresent()) {
                BruteForceGuard.recordSuccess(guardKey);
            } else {
                BruteForceGuard.recordFailure(guardKey);
            }
            return result;
        }
    }

    public UserId idUser(String realmId, String username) {
        AppConfig config = getConfig(realmId);
        return userRepository.findIdUserByUsername(config.getRealmId(), username);
    }

    /**
     * Resolves the idUser for password recovery from the email (unique global identity) and checks
     * the account is registered on the requested realm.
     */
    public UserId idUserForRescue(String realmId, String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        AppConfig config = getConfig(realmId);

        // Anti-enumeration: always run both queries, so response time/count can't reveal whether
        // the email exists (previously an unknown email skipped the second query).
        Optional<String> foundIdUser = userRepository.findIdUserByEmail(email);
        String idUserToCheck = foundIdUser.orElse("00000000-0000-0000-0000-000000000000");
        boolean registeredOnRealm = userRepository.isRegisteredOnRealm(config.getRealmId(), idUserToCheck);

        if (foundIdUser.isPresent() && registeredOnRealm) {
            return new UserId(foundIdUser.get());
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
     * registered with.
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
     * Deletes idUser's global identity (confUser) — the row every realm link points at by idUser.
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

    /** Username is no longer a global unique key: this check stays local to the realm. */
    public boolean existsByUsername(String realmId, String username) {
        if (username == null || username.isBlank()) {
            return false;
        }
        AppConfig config = getConfig(realmId);
        return userRepository.findIdUserByUsername(config.getRealmId(), username) != null;
    }

    /**
     * Registers an account on a realm under a new identity. An address that already belongs to an
     * identity is refused: joining that identity is its owner's decision, taken through a request
     * (AccountVerifiedService) or by the owner in person ({@link #addRealmToIdentity}) — never
     * decided from an address, whoever vouches for it.
     *
     * @throws SelfRegistrationDisabledException the realm takes no sign-ups and the account is not
     * an ADMIN
     * @throws AddressHasIdentityException the address already belongs to an identity
     * @throws IllegalArgumentException a username taken on this realm, or a password the realm
     * refuses
     */
    public String registerNewAccount(String realmId, String email, String username, String rawPassword,
                                     @Nullable String verifiedSecret, @Nullable Role role) {
        AppConfig config = requireRegistrable(realmId, username, rawPassword, role);
        if (userRepository.findIdUserByEmail(email).isPresent()) {
            throw new AddressHasIdentityException("Cette adresse appartient déjà à une identité : un compte ne s'y "
                    + "rattache que par une demande validée par son titulaire, ou par le titulaire lui-même.");
        }
        String idUser = RandomText.generate(Length.idLong);
        userRepository.createGlobalUser(idUser, email);
        return linkToRealm(config, idUser, username, rawPassword, verifiedSecret, role);
    }

    /**
     * Gives an identity its caller has already proven — its owner, logged in and having spent a
     * rescue key — an account on one more realm. Keyed on the identity, never on an address.
     *
     * @throws SelfRegistrationDisabledException the realm takes no sign-ups and the account is not
     * an ADMIN
     * @throws IllegalArgumentException an unknown identity, one that already has an account there, a
     * username taken on this realm, or a password the realm refuses
     */
    public String addRealmToIdentity(String realmId, String idUser, String username, String rawPassword,
                                     @Nullable String verifiedSecret, @Nullable Role role) {
        AppConfig config = requireRegistrable(realmId, username, rawPassword, role);
        if (idUser == null || email(idUser).isEmpty()) {
            throw new IllegalArgumentException("Identité inconnue.");
        }
        if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
            throw new IllegalArgumentException("Cette identité a déjà un compte sur ce realm.");
        }
        return linkToRealm(config, idUser, username, rawPassword, verifiedSecret, role);
    }

    /** What any new account on this realm must pass, before anything is written. */
    private AppConfig requireRegistrable(String realmId, String username, String rawPassword, @Nullable Role role) {
        AppConfig config = getConfig(realmId);
        Role effectiveRole = (role != null) ? role : Role.USER;
        if (!config.isSelfRegistrationAllowed() && effectiveRole != Role.ADMIN)
            throw new SelfRegistrationDisabledException("L'inscription publique est désactivée sur ce realm.");
        if (existsByUsername(realmId, username)) {
            throw new IllegalArgumentException("Le nom d'utilisateur est déjà utilisé dans ce realm.");
        }
        if (!Password.isValid(config.getRealmId(), rawPassword)) {
            throw new IllegalArgumentException("Le mot de passe ne respecte pas les exigences de sécurité.");
        }
        return config;
    }

    private String linkToRealm(AppConfig config, String idUser, String username, String rawPassword,
                               @Nullable String verifiedSecret, @Nullable Role role) {
        if (role == null) role = Role.USER;
        // Hash parameters from the realm's own policy, not T10's constants: every stored hash
        // carries the level and algorithm it was made with, so a realm can raise them without
        // invalidating a single existing password (see PasswordPolicySupport).
        PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
        UserCredentials newLink = new UserCredentials(idUser, username, rawPassword, verifiedSecret);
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
     *
     * @throws SelfRegistrationDisabledException if the realm stopped taking sign-ups since the
     * request
     * @throws IllegalArgumentException the account already exists on this realm, or the username
     * was taken while the request was waiting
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
            idUser = RandomText.generate(Length.idLong);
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
        AppContext.get().getPendingOrderService().place(realmId, idUser, com.projectt48.T10.enums.PendingOrderType.addKey);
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
            // Always: whoever held a connection with the old password loses it. The session making
            // the change, when there is one, stays.
            AppContext.get().getConnectionCutService().cutAll(idUser, config.getRealmId(),
                    ConnectionRegistry.currentSessionOf(idUser, config.getRealmId()), CLOSED_BY_PASSWORD_CHANGE);
            return true;
        }
        return false;
    }

    /**
     * Deletes idUser's link to this realm (username/password/2FA) — NOT the global identity, which
     * may still be linked to other realms (see UserDataBase#deleteRealmLink).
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