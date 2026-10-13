package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Passkeys;
import com.projectt48.T10.api.Prefs;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.projectt48.T10.service.DeviceTokenService;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.RequestOrigin;
import com.projectt48.T10.functions.WebAuthnBridge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.*;

/** Login form. */
public class LoginForm extends Composite<VerticalLayout> {

    private final String realmId;

    public LoginForm(AppConfig realmConfig, Consumer<AuthResult> onLoginResult, Runnable onRescueRequested, Runnable onCreateAccount, String stashedDeviceToken) {
        realmId = realmConfig.getRealmId();

        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        // 1. Email field
        TextField emailField = new TextField();
        emailField.setId("email");
        emailField.setWidthFull();
        emailField.setRequired(true);
        formContainer.add(new TextFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10Email", VaadinSession.getCurrent()), emailField));

        // 2. Password field
        PasswordField passwordField = new PasswordField();
        passwordField.setId("password");
        passwordField.setWidthFull();
        passwordField.setRequired(true);
        formContainer.add(new PasswordFieldRow(Prefs.translate(realmId, I18nName.account.getValue(), "T10Password", VaadinSession.getCurrent()), passwordField));

        // 3. Binder
        Binder<UserCredentials> binder = new Binder<>();
        binder.forField(passwordField).asRequired().bind(UserCredentials::password, (u, p) -> {
        });
        binder.forField(emailField).asRequired().bind(UserCredentials::username, (u, n) -> {
        });

        boolean loginAllowed = realmConfig.isLoginAllowed();
        emailField.setEnabled(loginAllowed);
        passwordField.setEnabled(loginAllowed);

        Button submitButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10accountConnectSubmit", VaadinSession.getCurrent()));
        submitButton.setEnabled(loginAllowed);
        submitButton.addClickListener(event -> {
            if (!loginAllowed) {
                return;
            }
            if (!binder.validate().isOk()) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarFormInvalid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
            } else {
                String clientIp = RequestOrigin.currentClientIp();
                String deviceToken = RequestOrigin.currentHeader(DeviceTokenService.HEADER_NAME);
                if (deviceToken == null) {
                    deviceToken = stashedDeviceToken;
                }
                AuthResult result = Auth.login(realmId, emailField.getValue(), passwordField.getValue(), clientIp, deviceToken, VaadinSession.getCurrent());
                switch (result) {
                    case AuthResult.Success s -> {
                        if (s.deviceToken() != null) {
                            RequestOrigin.setResponseHeader(DeviceTokenService.HEADER_NAME, s.deviceToken());
                        }
                        if (onLoginResult != null) onLoginResult.accept(s);
                    }
                    case AuthResult.AwaitingOtp a -> {
                        if (onLoginResult != null) onLoginResult.accept(a);
                    }
                    case AuthResult.Locked l ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + l.retryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
                    case AuthResult.InvalidCredentials ignored ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                    // Said only to whoever typed the password the registration was filed with.
                    case AuthResult.AwaitingValidation ignored ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10LoginAwaitingValidation", VaadinSession.getCurrent()), null).show();
                    case AuthResult.LoginDisabled ignored ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                    case AuthResult.Blocked b ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarAccountBlocked", VaadinSession.getCurrent())
                                    + (b.unblockAtEpochMs() == -1 ? "" : " (" + new java.util.Date(b.unblockAtEpochMs()) + ")"), SnackBar.Type.ERROR).show();
                    // The captcha was switched on after this page was shown
                    case AuthResult.CaptchaRequired ignored -> UI.getCurrent().getPage().reload();
                    // The operator's reason stays server-side (log + admin dashboard): it names the
                    // flaw being waited out, which is not something to hand the login page.
                    case AuthResult.SystemDisabled ignored ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarSystemDisabled", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                    case AuthResult.LinkRequired ignored -> {
                        // Never happens: only a provider's return answers this (OidcCallbackServlet).
                    }
                }
            }
        });

        // 4bis. Passkey login (WebAuthn), discoverable-credential flow: no field needed, the
        // browser offers the passkeys it knows for this domain.
        Button passkeyButton = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10LoginWithPasskey", VaadinSession.getCurrent()));
        passkeyButton.setEnabled(loginAllowed);
        passkeyButton.addClickListener(event -> {
            if (!loginAllowed) {
                return;
            }
            String rpId = RequestOrigin.currentHost();
            String origin = RequestOrigin.currentOrigin();
            if (rpId == null || origin == null) {
                new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                return;
            }
            VaadinSession session = VaadinSession.getCurrent();
            WebAuthnAuthenticationChallenge challenge = Passkeys.startPasskeyLogin(realmId, rpId, session);
            WebAuthnBridge.get(UI.getCurrent().getPage(), challenge.optionsJSON(), jsonResult -> {
                JsonObject parsed = JsonParser.parseString(jsonResult).getAsJsonObject();
                if (parsed.has("error")) {
                    new SnackBar(parsed.get("error").getAsString(), SnackBar.Type.ERROR).show();
                    return;
                }
                AuthResult result = Passkeys.loginWithPasskey(realmId, origin, rpId, jsonResult, session);
                switch (result) {
                    case AuthResult.Success s -> {
                        if (onLoginResult != null) onLoginResult.accept(s);
                    }
                    case AuthResult.Locked l ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + l.retryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
                    default ->
                            new SnackBar(Prefs.translate(realmId, I18nName.account.getValue(), "T10SnackbarAccountLoginError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                }
            });
        });

        // 5. Forgot password / recovery button
        Button rescueAccount = new Button(Prefs.translate(realmId, I18nName.account.getValue(), "T10RestoryButtonPasswordForgot", VaadinSession.getCurrent()), e -> {
            if (onRescueRequested != null) {
                onRescueRequested.run();
            }
        });

        formContainer.add(new ButtonRow(buttonGreen, submitButton));

        formContainer.add(new Rules().createRuleGuideLine());
        // Offered only once a passkey exists on this realm (Passkeys#isPasskeyLoginAvailable).
        if (Passkeys.isPasskeyLoginAvailable(realmId)) {
            formContainer.createMultiColumnRow(new ButtonRow(buttonBlue, rescueAccount),
                    new ButtonRow(buttonRed, passkeyButton));
        } else {
            formContainer.add(new ButtonRow(buttonBlue, rescueAccount));
        }

        getContent().add(formContainer);

    }
}
