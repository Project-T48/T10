package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DeviceTokenDataBase;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.internal.RgpdActivity;
import java.util.List;
import java.util.Optional;

/** Thin wrapper over DeviceTokenDataBase (mirrors OidcProviderService's shape). */
public class DeviceTokenService {

    /** Custom header T10 reads the presented token from and writes the new one back to. */
    public static final String HEADER_NAME = "X-T10-Device-Token";

    /** Devices remembered per account and realm; past it, the oldest are forgotten. */
    static final int MAX_DEVICES = 10;

    private final DeviceTokenDataBase repository;
    private final int maxDevices;

    public DeviceTokenService(DbManager dbManager, DbManager vault) {
        this(dbManager, vault, MAX_DEVICES);
    }

    /** With another cap — for a test to reach it in a few issuances. */
    DeviceTokenService(DbManager dbManager, DbManager vault, int maxDevices) {
        this.repository = new DeviceTokenDataBase(dbManager, vault);
        this.maxDevices = maxDevices;
    }

    /** Read-only recognition check — does NOT consume/rotate presentedToken. */
    public boolean isRecognized(String idUser, String idRealm, String presentedToken) {
        return recognize(idUser, idRealm, presentedToken).isPresent();
    }

    /**
     * The same, giving the device recognised — to hand to {@link #rotate} afterwards, so the token is
     * matched once (a key derivation per remembered device), not twice.
     */
    public Optional<Long> recognize(String idUser, String idRealm, String presentedToken) {
        if (idUser == null || idRealm == null || presentedToken == null || presentedToken.isBlank()) {
            return Optional.empty();
        }
        return repository.findMatchingId(idUser, idRealm, presentedToken);
    }

    /**
     * Call only after a successful authentication step (password login without OTP, or OTP
     * verification).
     *
     * @return the new raw token
     */
    public String verifyAndRotate(String idUser, String idRealm, String presentedTokenOrNull) {
        return rotate(idUser, idRealm, recognize(idUser, idRealm, presentedTokenOrNull));
    }

    /**
     * The same, for a device {@link #recognize} found already: forgotten (when there is one), a new
     * token issued.
     *
     * @return the new raw token
     */
    public String rotate(String idUser, String idRealm, Optional<Long> recognized) {
        recognized.ifPresent(id -> repository.delete(idUser, idRealm, id));
        String raw = RandomText.generateSecureRescueKey(Length.idLong);
        repository.insert(idUser, idRealm, raw);
        repository.keepNewest(idUser, idRealm, maxDevices);
        return raw;
    }

    /** For GDPR account/realm deletion — see RgpdService#deleteRealm. */
    public List<RgpdActivity.Device> list(String idUser, String idRealm) {
        return repository.list(idUser, idRealm);
    }

    public void deleteAll(String idUser, String idRealm) {
        repository.deleteAll(idUser, idRealm);
    }
}
