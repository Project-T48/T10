package com.projectt48.T10.captcha;

import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.api.Captcha;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.CaptchaVerifier;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;


/**
 * Blocking CAPTCHA gate — AccountSecurityFilter forwards here (before the PUBLIC/login bypass,
 * so login and every other anonymous-facing route are covered too) whenever
 * AppContext#resolveCaptchaConfig resolves a non-NONE provider for the navigation target's realm
 * context and that context hasn't already passed this session (see TargetUrlCache#isCaptchaPassed).
 * <p>
 * Reached only via forward, never a real user bookmark: the filter stashes which realm context is
 * being gated and which realm's captcha settings to render/verify against (see
 * TargetUrlCache#saveCaptchaChallenge) before forwarding. Direct navigation with nothing staged
 * has nothing to gate, so it just proceeds to the default landing page.
 */
@Route("captcha-challenge")
@AccountRealm(access = RouteAccess.PUBLIC, bindsRealm = false)
public class CaptchaChallengeView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    private String targetRealmId;
    private AppConfig captchaConfig;

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();
        HttpSession httpSession = VaadinSessionBridge.toHttpSession(session);

        this.targetRealmId = Captcha.peekChallengeTargetRealm(httpSession);
        String configRealmId = Captcha.peekChallengeConfigRealm(httpSession);

        // No challenge staged (direct/bookmarked navigation here) — nothing to gate or return
        // to, so just send the visitor somewhere sane instead of showing a dead-end form.
        if (targetRealmId == null || configRealmId == null) {
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }

        this.captchaConfig = Captcha.resolveConfig(configRealmId).orElse(null);

        // The realm whose settings the challenge was staged with is no longer registered: nothing can
        // be rendered, and reading its provider threw. The challenge is dropped without marking anything
        // solved; the next navigation stages it again from the realms that exist.
        if (this.captchaConfig == null) {
            Captcha.clearChallenge(httpSession);
            Forward.to(event, Realms.defaultLandingPath());
            return;
        }

        // Config changed to NONE between the filter's check and now (e.g. an admin just
        // disabled it) — nothing left to solve, self-heal instead of showing an empty form.
        if (this.captchaConfig.getCaptchaProvider() == CaptchaProvider.NONE) {
            proceed(httpSession);
            return;
        }

        content();
    }

    private void content() {
        getContent().removeAll();
        getContent().setPadding(false);
        getContent().setMargin(false);


        CardContainer cardContainer = new CardContainer();
        Rules ruleCenter = new Rules();

        cardContainer.createCardParticularDev(
                ruleCenter.createTitle(Prefs.translate(this.targetRealmId, I18nName.account.getValue(), "T10CaptchaChallengeTitle", VaadinSession.getCurrent())),
                ruleCenter.createBoldSpan(Prefs.translate(this.targetRealmId, I18nName.account.getValue(), "T10CaptchaChallengeSubtitle", VaadinSession.getCurrent()))
        );
        ruleCenter.createRuleCenter(cardContainer);

        CaptchaWidget captchaWidget = new CaptchaWidget(this.captchaConfig);

        Button continueButton = new Button(Prefs.translate(this.targetRealmId, I18nName.account.getValue(), "T10CaptchaChallengeButton", VaadinSession.getCurrent()));
        continueButton.addClickListener(event -> {
            HttpSession httpSession = VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent());
            if (!CaptchaVerifier.forConfig(this.captchaConfig).verify(captchaWidget.getToken(), RequestOrigin.currentClientIp())) {
                new SnackBar(Prefs.translate(this.targetRealmId, I18nName.account.getValue(), "T10CaptchaChallengeError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                return;
            }
            proceed(httpSession);
        });

        FormComposant formComposant = new FormComposant();
        formComposant.createMultiColumnRow(false, captchaWidget, new ButtonRow(buttonGreen, continueButton, false));

        cardContainer = new CardContainer();
        cardContainer.createCard45(formComposant);
        ruleCenter.createRuleCenter(cardContainer);

        getContent().add(ViewHeaderFooter.mainContent(Realms.getRealmConfig(this.targetRealmId).orElse(null), ruleCenter));
    }

    /**
     * Marks this realm context passed for the rest of the session, clears the staged challenge,
     * and resumes navigation to whatever was originally requested (same fallback as
     * loginView#proceedToApplication / OidcCallbackServlet).
     */
    private void proceed(HttpSession httpSession) {
        Captcha.markPassed(this.targetRealmId, httpSession);
        Captcha.clearChallenge(httpSession);
        // Split like loginView#proceedToApplication, for the same reason.
        Location target = new Location(Realms.consumeReturnLocation(this.targetRealmId, httpSession));
        UI.getCurrent().navigate(target.getPath(), target.getQueryParameters());
    }

    @Override
    public String getPageTitle() {
        return ViewTitle.of(Realms.getRealmConfig(this.targetRealmId).orElse(null), "T10PageTitleCaptcha", VaadinSession.getCurrent());
    }
}
