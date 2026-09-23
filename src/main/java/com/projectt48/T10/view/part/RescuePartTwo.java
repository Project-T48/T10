package com.projectt48.T10.view.part;

import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.vaadinUi.vaadinComposant.casefield.CaseField;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.OtpFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

public class RescuePartTwo extends Composite<VerticalLayout> {

    private final String realmId;

    public RescuePartTwo(AppConfig realmConfig, RecordIdUser idUser, Runnable onProcessComplete) {
        this.realmId = realmConfig.getRealmId();
        getContent().setPadding(false);
        getContent().setMargin(false);

        UserUpdateAccount updateAccount = new UserUpdateAccount();
        updateAccount.setIdUser(idUser.idUser());

        FormComposant otpContainer = new FormComposant();
        CaseField otpInputField = new CaseField(RescueKeys.getRescueKeyLength(), 1, true);

        Button backBtn = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onProcessComplete != null) {
                onProcessComplete.run();
            }
        });
        otpContainer.add(new OtpFieldRow(null, otpInputField, false));
        otpContainer.add(new ButtonRow(buttonBlue, backBtn, false));
        getContent().add(otpContainer);

        otpInputField.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(this.realmId, idUser.idUser(), code,true)) {
                    otpContainer.clear();

                    PasswordField passwordField = new PasswordField();
                    passwordField.setId("password");
                    passwordField.setWidthFull();
                    passwordField.setRequired(true);
                    // Same rule as the creation form, from the same live policy
                    passwordField.setHelperText(Accounts.getPasswordRequirements(this.realmId, VaadinSession.getCurrent()));
                    otpContainer.add(new PasswordFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10Password", VaadinSession.getCurrent()), passwordField, true));

                    PasswordField comfirmField = new PasswordField();
                    comfirmField.setId("verifyPassword");
                    comfirmField.setWidthFull();
                    comfirmField.setRequired(true);
                    otpContainer.add(new PasswordFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountCreateVerifyPassword", VaadinSession.getCurrent()), comfirmField, true));

                    Binder<UserUpdateAccount> binder = new Binder<>();
                    binder.forField(passwordField)
                            .asRequired()
                            .withValidator(password -> Accounts.isPasswordValid(this.realmId, password),
                                    Accounts.getPasswordRequirements(this.realmId, VaadinSession.getCurrent()))
                            .bind(UserUpdateAccount::getPassword, UserUpdateAccount::setPassword);

                    binder.forField(comfirmField)
                            .asRequired()
                            .withValidator(confirm -> confirm.equals(passwordField.getValue()),
                                    Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountCreateErrorVerifyAndPassword", VaadinSession.getCurrent()))
                            .bind(UserUpdateAccount::getConfirmPassword, UserUpdateAccount::setConfirmPassword);

                    binder.readBean(updateAccount);

                    Button submitButton = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10RestoryButtonEnd", VaadinSession.getCurrent()));
                    submitButton.addClickListener(event -> {
                        if (!binder.writeBeanIfValid(updateAccount)) {
                            new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarFormInvalid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                            return;
                        }
                        if (!Accounts.updatePassword(realmId, idUser.idUser(), updateAccount.getPassword(), updateAccount.getConfirmPassword())) {
                            new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarConfEditError", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                            return;
                        }
                        new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarPasswordReset", VaadinSession.getCurrent()), SnackBar.Type.SUCCESS).show();
                        if (onProcessComplete != null) {
                            onProcessComplete.run();
                        }
                    });
                    otpContainer.add(new ButtonRow(buttonBlue, submitButton, false));
                } else {
                    otpInputField.clearAndFocus();
                    new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10RestoryKeyNoValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                }
            } catch (TooManyAttemptsException e) {
                otpInputField.clearAndFocus();
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + e.getRetryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
            } catch (CaptchaRequiredException e) {
                // Captcha switched on after this page was shown: the reload goes through it.
                UI.getCurrent().getPage().reload();
            }
        });
        otpInputField.focus();
    }
}
