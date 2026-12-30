package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.exceptions.UnknownRealmException;
import com.projectt48.T10.functions.TotpSecret;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

/** The second factor: its set-up, and its renewal when it has to go. */
public final class Otp {
    private Otp() {
    }

    /**
     * Whether this account has a second factor on this realm.
     *
     * @throws UnknownRealmException no realm bears this name
     */
    public static boolean isUseOtp(String realmId, String idUser) {
        AppContext.get().getConfig(realmId);
        return AppContext.get().getUserService().isUseOtp(realmId, idUser);
    }

    /**
     * Gives the account this second factor, or takes the one it has away with {@code null}. For the
     * application's own code: nobody is asked anything — check a code first ({@link #verifyTemporaryOtp});
     * see {@link #renew} for the holder of an account that has to change it.
     */
    public static boolean updateTwoFactorSecretWithoutProof(String realmId, String idUser, String twoFactorSecret) {
        UserUpdateAccount update = new UserUpdateAccount();
        update.setIdUser(idUser);
        update.setTwoFactorSecret(twoFactorSecret);
        return AppContext.get().getUserService().update2FaActivation(realmId, update);
    }

    /** A new secret in SHA-1, whatever the realm chose — prefer {@link #generateNewOtpSecret(String)}. */
    public static String generateNewOtpSecret() {
        return AppContext.get().getUserService().generateNew2FaSecret();
    }

    /**
     * A new secret for this realm, its algorithm the one the realm chose (OtpAlgorithm). The text
     * holds both: give it as it is to {@link #generateOtpQrCode}, {@link #verifyTemporaryOtp} and
     * {@link #updateTwoFactorSecretWithoutProof}.
     */
    public static String generateNewOtpSecret(String realmId) {
        return AppContext.get().getSecondFactorRenewalService().generate(realmId).text();
    }

    public static byte[] generateOtpQrCode(String realmId, String username, String secret) {
        return AppContext.get().getUserService().generateQrCodePng(realmId, username, secret);
    }

    public static boolean verifyTemporaryOtp(String secret, String code) {
        return AppContext.get().getUserService().verifyTemporary2FaCode(secret, code);
    }

    // ===== Renewal: the second factor that has to be set up again =====

    /**
     * Demands a new second factor of this account: what it holds open on this realm closes now, and
     * its next login that uses the old one goes through the set-up of another before anything else.
     * Until then the old one is still asked: the account is never left without. For the
     * application's own code — nobody is checked here; an administrator goes through
     * {@link Admin#demandSecondFactorRenewal}.
     *
     * @return false when the account has none on this realm
     */
    public static boolean demandRenewal(String realmId, String idUser) {
        boolean demanded = AppContext.get().getSecondFactorRenewalService().demand(realmId, idUser);
        if (demanded) {
            LogAPI.infoFor("T10", "Otp", "[T10] New second factor demanded of " + idUser + " on " + realmId + ".");
        }
        return demanded;
    }

    /**
     * The same of every account of this realm that has a second factor. An action, not a setting:
     * called at every start, it would ask for a new one after every start.
     *
     * @return how many accounts it reached
     */
    public static int demandRenewalOfRealm(String realmId) {
        int reached = AppContext.get().getSecondFactorRenewalService().demandOfRealm(realmId);
        LogAPI.warnFor("T10", "Otp", "[T10] New second factor demanded of every account of " + realmId + ": " + reached + ".");
        return reached;
    }

    /** The same on every realm of the installation. */
    public static int demandRenewalEverywhere() {
        return AppContext.get().getAllConfigs().values().stream()
                .filter(config -> !config.isTechnicalRealm())
                .mapToInt(config -> demandRenewalOfRealm(config.getRealmId()))
                .sum();
    }

    /**
     * Whether this session signed in with a second factor that has to go: nothing else is open to it
     * until {@link #renew} — T10's arrival asks for it.
     */
    public static boolean isRenewalDue(String realmId, HttpSession session) {
        if (!ApiSupport.isSecondFactorDue(session, realmId)) {
            return false;
        }
        SecurityContext context = ApiSupport.securityContext(realmId, session);
        if (!context.isSignedIn()) {
            return false;
        }
        if (!isUseOtp(realmId, context.getUserId())) {
            // Taken away since the login, by an administrator: nothing left to replace.
            ApiSupport.markSecondFactorDue(session, realmId, false);
            return false;
        }
        return true;
    }

    /**
     * Replaces the second factor this session has just signed in with, a code of the new one having
     * been checked first ({@link #verifyTemporaryOtp}).
     *
     * @throws IllegalStateException no renewal is due on this session
     */
    public static boolean renew(String realmId, String twoFactorSecret, HttpSession session) {
        if (!isRenewalDue(realmId, session)) {
            throw new IllegalStateException("[T10] No second factor to replace on this session of " + realmId + ".");
        }
        if (twoFactorSecret == null || twoFactorSecret.isBlank() || TotpSecret.parse(twoFactorSecret).isWeak()) {
            return false;
        }
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        if (!updateTwoFactorSecretWithoutProof(realmId, idUser, twoFactorSecret)) {
            return false;
        }
        ApiSupport.markSecondFactorDue(session, realmId, false);
        LogAPI.infoFor("T10", "Otp", "[T10] Second factor of " + idUser + " replaced on " + realmId + ".");
        return true;
    }
}
