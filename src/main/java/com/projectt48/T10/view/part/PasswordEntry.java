package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.Password;
import com.projectt48.vaadinUi.components.form.row.PasswordConfirmationRow;
import com.projectt48.vaadinUi.components.form.row.PasswordFieldRow;
import com.projectt48.vaadinUi.components.form.row.PasswordPolicy;
import com.vaadin.flow.component.textfield.PasswordField;
import com.vaadin.flow.server.VaadinSession;

/**
 * A new password typed twice, for a realm: vaadinUi's {@link PasswordConfirmationRow} set up with
 * the realm's live rule and every text in the visitor's language.
 * <p>
 * vaadinUi ships its texts in English, and {@link PasswordPolicy}'s are shared by the whole JVM —
 * one language for every visitor. So nothing here relies on them: the field's own messages
 * (required, too short, pattern) and its helper text are replaced by T10's sentence, built from
 * the realm's policy in the visitor's language ({@link Accounts#getPasswordRequirements}).
 * The server keeps the last word: callers still validate with {@link Accounts#isPasswordValid}.
 */
public final class PasswordEntry {

    private PasswordEntry() {
    }

    public static PasswordConfirmationRow create(String realmId, VaadinSession session) {
        String requirements = Accounts.getPasswordRequirements(realmId, session);

        PasswordConfirmationRow row = new PasswordConfirmationRow(
                translate(realmId, "T10Password", session), null,
                translate(realmId, "T10accountCreateVerifyPassword", session),
                fieldPolicy(realmId));
        row.setLabel(PasswordConfirmationRow.LABEL_MISMATCH, translate(realmId, "T10accountCreateErrorVerifyAndPassword", session))
                .setLabel(PasswordConfirmationRow.LABEL_MISSING, translate(realmId, "T10accountCreateErrorVerifyPasswordRequired", session))
                .setLabel(PasswordConfirmationRow.LABEL_MATCH, translate(realmId, "T10PasswordMatch", session));
        row.getPasswordRow().setLabel(PasswordFieldRow.LABEL_GENERATE, translate(realmId, "T10PasswordGenerate", session));

        PasswordField password = row.getPasswordField();
        password.setId("password");
        password.setHelperText(requirements);
        PasswordField.PasswordFieldI18n i18n = password.getI18n() != null
                ? password.getI18n()
                : new PasswordField.PasswordFieldI18n();
        i18n.setRequiredErrorMessage(translate(realmId, "T10ErrorPasswordRequired", session));
        i18n.setMinLengthErrorMessage(requirements);
        i18n.setPatternErrorMessage(requirements);
        password.setI18n(i18n);
        row.getConfirmationField().setId("verifyPassword");
        return row;
    }

    /**
     * The realm's rule as vaadinUi sees it: the field's constraints and what "Generate" produces.
     * Built from the same {@link PasswordPolicySupport} as {@link Password#matches} — the realm's
     * own list of special characters included — so a generated password passes the server check.
     */
    static PasswordPolicy fieldPolicy(String realmId) {
        return fieldPolicy(Accounts.getPasswordPolicy(realmId));
    }

    static PasswordPolicy fieldPolicy(PasswordPolicySupport policy) {
        String special = Password.specialCharacters(policy);
        return new PasswordPolicy(policy.passwordRequiresUppercase(), policy.passwordRequiresLowercase(),
                policy.passwordRequiresDigit(), !special.isEmpty(), Password.effectiveMinLength(policy), null,
                special.isEmpty() ? null : special);
    }

    private static String translate(String realmId, String key, VaadinSession session) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
