package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextFieldRow;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextField;
import com.vaadin.flow.server.VaadinSession;

import java.util.function.Consumer;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGrey;

public class RescuePartOne extends Composite<VerticalLayout> {

    private final String realmId;

    public RescuePartOne(AppConfig realmConfig, Consumer<RecordIdUser> onUserFound, Runnable onBackRequested) {
        this.realmId = realmConfig.getRealmId();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        // Email is the account's unique identity
        TextField emailField = new TextField();
        emailField.setId("email");
        emailField.setWidthFull();
        emailField.setRequired(true);
        formContainer.add(new TextFieldRow(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10Email", VaadinSession.getCurrent()), emailField, true));

        Button submitButton = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10RestoryButton", VaadinSession.getCurrent()));
        submitButton.addClickListener(event -> {
            if (emailField.isEmpty()) {
                emailField.setInvalid(true);
                new SnackBar(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10SnackbarFormInvalid", VaadinSession.getCurrent()), SnackBar.Type.ERROR).show();
                return;
            }
            // Anti-enumeration: behavior is identical whether the email is known or not.
            RecordIdUser proceedWith = Accounts.idUserForRescue(this.realmId, emailField.getValue())
                    .orElseGet(() -> new RecordIdUser(RandomText.generate(Length.idLong)));
            if (onUserFound != null) {
                onUserFound.accept(proceedWith);
            }
        });

        Button backBtn = new Button(Prefs.translate(this.realmId, I18nName.account.getValue(), "T10accountOtpReturn", VaadinSession.getCurrent()), e -> {
            if (onBackRequested != null) {
                onBackRequested.run();
            }
        });

        formContainer.add(new ButtonRow(buttonBlue, submitButton, false));
        formContainer.add(new ButtonRow(buttonGrey, backBtn, false));
        getContent().add(formContainer);
    }
}
