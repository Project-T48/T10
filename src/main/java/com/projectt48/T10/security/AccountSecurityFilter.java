package com.projectt48.T10.security;

import com.projectt48.T10.api.Arrival;
import com.projectt48.T10.api.Realms;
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
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

public class AccountSecurityFilter implements BeforeEnterListener {

    // Last safety net for the T10 configuration, and the only one that needs no server support:
    // register() now refuses a realm that contradicts itself, and T10StartupListener asks the
    // default-realm question once every startup observer has run
    private static volatile boolean configurationValidated = false;

    /**
     * The realm the tab now follows: the page's own when it binds its tab, otherwise the one the
     * tab already followed (TabRealm) — never whatever another tab did meanwhile.
     *
     * @param usableRealms for a page spanning realms, the realms this session is logged into with
     * the page's role
     */
    static String settleTabRealm(AccountRealm annotation, UI ui, @Nullable HttpSession session,
                                 String resolvedRealmId, List<String> usableRealms) {
        String bound = annotation.bindsRealm() ? resolvedRealmId : null;
        if (session == null || ui == null) {
            return bound != null ? bound : resolvedRealmId;
        }
        String sessionRealmId = TargetUrlCache.sessionRealmConfig(session).getRealmId();
        String settled = TabRealm.settle(ui, session, bound, sessionRealmId);
        if (bound != null || !annotation.anyRealm()) {
            return settled;
        }
        String shown = anyRealmShown(settled, sessionRealmId, usableRealms);
        if (!shown.equals(settled)) {
            TabRealm.follow(ui, session, shown);
        }
        return shown;
    }

    /**
     * The realm a page spanning realms opens on (Mon compte, the panels): the tab's own when the
     * page can be used there, otherwise the session's, otherwise the first that can — an
     * application realm before the technical one.
     */
    static String anyRealmShown(String tabRealmId, @Nullable String sessionRealmId, List<String> usableRealms) {
        if (usableRealms.contains(tabRealmId)) {
            return tabRealmId;
        }
        if (sessionRealmId != null && usableRealms.contains(sessionRealmId)) {
            return sessionRealmId;
        }
        return usableRealms.stream()
                .filter(realmId -> !AppContext.get().getConfig(realmId).isTechnicalRealm())
                .findFirst()
                .orElse(usableRealms.isEmpty() ? tabRealmId : usableRealms.getFirst());
    }

    /**
     * The session's own realm, what a tab seen for the first time starts from: moved only by a page
     * actually shown, never by one that sends its visitor to a login.
     */
    private static void rememberForNewTabs(@Nullable HttpSession session, String realmId) {
        if (session == null) {
            return;
        }
        try {
            TargetUrlCache.saveRequestedRealmClass(session, AppContext.get().getConfig(realmId).getRealmClass());
        } catch (IllegalStateException invalidated) {
            // Invalidated meanwhile: no tab will start from it.
        }
    }

    private static @Nullable HttpSession httpSessionOf(VaadinSession session) {
        if (session == null || session.getSession() == null) {
            return null;
        }
        try {
            return VaadinSessionBridge.toHttpSession(session);
        } catch (IllegalStateException unavailable) {
            return null;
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
            LogAPI.error("AccountSecurityFilter", "[T10] The view [" + targetClass.getName() + "] is not annotated @AccountRealm. Access denied.");
            throw new IllegalArgumentException(
                    "Missing configuration: the view [" + targetClass.getName() +
                            "] must be annotated with @AccountRealm."
            );
        }

        AccountRealm annotation = targetClass.getAnnotation(AccountRealm.class);
        Class<? extends FullRealmDefinition> realmClass = AppContext.get().resolveAnnotationDefaultRealmClass(annotation.valueRealm());
        AppConfig config = AppContext.get().getConfigByRealmClass(realmClass);
        String resolvedRealmId = config.getRealmId();

        // Update session context
        UserSessionContext.setCurrentRealm(resolvedRealmId);
        HttpSession tabSession = httpSessionOf(session);
        // The realms a page spanning realms can be used on: logged into, with its role there.
        List<String> usableRealms = annotation.anyRealm() && tabSession != null
                ? Roles.authenticatedRealmsWithRole(tabSession, annotation.requiredRoleForNoPublicAccess())
                : List.of();
        String tabRealmId = settleTabRealm(annotation, ui, tabSession, resolvedRealmId, usableRealms);
        // Pages the visitor is sent to, not ones they went to: they leave the session's realm
        // alone.
        boolean sentHere = LoginView.class.isAssignableFrom(targetClass)
                || CaptchaChallengeView.class.isAssignableFrom(targetClass);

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
            AppConfig gatedRealm = annotation.bindsRealm() ? config : AppContext.get().getConfig(tabRealmId);
            String gatedRealmId = gatedRealm.getRealmId();
            // Passed already: nothing to resolve. Otherwise that realm's own captcha, never another's.
            AppConfig captchaConfig = TargetUrlCache.isCaptchaPassed(httpSession, gatedRealmId)
                    ? null : AppContext.get().resolveCaptchaConfig(gatedRealm, false);
            if (captchaConfig != null && captchaConfig.getCaptchaProvider() != CaptchaProvider.NONE) {
                // Query string included
                TargetUrlCache.saveLocation(httpSession, gatedRealmId, event.getLocation().getPathWithQueryParameters());
                TargetUrlCache.saveCaptchaChallenge(httpSession, gatedRealmId, captchaConfig.getRealmId());
                Forward.to(event, CaptchaChallengeView.class);
                return;
            }
        }

