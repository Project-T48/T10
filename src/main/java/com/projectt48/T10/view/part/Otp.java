package com.projectt48.T10.view.part;

import com.projectt48.T10.functions.i18n;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.vaadinUi.vaadinComposant.casefield.CaseField;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.OtpFieldRow;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;


public class Otp extends Composite<VerticalLayout> {

    public Otp(
            Consumer<String> onOtpComplete,
            Runnable onRescueRequested,
            Runnable onBackRequested
    ) {
        String urlOrFileI18n = I18nName.account.getValue();

        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComposant formContainer = new FormComposant();

        // 1. OTP input (6 digits)
        CaseField otpInputField = new CaseField(6, 1, true);
        otpInputField.onComplete(code -> {
            if (onOtpComplete != null) {
                onOtpComplete.accept(code);
            }
        });
        formContainer.add(new OtpFieldRow(null, otpInputField, true));

        // 2. Recovery key button
        if (onRescueRequested != null) {
            Button rescueButton = new Button(
                    i18n.getInstance().get(urlOrFileI18n, "T10RestoryButtonPasswordForgot"),
                    e -> onRescueRequested.run()
            );

            formContainer.add(new ButtonRow(buttonGrey, rescueButton, false));
        }

        // 3. Back button
        if (onBackRequested != null) {
            Button backButton = new Button(
                    i18n.getInstance().get(urlOrFileI18n, "T10accountOtpReturn"),
                    e -> onBackRequested.run()
            );

            formContainer.add(new ButtonRow(buttonGrey, backButton, false));
        }

        getContent().add(formContainer);
        otpInputField.focus();
    }
}