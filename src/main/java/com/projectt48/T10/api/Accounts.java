package com.projectt48.T10.api;

import com.projectt48.T10.Service.AccountVerifiedService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.db.AccountVerifiedDbManager;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.*;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.CaptchaGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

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

    public static Optional<String> registerAccount(String realmId, String email, String username, String rawPassword) {
        return registerAccount(realmId, email, username, rawPassword, null);
    }

    public static Optional<String> registerAccount(String realmId, String email, String username, String rawPassword, String verifiedTwoFactorSecret) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        if (CaptchaGuard.isRequired(realmId, null)) {
            throw new CaptchaRequiredException(realmId);
        }
        return createAccountByBlob(realmId, email, username, rawPassword, verifiedTwoFactorSecret, false);
    }

    static Optional<String> registerFederatedAccount(String realmId, String email, String username, String rawPassword) {
        if (refusedByKillSwitch(realmId)) {
            return Optional.empty();
        }
        return createAccountByBlob(realmId, email, username, rawPassword, null, true);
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

    private static Optional<String> createAccountBlob(String realmId, String email, String username, String rawPassword) {






// find userId
        Optional<String> existingIdUser = new UserDataBase(AppContext.get().getDbManager()).findIdUserByEmail(email);
        String idUser = existingIdUser.orElse(IdUtil.generate(Length.idLong));

        String blob = ModelUnify.exportModel(ParameterExport.builder(account)
                .format(ExportFormat.JSON)
                .minify(true)
                .build());

        NewAccount account = new NewAccount(realmId, idUser, email, username);

        // create tempo user
        String idRequest = AppContext.get().getUserVerifiedService().createVerificationRequest(email, blob);


    }

    private static Optional<String> createAccountByBlob(String blob , String rawPassword,
                                                        String verifiedTwoFactorSecret, boolean joinExistingIdentity) {
        try {
            String idUser = AppContext.get().getUserService().registerNewAccount(realmId, email, username, rawPassword,
                    verifiedTwoFactorSecret, null, joinExistingIdentity);
            ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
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


    public static Optional<String> linkAccountToRealm(String sourceRealmId, String sourcePassword,
                                                      String targetRealmId, String username, String newPassword,
                                                      HttpSession session) {
        if (refusedByKillSwitch(targetRealmId)) {
            return Optional.empty();
        }
        if (!Realms.isRealmRegistered(targetRealmId)) {
            throw new IllegalArgumentException("[T10] Rattachement refusé : realm inconnu.");
        }
        SecurityContext source = ApiSupport.securityContext(sourceRealmId, session);
        String idUser = source.getUserId();
        if (!source.isAuthenticated() || idUser == null) {
            throw new IllegalArgumentException("[T10] Rattachement refusé : la session n'est pas connectée au realm "
                    + sourceRealmId + ".");
        }
        String email = AppContext.get().getUserService().email(idUser);
        if (email.isBlank() || !verifyPassword(sourceRealmId, email, sourcePassword)) {
            LogAPI.warn("Accounts", "[T10] Rattachement au realm " + targetRealmId + " refusé pour l'idUser ["
                    + idUser + "] : mot de passe du compte d'origine incorrect.");
            throw new IdentityProofRefusedException();
        }

        try {
            AppContext.get().getUserService().linkIdentityToRealm(targetRealmId, idUser, username, newPassword);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
        LogAPI.info("Accounts", "[T10] Identité [" + idUser + "] rattachée au realm " + targetRealmId
                + " à sa demande, depuis le realm " + sourceRealmId + ".");
        ApiSupport.fireUserRegistered(targetRealmId, ApiSupport.buildPublicUserInfo(targetRealmId, idUser));
        return Optional.of(idUser);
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

    public static Optional<String> linkAccountToRealm(String sourceRealmId, String sourcePassword, String targetRealmId,
                                                      String username, String newPassword, VaadinSession session) {
        return linkAccountToRealm(sourceRealmId, sourcePassword, targetRealmId, username, newPassword,
                VaadinSessionBridge.toHttpSession(session));
    }
}
