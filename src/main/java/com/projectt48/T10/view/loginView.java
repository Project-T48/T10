package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.Service.DeviceTokenService;
import com.projectt48.T10.api.*;
import com.projectt48.T10.context.AppContext;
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
import com.projectt48.T10.records.RegistrationStep;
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
    /** The request filed when no account came out of it — the summary says so instead of a dead end. */
    private AccountRequest filedRequest;
    /** The document written so far, while the panel composes — replaced on every pass, never edited. */
    private String filedIdRequest;
    private String filedEmail;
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
            // Signed in and still owing what the realm asks: the summary and the steps are where
            // they belong, not the landing page. Since a registration opens its own session, this is
            // also what a reload in the middle of one lands on — the road picked up rather than lost.
            if (!AppContext.get().getRegistrationSteps().isUsable(this.realmConfig.getRealmId(), context.getUserId())) {
                Forward.to(event, "completeAccount");
                return;
            }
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
        this.filedRequest = null;

        StepBreadcrumb breadcrumb = StepBreadcrumb.builder()
                .progressBar(true)
                .stepNumbers(true)
                .build();
        // Icons in locals, not inline: a quoted icon name sitting inside a translate(...) call
        // reads to TranslationConsistencyTest's scanner as a translation key that does not exist.
        FontAwesomeIcon accountIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user-plus");
        FontAwesomeIcon otpIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "mobile-screen");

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
        FontAwesomeIcon statusIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "clipboard-check");

        DynamicPanel panel = new DynamicPanel(breadcrumb);
        panel.addView(translate("T10StepAccount"), accountIcon, true, () -> accountFormStep(panel));
        panel.addView(translate("T10StepOtp"), otpIcon, false, () -> otpStep(panel));
        // Three steps, not four: the keys have left the registration. They are handed over at the
        // first connection like every other set (Orders), which is also how an account arriving
        // through a provider finally gets one. The summary is where that happens, because the
        // summary is where the account comes into being.
        panel.addView(translate("T10StepStatus"), statusIcon, false, () -> statusStep(panel));

        // Only what has been reached may be opened. The breadcrumb's own steps are clickable, and
        // this guard is what answers them — the flow itself moves by forceNavigate, which does not
        // ask. It used to allow anything until the account existed, which let a visitor open step 2
        // or 3 before filling the form: both answer with an empty view when there is nothing to show
        // yet, and the one that is kept then stayed empty for good.
        panel.setNavigationGuard((from, to) -> switch (to) {
            // The form, until the account exists. Before that, coming back is free: what is written
            // is a document, and returning here throws it away (see fileTheDocument).
            case 0 -> this.createdIdUser == null;
            // The second factor, once the form has said it wants one and before the account exists.
            case 1 -> this.createdIdUser == null && this.pendingRegistration != null
                    && this.pendingRegistration.isUseOtp();
            // The summary, once there is a document to make real — or something to report about it.
            case 2 -> this.filedIdRequest != null || this.createdIdUser != null || this.filedRequest != null;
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
            // The form writes a DOCUMENT, not an account — and rewrites it if this is a second pass.
            // Nothing in confUser exists until the summary, so coming back here really does undo
            // what was done: the previous document goes, with the vault entries it named, including
            // a second-factor secret set up and then thought better of.
            if (!fileTheDocument(user, null)) {
                return;
            }
            if (user.isUseOtp()) {
                panel.setStepEnabled(1, true);
                panel.forceNavigate(1);
            } else {
                // Said, not hidden: the panel shows the step and says it is not walked.
                panel.setStepEnabled(1, false);
                panel.forceNavigate(2);
            }
        },
        // The breadcrumb answers the toggle straight away rather than at submit time: a step shown
        // as walked while the toggle says otherwise is the panel contradicting the form, and the
        // visitor is the one who has to work out which of the two is telling the truth.
        wantsOtp -> panel.setStepEnabled(1, wantsOtp));
    }

    /** Step 2 — the second factor, when one was asked for. The account is created here. */
    private Component otpStep(DynamicPanel panel) {
        UserRegister user = this.pendingRegistration;
        if (user == null) {
            return new Div();
        }
        return new OtpGenerate(this.realmConfig, user.getUsername(), secret -> {
            // The secret is known only now, and the document was written without it. Rewriting the
            // document is how it gets in — the same move as coming back to the form, which is why
            // there is only one of them.
            if (fileTheDocument(user, secret)) {
                panel.forceNavigate(2);
            }
        }, null);
    }

    /**
     * Writes the document this registration has become so far, replacing whatever was written
     * before — the one move that changes what is filed.
     * <p>
     * Replacing and not editing, because a document is sealed: its password hash and its
     * second-factor secret live in the vaults, and the row names them. Throwing the old one away
     * takes them with it ({@code Accounts.discardRegistration}), which is exactly what "cancel the
     * second factor I was setting up" has to mean.
     * <p>
     * Nothing here creates an account, so nothing here has to be undone — that is the whole point
     * of the split, and the reason going back is now free.
     *
     * @return whether the document was written; a refusal has already been shown
     */
    private boolean fileTheDocument(UserRegister user, String verifiedSecret) {
        discardTheDocument();
        try {
            Optional<AccountRequest> filed = Accounts.fileRegistration(this.realmConfig.getRealmId(),
                    user.getEmail(), user.getUsername(), user.getPassword(), verifiedSecret);
            if (filed.isEmpty()) {
                new SnackBar(translate("T10SnackbarAccountLoginError"), SnackBar.Type.ERROR).show();
                return false;
            }
            this.filedIdRequest = filed.get().idRequest();
            this.filedEmail = filed.get().email();
            return true;
        } catch (IllegalArgumentException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return false;
        } catch (CaptchaRequiredException e) {
            // Captcha switched on after this page was shown: the reload goes through it.
            UI.getCurrent().getPage().reload();
            return false;
        }
    }

    /**
     * Makes the filed document real — once, and only from the summary.
     * <p>
     * What comes out is either an account, and then the session opens with the credentials just
     * given and a set of rescue keys is ordered for it, or a request still waiting because somebody
     * has to say yes first. Both are reported by the step that called this; neither is decided here
     * (see {@code Accounts.commitRegistration}).
     */
    private void makeItReal() {
        if (this.filedIdRequest == null || this.createdIdUser != null || this.filedRequest != null) {
            return;
        }
        Optional<AccountRequest> settled;
        try {
            settled = Accounts.commitRegistrationAndOpenSession(this.realmConfig.getRealmId(),
                    this.filedIdRequest, this.filedEmail, VaadinSession.getCurrent());
        } catch (RuntimeException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }
        this.filedIdRequest = null;
        this.filedEmail = null;
        if (settled.isEmpty() || !accountCameOutOfIt(settled)) {
            return;
        }
        new SnackBar(translate("T10SnackbarAccountUserCreated"), SnackBar.Type.SUCCESS).show();
    }

    /** Throws away the document written so far, if there is one — going back, or starting over. */
    private void discardTheDocument() {
        if (this.filedIdRequest == null) {
            return;
        }
        try {
            Accounts.discardRegistration(this.filedIdRequest, this.filedEmail);
        } catch (RuntimeException failure) {
            // Already gone, or settled meanwhile: nothing to undo, and nothing worth stopping for.
            LogAPI.config("loginView", "[T10] Document d'inscription déjà retiré : " + failure.getMessage());
        }
        this.filedIdRequest = null;
        this.filedEmail = null;
    }

    /**
     * Step 4 — where the registration stands, and what is left of it.
     * <p>
     * It is the end of T10's own road and the beginning of the host's: the account exists (or does
     * not, and it says why), the keys have been read, and what remains is whatever the realm
     * declares for itself ({@link com.projectt48.T10.interfaces.RegistrationStepsSupport}). Two ways
     * on from here, and both are honest about what they do.
     * <p>
     * <b>Why this step had to exist.</b> Leaving used to happen at the keys, which meant an
     * interrupted registration had nowhere to come back to: the account was written, the session was
     * not opened by it, and the panel's state lived only in this view. Somebody who closed the tab
     * lost keys they could not ask for again. A summary is a place to return to.
     */
    private Component statusStep(DynamicPanel panel) {
        Div step = new Div();
        step.setWidthFull();
        Rules rules = new Rules();

        // THE COMMIT. Everything before this wrote a document; this is where an account is written,
        // or where the document is left waiting for whoever has to say yes. Reaching this step is
        // the gesture that engages — which is why it is named, and why going back was free until
        // now.
        makeItReal();

        if (this.filedRequest != null) {
            // No account: a request is waiting for somebody, or was refused. Same words as the
            // screen this replaces, in the panel rather than in place of it.
            step.add(rules.createRuleLabelLeft(translate(
                    this.filedRequest.isRejected() ? "T10AccountRequestRefused" : "T10AccountRequestPending")));
            if (this.filedRequest.isRejected()) {
                step.add(rules.createRuleLabelLeft(translate("T10AccountRequestRefusedLifting")));
            } else if (this.filedRequest.expiresAt() > System.currentTimeMillis()) {
                step.add(rules.createRuleLabelLeft(translate("T10AccountRequestRetryAfter")
                        + " " + RETRY_WHEN.format(Instant.ofEpochMilli(this.filedRequest.expiresAt()))));
            }
            step.add(new FormComposant().add(new ButtonRow(buttonBlue,
                    new Button(translate("T10ConnectAccountButton"), e -> showLoginStep()), false)));
            return step;
        }

        step.add(rules.createRuleLabelLeft(translate("T10StepStatusAccountReady")));

        // The keys, here rather than in a step of their own: they are handed over at the first
        // connection, and the session that just opened is it. Shown once, in the panel, where they
        // can be read, copied and downloaded.
        List<String> keys = Orders.collectKeys(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
        if (!keys.isEmpty()) {
            step.add(new DisplaySecureKey(this.realmConfig.getRealmId(), keys, null));
        }

        List<RegistrationStep> owed = AppContext.get().getRegistrationSteps()
                .declaredBy(this.realmConfig.getRealmId());
        if (owed.isEmpty()) {
            // Nothing beyond T10: the registration is over, and the only thing left is to sign in.
            // Signed in already, so the way out is the application, not the sign-in form. A session
            // that could not be opened falls back to it, and says nothing that is not true.
            boolean signedIn = Auth.isAuthenticated(this.realmConfig.getRealmId(), VaadinSession.getCurrent());
            step.add(rules.createRuleLabelLeft(translate(
                    signedIn ? "T10StepStatusSignedIn" : "T10StepStatusNothingOwed")));
            step.add(new FormComposant().add(new ButtonRow(buttonGreen,
                    new Button(translate("T10StepFinish"),
                            e -> { if (signedIn) { leaveForLandingPage(); } else { afterAccountCreated(); } }),
                    false)));
            return step;
        }

        // The application asks for more, and says so here rather than three pages later on a private
        // page nobody warned about. Whose forms these are is stated, as it is on completeAccountView.
        step.add(rules.createRuleLabelLeft(translate("T10StepStatusHostOwed")));
        // How many, because "a little more" is not a quantity and somebody deciding whether to carry
        // on now or come back later is entitled to know what they are agreeing to. It costs a count
        // of a list already in hand.
        step.add(rules.createRuleLabelLeft(translate("T10StepStatusHostOwedCount") + " " + owed.size()));
        step.add(rules.createRuleLabelLeft(translate("T10RegistrationStepHostOwned")));

        Button leave = new Button(translate("T10StepStatusInterrupt"), e -> leaveForLandingPage());
        Button carryOn = new Button(translate("T10StepStatusCarryOn"), e -> goToHostSteps());
        step.add(new FormComposant()
                .add(new ButtonRow(buttonGrey, leave, false))
                .add(new ButtonRow(buttonGreen, carryOn, false)));
        return step;
    }

    /**
     * On to the realm's own steps — the same screen somebody reaches by coming back tomorrow.
     * <p>
     * There is a session by now: the registration opened it with what was just given, so continuing
     * and resuming are one road rather than two. If it could not be opened — the service switched
     * off, a realm that allows no login, an identity blocked — the account exists all the same, and
     * the honest answer is to say so and send them to the sign-in rather than to a page that would
     * bounce them straight back.
     */
    private void goToHostSteps() {
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), VaadinSession.getCurrent())) {
            new SnackBar(translate("T10StepStatusSignInToCarryOn"), SnackBar.Type.SUCCESS).show();
            showLoginStep();
            return;
        }
        UI.getCurrent().navigate("completeAccount");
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
            // validation, not here — the summary says so, in the panel, instead of replacing the
            // screen with a dead end.
            this.filedRequest = request.get();
            return false;
        }
        this.createdIdUser = request.get().idUser();
        return true;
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
    private void afterAccountCreated() {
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
