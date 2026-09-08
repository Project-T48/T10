package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Roles;
import com.projectt48.T10.functions.PreferenceByContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.context.StartupGate;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.captcha.CaptchaChallengeView;
import com.projectt48.T10.view.StartupView;
import com.projectt48.T10.view.loginView;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.HasElement;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterListener;
import com.vaadin.flow.router.HasErrorParameter;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;

public class AccountSecurityFilter implements BeforeEnterListener {

    // Last safety net for the T10 configuration, and the only one that needs no server support:
    // register() now refuses a realm that contradicts itself, and T10StartupListener asks the
    // default-realm question once every startup observer has run — but a container that fires no
    // StartupEvent has neither, and the first navigation is still the one moment guaranteed to
    // come after every host .register() call.
    // static/volatile: runs on every navigation, possibly across multiple filter instances.
    private static volatile boolean configurationValidated = false;

    private static void transContext(AccountRealm annotation, HttpSession session, Class<? extends FullRealmDefinition> realmClass) {
        if (session != null && annotation != null) {
            if (annotation.bindsRealm()) TargetUrlCache.saveRequestedRealmClass(session, realmClass);
            else
                TargetUrlCache.saveRequestedRealmClass(session, TargetUrlCache.displayRequestRealmConfig(session).getRealmClass());
        }
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        // One-time T10 config validation (see configurationValidated above); must run first since
        // realm resolution below has no valid fallback without a default realm.
        if (!configurationValidated && AppContext.isInitialized()) {
            RealmConfigValidator.validateAll();
            configurationValidated = true;
        }

        Class<?> targetClass = event.getNavigationTarget();
        VaadinSession session = VaadinSession.getCurrent();
        UI ui = event.getUI();

        // 0. Exception: error views and internal Vaadin components
        if (HasErrorParameter.class.isAssignableFrom(targetClass) ||
                targetClass.getName().startsWith("com.vaadin.flow.")) {
            return;
        }

        // 0-. Somebody already decided where this navigation goes — another BeforeEnterListener,
        // the host's own guard, or an error reroute. Stand down.
        //
        // Safe because a forward or reroute re-runs the navigation for its target, and this filter
        // runs again there: the guard applies at the destination, which is the view that will
        // actually render. Overriding here would not add protection, it would only take the
        // decision away from whoever had more context.
        //
        // Without this, T10's own forwardTo silently won over a host's, and everything below —
        // session realm context, captcha staging, the block re-check — ran against a navigation
        // that was never going to happen.
        if (event.hasForwardTarget() || event.hasRerouteTarget()) {
            return;
        }

        // 0bis. Startup gate — BEFORE anything that touches AppContext. Under Quarkus the HTTP
        // server can accept a request before T10 has finished initialising; every line below
        // assumes realms exist, and reaching them first produced an intermittent
        // IllegalStateException on the first visitor. Waiting is the right answer: initialisation
        // takes seconds, and a request that pauses is invisible where an error page is not.
        // The startup view itself must skip this, or it would wait on the gate it exists to announce —
        // an endless forward loop.
        if (!StartupView.class.isAssignableFrom(targetClass) && !StartupGate.awaitReady()) {
            event.forwardTo(StartupView.class);
            return;
        }

        // 1. @AccountRealm is mandatory on application views
        if (!targetClass.isAnnotationPresent(AccountRealm.class)) {
            LogAPI.error("AccountSecurityFilter", "La vue [" + targetClass.getName() + "] n'est pas annotée @AccountRealm. Accès refusé.");
            throw new IllegalArgumentException(
                    "Configuration manquante : La vue [" + targetClass.getName() +
                            "] doit être annotée avec @AccountRealm."
            );
        }

        AccountRealm annotation = targetClass.getAnnotation(AccountRealm.class);
        // Resolved before transContext(): some internal T10 views keep bindsRealm()=true
        // (the default), which makes transContext persist this class to the session. Must
        // reassign the local var here or the raw T10.class would get written despite `config`
        // resolving correctly below — see AppContext.resolveAnnotationDefaultRealmClass javadoc.
        Class<? extends FullRealmDefinition> realmClass = AppContext.get().resolveAnnotationDefaultRealmClass(annotation.valueRealm());
        AppConfig config = AppContext.get().getConfigByRealmClass(realmClass);
        String resolvedRealmId = config.getRealmId();

        // Update session context
        UserSessionContext.setCurrentRealm(resolvedRealmId);
        transContext(annotation, VaadinSessionBridge.toHttpSession(session), realmClass);

        // Reapply the user's saved locale on every navigation; otherwise UI locale stays derived
        // from the browser's Accept-Language header and the saved preference has no effect.
        applyPreferredLocale(session, ui);

        // Same reasoning, for the session's idle lifetime: it has to be re-applied per navigation
        // because the login views renew the HTTP session right after authenticating, which drops
        // any value set at login time. See SessionPolicy for the shortest-wins multi-realm rule.
        if (session.getService() != null && session.getSession() != null) {
            SessionPolicy.apply(VaadinSessionBridge.toHttpSession(session), config);

            // Operator kill switch: the api façade already refuses to grant new sessions, but sessions
            // opened before the restart that engaged it are still valid. Closing them here — on
            // the navigation, the one moment their holder is definitely present — is what makes
            // "this build authenticates nobody" true rather than "authenticates nobody new".
            // Public routes are untouched: the host's own pages must stay up (see KillSwitch).
            if (KillSwitch.isEngaged()) {
                disengageAuthenticatedRealms(VaadinSessionBridge.toHttpSession(session));
            }
        }

        // 2bis. CAPTCHA gate — resolved and enforced here, BEFORE the PUBLIC/login bypass below,
        // so every route (private AND public, including login/self-registration) is covered by
        // design; individual views no longer render/verify their own CaptchaWidget. See
        // AppContext#resolveCaptchaConfig for the allRealm fallback chain and
        // TargetUrlCache#isCaptchaPassed for the once-per-(session,realm-context) semantics.
        // Guarded like step 4 below (expired/nonexistent session): with no valid session there's
        // nowhere to persist a passed-flag anyway — falls through to the existing expired-session
        // handling, which redirects to login and re-enters this filter with a fresh session, where
        // the gate then fires correctly.
        if (!CaptchaChallengeView.class.isAssignableFrom(targetClass)
                && session.getService() != null && session.getSession() != null) {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
            AppConfig captchaConfig = AppContext.get().resolveCaptchaConfig(config, annotation.anyRealm());
            if (captchaConfig.getCaptchaProvider() != CaptchaProvider.NONE
                    && !TargetUrlCache.isCaptchaPassed(httpSession, resolvedRealmId)) {
                TargetUrlCache.saveLocation(httpSession, resolvedRealmId, event.getLocation().getPath());
                TargetUrlCache.saveCaptchaChallenge(httpSession, resolvedRealmId, captchaConfig.getRealmId());
                event.forwardTo(CaptchaChallengeView.class);
                return;
            }
        }

        // 3. Public route or Login view (target)
        if (annotation.access() == RouteAccess.PUBLIC || loginView.class.isAssignableFrom(targetClass)) {
            return;
        }

        // 4. Expired / non-existent session check
        if (session.getService() == null || session.getSession() == null) {
            TargetUrlCache.markSessionExpired(VaadinSessionBridge.toHttpSession(session), resolvedRealmId);
            saveLocationSafely(session, resolvedRealmId, event);
            redirectToLogin(event, targetClass, ui);
            return;
        }

        // 5. Multi-realm "allRealm" support
        if (annotation.anyRealm()) {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
            if (SecurityContext.isAnyRealmAuthenticated(httpSession)) {
                if (forceLogoutIfBlocked(httpSession, resolvedRealmId, SecurityContext.getSharedUserId(httpSession), event, targetClass, ui)) {
                    return;
                }
                if (annotation.requiredRoleForNoPublicAccess() != Role.GUEST && !hasRequiredRoleOnAnyAuthenticatedRealm(httpSession, annotation.requiredRoleForNoPublicAccess())) {
                    LogAPI.warn("AccountSecurityFilter", "Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
                            + SecurityContext.getSharedUserId(httpSession) + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur au moins un realm authentifié.");
                    event.forwardTo(TargetUrlCache.defaultLandingPath());
                    return;
                }
                return;
            }
            saveLocationSafely(session, resolvedRealmId, event);
            redirectToLogin(event, targetClass, ui);
            return;
        }

        // 6. Standard authentication check
        HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
        SecurityContext secContext = SecurityContext.getHttp(httpSession, config, resolvedRealmId);
        SecurityContext.AuthStatus status = secContext.getStatus();

        if (status == SecurityContext.AuthStatus.ANONYMOUS) {
            saveLocationSafely(session, resolvedRealmId, event);
            redirectToLogin(event, targetClass, ui);
            return;
        }

        // 7. Awaiting 2FA validation
        if (status == SecurityContext.AuthStatus.AWAITING_2FA) {
            redirectToLogin(event, targetClass, ui);
            return;
        }

        // 7bis. Admin block, checked mid-session (not just at login/verifyOtp/passkey/OIDC) —
        // otherwise a user blocked while already logged in keeps full access until their session
        // naturally expires. See forceLogoutIfBlocked for the caching discipline.
        if (forceLogoutIfBlocked(httpSession, resolvedRealmId, secContext.getUserId(), event, targetClass, ui)) {
            return;
        }

        // 8. Role-based access control (per-realm RBAC). GUEST (default) requires no role.
        if (annotation.requiredRoleForNoPublicAccess() != Role.GUEST) {
            boolean hasRole = Roles.hasRole(resolvedRealmId, secContext.getUserId(), annotation.requiredRoleForNoPublicAccess());
            if (!hasRole) {
                LogAPI.warn("AccountSecurityFilter", "Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
                        + secContext.getUserId() + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur le realm [" + resolvedRealmId + "].");
                event.forwardTo(TargetUrlCache.defaultLandingPath());
            }
        }
    }

    /**
     * Checks (with caching — see TargetUrlCache#isBlockCheckStale) whether idUser is currently
     * blocked on realmId, and if so, forces the realm's session closed and redirects to login
     * with a dedicated message (see TargetUrlCache#markAccountBlocked /
     * loginView#consumeAccountBlockedFlag), instead of leaving an already-authenticated,
     * newly-blocked user with access until their session naturally expires.
     *
     * @return true if the user was blocked (caller must return immediately after)
     */
    private boolean forceLogoutIfBlocked(HttpSession httpSession, String realmId, String idUser,
                                          BeforeEnterEvent event, Class<?> targetClass, UI ui) {
        if (idUser == null) {
            return false;
        }
        boolean blocked;
        if (TargetUrlCache.isBlockCheckStale(httpSession, realmId)) {
            blocked = AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId).isPresent();
            TargetUrlCache.cacheBlockStatus(httpSession, realmId, blocked);
        } else {
            blocked = TargetUrlCache.getCachedBlockStatus(httpSession, realmId);
        }
        if (blocked) {
            Auth.logout(realmId, httpSession);
            TargetUrlCache.markAccountBlocked(httpSession, realmId);
            redirectToLogin(event, targetClass, ui);
        }
        return blocked;
    }

    /**
     * requiredRole check for allRealm views: granted if the shared idUser has the role on at
     * least one realm the session is currently authenticated on.
     */
    /**
     * Logs the session out of every realm it is authenticated on. Called only while the kill
     * switch is engaged; the private-route gates further down then see an anonymous session and
     * redirect to login, where Auth#login answers SystemDisabled — so the user gets the maintenance
     * message rather than a silent bounce.
     */
    private static void disengageAuthenticatedRealms(HttpSession httpSession) {
        for (AppConfig authenticatedRealm : SecurityContext.getListRealm(httpSession, true)) {
            SecurityContext.getHttp(httpSession, authenticatedRealm, authenticatedRealm.getRealmId())
                    .logout(httpSession);
            LogAPI.warn("AccountSecurityFilter", "[T10] Session fermée sur " + authenticatedRealm.getRealmId()
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
        }
    }

    private static boolean hasRequiredRoleOnAnyAuthenticatedRealm(HttpSession session, Role requiredRole) {
        String idUser = SecurityContext.getSharedUserId(session);
        if (idUser == null) {
            return false;
        }
        for (AppConfig authenticatedRealm : SecurityContext.getListRealm(session, true)) {
            if (Roles.hasRole(authenticatedRealm.getRealmId(), idUser, requiredRole)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Applies the user's saved locale (via PreferenceByContext.getLocale) to the current UI.
     * Silently ignored if the session is unusable — browser locale is used instead, navigation
     * still proceeds.
     */
    private void applyPreferredLocale(VaadinSession session, UI ui) {
        if (session == null || ui == null) return;
        try {
            ui.setLocale(PreferenceByContext.getLocale(VaadinSessionBridge.toHttpSession(session)));
        } catch (IllegalStateException ignored) {
        }
    }

    /**
     * Sends an unauthorised visitor to the login view.
     * <p>
     * <b>Only the target is consulted, never where the visitor came from.</b> This used to also
     * skip the redirect when the SOURCE view was the login page, and that was an authentication
     * bypass: an unauthenticated visitor sitting on the login page is the ordinary case, so the
     * redirect it was supposed to perform simply did not happen and the private view rendered.
     * It reached every caller — expired session, allRealm, anonymous, awaiting 2FA, and a
     * blocked account — which is why it looked like "one page in two" rather than one broken
     * screen. The 2FA case was the worst: someone who had entered a correct password but no code
     * is by definition on the login view, so the second factor could be walked straight past.
     * <p>
     * Target-only is also all that loop protection ever needed: forwarding to login FROM login is
     * the loop, and {@code isTargetLogin} is what prevents it. Where the visitor came from is
     * relevant to which page to return them to afterwards ({@link #saveLocationSafely}), never to
     * whether they are allowed in.
     */
    private void redirectToLogin(BeforeEnterEvent event, Class<?> targetClass, UI ui) {
        if (!mustRedirectToLogin(targetClass)) {

            return;
        }
        if (ui != null && isSourceLoginView(ui)) {
            event.rerouteTo(loginView.class);
            ui.getPage().reload();
            return;
        }
        event.forwardTo(loginView.class);
    }

    /**
     * Whether the visitor is currently looking at the login view.
     * <p>
     * This decides HOW to deny — reroute rather than forward — and never WHETHER to deny. Making
     * it part of the "whether" is what allowed unauthenticated visitors through: an unauthenticated
     * visitor is on the login view by definition, so the guard skipped itself exactly when it was
     * needed. Keep the two questions apart.
     */
    private boolean isSourceLoginView(UI ui) {
        if (ui == null) {
            return false;
        }
        List<HasElement> targetsChain = ui.getInternals().getActiveRouterTargetsChain();
        if (targetsChain.isEmpty()) {
            return false;
        }
        // First element of the chain is the current active view
        return loginView.class.isAssignableFrom(targetsChain.getFirst().getClass());
    }

    /**
     * The redirect decision, isolated so it can be tested: it takes the target and nothing else.
     * Any future parameter added here is a candidate for the same bug.
     */
    static boolean mustRedirectToLogin(Class<?> targetClass) {
        return !loginView.class.isAssignableFrom(targetClass);
    }

    /**
     * Remembers where the visitor was trying to go, so login can send them there afterwards.
     * <p>
     * Target-only, for the same reason as {@link #mustRedirectToLogin} — and it used to carry the
     * same source check, with a milder consequence: a visitor coming from the login page lost the
     * destination they had asked for and landed on the default page instead. That case became the
     * normal one as soon as the redirect started working, since an unauthenticated visitor is on
     * the login page by definition.
     * <p>
     * Only the login view is excluded, and that exclusion is what matters: recording it as the
     * post-login destination would send the visitor back to login after logging in.
     */
    private void saveLocationSafely(VaadinSession session, String realmId, BeforeEnterEvent event) {
        if (session == null) return;

        if (!loginView.class.isAssignableFrom(event.getNavigationTarget())) {
            TargetUrlCache.saveLocation(VaadinSessionBridge.toHttpSession(session), realmId, event.getLocation().getPath());
        }
    }
}