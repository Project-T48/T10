package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PasswordPolicyOverride;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.IntegerFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.SelectRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ToggleButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.select.Select;
import com.vaadin.flow.component.textfield.IntegerField;
import com.vaadin.flow.server.VaadinSession;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

/**
 * The password rule, as an administrator may change it: <b>tightening only</b>.
 * <p>
 * Every control here starts from what the realm's code declares and can only go up. A requirement
 * the code already imposes shows as locked rather than merely ignored — a toggle that appears
 * editable and silently does nothing is worse than one that explains why it cannot move.
 * <p>
 * Two settings of {@code PasswordPolicySupport} are deliberately absent: the special-character set
 * and the hash algorithm, for which "stricter" has no meaning (see PasswordPolicyOverride). They
 * are shown, not offered.
 */
public class PasswordPolicyConfig extends Composite<VerticalLayout> {

    /** Closed set rather than a free field, same reasoning as SessionTimeout's choices. */
    private static final List<Integer> LENGTH_CHOICES = List.of(8, 10, 12, 14, 16, 20, 24, 32, 48, 64);

    public PasswordPolicyConfig(AppConfig realmConfig) {
        String realmId = realmConfig.getRealmId();
        VaadinSession session = VaadinSession.getCurrent();

        PasswordPolicySupport declared = Accounts.getDeclaredPasswordPolicy(realmId);
        PasswordPolicySupport effective = Accounts.getPasswordPolicy(realmId);
        Optional<PasswordPolicyOverride> stored = Accounts.getPasswordPolicyOverride(realmId);

        getContent().setPadding(false);
        getContent().setMargin(false);
        Rules rules = new Rules();
        FormComposant formContainer = new FormComposant();

        formContainer.add(rules.createTitle(
                translate(realmId, "T10PasswordPolicyTitle", session) + " — " + realmId));
        formContainer.add(rules.createRuleLabelGuidelineGrey(translate(realmId, "T10PasswordPolicyIntro", session)));
        formContainer.add(rules.createRuleLabelGuidelineGrey(
                Accounts.getPasswordRequirements(realmId, session)));

        IntegerField minLengthField = new IntegerField();
        minLengthField.setStepButtonsVisible(true);
        minLengthField.setMin(declared.passwordMinLength());
        minLengthField.setMax(LENGTH_CHOICES.get(LENGTH_CHOICES.size() - 1));
        minLengthField.setValue(effective.passwordMinLength());
        minLengthField.setHelperText(translate(realmId, "T10PasswordPolicyMinLengthHelper", session)
                .replace("{0}", String.valueOf(declared.passwordMinLength())));
        formContainer.add(new IntegerFieldRow(
                translate(realmId, "T10PasswordPolicyMinLength", session), minLengthField, true));

        Checkbox uppercase = classToggle(declared.passwordRequiresUppercase(), effective.passwordRequiresUppercase());
        formContainer.add(new ToggleButtonRow(
                label(realmId, "T10PasswordPolicyUppercase", declared.passwordRequiresUppercase(), session),
                uppercase, true));

        Checkbox lowercase = classToggle(declared.passwordRequiresLowercase(), effective.passwordRequiresLowercase());
        formContainer.add(new ToggleButtonRow(
                label(realmId, "T10PasswordPolicyLowercase", declared.passwordRequiresLowercase(), session),
                lowercase, true));

        Checkbox digit = classToggle(declared.passwordRequiresDigit(), effective.passwordRequiresDigit());
        formContainer.add(new ToggleButtonRow(
                label(realmId, "T10PasswordPolicyDigit", declared.passwordRequiresDigit(), session),
                digit, true));

        // Only levels at or above the realm's own: raising costs CPU per login, lowering would
        // weaken every password written from then on, which this screen must not be able to do.
        Select<enumLevel> hashLevelSelect = new Select<>();
        hashLevelSelect.setItems(Arrays.stream(enumLevel.values())
                .filter(level -> level.ordinal() >= declared.passwordHashLevel().ordinal())
                .toList());
        hashLevelSelect.setValue(effective.passwordHashLevel());
        hashLevelSelect.setEmptySelectionAllowed(false);
        hashLevelSelect.setHelperText(translate(realmId, "T10PasswordPolicyHashLevelHelper", session));
        formContainer.add(new SelectRow<>(
                translate(realmId, "T10PasswordPolicyHashLevel", session), hashLevelSelect, true));

        // Shown, not offered — see this class's javadoc.
        String specials = effective.passwordSpecialCharacters();
        formContainer.add(rules.createRuleLabelGuidelineGrey(translate(realmId, "T10PasswordPolicyCodeOnly", session)
                .replace("{0}", specials == null || specials.isEmpty() ? "—" : specials)
                .replace("{1}", String.valueOf(effective.passwordHashType()))));

        Button saveButton = new Button(translate(realmId, "T10ButtonSave", session));
        saveButton.addClickListener(event -> {
            Integer requested = minLengthField.getValue();
            try {
                Accounts.setPasswordPolicyOverride(realmId,
                        requested != null ? requested : PasswordPolicyOverride.MIN_LENGTH_UNSET,
                        uppercase.getValue(), lowercase.getValue(), digit.getValue(),
                        hashLevelSelect.getValue());
            } catch (IllegalArgumentException weaker) {
                // The API is the guard, not this form: a value the merge would have ignored is
                // reported rather than saved (see Accounts#setPasswordPolicyOverride).
                new SnackBar(translate(realmId, "T10PasswordPolicyTooWeak", session), SnackBar.Type.ERROR).show();
                return;
            }
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "password.policy.save",
                    "minLength=" + requested + ", uppercase=" + uppercase.getValue()
                            + ", lowercase=" + lowercase.getValue() + ", digit=" + digit.getValue()
                            + ", hashLevel=" + hashLevelSelect.getValue());
            new SnackBar(translate(realmId, "T10PasswordPolicySaved", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });

        Button resetButton = new Button(translate(realmId, "T10PasswordPolicyButtonReset", session));
        resetButton.setEnabled(stored.isPresent());
        resetButton.addClickListener(event -> {
            Accounts.resetPasswordPolicyOverride(realmId);
            AdminAuditLogger.log(AdminAuditLogger.currentAdminIdUser(), realmId, "password.policy.reset",
                    "retour à la règle du code");
            new SnackBar(translate(realmId, "T10PasswordPolicyResetDone", session), SnackBar.Type.SUCCESS).show();
            UI.getCurrent().refreshCurrentRoute(true);
        });

        formContainer.add(new ButtonRow(buttonBlue, saveButton, false));
        formContainer.add(new ButtonRow(buttonBlue, resetButton, false));

        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    /**
     * A requirement the code imposes is shown ticked and locked: it cannot be removed here, and
     * pretending otherwise would teach the administrator something false.
     */
    private static Checkbox classToggle(boolean enforcedByCode, boolean effective) {
        Checkbox checkbox = new Checkbox();
        checkbox.setValue(effective);
        checkbox.setReadOnly(enforcedByCode);
        return checkbox;
    }

    private static String label(String realmId, String key, boolean enforcedByCode, VaadinSession session) {
        String label = translate(realmId, key, session);
        return enforcedByCode
                ? label + " (" + translate(realmId, "T10PasswordPolicyEnforcedByCode", session) + ")"
                : label;
    }

    private static String translate(String realmId, String key, VaadinSession session) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
