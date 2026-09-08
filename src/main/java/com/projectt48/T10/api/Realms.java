package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.TargetUrlCache;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Realms {
    private Realms() {
        // groupe statique, non instanciable
    }


    // ===== Realm configuration =====

    /**
     * FAMILY 1: absence is a normal outcome (unknown/typo'd realmId) — caller can act on it.
     * Returns this realm's AppConfig, empty if unknown. Strict resolution: unlike
     * AppContext.getConfig(realmId), never silently falls back to the default realm.
     */
    public static Optional<AppConfig> getRealmConfig(String realmId) {
        if (realmId == null || realmId.isBlank() || !AppContext.get().isRealmRegistered(realmId)) {
            return Optional.empty();
        }
        return Optional.of(AppContext.get().getAllConfigs().get(realmId));
    }


    /**
     * Lists the realmIds of ALL currently registered realms, regardless of authentication (see
     * getAuthenticatedRealms(session) for the session-scoped view).
     */
    public static List<String> getAllRealmIds() {
        return List.copyOf(AppContext.get().getAllConfigs().keySet());
    }


    /**
     * Whether realmId is registered, without fetching its full config.
     */
    public static boolean isRealmRegistered(String realmId) {
        return realmId != null && !realmId.isBlank() && AppContext.get().isRealmRegistered(realmId);
    }


    /**
     * Validates T10's realm configuration on the spot: exactly one realm declared default via
     * {@code new AppConfig(VotreRealm.class).withDefaultRealm()} (the fallback target when a
     * realmId is unknown or session context is absent — the internal T10 realm is locked out), and
     * every registered realm coherent on its own (see RealmConfigValidator for the full list).
     * <p>
     * <b>No longer the only thing standing between a broken configuration and a running server.</b>
     * Per-realm problems now fail inside {@code register()} itself, and the default-realm question
     * is asked automatically at the end of startup (T10StartupListener) — this call remains for a
     * host that wants the verdict at a moment of its own choosing, and for one on a container that
     * fires no startup event, where the automatic check falls back to the first navigation.
     * <p>
     * Unlike the automatic path, it never stands down: asked explicitly, it answers even when no
     * host realm has registered at all.
     *
     * @throws IllegalStateException if no realm is declared default, more than one is, or a
     *         registered realm cannot work as configured
     */
    public static void validateConfiguration() {
        RealmConfigValidator.validateAll();
    }


    /**
     * Whether PUBLIC self-registration is allowed on this realm. registerAccount() honors this
     * flag (returns empty when disabled); registerAdminAccount() intentionally bypasses it so
     * admin bootstrap still works with public registration closed.
     */
    public static boolean isSelfRegistrationAllowed(String realmId) {
        return AppContext.get().getConfig(realmId).isSelfRegistrationAllowed();
    }


    /**
     * FAMILY 2: absence is NOT a normal outcome here — it means the host app is misconfigured
     * (.register()/.run() never called, or realm never registered), not "user has no account
     * yet". Lets the internal IllegalStateException propagate rather than hiding it behind an
     * Optional the caller would have to check for a case that never happens in a correct setup.
     *
     * @throws IllegalStateException if no realm (not even the default) is registered
     */
    public static AppConfig getCurrentRealmConfig(HttpSession session) {
        return TargetUrlCache.displayRequestRealmConfig(session);
    }


    /**
     * Shortcut for getCurrentRealmConfig(session).getRealmId() — same FAMILY 2 behavior.
     *
     * @throws IllegalStateException if no realm (not even the default) is registered
     */
    public static String getCurrentRealmId(HttpSession session) {
        return getCurrentRealmConfig(session).getRealmId();
    }


    /**
     * The write side of {@link #getCurrentRealmConfig}: declares which realm the NEXT navigation
     * in this session should resolve to.
     * <p>
     * Exists for a view that switches which realm it is displaying WITHOUT navigating away — a
     * realm switcher on a screen using {@code @AccountRealm(anyRealm = true, bindsRealm =
     * false)}, T10's own AdminCenter and resumeAccount being the two examples. With
     * {@code bindsRealm = false}, AccountSecurityFilter does not record the switch on its
     * own — deliberately: {@code anyRealm = true} must not force a binding to any one realm by
     * itself. Without calling this, the choice would be visible only until the next navigation: a
     * page reload, or a redirect to loginView, would fall back to whichever realm was current
     * before the switch.
     * <p>
     * {@code bindsRealm = true} (the default) never needs this: the filter already does it
     * for every navigation to that view, from the realm the annotation names.
     *
     * @throws IllegalArgumentException if realmId is not a registered realm
     */
    public static void setRequestedRealm(String realmId, HttpSession session) {
        AppConfig config = getRealmConfig(realmId)
                .orElseThrow(() -> new IllegalArgumentException("[T10] Realm inconnu : " + realmId));
        TargetUrlCache.saveRequestedRealmClass(session, config.getRealmClass());
    }


    /**
     * Records where to send the visitor back once they finish logging in on this realm — the
     * "come back here afterwards" half of a realm switcher, {@link #setRequestedRealm} being the
     * "log in there" half.
     * <p>
     * Write-only on purpose: T10 consumes this itself at the end of every successful login, OTP,
     * captcha and OIDC callback flow, falling back to the host's index route (or "homeAccount")
     * when nothing was recorded. A caller that also consumed it would race those flows for the
     * same one-shot value.
     * <p>
     * Recorded per realm, so switching between two realms mid-login does not make one steal the
     * other's return destination.
     *
     * @param path where to return, as a route path — the login view itself is never a sensible
     *             value, and T10 does not record it (see AccountSecurityFilter#saveLocationSafely)
     */
    public static void setReturnLocation(String realmId, String path, HttpSession session) {
        TargetUrlCache.saveLocation(session, realmId, path);
    }


    /**
     * Where to send the visitor now that they have finished authenticating: the destination they
     * were originally heading for, or {@link #defaultLandingPath()} when there is none.
     * <p>
     * <b>One-shot.</b> Reading it clears it, so a second call returns the default — which is what
     * makes it safe against a double submit sending someone to a stale destination, and also why
     * only the code that actually performs the redirect should call it.
     * <p>
     * This is the read half of {@link #setReturnLocation}, and the two are normally used by
     * different parties: T10's filter records the destination when it turns an anonymous visitor
     * away, and whoever completes the login consumes it.
     */
    public static String consumeReturnLocation(String realmId, HttpSession session) {
        return TargetUrlCache.consumeLocation(session, realmId, defaultLandingPath());
    }


    /**
     * Where a visitor with no recorded destination should land: the host's own root route ("") if
     * it declared one and that route does not itself require authentication, otherwise
     * "homeAccount", T10's own always-public page.
     * <p>
     * Resolved at each call against the routes actually registered, so a host that adds an index
     * page later gets it without configuring anything here.
     */
    public static String defaultLandingPath() {
        return TargetUrlCache.defaultLandingPath();
    }


    /**
     * Changes a realm's idle session lifetime at runtime, persisting it like an admin edit from
     * the configuration screen — the change is live on the next navigation, no restart and no
     * logout needed (see SessionPolicy).
     * <p>
     * The other way to set this is {@code AppConfig.withSessionTimeout()} at register() time; this
     * one is for a host that decides the policy after startup. Since a persisted override always
     * wins over the host's static AppConfig (see AppContext#mergeRealmOverride), calling this once
     * means later restarts keep the value set here, not the one in the startup code.
     */
    public static void setSessionTimeout(String realmId, SessionTimeout sessionTimeout) {
        AppConfig current = AppContext.get().getConfig(realmId);
        AppContext.get().setRealmConfigOverride(realmId, current.getAppName(), current.isDarkTheme(),
                current.isSelfRegistrationAllowed(), !current.isLoginAllowed(), sessionTimeout);
    }


    /**
     * This realm's effective idle session lifetime — never null.
     */
    public static SessionTimeout getSessionTimeout(String realmId) {
        return AppContext.get().getConfig(realmId).getSessionTimeout();
    }


    /**
     * The realm every unresolved lookup falls back to — an unknown realmId, or a session with no
     * realm context yet.
     */
    public static String getDefaultRealmId() {
        return AppContext.get().getDefaultRealmId();
    }


    /**
     * Makes this realm the fallback target, persisted like an administrator's edit so it survives
     * restarts and outranks the host's {@code AppConfig.withDefaultRealm()}.
     * <p>
     * Exactly one realm is default at a time: the previous one is cleared in the same call.
     *
     * @throws IllegalArgumentException if realmId is the internal technical realm, which has login
     *         disabled and owns no accounts — as the fallback it would send every unresolved
     *         visitor to a realm nobody can authenticate on
     */
    public static void setDefaultRealm(String realmId) {
        AppContext.get().setDefaultRealm(realmId);
    }


    /**
     * Overrides this realm's host-declared configuration, persisted and live on the next
     * navigation — the same write the admin configuration screen performs.
     * <p>
     * <b>A persisted override always wins over the host's static AppConfig</b> (see
     * AppContext#mergeRealmOverride), including across restarts. Calling this once means the
     * values here, not the ones in the host's startup code, are what the realm runs on from then
     * on — until {@link #resetRealmConfigOverride}. That is the intent, and it is also the trap:
     * changing the startup code afterwards will look like it does nothing.
     * <p>
     * Every field is written together, so read the current values first and pass back the ones you
     * are not changing. {@link #setSessionTimeout} is the narrow version of this call for the one
     * field a host most often sets on its own.
     *
     * @param sessionTimeout null keeps the realm's current value rather than resetting it
     */
    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout) {
        AppContext.get().setRealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration,
                loginDisabled, sessionTimeout);
    }


    /**
     * Drops the persisted override: the realm goes back to exactly what the host declared at
     * registration.
     */
    public static void resetRealmConfigOverride(String realmId) {
        AppContext.get().resetRealmConfigOverride(realmId);
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

    public static AppConfig getCurrentRealmConfig(VaadinSession session) {
        return getCurrentRealmConfig(VaadinSessionBridge.toHttpSession(session));
    }

    public static String getCurrentRealmId(VaadinSession session) {
        return getCurrentRealmId(VaadinSessionBridge.toHttpSession(session));
    }

    public static void setRequestedRealm(String realmId, VaadinSession session) {
        setRequestedRealm(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static void setReturnLocation(String realmId, String path, VaadinSession session) {
        setReturnLocation(realmId, path, VaadinSessionBridge.toHttpSession(session));
    }

    public static String consumeReturnLocation(String realmId, VaadinSession session) {
        return consumeReturnLocation(realmId, VaadinSessionBridge.toHttpSession(session));
    }
}
