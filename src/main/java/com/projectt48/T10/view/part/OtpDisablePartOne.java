package com.projectt48.T10.view.part;

import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.api.*;
import com.projectt48.T10.api.Otp;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.RecordUserConnect;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.casefield.CaseField;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.OtpFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;
import jakarta.annotation.Nullable;

import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;


public class OtpDisablePartOne extends Composite<VerticalLayout> {

    private final AppConfig realmConfig;
    private final String accountIdUser;
    private final boolean redirectToLoginAfterSuccess;

    /**
     * @param accountIdUser               the account logged in, when the form is opened from its
     *                                    settings: the form then acts on that account only, and its
     *                                    password is enough. Null from the login page, where nobody is
     *                                    logged in yet — a rescue key is then always asked for.
     * @param enableOtpPartTwo            ask for a rescue key after the password; always the case
     *                                    without accountIdUser
     * @param redirectToLoginAfterSuccess true from the login-page recovery flow (user not yet
     *                                    authenticated: redirect to /login expected once 2FA is disabled). false from account
     *                                    settings (user already authenticated): forcing a /login redirect there was a regression,
     *                                    kicking the user off the page they were working on while still actually logged in.
     */
    public OtpDisablePartOne(AppConfig realmConfig, @Nullable String accountIdUser, boolean enableOtpPartTwo,
                             boolean redirectToLoginAfterSuccess, Runnable onCancel, @Nullable Popup popup) {
        this.realmConfig = realmConfig;
        this.accountIdUser = accountIdUser;
        this.redirectToLoginAfterSuccess = redirectToLoginAfterSuccess;
        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComposant formContainer = new FormComposant();

        // 1. Email field
        TextField emailField = new TextField();
        emailField.setId("email");
        emailField.setWidthFull();
        emailField.setRequired(true);

        // 2. Password field
        PasswordField passwordField = new PasswordField();
        passwordField.setId("password");
        passwordField.setWidthFull();
        passwordField.setRequired(true);

        // 3. Binder
        Binder<RecordUserConnect> binder = new Binder<>();
        binder.forField(emailField).asRequired().bind(RecordUserConnect::username, (u, n) -> {
        });
        binder.forField(passwordField).asRequired().bind(RecordUserConnect::password, (u, p) -> {
        });

        // 4. Confirm button
        Button confirmButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RestoryButtonValidDisableOtp", VaadinSession.getCurrent()));
        confirmButton.addClickListener(event -> {
            if (binder.isValid()) {
                try {
                    handleConfirm(formContainer, emailField, passwordField, enableOtpPartTwo, onCancel);
                } catch (TooManyAttemptsException e) {
                    new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + e.getRetryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
                }
            }
        });

        Button cancelButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onCancel != null) onCancel.run();
        });

        formContainer.createMultiColumnRow(false,
                new TextFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10Email", VaadinSession.getCurrent()), emailField, true),
                new PasswordFieldRow(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10Password", VaadinSession.getCurrent()), passwordField, true),
                new ButtonRow(buttonBlue, confirmButton, false),
                new ButtonRow(buttonGrey, cancelButton, false));

        if (popup != null) {
            Div cardParticularDev = new CardContainer().createCardParticularDev();
            cardParticularDev.setText(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10KeyOtpPartOneTitle", VaadinSession.getCurrent()));
            popup.addHeader(new Rules().createRuleCenter(cardParticularDev));
        }

        getContent().add(formContainer);
    }

    private void handleConfirm(FormComposant formContainer, TextField emailField, PasswordField passwordField, boolean enableOtpPartTwo, Runnable onCancel) {
        Optional<String> confirmed = confirmedAccount(this.realmConfig.getRealmId(), emailField.getValue(),
                passwordField.getValue(), this.accountIdUser);

        if (confirmed.isPresent()) {
            String idUser = confirmed.get();

            // A password alone removes the second factor of the account already logged in, and of no
            // other: from the login page a rescue key is asked for too, whatever the caller requested.
            if (!enableOtpPartTwo && this.accountIdUser != null) {
                commonPartRemove2fa(idUser, onCancel);
            } else {
                formContainer.clear();
                CaseField otpInputField = new CaseField(RescueKeys.getRescueKeyLength(), 1, true);

                Button cancelButton = new Button(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> onCancel.run());

                otpInputField.onComplete(code -> {
                    try {
                        if (RescueKeys.verifyRescueKey(this.realmConfig.getRealmId(), idUser, code, true)) {
                            commonPartRemove2fa(idUser, onCancel);
                        } else {
                            otpInputField.clearAndFocus();
                            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10RestoryKeyNoValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                        }
                    } catch (TooManyAttemptsException e) {
                        otpInputField.clearAndFocus();
                        new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + e.getRetryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
                    } catch (CaptchaRequiredException e) {
                        // Captcha switched on after this page was shown: the reload goes through it.
                        UI.getCurrent().getPage().reload();
                    }
                });
                otpInputField.focus();
                formContainer.createMultiColumnRow(false, new OtpFieldRow(null, otpInputField, true),
                        new ButtonRow(buttonGrey, cancelButton, false));

            }
        } else {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10ErrorVerifyPasswordRequired", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
        }
    }

    /**
     * The account whose second factor the form may remove: the one the email and password designate —
     * and, from account settings, only if it is the account logged in.
     * <p>
     * The email typed used to decide on its own. From the settings of any account of the realm, the
     * password of another account then switched that other account's second factor off, without its
     * code: the one thing a second factor exists to make impossible.
     */
    static Optional<String> confirmedAccount(String realmId, String email, String password, @Nullable String accountIdUser) {
        if (!Accounts.verifyPassword(realmId, email, password)) {
            return Optional.empty();
        }
        Optional<String> designated = Accounts.idUserForRescue(realmId, email).map(RecordIdUser::idUser);
        return (accountIdUser == null) ? designated : designated.filter(accountIdUser::equals);
    }

    private void commonPartRemove2fa(String idUser, Runnable onSuccess) {
        if (Otp.updateTwoFactorSecret(this.realmConfig.getRealmId(), idUser, null)) {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarConfEditSucess", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();

            if (onSuccess != null) {
                onSuccess.run();
            }
            if (redirectToLoginAfterSuccess) {
                UI.getCurrent().getPage().setLocation("login");
            }
        } else {
            new SnackBar(Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), "T10SnackbarConfEditError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
        }
    }
}
