package com.projectt48.T10.api;

import com.projectt48.T10.service.RgpdService;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.internal.RgpdRealmData;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.enums.XmlKeyStyle;
import com.projectt48.globalModel.models.ParameterExport;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Export and erasure of a person's data, each paid for by a reconnection: ask with {@link Orders},
 * then call these from the next session.
 */
public final class Rgpd {

    private Rgpd() {
    }

    /** T10's half of the export, empty when no export order is ready or the application refused. */
    public static Optional<String> export(ExportFormat format, String realmId, Set<RgpdCategory> categories,
                                          HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Data export");
        if (!Orders.isReady(realmId, PendingOrderType.exportData, session)
                || !ApiSupport.hostAgrees(realmId, idUser, PendingOrderType.exportData)) {
            return Optional.empty();
        }
        List<RgpdRealmData> entries = RgpdService.getUserInfo(idUser,
                realmsCovered(realmId, idUser, session), categories);
        String content = GlobalModel.exportList(ParameterExport.builder(entries)
                .format(format)
                .includeXmlDeclaration(true)
                .xmlKeyStyle(XmlKeyStyle.ELEMENT_NAME)
                .build());
        done(realmId, idUser, PendingOrderType.exportData, session);
        return Optional.of(content);
    }

    /** Erases this realm's account. */
    public static boolean eraseAccount(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Account deletion");
        if (!Orders.isReady(realmId, PendingOrderType.eraseAccount, session)
                || !ApiSupport.hostAgrees(realmId, idUser, PendingOrderType.eraseAccount)) {
            return false;
        }
        ApiSupport.forgetOrderReady(session, realmId, PendingOrderType.eraseAccount);
        Auth.logout(realmId, session);
        // Takes the order row with it.
        RgpdService.deleteRealm(realmId, idUser);
        return true;
    }

    /**
     * Erases every account this session holds for the identity, and the identity if none is left.
     */
    public static boolean eraseIdentity(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Identity deletion");
        if (!Orders.isReady(realmId, PendingOrderType.eraseIdentity, session)) {
            return false;
        }
        // Decided before logging out: the logouts would change the answer.
        Set<String> realms = realmsCovered(realmId, idUser, session);
        for (String realm : realms) {
            if (!ApiSupport.hostAgrees(realm, idUser, PendingOrderType.eraseAccount)) {
                return false;
            }
        }
        ApiSupport.forgetOrderReady(session, realmId, PendingOrderType.eraseIdentity);
        for (String realm : realms) {
            Auth.logout(realm, session);
        }
        RgpdService.deleteRealmsAndUser(idUser, realms);
        return true;
    }

    /** The realm asked from, plus every realm this session holds as the same identity. */
    static Set<String> realmsCovered(String realmId, String idUser, HttpSession session) {
        Set<String> realms = new LinkedHashSet<>();
        realms.add(realmId);
        if (session != null) {
            for (String authenticated : Auth.getAuthenticatedRealms(session)) {
                if (idUser.equals(ApiSupport.securityContext(authenticated, session).getUserId())) {
                    realms.add(authenticated);
                }
            }
        }
        return realms;
    }

    private static void done(String realmId, String idUser, PendingOrderType type, HttpSession session) {
        com.projectt48.T10.context.AppContext.get().getPendingOrderService().consume(realmId, idUser, type);
        ApiSupport.forgetOrderReady(session, realmId, type);
    }
}
