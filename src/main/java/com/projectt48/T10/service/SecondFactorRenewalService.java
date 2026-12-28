package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.RealmSettingDataBase;
import com.projectt48.T10.db.UserDataBase;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.functions.TotpSecret;
import com.projectt48.T10.records.AccountBlob;
import com.projectt48.T10.records.SecondFactorEmergency;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Second factors that have to be set up again: at the login that has just used one, before anything
 * else opens (api.Arrival). The old one goes on protecting the account until the new one replaces it —
 * nothing here ever takes a second factor away.
 */
public class SecondFactorRenewalService {

    /** What the login page of a connection cut by a demand for a new second factor says. */
    public static final String CLOSED_BY_DEMAND = "T10ConnectionClosedSecondFactorDemanded";

    private static final String EMERGENCY = "secondFactorEmergency";

    private final RealmSettingDataBase settings;
    private final UserDataBase users;
    private final Map<String, Optional<SecondFactorEmergency>> emergencies = new ConcurrentHashMap<>();

    public SecondFactorRenewalService(DbManager configuration, DbManager accounts, DbManager vault) {
        this.settings = new RealmSettingDataBase(configuration);
        this.users = new UserDataBase(accounts, vault);
    }

    /**
     * Whether the second factor just used has to be replaced: too short to protect anything, or set
     * up before a renewal was demanded — of this account, or of the realm.
     */
    public boolean isDue(String realmId, String idUser, String secret) {
        if (TotpSecret.parse(secret).isWeak()) {
            return true;
        }
        AccountBlob blob = users.findAccountBlob(realmId, idUser);
        return blob.secondFactorSetAt() < Math.max(blob.secondFactorDemandedAt(), emergencyAt(realmId));
    }

    /**
     * Demands a new second factor of this account, and closes what it holds open on this realm, so
     * that the login asking for it comes.
     *
     * @return false when it has none on this realm: there is nothing to replace
     */
    public boolean demand(String realmId, String idUser) {
        if (idUser == null || !users.isUseOtp(realmId, idUser)) {
            return false;
        }
        users.updateAccountBlob(realmId, idUser, blob -> blob.withSecondFactorDemandedAt(System.currentTimeMillis()));
        cut(realmId, idUser);
        return true;
    }

    /**
     * The same of every account of this realm that has one.
     *
     * @return how many
     */
    public int demandOfRealm(String realmId) {
        SecondFactorEmergency emergency = new SecondFactorEmergency(System.currentTimeMillis());
        settings.save(realmId, EMERGENCY, emergency);
        emergencies.put(realmId, Optional.of(emergency));
        int reached = 0;
        for (String idUser : users.findIdUsersOfRealm(realmId)) {
            if (users.isUseOtp(realmId, idUser)) {
                cut(realmId, idUser);
                reached++;
            }
        }
        return reached;
    }

    /** What this realm asks of a second factor set up now. */
    public TotpSecret generate(String realmId) {
        OtpAlgorithm algorithm = AppContext.get().getConfig(realmId).getOtpAlgorithm();
        return TotpSecret.generate(algorithm);
    }

    private long emergencyAt(String realmId) {
        return emergencies.computeIfAbsent(realmId, id -> settings.load(id, EMERGENCY, SecondFactorEmergency.class))
                .map(SecondFactorEmergency::demandedAt)
                .orElse(0L);
    }

    private static void cut(String realmId, String idUser) {
        AppContext.get().getConnectionCutService().cutAll(idUser, realmId, null, CLOSED_BY_DEMAND);
    }

    /** Forgets what was read: the configuration database was replaced (PendingRestore). */
    public void forgetCache() {
        emergencies.clear();
    }
}
