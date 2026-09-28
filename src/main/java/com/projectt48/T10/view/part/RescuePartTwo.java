package com.projectt48.T10.view.part;

import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.models.UserUpdateAccount;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

public class RescuePartTwo extends Composite<VerticalLayout> {

    private final String realmId;

    public RescuePartTwo(AppConfig realmConfig, UserId idUser, Runnable onProcessComplete) {
        this.realmId = realmConfig.getRealmId();
        getContent().setPadding(false);
        getContent().setMargin(false);

        UserUpdateAccount updateAccount = new UserUpdateAccount();
        updateAccount.setIdUser(idUser.idUser());

        FormComponent otpContainer = new FormComponent();
        OtpField otpInputField = new OtpField(RescueKeys.getRescueKeyLength(), 1, true);

        Button backBtn = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onProcessComplete != null) {
                onProcessComplete.run();
            }
        });
        otpContainer.add(new OtpFieldRow(null, otpInputField));
        otpContainer.add(new ButtonRow(buttonBlue, backBtn));
        getContent().add(otpContainer);

        otpInputField.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(this.realmId, idUser.idUser(), code,true)) {
                    otpContainer.clear().setLabelPosition(LabelPosition.ASIDE);

                    // Same component and rule as the creation form, from the same live policy
                    PasswordConfirmationRow passwordRow = PasswordEntry.create(this.realmId, VaadinSession.getCurrent());
                    otpContainer.add(passwordRow);

                    Binder<UserUpdateAccount> binder = new Binder<>();
                    binder.forField(passwordRow)
                            .asRequired(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10ErrorPasswordRequired", VaadinSession.getCurrent()))
                            .withValidator(password -> Accounts.isPasswordValid(this.realmId, password),
                                    Accounts.getPasswordRequirements(this.realmId, VaadinSession.getCurrent()))
                            .bind(UserUpdateAccount::getPassword, (account, password) -> {
                                account.setPassword(password);
                                account.setConfirmPassword(password);
                            });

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
                    otpContainer.add(new ButtonRow(buttonBlue, submitButton));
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
