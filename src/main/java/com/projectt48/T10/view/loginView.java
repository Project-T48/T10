package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.Service.DeviceTokenService;
import com.projectt48.T10.api.*;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.models.UserRegister;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.view.part.*;
import com.projectt48.T10.view.part.Otp;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.T10.view.popupContent.OtpGenerate;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.dynamicpanel.DynamicPanel;
import com.projectt48.vaadinUi.vaadinComposant.dynamicpanel.StepBreadcrumb;
import com.projectt48.vaadinUi.vaadinComposant.tablayout.TabLayout;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.functions.PreferenceByContext.isDarkTheme;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;

/**
 * Login and initial registration view.
 * Handles dynamic navigation between auth steps, 2FA, and account rescue.
 */
@Route("login")
@AccountRealm(bindsRealm = false)
public class loginView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

    /** When an address becomes free again, written in the reader's own locale. */
    private static final DateTimeFormatter RETRY_WHEN = DateTimeFormatter
            .ofLocalizedDateTime(FormatStyle.SHORT)
            .withZone(ZoneId.systemDefault());

    private final VerticalLayout dynamicFormArea = new VerticalLayout();
    private AppConfig realmConfig;
    private boolean darkTheme;
    private CardContainer mainContainer;
    private Rules ruleCenter;
    private Div cardParticularDev;
    private String previousUserIdBeforeLogin;
    private String stashedDeviceToken;
    private boolean postRegistrationHandled;
    /** What the creation form was filled with, while the panel walks its steps. */
    private UserRegister pendingRegistration;
    /** The identity the account got, from the moment it exists — the keys step reads it. */
    private String createdIdUser;
    private TabLayout entryTabs;
    private int createAccountTabIndex = -1;

    public loginView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }


    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();
        this.realmConfig = Realms.getCurrentRealmConfig(session);

        // Captured here, not at click time, because this is the one point GUARANTEED to run on
        // a real top-level HTTP request — the login button's click is a Vaadin RPC round-trip,
        // which may not reliably carry a client-set header depending on push/WebSocket transport
        // (see formLogin/handleOtpSubmit, which prefer a fresh read but fall back to this).
        this.stashedDeviceToken = RequestOrigin.currentHeader(DeviceTokenService.HEADER_NAME);

        this.darkTheme = isDarkTheme(VaadinSessionBridge.toHttpSession(session));
        T48Theme.apply(this.darkTheme);
        if (Auth.consumeSessionExpired(this.realmConfig.getRealmId(), session)) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SessionExpired", session), SnackBar.Type.ERROR).show();
        }
        if (Auth.consumeAccountBlocked(this.realmConfig.getRealmId(), session)) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountBlocked", session), SnackBar.Type.ERROR).show();
        }
        // An OIDC return that failed comes back here through a redirect (OidcCallbackServlet).
        Oidc.consumeCallbackFailure(session).ifPresent(messageKey -> new SnackBar(
                Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), messageKey, session),
                SnackBar.Type.ERROR).show());

        new PlayCircleAnimation(
                this,
                PlayCircleAnimation.getAnimationStyleByTheme(this.darkTheme),
                this::content
        );

        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(session), this.realmConfig, this.realmConfig.getRealmId());
        if (context.getStatus() == SecurityContext.AuthStatus.AUTHENTICATED) {
            // Not "/": that is a path, not a route, and a host with no index route has nothing
            // registered under it — an already-authenticated visitor opening the login page was
            // thrown at Vaadin's "route not found" page, which lists the application's routes and
            // looks exactly like the application breaking. defaultLandingPath() answers with a
            // route that exists, and falls back to T10's own always-public page when the host has
            // no index or its index is private.
            Forward.to(event, Realms.defaultLandingPath());
        }
    }

    private void content() {

        buildCommonHeader();
        this.cardParticularDev = this.mainContainer.createCardParticularDev();
        mainContainer.add(backToIndexRow());
        this.ruleCenter.createRuleCenter(this.mainContainer);

        this.dynamicFormArea.setPadding(false);
        this.dynamicFormArea.setMargin(false);
        this.dynamicFormArea.setSizeFull();
        this.ruleCenter.createRuleCenter(this.dynamicFormArea);

        // A session already past its password step comes back to its second factor rather than to a
        // form it has answered: a return from an identity provider onto an account that has one
        // (OidcCallbackServlet redirects here), or simply this page reloaded mid-step.
        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()), this.realmConfig, this.realmConfig.getRealmId());
        if (context.getStatus() == SecurityContext.AuthStatus.AWAITING_2FA && context.getUser() != null) {
            showOtpStep(context.getUser());
        } else {
            showLoginStep();
        }


        getContent().add(ViewHeaderFooter.mainContent(this.realmConfig, this.ruleCenter));

    }

    private void buildCommonHeader() {
        this.mainContainer = new CardContainer();
        this.ruleCenter = new Rules();
    }

    /**
     * Escape hatch out of the login flow: the host's own index route ("") if it declared one and
     * it doesn't itself require anything the visitor may not have yet, otherwise "homeAccount" —
     * same resolution TargetUrlCache#defaultLandingPath already uses for the post-login landing
     * spot, so the two never disagree about where "back to the app" means.
     */
    private ButtonRow backToIndexRow() {
        Button backButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10LoginBackToIndex", VaadinSession.getCurrent()));
        backButton.addClickListener(e -> leaveForLandingPage());
        return new ButtonRow(buttonGrey, backButton, false);
    }

    /**
     * Leaves the login flow for the landing page with a page load, not a navigation inside this tab.
     * <p>
     * A navigation kept what the login page had set up — its realm's theme, the destination recorded
     * for after the login — and the landing page came up under the right address with the login
     * page's context. Loading it anew builds that context from the landing page itself. The recorded
     * destination is dropped as well: the visitor gave up on logging in, and a later login should not
     * take them back to the page they walked away from.
     */
    private void leaveForLandingPage() {
        Realms.consumeReturnLocation(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
        String landing = Realms.defaultLandingPath();
        // Relative to the application's base URL, which Vaadin's bootstrap sets: "./" is its root.
        UI.getCurrent().getPage().setLocation(landing.isEmpty() ? "./" : landing);
    }

    /**
     * The two ways in, as two tabs: sign in, or create an account.
     * <p>
     * They used to be two screens linked by a button each — "Créer un compte" on one, "Se connecter
     * à un compte existant" on the other. Which meant the second way in was always one click and one
     * screen away, and which of the two you were on had to be read from the title. A tab says both
     * exist and which one is open, in the place where the choice is made.
     * <p>
     * A realm that takes no sign-ups shows one tab, and a realm whose login is disabled shows the
     * other: the tab strip states what the realm allows instead of hiding a button.
     */
    public void showLoginStep() {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountConnectTitle", VaadinSession.getCurrent()) + " " + this.realmConfig.getRealmId());
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());

        FontAwesomeIcon loginIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "right-to-bracket");
        FontAwesomeIcon createIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user-plus");
        this.entryTabs = new TabLayout(TabLayout.Orientation.HORIZONTAL, false);
        this.createAccountTabIndex = -1;
        // Built when first opened, and KEPT. A tab is a place one looks at and comes back from —
        // going to check the other one and returning to an emptied form is losing work by moving
        // the eyes. Worse on the creation side: a tab rebuilt after the account exists would drop
        // the rescue keys being shown, which are shown once. What starts an attempt over is this
        // method running again, not a glance at the neighbouring tab.
        if (this.realmConfig.isLoginAllowed()) {
            this.entryTabs.addTab(translate("T10TabLogin"), loginIcon, true, this::loginTab);
        }
        if (this.realmConfig.isSelfRegistrationAllowed()) {
            this.createAccountTabIndex = this.entryTabs.getTabCount();
            this.entryTabs.addTab(translate("T10TabCreateAccount"), createIcon, true, this::createAccountTab);
        }
        this.dynamicFormArea.add(this.entryTabs);
    }

    /**
     * The login form's own "create an account" link, now that the two are tabs: it opens the other
     * tab rather than replacing the screen. The link stays because it sits where somebody realises
     * they have no account — inside the form they just failed to fill.
     */
    private void openCreateAccountTab() {
        if (this.entryTabs != null && this.createAccountTabIndex >= 0) {
            this.entryTabs.setActiveIndex(this.createAccountTabIndex);
        }
    }

    /** Signing in: the form, and whatever identity providers the realm registered. */
    private Component loginTab() {
        // Snapshot taken before any login attempt: used to reject a login for a DIFFERENT
        // account already authenticated on this realm. Auth.login()/verifyOtp() don't
        // enforce this themselves, so the guard lives here (see rejectIfDifferentAccount).
        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()), this.realmConfig, this.realmConfig.getRealmId());
        this.previousUserIdBeforeLogin = context.getStatus() == SecurityContext.AuthStatus.ANONYMOUS ? null : context.getUserId();

        Div tab = new Div();
        tab.setWidthFull();
        tab.add(new formLogin(
                this.realmConfig,
                this::handleLoginResult,
                this::rescueAccountPartOne,
                this::openCreateAccountTab,
                this.stashedDeviceToken
        ));
        WidgetOidc oidcWidget = new WidgetOidc(this.realmConfig);
        oidcWidget.connect(true);
        tab.add(oidcWidget);
        return tab;
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }


    private void handleLoginResult(AuthResult result) {
        switch (result) {
            case AuthResult.Success s -> {
                if (rejectIfDifferentAccount(s.idUser())) return;
                // The session id is already renewed: Auth.login() does it (SecurityContext).
                proceedToApplication();
            }
            case AuthResult.AwaitingOtp a -> {
                if (rejectIfDifferentAccount(a.idUser())) return;
                showOtpStep(new RecordIdUser(a.idUser()));
            }
            case AuthResult.Locked ignored -> {
                // Already reported by formLogin (dedicated snackbar) — nothing to do here.
            }
            case AuthResult.InvalidCredentials ignored -> {
                // Already reported by formLogin (dedicated snackbar) — nothing to do here.
            }
            case AuthResult.LoginDisabled ignored -> {
                // Already reported by formLogin (dedicated snackbar) — nothing to do here.
            }
            case AuthResult.Blocked ignored -> {
                // Already reported by formLogin (dedicated snackbar) — nothing to do here.
            }
            case AuthResult.SystemDisabled ignored -> {
                // Already reported by formLogin (dedicated snackbar) — nothing to do here.
            }
            case AuthResult.CaptchaRequired ignored -> {
                // Already handled by formLogin (the page reloads through the captcha) — nothing to do here.
            }
        }
    }

    /**
     * See showLoginStep(): rejects (and undoes via Auth.logout()) a successful or
     * awaiting-OTP login attempt for an idUser different from the one already authenticated
     * on this realm.
     */
    private boolean rejectIfDifferentAccount(String newIdUser) {
        if (this.previousUserIdBeforeLogin != null && !this.previousUserIdBeforeLogin.equals(newIdUser)) {
            Auth.logout(this.realmConfig.getRealmId(), VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()));
            new SnackBar(
                    Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorAlreadyConnectedError", VaadinSession.getCurrent())
                            + " (" + this.previousUserIdBeforeLogin + ")",
                    SnackBar.Type.ERROR
            ).show();
            return true;
        }
        return false;
    }

    /**
     * What a registration that did not create an account shows: the request was filed, and it is
     * waiting for somebody — or it was already refused.
     * <p>
     * A screen rather than a passing message: this is the answer to the form the visitor just
     * filled, and it is the only place they are told that their account does not exist yet.
     */
    private void showAccountRequestFiled(AccountRequest request) {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10AccountRequestTitle", VaadinSession.getCurrent()));
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());

        Div message = new Div();
        message.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(),
                request.isRejected() ? "T10AccountRequestRefused" : "T10AccountRequestPending", VaadinSession.getCurrent()));
        message.setWidthFull();
        this.dynamicFormArea.add(message);

        // What it would take to register here after all — and the answer is not the same for the two
        // cases. A request still waiting is held by a delay, so the date is what to say. A refusal
        // is held by a decision, and no date lifts it: saying "try again on the 14th" there would be
        // a promise T10 does not keep (see AccountVerifiedService#blockedUntil).
        Div next = new Div();
        if (request.isRejected()) {
            next.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(),
                    "T10AccountRequestRefusedLifting", VaadinSession.getCurrent()));
            next.setWidthFull();
            this.dynamicFormArea.add(next);
        } else if (request.expiresAt() > System.currentTimeMillis()) {
            next.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(),
                    "T10AccountRequestRetryAfter", VaadinSession.getCurrent())
                    + " " + RETRY_WHEN.format(Instant.ofEpochMilli(request.expiresAt())));
            next.setWidthFull();
            this.dynamicFormArea.add(next);
        }

        Button backToLogin = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ConnectAccountButton", VaadinSession.getCurrent()),
                event -> showLoginStep());
        this.dynamicFormArea.add(new FormComposant().add(new ButtonRow(buttonBlue, backToLogin, false)));
    }

    private void showOtpStep(RecordIdUser idUser) {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountOtpTitle", VaadinSession.getCurrent()));
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        Otp otpForm = new Otp(
                code -> handleOtpSubmit(idUser, code),
                () -> {
                    this.dynamicFormArea.removeAll();
                    OtpDisablePartOne rescueForm = new OtpDisablePartOne(
                            this.realmConfig,
                            null,
                            true,
                            true,
                            () -> showOtpStep(idUser)
                            , null);
                    this.dynamicFormArea.add(rescueForm);
                },
                this::showLoginStep
        );
        this.dynamicFormArea.add(otpForm);
    }

    private void handleOtpSubmit(RecordIdUser idUser, String code) {
        String clientIp = RequestOrigin.currentClientIp();
        String deviceToken = RequestOrigin.currentHeader(DeviceTokenService.HEADER_NAME);
        if (deviceToken == null) {
            deviceToken = this.stashedDeviceToken;
        }
        AuthResult result = Auth.verifyOtp(this.realmConfig.getRealmId(), code, clientIp, deviceToken, VaadinSession.getCurrent());
        switch (result) {
            case AuthResult.Success s -> {
                if (s.deviceToken() != null) {
                    RequestOrigin.setResponseHeader(DeviceTokenService.HEADER_NAME, s.deviceToken());
                }
                // The session id is already renewed: verifyOtp() does it (SecurityContext).
                proceedToApplication();
            }
            case AuthResult.Locked l ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + l.retryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
            case AuthResult.InvalidCredentials ignored ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountOtpNotValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
            case AuthResult.AwaitingOtp ignored -> {
                // Never happens: verifyOtp() never returns AwaitingOtp.
            }
            case AuthResult.CaptchaRequired ignored -> {
                // Never happens: verifyOtp() follows the password step, which checked the captcha.
            }
            case AuthResult.LoginDisabled ignored ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountOtpNotValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
            case AuthResult.Blocked b ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountBlocked", VaadinSession.getCurrent())
                            + (b.unblockAtEpochMs() == -1 ? "" : " (" + new java.util.Date(b.unblockAtEpochMs()) + ")"), SnackBar.Type.ERROR).show();
            case AuthResult.SystemDisabled ignored ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarSystemDisabled", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
        }
    }

    private void rescueAccountPartOne() {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RestoryTitle", VaadinSession.getCurrent()));
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        RescuePartOne rescueForm = new RescuePartOne(
                this.realmConfig,
                this::rescueAccountPartTwo,
                this::showLoginStep
        );
        this.dynamicFormArea.add(rescueForm);
    }

    private void rescueAccountPartTwo(RecordIdUser idUser) {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RestoryTitle", VaadinSession.getCurrent()));
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        RescuePartTwo rescueFormTwo = new RescuePartTwo(
                this.realmConfig,
                idUser,
                this::showLoginStep
        );
        this.dynamicFormArea.add(rescueFormTwo);
    }

    private void proceedToApplication() {
        new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountUserConnect", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();

        // Split, never passed whole to navigate(String): the destination keeps its query string,
        // which that overload would read as part of the route's name. See
        // Realms#consumeReturnLocation.
        Location target = new Location(Realms.consumeReturnLocation(this.realmConfig.getRealmId(), VaadinSession.getCurrent()));
        UI.getCurrent().navigate(target.getPath(), target.getQueryParameters());
    }

    /**
     * The registration step: the form itself is {@link AccountCreateForm}, which the requests screen
     * asks for too — one form, one set of rules, one place where a field changes.
     * <p>
     * What stays here is what belongs to this page: the title, the way back to the login step, and
     * what is done with a filled-in registration — the second-factor popup when one was asked for,
     * the account and its rescue keys otherwise.
     */
    /**
     * Creating an account, as the sequence it actually is: the account, its second factor if one is
     * wanted, then its rescue keys.
     * <p>
     * It used to be a form followed by two popups stacked on each other, and a popup is a poor place
     * for a step you cannot go back to or skip — the visitor could not see how many were left, and
     * the rescue keys, the one thing worth keeping, arrived in a window that closes. A panel shows
     * the road and where one stands on it.
     * <p>
     * <b>The steps are not all always walked.</b> Without a second factor, the middle one is skipped
     * — {@code setStepEnabled} says so rather than the panel pretending it was done. And once the
     * account exists, going back is refused: the form behind has already been acted on, and
     * answering it twice would file a second registration.
     */
    private Component createAccountTab() {
        // Runs once per tab strip, the strip being rebuilt by showLoginStep: that is what starts a
        // fresh attempt, not a tab switch.
        this.postRegistrationHandled = false;
        this.createdIdUser = null;
        this.pendingRegistration = null;

        StepBreadcrumb breadcrumb = StepBreadcrumb.builder()
                .progressBar(true)
                .stepNumbers(true)
                .build();
        // Icons in locals, not inline: a quoted icon name sitting inside a translate(...) call
        // reads to TranslationConsistencyTest's scanner as a translation key that does not exist.
        FontAwesomeIcon accountIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user-plus");
        FontAwesomeIcon otpIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "mobile-screen");
        FontAwesomeIcon keyIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "key");

        // Three steps, three answers on caching, because they do not hold the same thing.
        //
        // The form is KEPT: it holds what was typed, and rebuilding it under somebody would empty it.
        //
        // The second factor is REBUILT: it is not a form, it is a view of what the first step just
        // said. Frozen at its first build, it would offer a QR code for the username of an attempt
        // since corrected — and the account would be created under the old one. Nothing it shows is
        // committed until the code is accepted, so producing a fresh secret costs nothing.
        //
        // The keys are KEPT: building that step MINTS a set of rescue keys, and a second build would
        // mint a second, silently retiring the set already read and written down.
        DynamicPanel panel = new DynamicPanel(breadcrumb);
        panel.addView(translate("T10StepAccount"), accountIcon, true, () -> accountFormStep(panel));
        panel.addView(translate("T10StepOtp"), otpIcon, false, () -> otpStep(panel));
        panel.addView(translate("T10StepKeys"), keyIcon, true, () -> keysStep(panel));

        // Only what has been reached may be opened. The breadcrumb's own steps are clickable, and
        // this guard is what answers them — the flow itself moves by forceNavigate, which does not
        // ask. It used to allow anything until the account existed, which let a visitor open step 2
        // or 3 before filling the form: both answer with an empty view when there is nothing to show
        // yet, and the one that is kept then stayed empty for good.
        panel.setNavigationGuard((from, to) -> switch (to) {
            // The form, until the account exists: after that it has been acted on, and answering it
            // twice would file a second registration.
            case 0 -> this.createdIdUser == null;
            // The second factor, once the form has said it wants one and before the account exists.
            case 1 -> this.createdIdUser == null && this.pendingRegistration != null
                    && this.pendingRegistration.isUseOtp();
            // The keys, once there is an account to have any.
            case 2 -> this.createdIdUser != null;
            default -> false;
        });
        return panel;
    }

    /** Step 1 — what the account will be. */
    private Component accountFormStep(DynamicPanel panel) {
        // withOtpStep: the toggle is offered, and starts on — a second factor is the default here,
        // and the form hands back what was chosen (UserRegister#isUseOtp).
        return new AccountCreateForm(this.realmConfig, null, true, user -> {
            this.pendingRegistration = user;
            if (user.isUseOtp()) {
                panel.setStepEnabled(1, true);
                panel.forceNavigate(1);
            } else {
                // Said, not hidden: the panel shows three steps and this one is not walked.
                panel.setStepEnabled(1, false);
                registerWithoutOtp(user, panel);
            }
        });
    }

    /** Step 2 — the second factor, when one was asked for. The account is created here. */
    private Component otpStep(DynamicPanel panel) {
        UserRegister user = this.pendingRegistration;
        if (user == null) {
            return new Div();
        }
        return new OtpGenerate(this.realmConfig, user.getUsername(), secret -> {
            try {
                Optional<AccountRequest> request = Accounts.registerAccount(this.realmConfig.getRealmId(),
                        user.getEmail(), user.getUsername(), user.getPassword(), secret);
                if (!accountCameOutOfIt(request)) {
                    return;
                }
                // The second factor the visitor just set up travels with the request when there is
                // one, encrypted: the same authenticator works once the account is validated.
                new SnackBar(translate("T10SnackbarAccountUserCreated"), SnackBar.Type.SUCCESS).show();
                panel.forceNavigate(2);
            } catch (IllegalArgumentException e) {
                new SnackBar(e.getMessage(), SnackBar.Type.ERROR).show();
            } catch (CaptchaRequiredException e) {
                // Captcha switched on after this page was shown: the reload goes through it.
                UI.getCurrent().getPage().reload();
            }
        }, null);
    }

    /** Step 3 — the rescue keys, shown where they can be read, copied and downloaded. */
    private Component keysStep(DynamicPanel panel) {
        if (this.createdIdUser == null) {
            return new Div();
        }
        Div step = new Div();
        step.setWidthFull();
        step.add(new DisplaySecureKey(this.realmConfig.getRealmId(),
                RescueKeys.regenerateRescueKeys(this.realmConfig.getRealmId(), this.createdIdUser, false), null));

        Button done = new Button(translate("T10StepFinish"),
                e -> afterAccountCreated(this.createdIdUser, this.pendingRegistration));
        step.add(new FormComposant().add(new ButtonRow(buttonGreen, done, false)));
        return step;
    }

    /**
     * What a registration answered, turned into "there is an account now" or into the screen that
     * says why there is not. Records the identity so the keys step can read it.
     */
    private boolean accountCameOutOfIt(Optional<AccountRequest> request) {
        if (request.isEmpty()) {
            new SnackBar(translate("T10SnackbarAccountLoginError"), SnackBar.Type.ERROR).show();
            return false;
        }
        if (!request.get().isCreated()) {
            // Filed, not created: the address is somebody's on another realm, or this realm
            // confirms its registrations. Rescue keys belong to an account, so they come with the
            // validation, not here.
            showAccountRequestFiled(request.get());
            return false;
        }
        this.createdIdUser = request.get().idUser();
        return true;
    }

    /**
     * Files the registration of somebody who did not want a second factor, then goes straight to
     * the keys step — the middle one is not walked, and the panel says so rather than skipping it
     * silently.
     */
    private void registerWithoutOtp(UserRegister user, DynamicPanel panel) {
        Optional<AccountRequest> request;
        try {
            request = Accounts.registerAccount(this.realmConfig.getRealmId(), user.getEmail(), user.getUsername(), user.getPassword());
        } catch (IllegalArgumentException e) {
            new SnackBar(e.getMessage(), SnackBar.Type.ERROR).show();
            return;
        } catch (CaptchaRequiredException e) {
            // Captcha switched on after this page was shown: the reload goes through it.
            UI.getCurrent().getPage().reload();
            return;
        }
        if (!accountCameOutOfIt(request)) {
            return;
        }
        // The same word as the other road to this step: creating an account without a second factor
        // is not a quieter event than creating one with it, and only the OTP branch said so.
        new SnackBar(translate("T10SnackbarAccountUserCreated"), SnackBar.Type.SUCCESS).show();
        panel.forceNavigate(2);
    }

    /**
     * Back to the login step, once the account exists and its rescue keys have been shown.
     * <p>
     * <b>This page no longer runs the realm's extra step, and that is the fix.</b> It used to build
     * it here and nowhere else, so the three other ways an account comes into being — a provider, a
     * validated request, an account taken on one more realm — produced accounts that never saw it.
     * A step now belongs to the realm ({@link com.projectt48.T10.interfaces.RegistrationStepsSupport}),
     * and whoever logs in owing one is sent to finish it by the filter that guards every private
     * page (completeAccountView). One road instead of four, which is what stops the next hole.
     * <p>
     * Runs once per attempt: the rescue-key popup reports both onCloseByButton and onClose.
     */
    private void afterAccountCreated(String idUser, UserRegister user) {
        if (this.postRegistrationHandled) {
            return;
        }
        this.postRegistrationHandled = true;
        showLoginStep();
    }



    @Override
    public String getPageTitle() {
        return ViewTitle.of(this.realmConfig, "T10PageTitleLogin", VaadinSession.getCurrent());
    }

    /**
     * The realm whose login page this is, or null before the first navigation to it — for
     * LoginTabReloader, which takes this page off the screen once that realm has been logged into
     * from another tab.
     */
    public String displayedRealmId() {
        return this.realmConfig != null ? this.realmConfig.getRealmId() : null;
    }
}
