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
import com.projectt48.T10.view.CompleteAccountView;
import com.projectt48.T10.view.LoginView;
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
    // default-realm question once every startup observer has run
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
        // One-time T10 config validation (see configurationValidated above)
        if (!configurationValidated && AppContext.isInitialized()) {
            RealmConfigValidator.validateAll();
            configurationValidated = true;
        }

        Class<?> targetClass = event.getNavigationTarget();
        VaadinSession session = VaadinSession.getCurrent();
        UI ui = event.getUI();

        // Whatever this navigation shows, the previous view's requirement no longer applies.
        OpenTabs.declare(ui, OpenTabs.Requirement.NONE);

        // 0. Exception: error views and internal Vaadin components
        if (HasErrorParameter.class.isAssignableFrom(targetClass) ||
                targetClass.getName().startsWith("com.vaadin.flow.")) {
            return;
        }

        // 0-. Somebody already decided where this navigation goes
        if (event.hasForwardTarget() || event.hasRerouteTarget()) {
            return;
        }

        // 0bis. Startup gate
        if (!StartupView.class.isAssignableFrom(targetClass) && !StartupGate.awaitReady()) {
            Forward.to(event, StartupView.class);
            return;
        }

        // 1. @AccountRealm is mandatory on application views
        if (!targetClass.isAnnotationPresent(AccountRealm.class)) {
            LogAPI.error("AccountSecurityFilter", "[T10] La vue [" + targetClass.getName() + "] n'est pas annotée @AccountRealm. Accès refusé.");
            throw new IllegalArgumentException(
                    "Configuration manquante : La vue [" + targetClass.getName() +
                            "] doit être annotée avec @AccountRealm."
            );
        }

        AccountRealm annotation = targetClass.getAnnotation(AccountRealm.class);
        // Resolved before transContext(): a view with bindsRealm()=true (the default) has
        // transContext persist this class to the session.
        Class<? extends FullRealmDefinition> realmClass = AppContext.get().resolveAnnotationDefaultRealmClass(annotation.valueRealm());
        AppConfig config = AppContext.get().getConfigByRealmClass(realmClass);
        String resolvedRealmId = config.getRealmId();

        // Update session context
        UserSessionContext.setCurrentRealm(resolvedRealmId);
        transContext(annotation, VaadinSessionBridge.toHttpSession(session), realmClass);

        // Reapply the user's saved locale on every navigation
        applyPreferredLocale(session, ui);

        // Idle expiry, admin blocks, the kill switch and the container's timeout are not decided
        // here: ServletSecurityFilter applies them to every request before it reaches Vaadin
        // (SessionRules), so the session this navigation reads already reflects them.

        // 2bis. CAPTCHA gate
        if (!CaptchaChallengeView.class.isAssignableFrom(targetClass)
                && session.getService() != null && session.getSession() != null) {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
            // The realm whose captcha this page stands behind is the one it displays.
            AppConfig gatedRealm = annotation.bindsRealm() ? config : TargetUrlCache.displayRequestRealmConfig(httpSession);
            String gatedRealmId = gatedRealm.getRealmId();
            // That realm's own captcha, never another's.
            AppConfig captchaConfig = AppContext.get().resolveCaptchaConfig(gatedRealm, false);
            if (captchaConfig.getCaptchaProvider() != CaptchaProvider.NONE
                    && !TargetUrlCache.isCaptchaPassed(httpSession, gatedRealmId)) {
                // Query string included
                TargetUrlCache.saveLocation(httpSession, gatedRealmId, event.getLocation().getPathWithQueryParameters());
                TargetUrlCache.saveCaptchaChallenge(httpSession, gatedRealmId, captchaConfig.getRealmId());
                Forward.to(event, CaptchaChallengeView.class);
                return;
            }
        }

        // 3. Public route or Login view (target).
        if (annotation.access() == RouteAccess.PUBLIC || LoginView.class.isAssignableFrom(targetClass)) {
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
                // satisfied by any realm this session holds
                if (!hasRequiredRoleOnAnyAuthenticatedRealm(httpSession, annotation.requiredRoleForNoPublicAccess())) {
                    LogAPI.warn("AccountSecurityFilter", "[T10] Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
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

        // 7b. Registration not finished.
        if (targetClass != CompleteAccountView.class
                && !AppContext.get().getRegistrationStepService().isUsable(resolvedRealmId, secContext.getUserId())) {
            LogAPI.config("AccountSecurityFilter", "[T10] Accès à [" + targetClass.getName()
                    + "] différé pour l'idUser [" + secContext.getUserId() + "] : inscription non terminée sur ["
                    + resolvedRealmId + "].");
            Forward.to(event, "completeAccount");
            return;
        }

        // 8. Role-based access control (per-realm RBAC).
        if (!Roles.hasRole(resolvedRealmId, secContext.getUserId(), annotation.requiredRoleForNoPublicAccess())) {
            LogAPI.warn("AccountSecurityFilter", "[T10] Accès refusé à [" + targetClass.getName() + "] pour l'idUser ["
                    + secContext.getUserId() + "] : rôle [" + annotation.requiredRoleForNoPublicAccess() + "] requis sur le realm [" + resolvedRealmId + "].");
            Forward.to(event, TargetUrlCache.defaultLandingPath());
            return;
        }

        // Let through.
        OpenTabs.declare(ui, OpenTabs.Requirement.realm(resolvedRealmId, annotation.requiredRoleForNoPublicAccess()));
    }

    /**
     * The realm a page shows: its own for a page that moves the session to it, the session's for
     * one that does not (bindsRealm = false) — transContext has just recorded it either way.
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
     */
    private static boolean hasRequiredRoleOnAnyAuthenticatedRealm(HttpSession session, Role requiredRole) {
        return Roles.hasRoleOnAnyAuthenticatedRealm(session, requiredRole);
    }

    /** Applies the user's saved locale (via PreferenceByContext.getLocale) to the current UI. */
    private void applyPreferredLocale(VaadinSession session, UI ui) {
        if (session == null || ui == null) return;
        try {
            ui.setLocale(PreferenceByContext.getLocale(VaadinSessionBridge.toHttpSession(session)));
        } catch (IllegalStateException ignored) {
        }
    }

    /** Sends an unauthorised visitor to the login view. */
    private void redirectToLogin(BeforeEnterEvent event, Class<?> targetClass, UI ui) {
        if (!mustRedirectToLogin(targetClass)) {

            return;
        }
        if (ui != null && isSourceLoginView(ui)) {
            event.rerouteTo(LoginView.class);
            ui.getPage().reload();
            return;
        }
        Forward.to(event, LoginView.class);
    }

    /** Whether the visitor is currently looking at the login view. */
    private boolean isSourceLoginView(UI ui) {
        if (ui == null) {
            return false;
        }
        List<HasElement> targetsChain = ui.getInternals().getActiveRouterTargetsChain();
        if (targetsChain.isEmpty()) {
            return false;
        }
        // First element of the chain is the current active view
        return LoginView.class.isAssignableFrom(targetsChain.getFirst().getClass());
    }

    /**
     * The redirect decision, isolated so it can be tested: it takes the target and nothing else.
     */
    static boolean mustRedirectToLogin(Class<?> targetClass) {
        return !LoginView.class.isAssignableFrom(targetClass);
    }

    /** Remembers where the visitor was trying to go, so login can send them there afterwards. */
    private void saveLocationSafely(VaadinSession session, String realmId, BeforeEnterEvent event) {
        if (session == null) return;

        if (!LoginView.class.isAssignableFrom(event.getNavigationTarget())) {
            TargetUrlCache.saveLocation(VaadinSessionBridge.toHttpSession(session), realmId, event.getLocation().getPathWithQueryParameters());
        }
    }
}