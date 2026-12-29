package com.projectt48.T10.interfaces;

import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.records.CaptchaSettings;
import com.projectt48.T10.records.T10DbTargets;

import java.util.Map;

/**
 * What a realm starts with — declared on the realm's own class, with everything else it declares:
 * override what differs from the default.
 *
 * <p><b>Starting values.</b> T10 reads them when the realm registers and seeds them once: from then
 * on the value stored by T10 prevails, and only T10's screens change it. Changing what a method
 * returns changes nothing on its own; {@link #configId()} is how the code imposes its values again,
 * once.
 *
 * <p>Read what is secret or depends on the deployment — the captcha keys, the instance — from the
 * environment or the application's configuration at run time; never write it in the class.
 */
public interface RealmSettingsSupport {

    /**
     * The instance of T10 this realm names, which makes it the default realm: lower-case letters
     * and digits, a letter first, 16 characters at most. Exactly one realm of the application gives
     * one; the others return null (the default). It never changes: another identifier is another
     * instance — another folder, other databases.
     */
    default String instance() {
        return null;
    }

    /**
     * The name of the application this JVM runs, recorded with what its realm classes impose
     * (configId) in the configuration history — to tell two applications sharing an instance apart.
     * Declared by the default realm alone, the one giving {@link #instance()}: T10 refuses it on any
     * other. Null (the default): the history says nothing of who applied.
     */
    default String application() {
        return null;
    }

    /**
     * Where T10's three databases are at the first start. Declared by the default realm alone, the
     * one giving {@link #instance()}: T10 refuses it on any other. Read when that realm registers,
     * before anything of T10's opens. A seed: once the first start has recorded the structure, it
     * prevails, and only the DevCenter's structure screen moves a database. The one exception is a
     * pool of the application (DbTarget#of), handed over at every start. Null (the default): each
     * database is T10's choice.
     */
    default T10DbTargets databases() {
        return null;
    }

    /**
     * The identifier of this class's values. Null (the default): the values seed the realm at its
     * first start, and the stored ones prevail afterwards. Any other text, never blank: the first
     * start that meets an identifier never applied to this realm in this instance replaces what is
     * stored with this class's values — once, recorded in the realm's configuration history with the
     * fields it changed. An identifier already applied, an earlier one included, is never applied
     * again.
     */
    default String configId() {
        return null;
    }

    /** The name shown for the realm; null for "T10". */
    default String appName() {
        return null;
    }

    /**
     * What stands for the realm next to its name: the name of a Font Awesome icon (« house »), or the
     * address of an image — a path of the application, or https (RealmIcon). Null (the default) for
     * none.
     */
    default String icon() {
        return null;
    }

    /** Whether the realm's pages start dark. */
    default boolean darkTheme() {
        return false;
    }

    /**
     * Whether the realm's pages start in the compact look, for whoever chose none: plain, opaque, without
     * the animated background. False (the default) leaves it to the application (T48Theme#defaultDensity).
     */
    default boolean compactDisplay() {
        return false;
    }

    /**
     * The accent colour of the realm's pages, for whoever chose none: the name of one of vaadinUi's —
     * {@code Accent.INDIGO.name()}. Null (the default) for the application's (T48Theme#defaultAccent).
     */
    default String accent() {
        return null;
    }

    /** Logical key → translation file (path or URL), loaded like T10's own (Prefs#translate). */
    default Map<String, String> translationFiles() {
        return Map.of();
    }

    /** Whether visitors may register on this realm. */
    default boolean selfRegistrationAllowed() {
        return true;
    }

    /** Whether people may log in to this realm. */
    default boolean loginAllowed() {
        return true;
    }

    /**
     * The address of this realm's auto-created administrator; null (the default) for the
     * installation's, admin@&lt;instance&gt;.t10.local, which its holder replaces with a real one.
     */
    default String adminEmail() {
        return null;
    }

    /** How long a session signed in to this realm lives without activity. */
    default SessionTimeout sessionTimeout() {
        return SessionTimeout.DEFAULT;
    }

    /**
     * Whether a session signed in to this realm outlives a restart of the application, where the container
     * keeps sessions (Tomcat may) and the stop lasted under two minutes. No, the default: a stop signs
     * everybody out.
     */
    default boolean sessionKeptOnRestart() {
        return false;
    }

    /**
     * What the codes of this realm's new second factors are computed with; those already set up keep
     * theirs. SHA-1, the default, is what every authenticator application computes (OtpAlgorithm).
     */
    default OtpAlgorithm otpAlgorithm() {
        return OtpAlgorithm.SHA1;
    }

    /** Whether a registration becomes an account only once somebody validates it. */
    default boolean accountVerificationRequired() {
        return false;
    }

    /** The longest a registration request is kept, waiting or settled. */
    default AutomaticDeleteVerifiedAccount accountRequestMaxKeep() {
        return AutomaticDeleteVerifiedAccount.DEFAULT;
    }

    /** How long the emergency lock of Mon compte → Connexions locks the account; never UNBLOCK. */
    default BlockDuration emergencyLock() {
        return BlockDuration.ONE_DAY;
    }

    /** The captcha in front of the realm's anonymous forms; null (the default) for none. */
    default CaptchaSettings captcha() {
        return null;
    }

    /**
     * Whether the realm owns no accounts — a module's realm, its pages reached by administrators of
     * another realm (@AccountRealm(anyRealm = true)): no registration, no login, never the default
     * realm, whatever else the class says.
     */
    default boolean technicalRealm() {
        return false;
    }
}
