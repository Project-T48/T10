package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Oidc;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.QueryParameters;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinSession;

/**
 * OIDC provider return point (redirect_uri built by loginView via
 * RequestOrigin#absoluteUrl("/oidc-callback"), see Oidc#buildOidcAuthorizationUrl).
 * Single generic route for all realms/providers: realmId and providerId travel as query
 * params instead of the usual session/annotation realm resolution, since this is a fresh
 * navigation from an external provider, independent of any "requested realm" session state.
 * <p>
 * access = PUBLIC: the user is by definition not yet authenticated on T10 at this stage.
 */
@Route("oidc-callback")
@AccountRealm(access = RouteAccess.PUBLIC, bindsRealm = false)
public class OidcCallbackView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    /** Kept only so the tab has a title; every path through beforeEnter navigates away. */
    private String realmId;

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        QueryParameters queryParameters = event.getLocation().getQueryParameters();
        String realmId = singleParam(queryParameters, "realmId");
        this.realmId = realmId;
        String providerId = singleParam(queryParameters, "providerId");
        String code = singleParam(queryParameters, "code");
        String state = singleParam(queryParameters, "state");
        String providerError = singleParam(queryParameters, "error");

        if (providerError != null || realmId == null || providerId == null || code == null || state == null) {

            showErrorAndReturnToLogin(realmId, "T10OidcCallbackCancelled");
            event.forwardTo("login");
            return;
        }

        VaadinSession session = event.getUI().getSession();
        AuthResult result = Oidc.handleOidcCallback(realmId, providerId, code, state, session);

        System.out.println("result: " + result);

        switch (result) {
            case AuthResult.Success success -> {
                System.out.println("dd");
                // HTTP session ID renewal (session fixation protection), same as
                // loginView#handleLoginResult.
                if (VaadinService.getCurrentRequest() != null) {
                    VaadinService.reinitializeSession(VaadinService.getCurrentRequest());
                }
                // Same fallback as loginView#proceedToApplication, see its javadoc.
                String targetUrl = Realms.consumeReturnLocation(realmId, session);
                event.forwardTo(targetUrl);
            }
            default -> {

                showErrorAndReturnToLogin(realmId, "T10OidcCallbackFailed");
                event.forwardTo("login");
            }
        }
    }

    /**
     * @param realmId   may be null (missing/invalid callback params) — falls back to the
     *                  default realm for translation purposes, since Prefs.translate
     *                  requires one.
     * @param fallbackKey key used when realmId itself was null (a different situation than a
     *                    known realm's login simply failing, which uses T10SnackbarAccountLoginError)
     */
    private void showErrorAndReturnToLogin(String realmId, String fallbackKey) {
        String resolvedRealmId = (realmId != null) ? realmId : Realms.getDefaultRealmId();
        String messageKey = (realmId != null) ? "T10SnackbarAccountLoginError" : fallbackKey;
        String message = (resolvedRealmId != null)
                ? Prefs.translate(resolvedRealmId, I18nName.account.getValue(), messageKey, VaadinSession.getCurrent())
                : null;
        new SnackBar(message != null ? message : "Login failed.", SnackBar.Type.ERROR).show();
    }

    private static String singleParam(QueryParameters queryParameters, String name) {
        return queryParameters.getSingleParameter(name).orElse(null);
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(Realms.getRealmConfig(this.realmId).orElse(null), "T10PageTitleOidc", VaadinSession.getCurrent());
    }
}
