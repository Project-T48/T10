package com.projectt48.T10.view.part;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Orders;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.view.popupContent.DisplaySecureKey;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.vaadinUi.components.form.row.ButtonRow;
import com.projectt48.vaadinUi.components.popup.Popup;
import com.projectt48.vaadinUi.components.rules.Rules;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.server.VaadinSession;

import java.util.List;

import static com.projectt48.vaadinUi.components.form.ButtonClass.buttonGrey;

/**
 * What the orders placed before this connection bring, on the first page it shows: the keys
 * displayed, the export and the erasure offered.
 */
public final class ReadyOrdersPopup {

    private ReadyOrdersPopup() {
    }

    /**
     * Called after every navigation (AccountSecurityInitializer); opens at most once per
     * connection.
     */
    public static void offer(UI ui) {
        VaadinSession session = ui.getSession();
        if (session == null) {
            return;
        }
        // Every realm this session is logged into, not the one of the page shown: a login on Beta
        // may land on a host page of Alpha, and Beta's keys must not wait for a T10 screen.
        for (String realmId : Auth.getAuthenticatedRealms(session)) {
            offer(realmId, session);
        }
    }

    private static void offer(String realmId, VaadinSession session) {
        if (!Orders.takeOffer(realmId, session)) {
            return;
        }

        Popup popup = new Popup(false, RandomText.generate(Length.idShort));
        Rules content = new Rules();
        boolean shown = false;
        boolean offeredAgain = false;

        if (Orders.hasKeysWaiting(realmId, session)) {
            try {
                List<String> keys = Orders.collectKeys(realmId, session);
                if (!keys.isEmpty()) {
                    content.add(content.createRuleLabelLeft(OrderActions.translate(realmId, "T10KeyOrderDone")));
                    content.add(new DisplaySecureKey(realmId, keys, null));
                    shown = true;
                }
            } catch (RuntimeException failure) {
                // The order stays: Mon compte offers it again, and so does the next connection.
                LogAPI.warn("ReadyOrdersPopup", "[T10] Remise des clés à la connexion échouée sur " + realmId
                        + " : " + failure.getMessage());
            }
        }
        if (Orders.isReady(realmId, PendingOrderType.exportData, session)) {
            content.add(content.createTitle(OrderActions.translate(realmId, "T10OrderExportData")));
            content.add(OrderActions.export(realmId, () -> { }));
            shown = true;
            offeredAgain = true;
        }
        for (PendingOrderType erasure : List.of(PendingOrderType.eraseAccount, PendingOrderType.eraseIdentity)) {
            if (Orders.isReady(realmId, erasure, session)) {
                content.add(content.createTitle(OrderActions.translate(realmId,
                        erasure == PendingOrderType.eraseAccount ? "T10OrderEraseAccount" : "T10OrderEraseIdentity")));
                content.add(OrderActions.confirmErasure(realmId, erasure));
                shown = true;
                offeredAgain = true;
            }
        }
        if (!shown) {
            return;
        }
        if (offeredAgain) {
            content.add(content.createRuleLabelLeft(OrderActions.translate(realmId, "T10OrderReadyLater")));
        }
        popup.add(content);
        popup.addFooter(new ButtonRow(buttonGrey, new Button(OrderActions.translate(realmId, "T10OrderReadyClose"),
                e -> popup.close())));
        popup.open();
    }
}
