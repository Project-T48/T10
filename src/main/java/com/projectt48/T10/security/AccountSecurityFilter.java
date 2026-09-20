package com.projectt48.T10.security;

import com.projectt48.T10.api.Roles;
import com.projectt48.T10.functions.Forward;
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
import com.projectt48.T10.view.completeAccountView;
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

        // Whatever this navigation shows, the previous view's requirement no longer applies. A
        // private view declares its own once let through, below; ServletSecurityFilter enforces
        // it on every later request of this tab (OpenTabs).
        OpenTabs.declare(ui, OpenTabs.Requirement.NONE);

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
            Forward.to(event, StartupView.class);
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
        // Resolved before transContext(): a view with bindsRealm()=true (the default) has
        // transContext persist this class to the session. Must reassign the local var here or the
        // raw DefaultRealm placeholder would get written despite `config` resolving correctly
        // below — see AppContext.resolveAnnotationDefaultRealmClass javadoc.
        Class<? extends FullRealmDefinition> realmClass = AppContext.get().resolveAnnotationDefaultRealmClass(annotation.valueRealm());
        AppConfig config = AppContext.get().getConfigByRealmClass(realmClass);
        String resolvedRealmId = config.getRealmId();

        // Update session context
        UserSessionContext.setCurrentRealm(resolvedRealmId);
        transContext(annotation, VaadinSessionBridge.toHttpSession(session), realmClass);

        // Reapply the user's saved locale on every navigation; otherwise UI locale stays derived
        // from the browser's Accept-Language header and the saved preference has no effect.
        applyPreferredLocale(session, ui);

        // Idle expiry, admin blocks, the kill switch and the container's timeout are not decided
        // here: ServletSecurityFilter applies them to every request before it reaches Vaadin
        // (SessionRules), so the session this navigation reads already reflects them.

        // 2bis. CAPTCHA gate — resolved and enforced here, BEFORE the PUBLIC/login bypass below,
        // so every route (private AND public, including login/self-registration) is covered by
        // design; individual views no longer render/verify their own CaptchaWidget. See
        // TargetUrlCache#isCaptchaPassed for the once-per-(session,realm-context) semantics.
        // Guarded like step 4 below (expired/nonexistent session): with no valid session there's
        // nowhere to persist a passed-flag anyway — falls through to the existing expired-session
        // handling, which redirects to login and re-enters this filter with a fresh session, where
        // the gate then fires correctly.
        if (!CaptchaChallengeView.class.isAssignableFrom(targetClass)
                && session.getService() != null && session.getSession() != null) {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
            // The realm whose captcha this page stands behind is the one it displays. For a page that
            // does not move the session (bindsRealm = false — the login page itself), that is the
            // session's realm, not the default realm its annotation falls back to. Auth.login checks
            // the realm it logs into (CaptchaGuard): both must name the same realm, or a solved
            // captcha would never count.
            AppConfig gatedRealm = annotation.bindsRealm() ? config : TargetUrlCache.displayRequestRealmConfig(httpSession);
            String gatedRealmId = gatedRealm.getRealmId();
            // That realm's own captcha, never another's. A page spanning realms (anyRealm) used to take
            // the default realm's, or the first realm that had one: a captcha switched on for Beta then
            // stood in front of Mon compte opened from Alpha, and the captcha looked global.
            AppConfig captchaConfig = AppContext.get().resolveCaptchaConfig(gatedRealm, false);
            if (captchaConfig.getCaptchaProvider() != CaptchaProvider.NONE
                    && !TargetUrlCache.isCaptchaPassed(httpSession, gatedRealmId)) {
                // Query string included — see saveLocationSafely.
                TargetUrlCache.saveLocation(httpSession, gatedRealmId, event.getLocation().getPathWithQueryParameters());
                TargetUrlCache.saveCaptchaChallenge(httpSession, gatedRealmId, captchaConfig.getRealmId());
                Forward.to(event, CaptchaChallengeView.class);
                return;
            }
        }

        // 3. Public route or Login view (target). Requires nothing — but activity on the page still
        // counts for the realm it shows (RealmIdleExpiry): the session's realm for a page that does not
        // move it (the login page), the page's own otherwise.
        if (annotation.access() == RouteAccess.PUBLIC || loginView.class.isAssignableFrom(targetClass)) {
            OpenTabs.declare(ui, OpenTabs.Requirement.publicPage(displayedRealmId(annotation, session, resolvedRealmId)));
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
                // GUEST not special-cased: hasRole answers true for it, so a GUEST requirement is
                // satisfied by any realm this session holds — which the branch above already checked.
                if (!hasRequiredRoleOnAnyAuthenticatedRealm(httpSession, annotation.requiredRoleForNoPublicAccess())) {
                    LogAPI.warn("AccountSecurityFilter", "Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
                            + SecurityContext.getSharedUserId(httpSession) + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur au moins un realm authentifié.");
                    Forward.to(event, TargetUrlCache.defaultLandingPath());
                    return;
                }
                OpenTabs.declare(ui, OpenTabs.Requirement.anyRealm(annotation.requiredRoleForNoPublicAccess()));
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

        // 7b. Registration not finished. A realm may declare steps of its own beyond the account
        // T10 builds (RegistrationStepsSupport); while a REQUIRED one is owed, the account is not
        // usable on that realm and every private page sends its holder to finish it — the same move
        // as the 2FA step above, and for the same reason: the session exists, what it may do does
        // not follow yet.
        //
        // completeAccountView is where they are sent, so it is the one page that must not be: it
        // carries its own way out (a logout button) for somebody who will not answer.
        if (targetClass != completeAccountView.class
                && !AppContext.get().getRegistrationSteps().isUsable(resolvedRealmId, secContext.getUserId())) {
            LogAPI.config("AccountSecurityFilter", "[T10] Accès à [" + targetClass.getName()
                    + "] différé pour l'idUser [" + secContext.getUserId() + "] : inscription non terminée sur ["
                    + resolvedRealmId + "].");
            Forward.to(event, "completeAccount");
            return;
        }

        // 8. Role-based access control (per-realm RBAC). GUEST is not special-cased here: it is a
        // minimum nobody fails, and Roles#hasRole says so — asking the question is the same as
        // skipping it, minus a branch that had to be remembered in three places.
        if (!Roles.hasRole(resolvedRealmId, secContext.getUserId(), annotation.requiredRoleForNoPublicAccess())) {
            LogAPI.warn("AccountSecurityFilter", "Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
                    + secContext.getUserId() + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur le realm [" + resolvedRealmId + "].");
            Forward.to(event, TargetUrlCache.defaultLandingPath());
            return;
        }

        // Let through. The tab stays usable only while its realm and role still hold (OpenTabs).
        OpenTabs.declare(ui, OpenTabs.Requirement.realm(resolvedRealmId, annotation.requiredRoleForNoPublicAccess()));
    }

    /**
     * The realm a page shows: its own for a page that moves the session to it, the session's for one
     * that does not (bindsRealm = false) — transContext has just recorded it either way.
     */
    private static String displayedRealmId(AccountRealm annotation, VaadinSession session, String resolvedRealmId) {
        if (annotation.bindsRealm() || session == null || session.getSession() == null) {
            return resolvedRealmId;
        }
        try {
            return TargetUrlCache.displayRequestRealmConfig(VaadinSessionBridge.toHttpSession(session)).getRealmId();
        } catch (IllegalStateException unavailable) {
            return resolvedRealmId;
        }
    }

    /**
     * requiredRole check for anyRealm views: granted if the session holds the role on at least one
     * realm it is authenticated on, each realm asked about its own account
     * (Roles#hasRoleOnAnyAuthenticatedRealm).
     * <p>
     * It used to ask every realm about the session's shared idUser — the account of the LAST login,
     * which need not be the account logged into the other realms: a role held on a realm by an account
     * the session was not logged in as counted all the same.
     */
    private static boolean hasRequiredRoleOnAnyAuthenticatedRealm(HttpSession session, Role requiredRole) {
        return Roles.hasRoleOnAnyAuthenticatedRealm(session, requiredRole);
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
        Forward.to(event, loginView.class);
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
     * <p>
     * <b>Recorded with its query string.</b> {@code getPath()} is the route alone, and recording
     * that is what sent a visitor who asked for {@code settings?code=setting} to {@code settings}:
     * the right page, without what it had been asked to show. The reading side has to split the
     * two apart again — see Realms#consumeReturnLocation.
     */
    private void saveLocationSafely(VaadinSession session, String realmId, BeforeEnterEvent event) {
        if (session == null) return;

        if (!loginView.class.isAssignableFrom(event.getNavigationTarget())) {
            TargetUrlCache.saveLocation(VaadinSessionBridge.toHttpSession(session), realmId, event.getLocation().getPathWithQueryParameters());
        }
    }
}