        // 2ter. Arrival: what a login left to hand over or to ask comes before any page — the host's
        // public ones too, which cannot be relied on to show it (Arrival). The page asked for is
        // kept for afterwards.
        if (tabSession != null && !CompleteAccountView.class.isAssignableFrom(targetClass) && !sentHere) {
            Optional<String> due = Arrival.dueRealm(tabSession, Arrays.asList(tabRealmId, resolvedRealmId));
            if (due.isPresent()) {
                TargetUrlCache.saveLocation(tabSession, due.get(), event.getLocation().getPathWithQueryParameters());
                if (!due.get().equals(tabRealmId)) {
                    Realms.setRequestedRealm(due.get(), tabSession);
                }
                Forward.to(event, CompleteAccountView.class);
                return;
            }
        }

        // 3. Public route or Login view (target).
        if (annotation.access() == RouteAccess.PUBLIC || LoginView.class.isAssignableFrom(targetClass)) {
            if (!sentHere) {
                rememberForNewTabs(tabSession, tabRealmId);
            }
            OpenTabs.declare(ui, OpenTabs.Requirement.publicPage(tabRealmId));
            return;
        }

        // 4. Expired / non-existent session check
        if (session.getService() == null || session.getSession() == null) {
            TargetUrlCache.markSessionExpired(VaadinSessionBridge.toHttpSession(session), resolvedRealmId);
            saveLocationSafely(session, destinationRealm(annotation, resolvedRealmId), event);
            redirectToLogin(event, targetClass, ui);
            return;
        }

        // 5. Multi-realm "allRealm" support
        if (annotation.anyRealm()) {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);
            if (SecurityContext.isAnyRealmAuthenticated(httpSession)) {
                // The role on at least one realm it is logged into, each realm asked about its own
                // account (Roles#authenticatedRealmsWithRole)
                if (usableRealms.isEmpty()) {
                    LogAPI.warn("AccountSecurityFilter", "[T10] Access denied to [" + targetClass.getName() + "] for idUser ["
                            + SecurityContext.getSharedUserId(httpSession) + "]: role [" + annotation.requiredRoleForNoPublicAccess() + "] required on at least one authenticated realm.");
                    Forward.to(event, TargetUrlCache.defaultLandingPath());
                    return;
                }
                rememberForNewTabs(tabSession, tabRealmId);
                OpenTabs.declare(ui, OpenTabs.Requirement.anyRealm(annotation.requiredRoleForNoPublicAccess(), tabRealmId));
                return;
            }
            saveLocationSafely(session, TargetUrlCache.ANY_REALM, event);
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

        // 7b. Registration not finished: a step is still to be answered — an optional one too, which
        // is offered here once and may be skipped.
        if (targetClass != CompleteAccountView.class
                && AppContext.get().getRegistrationStepService().hasUnansweredStep(resolvedRealmId, secContext.getUserId())) {
            LogAPI.config("AccountSecurityFilter", "[T10] Access to [" + targetClass.getName()
                    + "] postponed for idUser [" + secContext.getUserId() + "]: registration not finished on ["
                    + resolvedRealmId + "].");
            // Logged in there, and sent on to finish: the realm is the visitor's to work in.
            rememberForNewTabs(tabSession, resolvedRealmId);
            // Kept for afterwards, as the arrival keeps it: the steps lead back to the page asked for.
            saveLocationSafely(session, resolvedRealmId, event);
            Forward.to(event, "completeAccount");
            return;
        }

        // 8. Role-based access control (per-realm RBAC).
        if (!Roles.hasRole(resolvedRealmId, secContext.getUserId(), annotation.requiredRoleForNoPublicAccess())) {
            LogAPI.warn("AccountSecurityFilter", "[T10] Access denied to [" + targetClass.getName() + "] for idUser ["
                    + secContext.getUserId() + "]: role [" + annotation.requiredRoleForNoPublicAccess() + "] required on realm [" + resolvedRealmId + "].");
            Forward.to(event, TargetUrlCache.defaultLandingPath());
            return;
        }

        // Let through.
        rememberForNewTabs(tabSession, resolvedRealmId);
        OpenTabs.declare(ui, OpenTabs.Requirement.realm(resolvedRealmId, annotation.requiredRoleForNoPublicAccess()));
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

    /**
     * Where a destination is recorded: under its realm for a page of one realm, under every realm
     * for a page that spans them — a login on any of them may lead back to it.
     */
    private static String destinationRealm(AccountRealm annotation, String resolvedRealmId) {
        return annotation.anyRealm() ? TargetUrlCache.ANY_REALM : resolvedRealmId;
    }

    /** Remembers where the visitor was trying to go, so login can send them there afterwards. */
    private void saveLocationSafely(VaadinSession session, String realmId, BeforeEnterEvent event) {
        if (session == null) return;

        if (!LoginView.class.isAssignableFrom(event.getNavigationTarget())) {
            TargetUrlCache.saveLocation(VaadinSessionBridge.toHttpSession(session), realmId, event.getLocation().getPathWithQueryParameters());
        }
    }
}