package com.projectt48.T10.service;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.projectt48.T10.db.JdbcSupport;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.PasswordRotation;
import com.projectt48.T10.exceptions.PasswordUnchangedException;
import com.projectt48.T10.functions.TotpSecret;
import com.projectt48.T10.records.AccountBlob;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.exceptions.AccountAwaitingValidationException;
import com.projectt48.T10.exceptions.AddressHasIdentityException;
import com.projectt48.T10.exceptions.RealmLoginDisabledException;
import com.projectt48.T10.exceptions.SelfRegistrationDisabledException;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.mail.SecurityAlerts;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PendingAccount;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.internal.UserCredentials;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;
import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

public class UserService {

    /** What the login page of a connection cut by a password change says. */
    public static final String CLOSED_BY_PASSWORD_CHANGE = "T10ConnectionClosedPasswordChanged";

    /** What the login page of a connection cut by an administrator's demand for a new password says. */
    public static final String CLOSED_BY_PASSWORD_DEMAND = "T10ConnectionClosedPasswordDemanded";

    private static final int QR_CODE_DIMENSION = 250;

    /**
     * The last TOTP step accepted per realm and account, keyed like the OTP guard — see
     * acceptStepOnce.
     */
    private static final Map<String, Long> LAST_ACCEPTED_STEP = new ConcurrentHashMap<>();
    private static final int STEP_MEMORY_PURGE_THRESHOLD = 10_000;

    private final UserDataBase userRepository;
    private final DbManager accounts;

    /** Config is fetched dynamically per call to support Multi-Realm safely. */
    public UserService(DbManager dbManager, DbManager vault) {
        this.userRepository = new UserDataBase(dbManager, vault);
        this.accounts = dbManager;
    }

    // --- Internal utility ---

    private static String normalizeGuardKey(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    // --- 2FA / QR code generation & validation ---

    private AppConfig getConfig(String realmId) {
        return AppContext.get().getConfig(realmId);
    }

    /**
     * The realm rows are read or deleted by: the one named, even when the application no longer declares it —
     * its accounts are still there, for their holder's list, their export and their erasure.
     */
    private String realmOfRows(String realmId) {
        return realmId == null || realmId.isBlank() ? getConfig(null).getRealmId() : realmId;
    }

    /** A secret for the applications of every kind: SHA-1. */
    public String generateNew2FaSecret() {
        return TotpSecret.generate(OtpAlgorithm.SHA1).text();
    }

    public byte[] generateQrCodePng(String realmId, String username, String secret) {
        AppConfig config = getConfig(realmId);
        try {
            String appName = config.getRealmId();
            String otpAuthUrl = TotpSecret.parse(secret).generator().getURI(appName, username).toString();
            QRCodeWriter qrCodeWriter = new QRCodeWriter();
            BitMatrix bitMatrix = qrCodeWriter.encode(otpAuthUrl, BarcodeFormat.QR_CODE, QR_CODE_DIMENSION, QR_CODE_DIMENSION);

            try (ByteArrayOutputStream pngOutputStream = new ByteArrayOutputStream()) {
                MatrixToImageWriter.writeToStream(bitMatrix, "PNG", pngOutputStream);
                return pngOutputStream.toByteArray();
            }

        } catch (Exception e) {
            LogAPI.errorFor("T10", "User", "[T10] Error generating the 2FA QR code for user: " + username, e);
            throw new IllegalStateException("Error generating the 2FA QR code", e);
        }
    }

    /** The time step this code is the one of, now or a step away from it; empty for a wrong code. */
    private static OptionalLong stepOf(String secret, String codeSaisi) {
        if (secret == null || secret.isBlank() || codeSaisi == null || codeSaisi.isBlank()) {
            return OptionalLong.empty();
        }
        try {
            return TotpSecret.parse(secret).stepOf(codeSaisi, Instant.now());
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "User", "[T10] TOTP code validation failed: " + e);
            return OptionalLong.empty();
        }
    }

