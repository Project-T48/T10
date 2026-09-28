package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.models.UserRegister;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.LabelPosition;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.form.row.TextFieldRow;
import com.projectt48.vaadinUi.components.form.row.ToggleButtonRow;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.data.validator.EmailValidator;
import com.vaadin.flow.server.VaadinSession;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

/**
 * The form that describes an account to create: address, identifier, password twice, and whether a
 * second factor is set up on the way.
 */
public class AccountCreateForm extends Composite<VerticalLayout> {

    private final AppConfig realmConfig;

    /**
     * @param fixedEmail the address the account must have, or {@code null} to let it be typed
     * @param withOtpStep whether to offer setting up a second factor
     * @param onSubmit called with the filled-in registration once every field passes
     */
    public AccountCreateForm(AppConfig realmConfig, String fixedEmail, boolean withOtpStep,
                             Consumer<UserRegister> onSubmit) {
        this(realmConfig, fixedEmail, withOtpStep, onSubmit, null);
    }

    /**
     * @param onOtpChoiceChanged told each time the second-factor toggle moves, so a caller showing
     * the registration as a sequence can say straight away whether that step is walked.
     */
    public AccountCreateForm(AppConfig realmConfig, String fixedEmail, boolean withOtpStep,
                             Consumer<UserRegister> onSubmit, Consumer<Boolean> onOtpChoiceChanged) {
        this.realmConfig = realmConfig;
        getContent().setPadding(false);
        getContent().setMargin(false);

        UserRegister user = new UserRegister();
        FormComponent formContainer = new FormComponent(LabelPosition.ASIDE);

        Checkbox toggleOTP = new Checkbox();
        toggleOTP.setValue(withOtpStep);
        if (onOtpChoiceChanged != null) {
            toggleOTP.addValueChangeListener(change -> onOtpChoiceChanged.accept(change.getValue()));
        }

        TextField emailField = new TextField();
        emailField.setId("email");
        emailField.setWidthFull();
        emailField.setRequired(true);
        if (fixedEmail != null) {
            emailField.setValue(fixedEmail);
            emailField.setReadOnly(true);
        }

        TextField usernameField = new TextField();
        usernameField.setId("login");
        usernameField.setWidthFull();
        usernameField.setRequired(true);

        // Password and confirmation in one component, with the rule under the field — taken from
        // this realm's live policy, so a realm that changes its rule changes this line with it.
        PasswordConfirmationRow passwordRow = PasswordEntry.create(realmConfig.getRealmId(), VaadinSession.getCurrent());

        Binder<UserRegister> binder = new Binder<>();
        // The component's own validator (rule, then matching confirmation) comes with it; the
        // realm's check stays the last word.
        binder.forField(passwordRow)
                .asRequired(translate("T10ErrorPasswordRequired"))
                .withValidator(password -> Accounts.isPasswordValid(realmConfig.getRealmId(), password),
                        Accounts.getPasswordRequirements(realmConfig.getRealmId(), VaadinSession.getCurrent()))
                .bind(UserRegister::getPassword, (register, password) -> {
                    register.setPassword(password);
                    register.setConfirmPassword(password);
                });
        binder.forField(usernameField)
                .asRequired(translate("T10ErrorUsernameRequired"))
                .bind(UserRegister::getUsername, UserRegister::setUsername);
        binder.forField(emailField)
                .asRequired(translate("T10ErrorEmailRequired"))
                .withValidator(new EmailValidator(translate("T10ErrorEmailInvalid")))
                .bind(UserRegister::getEmail, UserRegister::setEmail);
        binder.readBean(user);

        Button submitButton = new Button(translate("T10accountCreateSubmit"));
        submitButton.addClickListener(event -> {
            if (Accounts.existsByUsername(realmConfig.getRealmId(), usernameField.getValue())) {
                usernameField.clear();
                new SnackBar(translate("T10AccountRequestsUsernameTaken"), SnackBar.Type.ERROR).show();
                return;
            }
            if (!binder.writeBeanIfValid(user)) {
                new SnackBar(translate("T10SnackbarFormInvalid"), SnackBar.Type.ERROR).show();
                return;
            }
            user.setUseOtp(toggleOTP.getValue());
            onSubmit.accept(user);
        });

        if (withOtpStep) {
            formContainer.add(new ToggleButtonRow(translate("T10accountCreateOtp"), translate("T10accountCreateOtpHelp"), toggleOTP),
                    new TextFieldRow(translate("T10Email"), emailField),
                    new TextFieldRow(translate("T10Username"), usernameField),
                    passwordRow,
                    new ButtonRow(buttonBlue, submitButton));
        } else {
            formContainer.add(new TextFieldRow(translate("T10Email"), emailField),
                    new TextFieldRow(translate("T10Username"), usernameField),
                    passwordRow,
                    new ButtonRow(buttonBlue, submitButton));
        }

        getContent().add(formContainer);
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }
}
