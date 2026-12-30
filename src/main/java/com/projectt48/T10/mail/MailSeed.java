package com.projectt48.T10.mail;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.interfaces.MailSupport;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.MailServerSettings;
import com.projectt48.logFacility.LogAPI;

import java.util.List;

/**
 * The mail server a realm's class gives (MailSupport#mailServer): recorded once per realm, then the
 * DevCenter alone decides — a server removed there does not come back at the next start.
 */
public final class MailSeed {

    private static final String SETTING = "mailSeed";

    /** Kept once done: what the class gives is not read any more. */
    private record Done(long at) {
    }

    private MailSeed() {
        // utility class
    }

    /** Records what the registered realms give and was never recorded. Never stops a start. */
    public static void settle() {
        if (!AppContext.isInitialized()) {
            return;
        }
        for (AppConfig config : List.copyOf(AppContext.get().getAllConfigs().values())) {
            if (config.isTechnicalRealm()) {
                continue;
            }
            String realmId = config.getRealmId();
            try {
                settle(realmId);
            } catch (RuntimeException failure) {
                // Tried again at the next start: nothing says it was done.
                LogAPI.warnFor("T10", "MailSeed", "[T10] The mail server given by the class of the realm " + realmId
                        + " was not recorded: " + failure.getMessage());
            }
        }
    }

    private static void settle(String realmId) {
        MailSupport support = MailComposer.supportOf(realmId).orElse(null);
        MailServerSettings given = support == null ? null : support.mailServer();
        if (given == null) {
            return;
        }
        RealmSettingDataBase settings = new RealmSettingDataBase(AppContext.get().getDatabases().configuration());
        if (settings.load(realmId, SETTING, Done.class).isPresent()) {
            return;
        }
        MailServerDataBase store = AppContext.get().getMailService().store();
        // Set on the screen before the class gave one: the screen's stays.
        if (store.carriedBy(realmId).isEmpty()) {
            String serverId = MailActions.seed(realmId, given);
            store.carry(realmId, serverId);
            store.requireAddress(realmId, support.confirmedAddressRequired());
            ConfigHistory.record(realmId, ConfigChanges.of().field("mail", "", given.host() + ":" + given.port())
                    .field("mail.addressRequired", false, support.confirmedAddressRequired()));
            LogAPI.infoFor("T10", "MailSeed", "[T10] Realm " + realmId + ": mail sent through " + given.host() + ":" + given.port()
                    + ", as its class gives it; from now on, the DevCenter decides."
                    + (MailLibrary.isPresent() ? "" : " The mail library is missing: add " + MailLibrary.COORDINATES
                    + " to the application, nothing is sent until then."));
        }
        settings.save(realmId, SETTING, new Done(System.currentTimeMillis()));
    }
}
