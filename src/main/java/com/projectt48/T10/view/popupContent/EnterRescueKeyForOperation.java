package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.vaadinUi.components.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.projectt48.vaadinUi.components.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;
import jakarta.annotation.Nullable;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonBlue;

public class EnterRescueKeyForOperation extends Composite<VerticalLayout> {

    private final String realmId;

    public EnterRescueKeyForOperation(String idRealm, String idUser, Consumer<String> onProcessComplete, Runnable onCancel, Popup popup) {
        this(idRealm, idUser, onProcessComplete, onCancel, popup, null);
    }

    /**
     * Opens a popup asking idUser for one rescue key, then closes it and runs {@code then} with the
     * key — cancelling closes it and runs nothing.
     *
     * @param headerText what the popup's header says, null for the generic title
     */
    public static void ask(String idRealm, String idUser, @Nullable String headerText, Consumer<String> then) {
        Popup popup = new Popup(null, false, RandomText.generate(Length.idShort));
        popup.add(new EnterRescueKeyForOperation(idRealm, idUser, key -> {
            popup.close();
            then.accept(key);
        }, popup::close, popup, headerText));
        popup.open();
    }

    /**
     * @param headerText what the popup's header says in place of the generic title, for a caller
     * whose key buys something precise enough to be worth naming
     */
    public EnterRescueKeyForOperation(String idRealm, String idUser, Consumer<String> onProcessComplete, Runnable onCancel, Popup popup, String headerText) {
        this.realmId = idRealm;
        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComponent otpContainer = new FormComponent();
        OtpField otpInputField = new OtpField(RescueKeys.getRescueKeyLength(), 1, true);

        Button backBtn = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onCancel != null) {
                onCancel.run();
            }
        });
        otpContainer.add(new OtpFieldRow(null, otpInputField));
        otpContainer.add(new ButtonRow(buttonBlue, backBtn));
        getContent().add(otpContainer);

        otpInputField.onComplete(code -> {
            try {
                if (RescueKeys.verifyRescueKey(this.realmId, idUser, code, false)) {
                    if (onProcessComplete != null) {
                        onProcessComplete.accept(code);
                    }

                } else {
                    otpInputField.clearAndFocus();
                    new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10RestoryKeyNoValid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                }
            } catch (TooManyAttemptsException e) {
                otpInputField.clearAndFocus();
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarTooManyAttempts", VaadinSession.getCurrent()) + " (" + e.getRetryAfterSeconds() + "s)", SnackBar.Type.ERROR).show();
            }
        });
        otpInputField.focus();
        Div cardParticularDev = new CardContainer().createCardParticularDev();
        cardParticularDev.setText(headerText == null || headerText.isBlank()
                ? Prefs.translate(this.realmId, I18nName.account.getValue(), "T10RescuesKeyTitle", VaadinSession.getCurrent())
                : headerText);
        popup.addHeader(new Rules().createRuleCenter(cardParticularDev));
    }
}