    public boolean update2FaActivation(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        AppConfig config = getConfig(realmId);
        if (updateAccount.getIdUser() == null || updateAccount.getIdUser().isBlank()) return false;
        boolean hadOne = userRepository.isUseOtp(config.getRealmId(), updateAccount.getIdUser());
        userRepository.updateTwoFactorSecret(config.getRealmId(), updateAccount.getIdUser(), updateAccount.getTwoFactorSecret(),
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        if (updateAccount.getTwoFactorSecret() != null) {
            SecurityAlerts.tell(config.getRealmId(), updateAccount.getIdUser(), MailType.SECOND_FACTOR_ADDED);
        } else if (hadOne) {
            SecurityAlerts.tell(config.getRealmId(), updateAccount.getIdUser(), MailType.SECOND_FACTOR_REMOVED);
        }
        return true;
    }

    public String verify2FaCode(String realmId, String idUser, String codeSaisi) {
        AppConfig config = getConfig(realmId);
        String guardKey = "otp:" + config.getRealmId() + ":" + normalizeGuardKey(idUser);

        // Serializes check-then-record against concurrent callers for this same key
        try (BruteForceGuard.Guard ignored = BruteForceGuard.acquire(guardKey)) {
            BruteForceGuard.assertNotBlocked(guardKey);

            Optional<String> userOpt = userRepository.findTwoFactorByIdUser(config.getRealmId(), idUser);
            // The step the code is the one of, which is the one recorded.
            OptionalLong step = userOpt.isPresent() ? stepOf(userOpt.get(), codeSaisi) : OptionalLong.empty();
            if (step.isPresent() && acceptStepOnce(guardKey, step.getAsLong())) {
                BruteForceGuard.recordSuccess(guardKey);
                return userOpt.get();
            }
            BruteForceGuard.recordFailure(guardKey);
            return null;
        }
    }

    /** Records the time step a code was accepted in, refusing a step already used. */
    private static boolean acceptStepOnce(String guardKey, long step) {
        Long previous = LAST_ACCEPTED_STEP.get(guardKey);
        if (previous != null && previous >= step) {
            return false;
        }
        LAST_ACCEPTED_STEP.put(guardKey, step);
        if (LAST_ACCEPTED_STEP.size() > STEP_MEMORY_PURGE_THRESHOLD) {
            LAST_ACCEPTED_STEP.values().removeIf(accepted -> accepted < step - 3);
        }
        return true;
    }

    // --- Authentication & accounts ---

    public boolean verifyTemporary2FaCode(String secret, String codeSaisi) {
        return stepOf(secret, codeSaisi).isPresent();
    }

    /** Email + password authentication on a given realm. */
    public Optional<UserCredentials> authenticate(String realmId, String email, String rawPassword) {
        AppConfig config = getConfig(realmId);
        if (!config.isLoginAllowed()) {
            throw new RealmLoginDisabledException("Login is disabled on this realm.");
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
            // "waiting" rather than "wrong", to whoever knows it only.
            if (!userRepository.isRegisteredOnRealm(config.getRealmId(), resolvedIdUser)) {
                Optional<Boolean> waiting = AppContext.get().getAccountVerifiedService()
                        .waitingRequestFiledWith(config.getRealmId(), email, rawPassword);
                if (waiting.isPresent()) {
                    if (!waiting.get()) {
                        BruteForceGuard.recordFailure(guardKey);
                        return Optional.empty();
                    }
                    BruteForceGuard.recordSuccess(guardKey);
                    throw new AccountAwaitingValidationException("The registration of this account is awaiting validation.");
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

    /** What is remembered about this account beyond its columns. */
    public AccountBlob accountBlob(String realmId, String idUser) {
        return userRepository.findAccountBlob(realmId, idUser);
    }

    /** Changes what is remembered about this account, from what it is now. */
    public void updateAccountBlob(String realmId, String idUser, java.util.function.UnaryOperator<AccountBlob> change) {
        userRepository.updateAccountBlob(realmId, idUser, change);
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
        String idUserToCheck = foundIdUser.orElse(UserDataBase.UNKNOWN_EMAIL_SENTINEL_ID_USER);
        boolean registeredOnRealm = userRepository.isRegisteredOnRealm(config.getRealmId(), idUserToCheck);

        if (foundIdUser.isPresent() && registeredOnRealm) {
            return new UserId(foundIdUser.get());
        }
        return null;
    }

    public String username(String realmId, String idUser) {
        if (realmId == null || idUser == null || idUser.isBlank()) return idUser;
        Optional<String> usernameByIdUser = userRepository.findUsernameByIdUser(realmOfRows(realmId), idUser);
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
    /** Gives the identity another address, for all its realms at once: the address is the identity's. */
    public void changeEmail(String idUser, String email) {
        userRepository.updateGlobalEmail(idUser, email);
    }

    /**
     * The identity this address belongs to, on any realm — empty for an address nobody has
     * registered with.
     */
    public Optional<String> idUserByEmail(String email) {
        if (email == null || email.isBlank()) return Optional.empty();
        return userRepository.findIdUserByEmail(email.trim().toLowerCase(Locale.ROOT));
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
        return !userRepository.findIdUsersByUsername(config.getRealmId(), username).isEmpty();
    }

    /**
     * Registers an account on a realm under a new identity.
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
            throw new AddressHasIdentityException("This address already belongs to an identity: an account can only "
                    + "be attached to it through a request validated by its holder, or by the holder in person.");
        }
        String idUser = RandomText.generate(Length.idLong);
        UserDataBase.Prepared secrets = prepare(config, rawPassword, verifiedSecret);
        // Whole or not at all: an identity without an account, or an account without a role, is nobody's.
        return JdbcSupport.inTransaction(accounts, () -> {
            userRepository.createGlobalUser(idUser, email);
            return linkToRealm(config, idUser, username, secrets, role);
        });
    }

    /**
     * Gives an identity its caller has already proven — its owner, logged in and having spent a
     * rescue key — an account on one more realm.
     *
     * @throws SelfRegistrationDisabledException the realm takes no sign-ups and the account is not
     * an ADMIN
     * @throws IllegalArgumentException an unknown identity, one that already has an account there,
     * a username taken on this realm, or a password the realm refuses
     */
    public String addRealmToIdentity(String realmId, String idUser, String username, String rawPassword,
                                     @Nullable String verifiedSecret, @Nullable Role role) {
        AppConfig config = requireRegistrable(realmId, username, rawPassword, role);
        if (idUser == null || email(idUser).isEmpty()) {
            throw new IllegalArgumentException("Unknown identity.");
        }
        if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
            throw new IllegalArgumentException("This identity already has an account on this realm.");
        }
        UserDataBase.Prepared secrets = prepare(config, rawPassword, verifiedSecret);
        return JdbcSupport.inTransaction(accounts, () -> linkToRealm(config, idUser, username, secrets, role));
    }

    /**
     * What {@link #addRealmToIdentity} would refuse, asked before its holder spends anything on it.
     *
     * @throws IllegalArgumentException as there
     */
    public void requireAddable(String realmId, String idUser, String username, String rawPassword) {
        AppConfig config = getConfig(realmId);
        if (!config.isSelfRegistrationAllowed()) {
            // Answered by the creation itself, which says it its own way.
            return;
        }
        requireRegistrable(realmId, username, rawPassword, null);
        if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
            throw new IllegalArgumentException("This identity already has an account on this realm.");
        }
    }

    /**
     * Whether somebody else than {@code idUser} goes by this name on this realm, whatever its capitals:
     * "Admin" and "admin" are one name for whoever reads them.
     */
    public boolean isUsernameTaken(String realmId, String username, @Nullable String idUser) {
        return userRepository.findIdUsersByUsername(getConfig(realmId).getRealmId(), username).stream()
                .anyMatch(holder -> !holder.equals(idUser));
    }

    /** Says once per start, in the log, the names that several accounts of a realm bear but for their capitals. */
    public void reportNamesAlike(String realmId) {
        List<String> alike = userRepository.findNamesAlike(realmId);
        if (!alike.isEmpty()) {
            LogAPI.warnFor("T10", "UserService", "[T10] Realm " + realmId + ": several accounts bear the same name but for its "
                    + "capitals: " + alike + ". They keep working; no new one can be made.");
        }
    }

    /** What any new account on this realm must pass, before anything is written. */
    private AppConfig requireRegistrable(String realmId, String username, String rawPassword, @Nullable Role role) {
        AppConfig config = getConfig(realmId);
        Role effectiveRole = (role != null) ? role : Role.USER;
        if (!config.isSelfRegistrationAllowed() && effectiveRole != Role.ADMIN)
            throw new SelfRegistrationDisabledException("Public registration is disabled on this realm.");
        if (existsByUsername(realmId, username)) {
            throw new IllegalArgumentException("The user name is already used in this realm.");
        }
        if (!Password.isValid(config.getRealmId(), rawPassword)) {
            throw new IllegalArgumentException("The password does not meet the security requirements.");
        }
        return config;
    }

    /**
     * What the vault keeps of an account to come. Slow by design, so before its transaction: a connection
     * held meanwhile would be one less for everybody. Left unused, the sweep collects it.
     */
    private UserDataBase.Prepared prepare(AppConfig config, String rawPassword, @Nullable String verifiedSecret) {
        // Hash parameters from the realm's own policy, not T10's constants: every stored hash
        // carries the level and algorithm it was made with, so a realm can raise them without
        // invalidating a single existing password (see PasswordPolicySupport).
        PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
        return userRepository.prepare(rawPassword, policy.passwordHashLevel(), policy.passwordHashType(),
                verifiedSecret, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
    }

    private String linkToRealm(AppConfig config, String idUser, String username, UserDataBase.Prepared secrets,
                               @Nullable Role role) {
        userRepository.linkUserToRealmPrepared(config.getRealmId(), idUser, username, secrets);
        AppContext.get().getRoleService().addRole(config.getRealmId(), idUser, role != null ? role : Role.USER);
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
        return JdbcSupport.inTransaction(accounts, () -> createFromRequest(pending));
    }

    private String createFromRequest(PendingAccount pending) {
        AppConfig config = getConfig(pending.realmId());
        Role role = (pending.role() != null) ? Role.valueOf(pending.role()) : Role.USER;
        if (!config.isSelfRegistrationAllowed() && role != Role.ADMIN) {
            throw new SelfRegistrationDisabledException("Public registration is disabled on this realm.");
        }
        if (pending.username() == null || pending.username().isBlank()) {
            throw new IllegalArgumentException("A user name is required.");
        }
        if (existsByUsername(config.getRealmId(), pending.username())) {
            throw new IllegalArgumentException("The user name is already used in this realm.");
        }

        Optional<String> existingIdUser = userRepository.findIdUserByEmail(pending.email());
        String idUser;
        if (existingIdUser.isPresent()) {
            idUser = existingIdUser.get();
            if (userRepository.isRegisteredOnRealm(config.getRealmId(), idUser)) {
                throw new IllegalArgumentException("This email is already registered on this realm.");
            }
        } else {
            idUser = RandomText.generate(Length.idLong);
            userRepository.createGlobalUser(idUser, pending.email());
        }

        userRepository.linkUserToRealmPrepared(config.getRealmId(), idUser, pending.username(),
                new UserDataBase.Prepared(pending.passwordIdHash(), pending.twoFactorSecret(),
                        pending.twoFactorSecretLevel(), pending.twoFactorSecretAlgo()));
        if (pending.addressConfirmed()) {
            userRepository.updateAccountBlob(config.getRealmId(), idUser, blob -> blob.withConfirmedAddress(pending.email()));
        }
        AppContext.get().getRoleService().addRole(config.getRealmId(), idUser, role);
        firstKeysAtFirstConnection(config.getRealmId(), idUser);
        return idUser;
    }

    /** Every new account gets its rescue keys at its first connection, however it was created. */
    private static void firstKeysAtFirstConnection(String realmId, String idUser) {
        AppContext.get().getPendingOrderService().place(realmId, idUser, com.projectt48.T10.enums.PendingOrderType.addKey);
    }

    public boolean updateConnectAccount(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        return updateConnectAccount(realmId, updateAccount,
                ConnectionRegistry.currentSessionOf(updateAccount.getIdUser(), getConfig(realmId).getRealmId()));
    }

    /** The same, the connection that stays named by the caller who holds it. */
    public boolean updateConnectAccount(String realmId, @Nonnull UserUpdateAccount updateAccount,
                                        @Nullable HttpSession keep) {
        AppConfig config = getConfig(realmId);

        String idUser = updateAccount.getIdUser();
        if (idUser == null || idUser.isBlank()) return false;

        String newPassword = updateAccount.getPassword();
        String confirmPassword = updateAccount.getConfirmPassword();

        if (newPassword != null && !newPassword.isEmpty() && newPassword.equals(confirmPassword)) {
            if (!Password.isValid(config.getRealmId(), newPassword)) {
                throw new IllegalArgumentException("The password does not meet the security requirements.");
            }
            if (isCurrentPassword(realmId, idUser, newPassword)) {
                throw new PasswordUnchangedException("[T10] The new password is the one the account has.");
            }
            PasswordPolicySupport policy = Password.policyOf(config.getRealmId());
            userRepository.updatePasswordUser(config.getRealmId(), idUser, newPassword,
                    policy.passwordHashLevel(), policy.passwordHashType());
            // Always: whoever held a connection with the old password loses it.
            AppContext.get().getConnectionCutService().cutAll(idUser, config.getRealmId(), keep,
                    CLOSED_BY_PASSWORD_CHANGE);
            SecurityAlerts.tell(config.getRealmId(), idUser, MailType.PASSWORD_CHANGED);
            return true;
        }
        return false;
    }

    /**
     * Whether this account's password has to go: an administrator demanded a new one since it was
     * written — for this account, or for the realm — or it has had its time
     * (PasswordPolicySupport#passwordRotation). Asked when a password is used to log in. The clock of
     * an account older than the date this asks for starts here, once a rotation is in force.
     */
    public boolean isPasswordExpired(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        AccountBlob blob = userRepository.findAccountBlob(realmId, idUser);
        long emergency = AppContext.get().getPasswordPolicyOverrideService().emergencyAt(realmId);
        if (blob.passwordChangedAt() < Math.max(blob.passwordChangeDemandedAt(), emergency)) {
            return true;
        }
        PasswordRotation rotation = Password.policyOf(realmId).passwordRotation();
        if (rotation == PasswordRotation.NONE) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (!blob.knowsPasswordAge()) {
            userRepository.updateAccountBlob(realmId, idUser, current -> current.withPasswordChangedAt(now));
            return false;
        }
        return rotation.hasExpired(blob.passwordChangedAt(), now);
    }

    /** Whether this is the password the account has now. */
    public boolean isCurrentPassword(String realmId, String idUser, String rawPassword) {
        return userRepository.findByIdUserRealmAndPassword(realmId, idUser, rawPassword).isPresent();
    }

    /**
     * An administrator demands a new password of this account: at its next login by password, and
     * every connection it holds on this realm closes now, so that this login comes.
     *
     * @return false when the identity has no account on this realm
     */
    public boolean demandPasswordChange(String realmId, String idUser) {
        if (idUser == null || !userRepository.isRegisteredOnRealm(realmId, idUser)) {
            return false;
        }
        userRepository.updateAccountBlob(realmId, idUser,
                blob -> blob.withPasswordChangeDemandedAt(System.currentTimeMillis()));
        AppContext.get().getConnectionCutService().cutAll(idUser, realmId, null, CLOSED_BY_PASSWORD_DEMAND);
        return true;
    }

    /**
     * The emergency rotation of a realm: every password written until now has to go, and every
     * connection to the realm closes — the one asking for it included.
     *
     * @return how many accounts it reached
     */
    public int demandPasswordChangeOfRealm(String realmId) {
        AppContext.get().getPasswordPolicyOverrideService().declareEmergency(realmId, System.currentTimeMillis());
        List<String> accounts = userRepository.findIdUsersOfRealm(realmId);
        AppContext.get().getConnectionCutService().cutAccounts(accounts, realmId, CLOSED_BY_PASSWORD_DEMAND);
        return accounts.size();
    }

    /**
     * Deletes idUser's link to this realm (username/password/2FA) — NOT the global identity, which
     * may still be linked to other realms (see UserDataBase#deleteRealmLink).
     */
    public void deleteAccount(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) return;
        userRepository.deleteRealmLink(realmOfRows(realmId), idUser);
    }

    public boolean updateUsername(String realmId, @Nonnull UserUpdateAccount updateAccount) {
        AppConfig config = getConfig(realmId);

        String idUser = updateAccount.getIdUser();
        if (idUser == null || idUser.isBlank()) return false;

        String newUsername = updateAccount.getUsername();
        if (newUsername != null && !newUsername.isBlank()) {
            if (isUsernameTaken(realmId, newUsername, idUser)) {
                throw new IllegalArgumentException("The user name is already used in this realm.");
            }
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
        if (idUser == null || idUser.isBlank()) return false;
        return userRepository.isUseOtp(realmOfRows(realmId), idUser);
    }

    /** Admin user-management search — see UserDataBase#searchUsers. */
    public List<UserSearchResult> searchUsers(@Nullable String idUserRequest,String realmId, String query, int limit) {
        return userRepository.searchUsers(idUserRequest,realmId, query, limit);
    }

    /** The same, those blocked now alone. */
    public List<UserSearchResult> searchBlockedUsers(@Nullable String idUserRequest, String realmId, String query,
                                                     int limit) {
        return userRepository.searchUsers(idUserRequest, realmId, query, true, limit);
    }

    /** Total user count for this realm — for the admin dashboard. */
    public int countUsers(String realmId) {
        return userRepository.countUsers(realmId);
    }
}