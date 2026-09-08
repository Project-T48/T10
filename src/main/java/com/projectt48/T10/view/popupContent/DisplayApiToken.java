package com.projectt48.T10.view.popupContent;

import com.projectt48.T10.api.Prefs;
import com.projectt48.T10.enums.I18nName;
import com.projectt48.vaadinUi.vaadinComposant.cardcontainer.CardContainer;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.FormComposant;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.ButtonRow;
import com.projectt48.vaadinUi.vaadinComposant.formcomposant.row.TextAreaRow;
import com.projectt48.vaadinUi.vaadinComposant.popup.Popup;
import com.projectt48.vaadinUi.vaadinComposant.rules.Rules;
import com.projectt48.vaadinUi.vaadinComposant.snackbar.SnackBar;
import com.vaadin.flow.component.Composite;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.textfield.TextArea;
import com.vaadin.flow.server.VaadinSession;

import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonBlue;
import static com.projectt48.vaadinUi.vaadinComposant.formcomposant.ButtonClass.buttonGreen;

/**
 * Shows a freshly issued API token — the one and only time it can be shown.
 * <p>
 * Separate from {@link DisplaySecureKey} despite the similar job: that one speaks about recovery
 * keys, and a screen that tells someone the wrong thing about a credential is worse than one that
 * says nothing. The warning here has to land, because there is no second chance: only the hash is
 * stored, so a token closed without being copied is unrecoverable and has to be revoked and
 * reissued.
 */
public class DisplayApiToken extends Composite<VerticalLayout> {

    public DisplayApiToken(String realmId, String token, Popup popup) {
        VaadinSession session = VaadinSession.getCurrent();
        Rules rules = new Rules();

        getContent().setPadding(false);
        getContent().setMargin(false);
        FormComposant formContainer = new FormComposant();

        CardContainer titleCard = new CardContainer();
        titleCard.createCardParticularDev(rules.createTitle(
                translate(realmId, "T10ApiTokenCreatedTitle", session)));
        rules.createRuleCenter(titleCard);
        rules.createRuleGuideLine();

        formContainer.add(rules.createBoldSpan(translate(realmId, "T10ApiTokenShownOnce", session)));

        TextArea tokenArea = new TextArea();
        tokenArea.setValue(token);
        tokenArea.setWidthFull();
        tokenArea.setReadOnly(true);
        formContainer.add(new TextAreaRow(null, tokenArea, true));

        Button copyButton = new Button(translate(realmId, "T10ApiTokenCopyButton", session));
        copyButton.addClickListener(e -> {
            // navigator.clipboard is unavailable on an insecure origin, so the failure branch has
            // to leave the value selected rather than pretend it copied.
            UI.getCurrent().getPage().executeJs(
                    "const v = $0;"
                            + "if (navigator.clipboard && window.isSecureContext) { navigator.clipboard.writeText(v); return true; }"
                            + "return false;", token)
                    .then(Boolean.class, copied -> new SnackBar(
                            translate(realmId, Boolean.TRUE.equals(copied) ? "T10ApiTokenCopied" : "T10ApiTokenCopyManually", session),
                            Boolean.TRUE.equals(copied) ? SnackBar.Type.SUCCESS : SnackBar.Type.ERROR).show());
        });
        formContainer.add(new ButtonRow(buttonBlue, copyButton, false));

        Button doneButton = new Button(translate(realmId, "T10ApiTokenDoneButton", session));
        doneButton.addClickListener(e -> popup.close());
        formContainer.add(new ButtonRow(buttonGreen, doneButton, false));

        rules.createRuleCenter(formContainer);
        getContent().add(rules);
    }

    private static String translate(String realmId, String key, VaadinSession session) {
        return Prefs.translate(realmId, I18nName.account.getValue(), key, session);
    }
}
