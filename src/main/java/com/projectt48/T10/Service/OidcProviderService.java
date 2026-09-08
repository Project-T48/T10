package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.OidcProviderDataBase;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;

import java.util.List;
import java.util.Optional;

/**
 * Persistent OIDC provider registry (confOidcProvider), replacing AppContext's former
 * in-memory-only Map<String, OidcProviderConfig> — see AppContext#registerOidcProvider/
 * getOidcProvider/getOidcProviders, now backed by this service instead of a ConcurrentHashMap.
 * clientSecret is encrypted at rest via GlobalEncryptCipher (see OidcProviderDataBase).
 */
public class OidcProviderService {

    private final OidcProviderDataBase oidcProviderRepository;

    public OidcProviderService(AccountDbManager dbManager) {
        this.oidcProviderRepository = new OidcProviderDataBase(dbManager);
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

    public void removeProvider(String realmId, String providerId) {
        oidcProviderRepository.remove(realmId, providerId);
    }

    public Optional<OidcProviderConfig> getProvider(String realmId, String providerId) {
        return oidcProviderRepository.get(realmId, providerId);
    }

    public List<OidcProviderConfig> getAllForRealm(String realmId) {
        return oidcProviderRepository.getAllForRealm(realmId);
    }
}
