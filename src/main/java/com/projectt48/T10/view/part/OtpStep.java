package com.projectt48.T10.view.part;

import com.projectt48.T10.functions.I18n;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.vaadinUi.components.otpfield.OtpField;
import com.projectt48.vaadinUi.components.form.FormComponent;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.form.row.OtpFieldRow;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

public class OtpStep extends Composite<VerticalLayout> {

    public OtpStep(
            Consumer<String> onOtpComplete,
            Runnable onRescueRequested,
            Runnable onBackRequested
    ) {
        String urlOrFileI18n = I18nName.account.getValue();

        getContent().setPadding(false);
        getContent().setMargin(false);

        FormComponent formContainer = new FormComponent();

        // 1. OTP input (6 digits)
        OtpField otpInputField = new OtpField(6, 1, true);
        otpInputField.onComplete(code -> {
            if (onOtpComplete != null) {
                onOtpComplete.accept(code);
            }
        });
        formContainer.add(new OtpFieldRow(null, otpInputField));

        // 2. Recovery key button
        if (onRescueRequested != null) {
            Button rescueButton = new Button(
                    I18n.getInstance().get(urlOrFileI18n, "T10OtpLostCode"),
                    e -> onRescueRequested.run()
            );

            formContainer.add(new ButtonRow(buttonGrey, rescueButton));
        }

        // 3. Back button
        if (onBackRequested != null) {
            Button backButton = new Button(
                    I18n.getInstance().get(urlOrFileI18n, "T10accountOtpReturn"),
                    e -> onBackRequested.run()
            );

            formContainer.add(new ButtonRow(buttonGrey, backButton));
        }

        getContent().add(formContainer);
        otpInputField.focus();
    }
}