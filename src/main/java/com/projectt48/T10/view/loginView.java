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
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ToggleButtonRow;
import com.projectt48.T10.functions.ViewHeaderFooter;
import com.projectt48.vaadinUi.vaadinComposant.playcircleanimation.PlayCircleAnimation;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.data.validator.EmailValidator;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.server.VaadinSession;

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

    private final VerticalLayout dynamicFormArea = new VerticalLayout();
    private AppConfig realmConfig;
    private boolean darkTheme;
    private CardContainer mainContainer;
    private Rules ruleCenter;
    private Div cardParticularDev;
    private String previousUserIdBeforeLogin;
    private String stashedDeviceToken;
    private boolean postRegistrationHandled;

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

    public void showLoginStep() {
        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountConnectTitle", VaadinSession.getCurrent()) + " " + this.realmConfig.getRealmId());
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        // Snapshot taken before any login attempt: used to reject a login for a DIFFERENT
        // account already authenticated on this realm. Auth.login()/verifyOtp() don't
        // enforce this themselves, so the guard lives here (see rejectIfDifferentAccount).
        SecurityContext context = SecurityContext.getHttp(VaadinSessionBridge.toHttpSession(VaadinSession.getCurrent()), this.realmConfig, this.realmConfig.getRealmId());
        this.previousUserIdBeforeLogin = context.getStatus() == SecurityContext.AuthStatus.ANONYMOUS ? null : context.getUserId();

        formLogin loginForm = new formLogin(
                this.realmConfig,
                this::handleLoginResult,
                this::rescueAccountPartOne,
                this::createAccount,
                this.stashedDeviceToken
        );
        this.dynamicFormArea.add(loginForm);

        createOrConnectDiv(true);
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

    private void createAccount() {
        if (realmConfig.isSelfRegistrationAllowed()) {
            this.dynamicFormArea.removeAll();
            // Fresh attempt: a visitor who abandoned a previous one and came back must get the
            // realm's extra step again, not be skipped past it by the earlier run's guard.
            this.postRegistrationHandled = false;
            UserRegister user = new UserRegister();

            cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateTitle", VaadinSession.getCurrent()) + " " + this.realmConfig.getRealmId());
            this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
            FormComposant formContainer = new FormComposant();

            Checkbox toggleOTP = new Checkbox();
            toggleOTP.setValue(true);
            toggleOTP.addValueChangeListener(e ->
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarMAJreussite", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show()
            );

            TextField emailField = new TextField();
            emailField.setId("email");
            emailField.setWidthFull();
            emailField.setRequired(true);

            TextField usernameField = new TextField();
            usernameField.setId("login");
            usernameField.setWidthFull();
            usernameField.setRequired(true);

            PasswordField passwordField = new PasswordField();
            passwordField.setId("password");
            passwordField.setWidthFull();
            passwordField.setRequired(true);
            // The rule where someone reads it before typing, and taken from this realm's live
            // policy rather than a sentence in a bundle: a realm that changes its rule
            // (PasswordPolicySupport) changes this line with it.
            passwordField.setHelperText(Accounts.getPasswordRequirements(
                    this.realmConfig.getRealmId(), VaadinSession.getCurrent()));

            PasswordField confirmField = new PasswordField();
            confirmField.setId("verifyPassword");
            confirmField.setWidthFull();
            confirmField.setRequired(true);

            Binder<UserRegister> binder = new Binder<>();

            binder.forField(passwordField)
                    .asRequired(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorPasswordRequired", VaadinSession.getCurrent()))
                    .withValidator(password -> Accounts.isPasswordValid(this.realmConfig.getRealmId(), password),
                            Accounts.getPasswordRequirements(this.realmConfig.getRealmId(), VaadinSession.getCurrent()))
                    .bind(UserRegister::getPassword, UserRegister::setPassword);

            binder.forField(confirmField)
                    .asRequired(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateErrorVerifyPasswordRequired", VaadinSession.getCurrent()))
                    .withValidator(confirm -> confirm.equals(passwordField.getValue()), Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateErrorVerifyAndPassword", VaadinSession.getCurrent()))
                    .bind(UserRegister::getConfirmPassword, UserRegister::setConfirmPassword);

            binder.forField(usernameField)
                    .asRequired(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorUsernameRequired", VaadinSession.getCurrent()))
                    .bind(UserRegister::getUsername, UserRegister::setUsername);

            binder.forField(emailField)
                    .asRequired(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorEmailRequired", VaadinSession.getCurrent()))
                    .withValidator(new EmailValidator(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorEmailInvalid", VaadinSession.getCurrent())))
                    .bind(UserRegister::getEmail, UserRegister::setEmail);

            binder.readBean(user);

            Button submitButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateSubmit", VaadinSession.getCurrent()));
            submitButton.addClickListener(event -> {

                if (!Accounts.existsByUsername(this.realmConfig.getRealmId(), usernameField.getValue())) {
                    if (binder.writeBeanIfValid(user)) {
                        if (toggleOTP.getValue()) {
                            openOtpPopup(user);
                        } else {
                            try {
                                Optional<AccountRequest> request = Accounts.registerAccount(this.realmConfig.getRealmId(), user.getEmail(), user.getUsername(), user.getPassword());
                                if (request.isEmpty()) {
                                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                                    return;
                                }
                                if (!request.get().isCreated()) {
                                    // Filed, not created: the address is somebody's on another realm, or this
                                    // realm confirms its registrations. Rescue keys belong to an account, so
                                    // they come with the validation, not here.
                                    showAccountRequestFiled(request.get());
                                    return;
                                }
                                String idUser = request.get().idUser();

                                // Not modal: a modal popup has no close button, and the rescue keys offer no
                                // way on of their own — the visitor was stuck on them, the account's next
                                // step never reached.
                                Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));
                                List<String> keysUser = RescueKeys.regenerateRescueKeys(this.realmConfig.getRealmId(), idUser, false);

                                DisplaySecureKey displaySecureKey = new DisplaySecureKey(this.realmConfig.getRealmId(), keysUser, popupContainer);
                                popupContainer.add(displaySecureKey);

                                popupContainer.open();

                                popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
                                    @Override
                                    public void onOpen() {
                                    }

                                    @Override
                                    public void onCloseByButton() {
                                        afterAccountCreated(idUser, user);
                                    }

                                    @Override
                                    public void onClose() {
                                        afterAccountCreated(idUser, user);
                                    }
                                });
                            } catch (IllegalArgumentException e) {
                                new SnackBar(e.getMessage(), SnackBar.Type.ERROR).show();
                            } catch (CaptchaRequiredException e) {
                                // Captcha switched on after this page was shown: the reload goes through it.
                                UI.getCurrent().getPage().reload();
                            }
                        }
                    }
                } else usernameField.clear();
            });

            formContainer.createMultiColumnRow(false,
                    new ToggleButtonRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateOtp", VaadinSession.getCurrent()), Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateOtpHelp", VaadinSession.getCurrent()), toggleOTP, true)
                    , new TextFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10Email", VaadinSession.getCurrent()), emailField, true)
                    , new TextFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10Username", VaadinSession.getCurrent()), usernameField, true)
                    , new PasswordFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10Password", VaadinSession.getCurrent()), passwordField, true)
                    , new PasswordFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateVerifyPassword", VaadinSession.getCurrent()), confirmField, true)
                    , new ButtonRow(buttonBlue, submitButton, false)
            );


            this.dynamicFormArea.add(formContainer);


            createOrConnectDiv(false);

        }
    }

    /**
     * Hands over to the realm's optional extra registration step (see AccountCreationSupport) once
     * the account exists and its rescue keys have been shown; without one, goes straight back to
     * the login step exactly as before.
     * <p>
     * Runs once per attempt: the rescue-key popup reports both onCloseByButton and onClose, which
     * was harmless while this only called showLoginStep() but would build the host's component
     * twice — and a component added twice is a Vaadin bug, not a cosmetic one.
     * <p>
     * The account is already created by the time this runs, so a host step that throws must not
     * strand its owner: the failure is logged and the flow falls back to the login step, where
     * they can sign in with the account they just made.
     */
    private void afterAccountCreated(String idUser, UserRegister user) {
        if (this.postRegistrationHandled) {
            return;
        }
        this.postRegistrationHandled = true;

        Component extraStep;
        try {
            extraStep = Definitions.of(this.realmConfig.getRealmClass()).createPostRegistrationStep(
                    new NewAccount(this.realmConfig.getRealmId(), idUser, user.getEmail(), user.getUsername()),
                    this::showLoginStep);
        } catch (RuntimeException e) {
            LogAPI.warn("loginView", "[T10] createPostRegistrationStep() a échoué pour le realm ["
                    + this.realmConfig.getRealmId() + "] : " + e.getMessage()
                    + " — retour à l'écran de connexion, le compte lui est bien créé.");
            extraStep = null;
        }

        if (extraStep == null) {
            showLoginStep();
            return;
        }

        this.dynamicFormArea.removeAll();
        this.cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountCreateTitle", VaadinSession.getCurrent()) + " " + this.realmConfig.getRealmId());
        this.dynamicFormArea.add(this.ruleCenter.createRuleGuideLine());
        this.dynamicFormArea.add(extraStep);
    }

    private void createOrConnectDiv(boolean connect) {

        WidgetOidc formOidcWidget = new WidgetOidc(realmConfig);
        formOidcWidget.connect(true);
        this.dynamicFormArea.add(formOidcWidget);

        if (connect) {
            if (realmConfig.isSelfRegistrationAllowed()) {
                Button createAccount = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10CreateAccountButton", VaadinSession.getCurrent()), e -> this.createAccount());
                this.dynamicFormArea.add(new FormComposant().add(new ButtonRow(buttonGreen, createAccount, false)));
            }
        } else {
            if (realmConfig.isLoginAllowed()) {
                Button connectAccount = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ConnectAccountButton", VaadinSession.getCurrent()), e -> this.showLoginStep());
                this.dynamicFormArea.add(new FormComposant().add(new ButtonRow(buttonGreen, connectAccount, false)));
            }
        }
    }

    private void openOtpPopup(UserRegister user) {
        Popup popupContainer = new Popup(null, false, IdUtil.generate(Length.idShort));
        OtpGenerate[] contentForm = new OtpGenerate[1];

        contentForm[0] = new OtpGenerate(this.realmConfig, user.getUsername(), secret -> {
            try {
                Optional<AccountRequest> request = Accounts.registerAccount(this.realmConfig.getRealmId(), user.getEmail(), user.getUsername(), user.getPassword(), secret);
                if (request.isEmpty()) {
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                    popupContainer.close();
                    return;
                }
                if (!request.get().isCreated()) {
                    // The second factor the visitor just set up travels with the request, encrypted:
                    // the same authenticator works once the account is validated.
                    popupContainer.close();
                    showAccountRequestFiled(request.get());
                    return;
                }
                String idUser = request.get().idUser();
                new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarAccountUserCreated", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();

                contentForm[0].removeFromPopup();
                List<String> keysUser = RescueKeys.regenerateRescueKeys(this.realmConfig.getRealmId(), idUser, false);
                DisplaySecureKey displaySecureKey = new DisplaySecureKey(this.realmConfig.getRealmId(), keysUser, popupContainer);
                popupContainer.add(displaySecureKey);

                popupContainer.setPopupStateListener(new Popup.PopupStateListener() {
                    @Override
                    public void onOpen() {
                    }

                    @Override
                    public void onCloseByButton() {
                        afterAccountCreated(idUser, user);
                    }

                    @Override
                    public void onClose() {
                        afterAccountCreated(idUser, user);
                    }
                });
            } catch (IllegalArgumentException e) {
                new SnackBar(e.getMessage(), SnackBar.Type.ERROR).show();
                popupContainer.close();
            } catch (CaptchaRequiredException e) {
                // Captcha switched on after this page was shown: the reload goes through it.
                UI.getCurrent().getPage().reload();
            }
        }, popupContainer);

        popupContainer.add(contentForm[0]);
        popupContainer.open();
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
