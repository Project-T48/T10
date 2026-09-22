package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.models.UserRegister;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.PasswordFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ToggleButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.data.binder.Binder;
import com.vaadin.flow.data.validator.EmailValidator;
import com.vaadin.flow.server.VaadinSession;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * The form that describes an account to create: address, identifier, password twice, and whether a
 * second factor is set up on the way.
 * <p>
 * A component rather than a block inside the login page, because the same form is now asked for in
 * two places — a registration, and the screen where somebody gives their own identity an account on
 * one more realm (see accountRequestTable). It validates what it can on its own; what happens with
 * the result is the caller's business.
 * <p>
 * On a realm the visitor already holds an account on, the address is fixed and shown read-only:
 * the identity is settled, only the realm-side credentials are being chosen.
 */
public class AccountCreateForm extends Composite<VerticalLayout> {

    private final AppConfig realmConfig;

    /**
     * @param fixedEmail  the address the account must have, or {@code null} to let it be typed
     * @param withOtpStep whether to offer setting up a second factor — the caller handles that step
     *                    when the toggle comes back on
     * @param onSubmit    called with the filled-in registration once every field passes
     */
    public AccountCreateForm(AppConfig realmConfig, String fixedEmail, boolean withOtpStep,
                             Consumer<UserRegister> onSubmit) {
        this(realmConfig, fixedEmail, withOtpStep, onSubmit, null);
    }

    /**
     * @param onOtpChoiceChanged told each time the second-factor toggle moves, so a caller showing
     *                           the registration as a sequence can say straight away whether that
     *                           step is walked. Without it, the toggle and the step disagree until
     *                           the form is submitted, and the visitor reads the disagreement.
     */
    public AccountCreateForm(AppConfig realmConfig, String fixedEmail, boolean withOtpStep,
                             Consumer<UserRegister> onSubmit, Consumer<Boolean> onOtpChoiceChanged) {
        this.realmConfig = realmConfig;
        getContent().setPadding(false);
        getContent().setMargin(false);

        UserRegister user = new UserRegister();
        FormComposant formContainer = new FormComposant();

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

        PasswordField passwordField = new PasswordField();
        passwordField.setId("password");
        passwordField.setWidthFull();
        passwordField.setRequired(true);
        // The rule where someone reads it before typing, and taken from this realm's live policy
        // rather than a sentence in a bundle: a realm that changes its rule (PasswordPolicySupport)
        // changes this line with it.
        passwordField.setHelperText(Accounts.getPasswordRequirements(
                realmConfig.getRealmId(), VaadinSession.getCurrent()));

        PasswordField confirmField = new PasswordField();
        confirmField.setId("verifyPassword");
        confirmField.setWidthFull();
        confirmField.setRequired(true);

        Binder<UserRegister> binder = new Binder<>();
        binder.forField(passwordField)
                .asRequired(translate("T10ErrorPasswordRequired"))
                .withValidator(password -> Accounts.isPasswordValid(realmConfig.getRealmId(), password),
                        Accounts.getPasswordRequirements(realmConfig.getRealmId(), VaadinSession.getCurrent()))
                .bind(UserRegister::getPassword, UserRegister::setPassword);
        binder.forField(confirmField)
                .asRequired(translate("T10accountCreateErrorVerifyPasswordRequired"))
                .withValidator(confirm -> confirm.equals(passwordField.getValue()),
                        translate("T10accountCreateErrorVerifyAndPassword"))
                .bind(UserRegister::getConfirmPassword, UserRegister::setConfirmPassword);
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
            if (binder.writeBeanIfValid(user)) {
                user.setUseOtp(toggleOTP.getValue());
                onSubmit.accept(user);
            }
        });

        if (withOtpStep) {
            formContainer.createMultiColumnRow(false,
                    new ToggleButtonRow(translate("T10accountCreateOtp"), translate("T10accountCreateOtpHelp"), toggleOTP, true),
                    new TextFieldRow(translate("T10Email"), emailField, true),
                    new TextFieldRow(translate("T10Username"), usernameField, true),
                    new PasswordFieldRow(translate("T10Password"), passwordField, true),
                    new PasswordFieldRow(translate("T10accountCreateVerifyPassword"), confirmField, true),
                    new ButtonRow(buttonBlue, submitButton, false));
        } else {
            formContainer.createMultiColumnRow(false,
                    new TextFieldRow(translate("T10Email"), emailField, true),
                    new TextFieldRow(translate("T10Username"), usernameField, true),
                    new PasswordFieldRow(translate("T10Password"), passwordField, true),
                    new PasswordFieldRow(translate("T10accountCreateVerifyPassword"), confirmField, true),
                    new ButtonRow(buttonBlue, submitButton, false));
        }

        getContent().add(formContainer);
    }

    private String translate(String key) {
        return Prefs.translate(this.realmConfig.getRealmId(), I18nName.account.getValue(), key,
                VaadinSession.getCurrent());
    }
}
