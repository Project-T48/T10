package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.interfaces.RealmLoginDisabledException;
import com.projectt48.T10.interfaces.SelfRegistrationDisabledException;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.T10.records.PublicUserInfo;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.logFacility.LogAPI;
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


    // ===== Password policy =====
    // The same rules registerAccount()/updatePassword() enforce, exposed so a host's own form can
    // check before submitting and say why — rather than discovering the rule from a rejection.

    /**
     * Whether this password satisfies this realm's policy. Null is never valid.
     * <p>
     * Takes the realm because the rule is the realm's, not T10's: see
     * {@link com.projectt48.T10.interfaces.PasswordPolicySupport}, which a realm implements to set
     * its own length and character classes.
     * <p>
     * Checking here does not replace the check T10 performs on write: this is for telling someone
     * early, not for deciding whether the account gets created.
     */
    public static boolean isPasswordValid(String realmId, String password) {
        return Password.isValid(realmId, password);
    }


    /**
     * The policy stated in words, in the visitor's language, ready to show beside a password field
     * — the message T10's own forms display, so a host that writes its own form says the same
     * thing rather than a second description that can drift out of step with the rule.
     * <p>
     * Built from the realm's live policy, so changing the rule changes the sentence: there is no
     * copy of it anywhere to forget to update.
     */
    public static String getPasswordRequirements(String realmId, HttpSession session) {
        return Password.requirementsMessage(realmId, session);
    }


    /** VaadinSession overload of {@link #getPasswordRequirements(String, HttpSession)}. */
    public static String getPasswordRequirements(String realmId, VaadinSession session) {
        return Password.requirementsMessage(realmId, VaadinSessionBridge.toHttpSession(session));
    }


    /**
     * The rule in force on this realm: the realm's own code, hardened by anything an administrator
     * added from the panel.
     */
    public static PasswordPolicySupport getPasswordPolicy(String realmId) {
        return Password.policyOf(realmId);
    }


    /**
     * The rule this realm declares IN CODE, ignoring the panel — the floor an administrator may
     * raise but never go under.
     * <p>
     * Exists for a screen showing both: what the developer requires (not negotiable from a browser)
     * and what an administrator added on top.
     */
    public static PasswordPolicySupport getDeclaredPasswordPolicy(String realmId) {
        return Password.declaredPolicyOf(realmId);
    }


    /**
     * Admin-facing: tightens this realm's password rule, persisted and effective immediately.
     * <p>
     * <b>Only ever tightens.</b> The stored values are merged with the realm's own by taking the
     * stricter of each (see EffectivePasswordPolicy), so nothing saved here can remove a
     * requirement the developer wrote. This method refuses a weaker value outright rather than
     * storing one that would silently have no effect — an administrator told "the realm already
     * requires 16" can act on that, where a form that appears to accept 10 teaches them something
     * false.
     * <p>
     * The special-character set and the hash algorithm are not settable: "stricter" is undefined
     * for both, so they stay in the realm's code (see PasswordPolicyOverride).
     *
     * @param minLength 0 to add no length requirement of your own
     * @param hashLevel null to keep the realm's own
     * @throws IllegalArgumentException if a value is weaker than the realm's declared rule
     */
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


    /**
     * Admin-facing: drops what the panel added — the realm goes back to exactly the rule its code
     * declares. Takes effect on the next check, no restart.
     */
    public static void resetPasswordPolicyOverride(String realmId) {
        PasswordPolicyOverrideStore.remove(realmId);
    }


    /** What the panel currently adds to this realm's rule, empty when it adds nothing. */
    public static Optional<PasswordPolicyOverride> getPasswordPolicyOverride(String realmId) {
        return PasswordPolicyOverrideStore.load(realmId).filter(override -> !override.isEmpty());
    }


    /**
     * FAMILY 1, same reasoning as getRealmConfig. Public view of a known idUser, independent
     * of any session — useful for admin back-office screens.
     */
    public static Optional<PublicUserInfo> getUserInfo(String realmId, String idUser) {
        if (idUser == null || idUser.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(ApiSupport.buildPublicUserInfo(realmId, idUser));
    }


    /**
     * Registers a new account on this realm (auto-assigns role USER, see
     * User.registerNewAccount). Returns Optional.empty() — FAMILY 1, not an error — if public
     * self-registration is disabled on this realm, rather than propagating
     * SelfRegistrationDisabledException. Can still throw IllegalArgumentException for username
     * already taken, email already registered on this realm, or an invalid password
     * (Password.isValid) — those remain input errors, not an absent result.
     */
    public static Optional<String> registerAccount(String realmId, String email, String username, String rawPassword) {
        return registerAccount(realmId, email, username, rawPassword, null);
    }


    /**
     * Variant of registerAccount() accepting an already-verified 2FA secret (registration
     * triggered from a flow where 2FA was set up and confirmed before account creation) — same
     * guards and events as the 4-arg variant, which delegates here with
     * verifiedTwoFactorSecret = null.
     */
    public static Optional<String> registerAccount(String realmId, String email, String username, String rawPassword, String verifiedTwoFactorSecret) {
        if (KillSwitch.isEngaged()) {
            // Creating accounts is barred too: a switch that only blocked login would still let an
            // installation accumulate accounts through whatever flaw it was engaged for.
            LogAPI.warn("Accounts", "[T10] Inscription refusée sur " + realmId
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY
                    + ") — raison : " + KillSwitch.reason());
            return Optional.empty();
        }
        try {
            String idUser = AppContext.get().getUserService().registerNewAccount(realmId, email, username, rawPassword, verifiedTwoFactorSecret, null);
            ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
            return Optional.of(idUser);
        } catch (SelfRegistrationDisabledException e) {
            return Optional.empty();
        }
    }


    /**
     * Whether username is already taken on this realm (username is local to the realm, see
     * User.java) — read-only pre-check before registration.
     */
    public static boolean existsByUsername(String realmId, String username) {
        return AppContext.get().getUserService().existsByUsername(realmId, username);
    }


    /**
     * FAMILY 1: normal business question ("does this realm already have any account?"), not
     * an error. Used by the host to decide whether to run admin bootstrap (see
     * registerAdminAccount below).
     */
    public static boolean isFirstRun(String realmId) {
        return AppContext.get().getUserService().isFirstRun(realmId);
    }


    /**
     * Anti-spam pre-check for registration — call before registerAccount() on a public form.
     * Reuses BruteForceGuard, but keyed by a host-supplied hostKey (IP, device fingerprint,
     * etc.) rather than email: registration spam typically uses a different email every
     * attempt, so an email-based key wouldn't throttle anything.
     * <p>
     * Unlike login, every call records a delay for the next one regardless of whether the
     * registration that follows succeeds — this is a rate throttle on the action itself, not
     * brute-force detection by repeated failures. No recordSuccess() exists for this guard on
     * purpose.
     *
     * @throws TooManyAttemptsException if hostKey exceeded the allowed rate — left uncaught
     *                                  here (unlike login()/verifyOtp()): this is a distinct pre-check, not an action
     *                                  to convert into an AuthResult.
     */
    public static void checkRegistrationAllowed(String realmId, String hostKey) {
        String guardKey = "register:" + realmId + ":" + (hostKey == null ? "" : hostKey.trim().toLowerCase());
        BruteForceGuard.assertNotBlocked(guardKey);
        BruteForceGuard.recordFailure(guardKey);
    }


    /**
     * Changes an account's password on this realm. Returns false if idUser is blank or
     * newPassword/confirmPassword don't match; may throw IllegalArgumentException if the new
     * password fails Password.isValid().
     */
    public static boolean updatePassword(String realmId, String idUser, String newPassword, String confirmPassword) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setPassword(newPassword);
        update.setConfirmPassword(confirmPassword);
        return AppContext.get().getUserService().updateConnectAccount(realmId, update);
    }


    /**
     * Changes an account's username on this realm (username is local to the realm — no impact
     * on other realms of the same idUser).
     */
    public static boolean updateUsername(String realmId, String idUser, String newUsername) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setUsername(newUsername);
        return AppContext.get().getUserService().updateUsername(realmId, update);
    }


    /**
     * Display username of idUser on this realm (falls back to idUser if none found).
     */
    public static String getUsername(String realmId, String idUser) {
        return AppContext.get().getUserService().username(realmId, idUser);
    }


    /**
     * Verifies a password WITHOUT opening a session (unlike login()) — for identity
     * confirmation before a sensitive operation (disabling 2FA, etc.). Reuses login()'s
     * BruteForceGuard (same guardKey) so an attacker can't bypass the login throttle through
     * this entry point. Does not fire fireLoginSuccess/fireLoginFailure, but fires
     * fireAccountLocked on lockout, like login().
     */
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


    /**
     * FAMILY 1: resolves the idUser for account recovery by email, empty if unknown/not
     * registered on this realm — anti-enumeration (both DB queries always run, see
     * User.idUserForRescue; only the return value differs). Faking a decoy idUser to defeat
     * enumeration is the caller's responsibility; this method reflects absence faithfully.
     */
    public static Optional<RecordIdUser> idUserForRescue(String realmId, String email) {
        return Optional.ofNullable(AppContext.get().getUserService().idUserForRescue(realmId, email));
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

    public static Optional<PublicUserInfo> getCurrentUser(String realmId, VaadinSession session) {
        return getCurrentUser(realmId, VaadinSessionBridge.toHttpSession(session));
    }
}
