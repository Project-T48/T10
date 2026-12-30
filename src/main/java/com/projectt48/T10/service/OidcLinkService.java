package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.OidcLinkDataBase;
import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.T10.records.OidcLink;
import com.projectt48.logFacility.LogAPI;

import java.util.List;
import java.util.Optional;

/**
 * Which account of a realm a provider's identity signs in to (userOidcLink) — the issuer and
 * subject, never the address: an address the provider reports can change hands, the subject does
 * not.
 */
public class OidcLinkService {

    /** What linking an identity to an account came to. */
    public enum Outcome {
        /** Linked now. */
        LINKED,
        /** It already signed in to this account. */
        ALREADY_THIS_ACCOUNT,
        /** It signs in to another account of the realm, which keeps it. */
        OTHER_ACCOUNT
    }

    private final OidcLinkDataBase repository;

    public OidcLinkService(DbManager dbManager) {
        this.repository = new OidcLinkDataBase(dbManager);
    }

    public Optional<OidcLink> find(String realmId, OidcIdentity identity) {
        return repository.find(realmId, identity.issuer(), identity.subject());
    }

    public List<OidcLink> list(String realmId, String idUser) {
        return repository.listForAccount(realmId, idUser);
    }

    /** Links the identity to this account, unless it already signs in to one of the realm. */
    public Outcome link(String realmId, String idUser, OidcIdentity identity) {
        if (repository.insert(realmId, idUser, identity, System.currentTimeMillis())) {
            LogAPI.infoFor("T10", "OidcLinkService", "[T10] OIDC identity of " + identity.issuer() + " (via "
                    + identity.providerId() + ") linked to " + idUser + " on " + realmId + ".");
            return Outcome.LINKED;
        }
        return find(realmId, identity).filter(link -> link.idUser().equals(idUser)).isPresent()
                ? Outcome.ALREADY_THIS_ACCOUNT : Outcome.OTHER_ACCOUNT;
    }

    public void noteUse(String realmId, OidcIdentity identity) {
        repository.touch(realmId, identity.issuer(), identity.subject(), System.currentTimeMillis());
    }

    /** @return whether this account had that link */
    public boolean unlink(String realmId, String idUser, String issuer, String subject) {
        boolean removed = repository.delete(realmId, idUser, issuer, subject);
        if (removed) {
            LogAPI.infoFor("T10", "OidcLinkService", "[T10] OIDC identity of " + issuer + " unlinked from " + idUser
                    + " on " + realmId + ".");
        }
        return removed;
    }

    /** This account's links on one realm — part of erasing its data there. */
    public void forget(String realmId, String idUser) {
        repository.deleteForAccount(realmId, idUser);
    }

    /** Every realm's links of this identity. */
    public void forgetEverywhere(String idUser) {
        repository.deleteForIdentity(idUser);
    }
}
