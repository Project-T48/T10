package com.projectt48.T10.view;

import com.projectt48.T10.functions.ViewTitle;
import com.projectt48.T10.service.DeviceTokenService;
import com.projectt48.T10.api.*;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.Forward;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.models.UserRegister;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.NewAccount;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.RegistrationStep;
import com.projectt48.T10.view.part.*;
import com.projectt48.T10.view.part.OtpStep;
import com.projectt48.T10.view.popupContent.OtpGenerate;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.utils.T48Theme;
import com.projectt48.vaadinUi.utils.FontAwesomeIcon;
import com.projectt48.vaadinUi.utils.FontAwesomeStyle;
import com.projectt48.vaadinUi.components.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.components.dynamicpanel.DynamicPanel;
import com.projectt48.vaadinUi.components.dynamicpanel.PanelStep;
import com.projectt48.vaadinUi.components.dynamicpanel.StepBreadcrumb;
import com.projectt48.vaadinUi.components.tablayout.Tab;
import com.projectt48.vaadinUi.components.tablayout.TabLayout;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.SelectRow;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.feedback.Callout;
import com.projectt48.vaadinUi.components.feedback.Tone;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.vaadinUi.components.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.TargetUrlCache;
import jakarta.servlet.http.HttpSession;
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
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static com.projectt48.T10.functions.PreferenceByContext.isDarkTheme;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGreen;
import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/** Login and initial registration view. */
@Route("login")
@AccountRealm(bindsRealm = false)
public class LoginView extends Composite<VerticalLayout> implements BeforeEnterObserver, HasDynamicTitle {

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
    /**
     * The page each realm would lead back to, read once as the page is entered and shown from here:
     * paths only, by realm id.
     */
    private Map<String, String> requestedPaths = Map.of();
    private boolean postRegistrationHandled;
    /** What the creation form was filled with, while the panel walks its steps. */
    private UserRegister pendingRegistration;
    /** The identity the account got, from the moment it exists — the keys step reads it. */
    private String createdIdUser;
    /**
     * The request filed when no account came out of it — the summary says so instead of a dead end.
     */
    private AccountRequest filedRequest;
    /**
     * The document written so far, while the panel composes — replaced on every pass, never edited.
     */
    private String filedIdRequest;
    private String filedEmail;
    private TabLayout<Tab> entryTabs;
    private int createAccountTabIndex = -1;

