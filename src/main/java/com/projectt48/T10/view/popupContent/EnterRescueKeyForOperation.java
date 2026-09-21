package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.casefield.CaseField;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.OtpFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.html.Div;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.server.VaadinSession;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;

public class EnterRescueKeyForOperation extends Composite<VerticalLayout> {

    private final String realmId;

    public EnterRescueKeyForOperation(String idRealm, String idUser, Consumer<String> onProcessComplete, Runnable onCancel, Popup popup) {
        this(idRealm, idUser, onProcessComplete, onCancel, popup, null);
    }

    /**
     * @param headerText what the popup's header says in place of the generic title, for a caller
     *                   whose key buys something precise enough to be worth naming — the subject of
     *                   a popup belongs in its header, not above its field. {@code null} or blank
     *                   keeps the generic title.
     */
    public EnterRescueKeyForOperation(String idRealm, String idUser, Consumer<String> onProcessComplete, Runnable onCancel, Popup popup, String headerText) {
        this.realmId = idRealm;
        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComposant otpContainer = new FormComposant();
        CaseField otpInputField = new CaseField(RescueKeys.getRescueKeyLength(), 1, true);

        Button backBtn = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onCancel != null) {
                onCancel.run();
            }
        });
        otpContainer.add(new OtpFieldRow(null, otpInputField, false));
        otpContainer.add(new ButtonRow(buttonBlue, backBtn, false));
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