# Passer à la 0.0.193

La version 1 fige l'API publique. La 0.0.193 en corrige les noms une dernière fois. **Aucune donnée ne
change** : ni base, ni fichier, ni migration. Tout se voit à la compilation.

## Méthodes renommées

Le nom simple est celui qui demande une preuve (les quatre derniers noms suivent en
[0.0.196](MIGRATION-0.0.196.md)).

| Avant | Maintenant |
|---|---|
| `Tokens.issue(realm, idUser, label, permissions, durée)` | `Tokens.issueWithoutProof(…)` |
| `Tokens.revoke(realm, idUser, publicId)` | `Tokens.revokeWithoutProof(…)` |
| `Tokens.revokeAll(realm, idUser)` | `Tokens.revokeAllWithoutProof(…)` |
| `Passkeys.revokePasskey(realm, idUser, credentialId)` | `Passkeys.revokePasskeyWithoutProof(…)` |
| `Accounts.updateUsername(realm, idUser, nom)` | `Accounts.updateUsernameWithoutProof(…)` |
| `Admin.blockAccount(realm, idUser, par, durée)` | `Admin.blockAccountWithoutProof(…)` |
| `Admin.unblockAccount(realm, idUser)` | `Admin.unblockAccountWithoutProof(…)` |
| `Accounts.commitRegistration(realm, idRequest, email)` | `Accounts.commitRegistrationWithoutProof(realm, email, idRequest)` |

Les versions qui prennent une clé de secours ou une session gardent leur nom.

## Ordre des paramètres

Toujours `(realmId, email, idRequest)`.

| Avant | Maintenant |
|---|---|
| `Accounts.commitRegistration(realm, idRequest, email, session)` | `Accounts.commitRegistration(realm, email, idRequest, session)` |
| `Accounts.discardRegistration(idRequest, email)` | `Accounts.discardRegistration(realm, email, idRequest)` |
| `Accounts.rejectAccountRequest(idRequest, email)` | `Accounts.rejectAccountRequest(realm, email, idRequest)` |
| `Accounts.getAccountRequest(email, idRequest)` | `Accounts.getAccountRequest(realm, email, idRequest)` |

> **Attention au premier** : l'ancien ordre compile encore. T10 le refuse à l'exécution (« The address
> comes before the request's id »), il ne se trompe pas en silence.

Une demande déposée sur un autre realm que celui nommé n'est plus trouvée.

## Fournisseurs OIDC

Les cinq variantes de 7 à 10 paramètres deviennent un seul objet.

```java
// Avant
Oidc.registerOidcProviderByDiscovery(realm, "google", "Google", issuer, id, secret, scopes, false);

// Maintenant
Oidc.registerOidcProvider(realm, OidcProviderRequest.of("google", issuer, id, secret)
        .withDisplayName("Google")
        .withScopes(scopes)
        .withRequireEmailVerified(false));   // exigé par défaut
```

`Oidc.discoverOidcProvider` et `Oidc.tryProvider` prennent le même objet.

## Secrets

`Realms.getRealmConfig`, `Realms.getCurrentRealmConfig`, `Captcha.resolveConfig`, `Captcha.storedConfig`,
`Oidc.getOidcProvider`, `Oidc.listOidcProviders` et `Oidc.listUsableOidcProviders` rendent la même chose
qu'avant, **sans la clé secrète** (`null`). `Captcha.keptSecret` devient `Captcha.hasSecret`, qui répond oui
ou non ; `Oidc.hasClientSecret` fait de même.

## Retiré

| Avant | Maintenant |
|---|---|
| `Permissions.catalog(realm).roles()` | `Permissions.roles(realm)` |
| `Permissions.catalog(realm).permissions()` | `Permissions.permissions(realm)` |
| `RealmRegister.getInstance`, `getPending`, `getRealmConfigs`, `getDbTargets`, `getApplicationName`, `getKeyServerSeed`, `getKeyServerHealth`, `getLostSecretRepairSeed` | plus publics : l'intérieur de T10. Pour lire un realm, `Realms` |
| `T10DbTargets.get(…)` | `accounts()`, `vault()`, `configuration()` |

Ne sont plus visibles d'une application (paquet `internal`) : `Length`, `SecretState`, `T10Step`, `DocPage`,
`AdminPageDisplay`, `DbTargetCheck`, `ConnectionChannel`, `PendingOrder`, `RealmIconFile`,
`SessionTokenAccess`, `UserCredentials`, `VaultProtectionState`, `MailServerView`, `ApiTokenExport`,
`RgpdRealmData`, `RgpdActivity`, `RgpdPasskey`, `RgpdAccountRequest`.

## Pas changé

Les constantes en minuscules (`PendingOrderType.resetKey`, `StatusAccountInVerify.noVerified`…) gardent
leur nom : il est écrit en base.
