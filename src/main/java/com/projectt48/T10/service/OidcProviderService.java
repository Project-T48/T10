package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.OidcProviderDataBase;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.OidcDiscovery;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Persistent OIDC provider registry (confOidcProvider), replacing AppContext's former
 * in-memory-only Map<String, OidcProviderConfig> — see AppContext#registerOidcProvider/
 * getOidcProvider/getOidcProviders, now backed by this service instead of a ConcurrentHashMap.
 */
public class OidcProviderService {

    private final OidcProviderDataBase oidcProviderRepository;

    public OidcProviderService(DbManager dbManager, DbManager vault) {
        this.oidcProviderRepository = new OidcProviderDataBase(dbManager, vault);
    }

    public void addProvider(String realmId, OidcProviderConfig config) {
        addProvider(realmId, config, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
    }

    public void addProvider(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        oidcProviderRepository.add(realmId, config, secretLevel, secretAlgo);
    }

    public void updateProvider(String realmId, OidcProviderConfig config) {
        updateProvider(realmId, config, GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
    }

    public void updateProvider(String realmId, OidcProviderConfig config, enumLevel secretLevel, enumAlgoSymmetric secretAlgo) {
        oidcProviderRepository.update(realmId, config, secretLevel, secretAlgo);
    }

    /** What discovery said beyond the endpoints, the secret left untouched. */
    public void updateDiscovery(String realmId, String providerId, OidcDiscovery discovery) {
        oidcProviderRepository.updateDiscovery(realmId, providerId, discovery);
    }

    public void removeProvider(String realmId, String providerId) {
        oidcProviderRepository.remove(realmId, providerId);
    }

    public Optional<OidcProviderConfig> getProvider(String realmId, String providerId) {
        return oidcProviderRepository.get(realmId, providerId);
    }

    public List<OidcProviderConfig> getAllForRealm(String realmId) {
        return oidcProviderRepository.getAllForRealm(realmId);
    }

    /** This realm's providers whose client secret the vault lost (OidcProviderDataBase#lostSecrets). */
    public Set<String> lostSecrets(String realmId) {
        return oidcProviderRepository.lostSecrets(realmId);
    }

    /** This realm's providers with the state of each secret, read once. */
    public List<OidcProviderDataBase.Stored> listStored(String realmId) {
        return oidcProviderRepository.listForRealm(realmId);
    }

    /** One provider with the state of its secret, read once. */
    public Optional<OidcProviderDataBase.Stored> findStored(String realmId, String providerId) {
        return oidcProviderRepository.find(realmId, providerId);
    }
}
