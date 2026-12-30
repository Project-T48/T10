package com.projectt48.T10.mail;

import com.projectt48.T10.api.Permissions;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.MailAddress;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.logFacility.LogAPI;

/** Whether an account's address is confirmed on a realm, and whether the realm holds it until it is. */
public final class AddressRule {

    private AddressRule() {
        // utility class
    }

    public static boolean isConfirmed(String realmId, String idUser) {
        return AppContext.get().getUserService().accountBlob(realmId, idUser)
                .hasConfirmed(AppContext.get().getUserService().email(idUser));
    }

    /**
     * Whether a login of this account is held until its address is confirmed. Never while the realm's
     * server is known to be down, nor for an address T10 made up, nor for who may change the mail
     * settings: a rule that cannot be met must not close the screen that lifts it.
     */
    public static boolean holds(String realmId, String idUser) {
        MailService mail = AppContext.get().getMailService();
        if (!mail.isAddressRequired(realmId) || isConfirmed(realmId, idUser)
                || !MailAddress.isReachable(AppContext.get().getUserService().email(idUser))) {
            return false;
        }
        if (mail.isDown(realmId)) {
            LogAPI.warnFor("T10", "AddressRule", "[T10] The account " + idUser + " enters " + realmId + " without its address "
                    + "confirmed: the mail server is down.");
            return false;
        }
        if (Permissions.has(realmId, idUser, T10Permissions.INSTALLATION_REALMS)) {
            LogAPI.infoFor("T10", "AddressRule", "[T10] The account " + idUser + " enters " + realmId + " without its address "
                    + "confirmed: it may change the mail settings.");
            return false;
        }
        return true;
    }
}