    public LoginView() {
        getContent().setPadding(false);
        getContent().setMargin(false);
        getContent().removeAll();
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        VaadinSession session = event.getUI().getSession();
        this.realmConfig = Realms.getCurrentRealmConfig(session);
        this.requestedPaths = TargetUrlCache.pendingPathsForDisplay(VaadinSessionBridge.toHttpSession(session));
        signIntoAnotherRealmIfThisOneIsOpen(session);

        // Captured here, not at click time, because this is the one point GUARANTEED to run on a
        // real top-level HTTP request
        this.stashedDeviceToken = RequestOrigin.currentHeader(DeviceTokenService.HEADER_NAME);

        this.darkTheme = isDarkTheme(VaadinSessionBridge.toHttpSession(session));
        T48Theme.apply(this.darkTheme);
        if (Auth.consumeSessionExpired(this.realmConfig.getRealmId(), session)) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SessionExpired", session), SnackBar.Type.ERROR).show();
        }
        if (Auth.consumeAccountBlocked(this.realmConfig.getRealmId(), session)) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountBlocked", session), SnackBar.Type.ERROR).show();
        }
        // Closed from elsewhere: by its holder, a password change, an emergency lock.
        Auth.consumeConnectionClosed(this.realmConfig.getRealmId(), session).ifPresent(messageKey -> new SnackBar(
                Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), messageKey, session),
                SnackBar.Type.ERROR).show());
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
            // Signed in and still owing what the realm asks, or offers: the steps are where they
            // belong, not the landing page.
            if (AppContext.get().getRegistrationStepService().hasUnansweredStep(this.realmConfig.getRealmId(), context.getUserId())) {
                Forward.to(event, "completeAccount");
                return;
            }
            // Not "/": that is a path, not a route, and a host with no index route has nothing
            // registered under it
            Forward.to(event, Realms.defaultLandingPath());
        }
    }

    /**
     * The login opened with nothing asked of the realm it would show, that realm already signed in:
     * the login the visitor came for is another realm's. Chosen as the realm selector chooses, so
     * the tab follows it. Nothing changes when a page waits for this realm or steps are owed on it,
     * and the landing page stays the answer when every realm is open.
     */
    private void signIntoAnotherRealmIfThisOneIsOpen(VaadinSession session) {
        String current = this.realmConfig.getRealmId();
        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(session), this.realmConfig, current);
        if (context.getStatus() != SecurityContext.AuthStatus.AUTHENTICATED
                || AppContext.get().getRegistrationStepService().hasUnansweredStep(current, context.getUserId())) {
            return;
        }
        List<String> loginRealms = Realms.getAllRealmIds().stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .filter(config -> !config.isTechnicalRealm() && config.isLoginAllowed())
                .map(AppConfig::getRealmId)
                .toList();
        realmToSignInto(current, loginRealms, realmId -> Auth.isAuthenticated(realmId, session), this.requestedPaths)
                .flatMap(Realms::getRealmConfig)
                .ifPresent(other -> {
                    Realms.setRequestedRealm(other.getRealmId(), session);
                    this.realmConfig = other;
                });
    }

    /**
     * Which realm a login on the open realm {@code current} should show instead — empty to keep the
     * current answer (the page waiting for it, or the landing page).
     *
     * @param loginRealms the realms one can sign into, in their order
     * @param open        whether a realm is signed in already
     * @param waiting     the requested paths by realm ({@link TargetUrlCache#ANY_REALM} for a page of every realm)
     */
    static Optional<String> realmToSignInto(String current, List<String> loginRealms,
                                            Predicate<String> open, Map<String, String> waiting) {
        if (!open.test(current) || waiting.containsKey(current) || waiting.containsKey(TargetUrlCache.ANY_REALM)) {
            return Optional.empty();
        }
        List<String> closed = loginRealms.stream()
                .filter(realmId -> !realmId.equals(current) && !open.test(realmId))
                .toList();
        // A page asked for under one of them says which login the visitor is after.
        return closed.stream().filter(waiting::containsKey).findFirst()
                .or(() -> closed.stream().findFirst());
    }

    private void content() {

        buildCommonHeader();
        this.cardParticularDev = this.mainContainer.createCardParticularDev();
        mainContainer.add(backToIndexRow());
        systemDisabledCallout().ifPresent(mainContainer::add);
        realmSwitch().ifPresent(mainContainer::add);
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
     * Escape hatch out of the login flow: the host's own index route ("") if it declared one and it
     * doesn't itself require anything the visitor may not have yet, otherwise "homeAccount" — same
     * resolution TargetUrlCache#defaultLandingPath already uses for the post-login landing spot, so
     * the two never disagree about where "back to the app" means.
     */
    private ButtonRow backToIndexRow() {
        Button backButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10LoginBackToIndex", VaadinSession.getCurrent()));
        backButton.addClickListener(e -> leaveForLandingPage());
        return new ButtonRow(buttonGrey, backButton);
    }

    /**
     * Which realm this page signs into, and whether it is the one the requested page belongs to —
     * shown only where there is a choice: another realm the visitor could sign into from here.
     */
    private Optional<Component> realmSwitch() {
        VaadinSession session = VaadinSession.getCurrent();
        List<AppConfig> candidates = Realms.getAllRealmIds().stream()
                .map(Realms::getRealmConfig)
                .flatMap(Optional::stream)
                .filter(config -> !config.isTechnicalRealm() && config.isLoginAllowed())
                // A realm already open needs no login
                .filter(config -> config.getRealmId().equals(this.realmConfig.getRealmId())
                        || !Auth.isAuthenticated(config.getRealmId(), session))
                .toList();
        if (candidates.size() < 2) {
            return Optional.empty();
        }
        // Sent here for a page of this realm: this login is that page's.
        String waitingHere = this.requestedPaths.get(this.realmConfig.getRealmId());
        if (waitingHere != null) {
            Div box = new Div();
            box.setWidthFull();
            box.add(Callout.builder(Tone.SUCCESS, translate("T10LoginRealmFixed") + " "
                            + this.realmConfig.getAppName() + " — " + waitingHere + ". " + translate("T10LoginRealmFixedOther"))
                    .title(translate("T10LoginRedirectHereTitle"))
                    .build());
            return Optional.of(box);
        }

        Select<AppConfig> select = new Select<>();
        select.setItems(candidates);
        select.setItemLabelGenerator(AppConfig::getAppName);
        candidates.stream()
                .filter(config -> config.getRealmId().equals(this.realmConfig.getRealmId()))
                .findFirst()
                .ifPresent(select::setValue);
        select.addValueChangeListener(event -> {
            AppConfig chosen = event.getValue();
            if (chosen != null && !chosen.getRealmId().equals(this.realmConfig.getRealmId())) {
                // A page load rather than a rebuild in place: the realm's theme, captcha and
                // identity providers are the page's, and its navigation guard decides them.
                Realms.setRequestedRealm(chosen.getRealmId(), session);
                getUI().ifPresent(ui -> ui.getPage().reload());
            }
        });

        Div box = new Div();
        box.setWidthFull();
        box.add(new SelectRow<AppConfig>(translate("T10LoginRealmSwitchLabel"), translate("T10LoginRealmSwitchHelp"),
                select).setLabelPosition(LabelPosition.ASIDE));
        box.add(redirectCallout(candidates));
        return Optional.of(box);
    }

    /**
     * Said before anything is typed when the operator switched the installation off
     * (-Dt10.disabled): no login and no sign-up can succeed, and the visitor should not have to
     * find out by failing.
     */
    private Optional<Component> systemDisabledCallout() {
        if (!KillSwitch.isEngaged()) {
            return Optional.empty();
        }
        Div box = new Div();
        box.setWidthFull();
        box.add(Callout.builder(Tone.ERROR, translate("T10LoginSystemDisabled"))
                .title(translate("T10LoginSystemDisabledTitle"))
                .build());
        return Optional.of(box);
    }

    /** Whether signing in here leads back to the page asked for, or to the landing page. */
    private Callout redirectCallout(List<AppConfig> candidates) {
        // A page spanning realms (the panels, Mon compte) is reached from a login on any of them.
        String here = Optional.ofNullable(this.requestedPaths.get(this.realmConfig.getRealmId()))
                .orElse(this.requestedPaths.get(TargetUrlCache.ANY_REALM));
        if (here != null) {
            return Callout.builder(Tone.SUCCESS, translate("T10LoginRedirectHere") + " " + here)
                    .title(translate("T10LoginRedirectHereTitle"))
                    .build();
        }
        for (AppConfig other : candidates) {
            String there = this.requestedPaths.get(other.getRealmId());
            if (there != null) {
                return Callout.builder(Tone.WARNING, translate("T10LoginRedirectElsewhere") + " "
                                + other.getAppName() + " (" + there + ").")
                        .title(translate("T10LoginRedirectElsewhereTitle"))
                        .build();
            }
        }
        return Callout.builder(Tone.NEUTRAL, translate("T10LoginRedirectNone")).build();
    }

    /**
     * Leaves the login flow for the landing page with a page load, not a navigation inside this
     * tab.
     */
    private void leaveForLandingPage() {
        // Every realm's, not only the one shown: after a realm switch the page asked for stays
        // under the realm it belongs to, and would otherwise come back at that realm's next login.
        TargetUrlCache.forgetAllLocations(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()));
        Landing.go();
    }

    /** The two ways in, as two tabs: sign in, or create an account. */
    public void showLoginStep() {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountConnectTitle", VaadinSession.getCurrent()) + " " + this.realmConfig.getRealmId());
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());

        FontAwesomeIcon loginIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "right-to-bracket");
        FontAwesomeIcon createIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "user-plus");
        this.entryTabs = TabLayout.of(TabLayout.Orientation.HORIZONTAL, false);
        this.createAccountTabIndex = -1;
        // Built when first opened, and KEPT.
        if (this.realmConfig.isLoginAllowed()) {
            this.entryTabs.add(Tab.lazy(translate("T10TabLogin"), loginIcon, this::loginTab).cache(true));
        }
        if (this.realmConfig.isSelfRegistrationAllowed()) {
            this.createAccountTabIndex = this.entryTabs.size();
            this.entryTabs.add(Tab.lazy(translate("T10TabCreateAccount"), createIcon, this::createAccountTab).cache(true));
        }
        this.dynamicFormArea.add(this.entryTabs);
    }

    /**
     * The login form's own "create an account" link, now that the two are tabs: it opens the other
     * tab rather than replacing the screen.
     */
    private void openCreateAccountTab() {
        if (this.entryTabs != null && this.createAccountTabIndex >= 0) {
            this.entryTabs.setActiveIndex(this.createAccountTabIndex);
        }
    }

    /** Signing in: the form, and whatever identity providers the realm registered. */
    private Component loginTab() {
        // Auth.login()/verifyOtp() don't enforce this themselves, so the guard lives here (see
        // rejectIfDifferentAccount).
        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()), this.realmConfig, this.realmConfig.getRealmId());
        this.previousUserIdBeforeLogin = context.getStatus() == SecurityContext.AuthStatus.ANONYMOUS ? null : context.getUserId();

        Div tab = new Div();
        tab.setWidthFull();
        tab.add(new LoginForm(
                this.realmConfig,
                this::handleLoginResult,
                this::rescueAccountPartOne,
                this::openCreateAccountTab,
                this.stashedDeviceToken
        ));
        WidgetOidc oidcWidget = new WidgetOidc(this.realmConfig, false, true);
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
                showOtpStep(new UserId(a.idUser()));
            }
            case AuthResult.Locked ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.InvalidCredentials ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.AwaitingValidation ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.LoginDisabled ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.Blocked ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.SystemDisabled ignored -> {
                // Already reported by LoginForm (dedicated snackbar)
            }
            case AuthResult.CaptchaRequired ignored -> {
                // Already handled by LoginForm (the page reloads through the captcha)
            }
            case AuthResult.LinkRequired ignored -> {
                // Never happens: only a provider's return answers this (OidcCallbackServlet).
            }
        }
    }

    /**
     * See showLoginStep(): rejects (and undoes via Auth.logout()) a successful or awaiting-OTP
     * login attempt for an idUser different from the one already authenticated on this realm.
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

    private void showOtpStep(UserId idUser) {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountOtpTitle", VaadinSession.getCurrent()));
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        OtpStep otpForm = new OtpStep(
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

    private void handleOtpSubmit(UserId idUser, String code) {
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
            case AuthResult.AwaitingValidation ignored -> {
                // Never happens: a code step only follows an account that exists.
            }
            case AuthResult.LinkRequired ignored -> {
                // Never happens: only a provider's return answers this.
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

    private void rescueAccountPartTwo(UserId idUser) {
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
        // which that overload would read as part of the route's name.
        Location target = new Location(Realms.consumeReturnLocation(this.realmConfig.getRealmId(), VaadinSession.getCurrent()));
        UI.getCurrent().navigate(target.getPath(), target.getQueryParameters());
    }

    /**
     * The registration step: the form itself is {@link AccountCreateForm}, which the requests
     * screen asks for too — one form, one set of rules, one place where a field changes.
     */
    /**
     * Creating an account, as the sequence it actually is: the account, its second factor if one is
     * wanted, then its rescue keys.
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
        FontAwesomeIcon statusIcon = FontAwesomeIcon.of(FontAwesomeStyle.SOLID, "clipboard-check");

        DynamicPanel<PanelStep> panel = DynamicPanel.of(breadcrumb);
        panel.add(PanelStep.lazy(translate("T10StepAccount"), accountIcon, () -> accountFormStep(panel)).cache(true));
        panel.add(PanelStep.lazy(translate("T10StepOtp"), otpIcon, () -> otpStep(panel)).cache(false));
        // Three steps, not four: the keys have left the registration.
        panel.add(PanelStep.lazy(translate("T10StepStatus"), statusIcon, () -> statusStep(panel)).cache(false));

        // Only what has been reached may be opened.
        panel.setNavigationGuard((from, to) -> switch (to) {
            // The form, until the account exists.
            case 0 -> this.createdIdUser == null;
            // The second factor, once the form has said it wants one and before the account exists.
            case 1 -> this.createdIdUser == null && this.pendingRegistration != null
                    && this.pendingRegistration.isUseOtp();
            // The summary, once there is a document to make real
            case 2 -> this.filedIdRequest != null || this.createdIdUser != null || this.filedRequest != null;
            default -> false;
        });
        return panel;
    }

    /** Step 1 — what the account will be. */
    private Component accountFormStep(DynamicPanel<PanelStep> panel) {
        // withOtpStep: the toggle is offered, and starts on
        return new AccountCreateForm(this.realmConfig, null, true, user -> {
            this.pendingRegistration = user;
            // The form writes a DOCUMENT, not an account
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

    /** Step 2 — the second factor, when one was asked for. */
    private Component otpStep(DynamicPanel<PanelStep> panel) {
        UserRegister user = this.pendingRegistration;
        if (user == null) {
            return new Div();
        }
        return new OtpGenerate(this.realmConfig, user.getUsername(), secret -> {
            // The secret is known only now, and the document was written without it.
            if (fileTheDocument(user, secret)) {
                panel.forceNavigate(2);
            }
        }, null);
    }

    /**
     * Writes the document this registration has become so far, replacing whatever was written
     * before — the one move that changes what is filed.
     *
     * @return whether the document was written
     */
    private boolean fileTheDocument(UserRegister user, String verifiedSecret) {
        discardTheDocument();
        try {
            Optional<AccountRequest> filed = Accounts.fileRegistration(this.realmConfig.getRealmId(),
                    user.getEmail(), user.getUsername(), user.getPassword(), verifiedSecret);
            if (filed.isEmpty()) {
                // Switched off by its operator: said as the login says it, not as wrong
                // credentials.
                new SnackBar(translate(KillSwitch.isEngaged() ? "T10SnackbarSystemDisabled" : "T10SnackbarAccountLoginError"),
                        SnackBar.Type.ERROR).show();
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

    /** Makes the filed document real — once, and only from the summary. */
    private void makeItReal() {
        if (this.filedIdRequest == null || this.createdIdUser != null || this.filedRequest != null) {
            return;
        }
        Optional<AccountRequest> settled;
        try {
            settled = Accounts.commitRegistration(this.realmConfig.getRealmId(),
                    this.filedIdRequest, this.filedEmail, VaadinSession.getCurrent());
        } catch (DatabaseAccessException outage) {
            // Not a refusal to read out: a database out of reach, said as one.
            new SnackBar(translate(ViewErrorHandler.SERVICE_UNAVAILABLE), SnackBar.Type.ERROR).show();
            return;
        } catch (RuntimeException refused) {
            new SnackBar(refused.getMessage(), SnackBar.Type.ERROR).show();
            return;
        }
        this.filedIdRequest = null;
        this.filedEmail = null;
        // An empty answer is said too (accountCameOutOfIt): a switched-off installation, for one.
        if (!accountCameOutOfIt(settled)) {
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
            LogAPI.config("LoginView", "[T10] Registration document already removed: " + failure.getMessage());
        }
        this.filedIdRequest = null;
        this.filedEmail = null;
    }

    /** Step 4 — where the registration stands, and what is left of it. */
    private Component statusStep(DynamicPanel<PanelStep> panel) {
        Div step = new Div();
        step.setWidthFull();
        Rules rules = new Rules();

        // THE COMMIT.
        makeItReal();

        if (this.filedRequest != null) {
            // No account: a request is waiting for somebody, or was refused.
            step.add(rules.createRuleLabelLeft(translate(
                    this.filedRequest.isRejected() ? "T10AccountRequestRefused" : "T10AccountRequestPending")));
            if (this.filedRequest.isRejected()) {
                step.add(rules.createRuleLabelLeft(translate("T10AccountRequestRefusedLifting")));
            } else if (this.filedRequest.expiresAt() > System.currentTimeMillis()) {
                step.add(rules.createRuleLabelLeft(translate("T10AccountRequestRetryAfter")
                        + " " + RETRY_WHEN.format(Instant.ofEpochMilli(this.filedRequest.expiresAt()))));
            }
            step.add(new FormComponent().add(new ButtonRow(buttonBlue,
                    new Button(translate("T10ConnectAccountButton"), e -> showLoginStep()))));
            return step;
        }

        // No session yet, and no keys: signing in now is offered, never done for the person, and
        // the keys wait for the first connection, whenever that is.
        step.add(rules.createRuleLabelLeft(translate("T10StepStatusAccountReady")));

        List<RegistrationStep> owed = AppContext.get().getRegistrationStepService()
                .declaredBy(this.realmConfig.getRealmId());
        if (owed.isEmpty()) {
            step.add(rules.createRuleLabelLeft(translate("T10StepStatusNothingOwed")));
            Button later = new Button(translate("T10StepFinish"), e -> afterAccountCreated());
            Button now = new Button(translate("T10StepStatusSignInNow"), e -> {
                if (Accounts.signInAfterRegistration(this.realmConfig.getRealmId(), VaadinSession.getCurrent())) {
                    leaveForLandingPage();
                } else {
                    // Too late, already used, or a realm that refuses the login: the usual way in.
                    new SnackBar(translate("T10StepStatusSignInLater"), SnackBar.Type.ERROR).show();
                    afterAccountCreated();
                }
            });
            step.add(new FormComponent()
                    .add(new ButtonRow(buttonGrey, later))
                    .add(new ButtonRow(buttonGreen, now)));
            return step;
        }

        // The application asks for more, and says so here rather than three pages later on a
        // private page nobody warned about.
        // Said as what it is: "before your account can be used" is false of steps that may be skipped.
        step.add(rules.createRuleLabelLeft(translate(owed.stream().anyMatch(RegistrationStep::required)
                ? "T10StepStatusHostOwed" : "T10StepStatusHostOffered")));
        // How many, because "a little more" is not a quantity and somebody deciding whether to
        // carry on now or come back later is entitled to know what they are agreeing to.
        step.add(rules.createRuleLabelLeft(translate("T10StepStatusHostOwedCount") + " " + owed.size()));
        step.add(rules.createRuleLabelLeft(translate("T10RegistrationStepHostOwned")));

        Button leave = new Button(translate("T10StepStatusInterrupt"), e -> leaveForLandingPage());
        Button carryOn = new Button(translate("T10StepStatusCarryOn"), e -> goToHostSteps());
        step.add(new FormComponent()
                .add(new ButtonRow(buttonGrey, leave))
                .add(new ButtonRow(buttonGreen, carryOn)));
        return step;
    }

    /** On to the realm's own steps — the same screen somebody reaches by coming back tomorrow. */
    private void goToHostSteps() {
        // Carrying on now is choosing to sign in now.
        if (!Auth.isAuthenticated(this.realmConfig.getRealmId(), VaadinSession.getCurrent())
                && !Accounts.signInAfterRegistration(this.realmConfig.getRealmId(), VaadinSession.getCurrent())) {
            new SnackBar(translate("T10StepStatusSignInToCarryOn"), SnackBar.Type.SUCCESS).show();
            showLoginStep();
            return;
        }
        UI.getCurrent().navigate("completeAccount");
    }

    /**
     * What a registration answered, turned into "there is an account now" or into the screen that
     * says why there is not.
     */
    private boolean accountCameOutOfIt(Optional<AccountRequest> request) {
        if (request.isEmpty()) {
            new SnackBar(translate(KillSwitch.isEngaged() ? "T10SnackbarSystemDisabled" : "T10SnackbarAccountLoginError"),
                    SnackBar.Type.ERROR).show();
            return false;
        }
        if (!request.get().isCreated()) {
            // Filed, not created: the address is somebody's on another realm, or this realm
            // confirms its registrations.
            this.filedRequest = request.get();
            return false;
        }
        this.createdIdUser = request.get().idUser();
        return true;
    }

    /** Back to the login step, once the account exists. */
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
