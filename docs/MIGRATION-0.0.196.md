# Passer à la 0.0.196

Dernières retouches de l'API avant la version 1, après une seconde revue. **Aucune donnée ne change** : ni
base, ni fichier, ni migration. Les noms se voient à la compilation ; les deux changements de comportement
sont en tête.

## À vérifier dans votre application

- **Un realm inconnu lève `UnknownRealmException`** (une `IllegalArgumentException`). Avant, T10 répondait
  avec les réglages du realm par défaut. `null` désigne toujours le realm par défaut.
- **Les refus d'un servlet protégé ont la forme de ceux de T10-rest** (`application/problem+json`).

  | Avant | Maintenant |
  |---|---|
  | `{"error":"account_blocked","message":"…","status":403}` | `{"type":"urn:t10:problem:account-blocked","title":"…","status":403,"code":"ACCOUNT_BLOCKED"}` |

  Un client qui lit `error` lit maintenant `code`. Un jeton refusé répond `INVALID_TOKEN`, `SESSION_EXPIRED` ou
  `CONNECTION_CLOSED`, et non plus `invalid_credentials`. Votre `errorBody(denial)` reste employé tel quel ;
  `ServletDenial.getError()`, `getMessage()` et `defaultBody()` n'existent plus.

## Renommé

Sans preuve demandée, le nom finit toujours par `WithoutProof`.

| Avant | Maintenant |
|---|---|
| `Accounts.updatePassword(…)` | `Accounts.updatePasswordWithoutProof(…)` |
| `Otp.updateTwoFactorSecret(…)` | `Otp.updateTwoFactorSecretWithoutProof(…)` |
| `RescueKeys.regenerateRescueKeys(…)` | `RescueKeys.regenerateRescueKeysWithoutProof(…)` |
| `Passkeys.finishPasskeyRegistration(…)` | `Passkeys.finishPasskeyRegistrationWithoutProof(…)` |
| `DbConfig.update(…)` | `DbConfig.remote(…)` |

## Paramètres

Le realm de la session vient en premier.

| Avant | Maintenant |
|---|---|
| `Accounts.createAccountOnRealm(cible, nom, motDePasse, secret, realm, clé, session)` | `Accounts.joinRealm(realm, cible, nom, motDePasse, secret, clé, session)` |
| `Accounts.createAccountForConsumedRequest(demande, nom, motDePasse, realm, session)` | `Accounts.createAccountForConsumedRequest(realm, demande, nom, motDePasse, session)` |
| `Admin.blockAccount(realm, idUser, par, millisecondes, session)` | `Admin.blockAccount(realm, idUser, BlockDuration, session)` : l'auteur est celui de la session |
| `Admin.blockAccountWithoutProof(realm, idUser, par, millisecondes)` | `Admin.blockAccountWithoutProof(realm, idUser, par, Duration)` : `null` pour un blocage sans fin |

## Retiré

- `records.ConsumedRequest` devient `api.ConsumedRequest` : ce qui s'affiche, sans la référence du mot de passe
  ni le second facteur. `records.StoredAccountRequest` n'est plus visible.
- Les constructeurs raccourcis de `DbConfig` (→ `DbConfig.h2Local()`, `DbConfig.remote(…)`),
  `RealmConfigOverride`, `PasswordPolicyOverride` et `OidcProviderConfig` (→ celui à 11 paramètres, puis
  `withPrompt`, `withClaimNames`…).

## Aussi

- Un appel qui porte `Authorization: Basic` depuis une page d'un autre site est refusé (`CROSS_SITE`) ; un jeton
  `Bearer` passe comme avant.
- Un fournisseur OIDC dont l'adresse `userinfo_endpoint` est en http est refusé.
- `@AccountRealm` sur une classe qui n'est ni un servlet ni une vue est signalé au démarrage : il n'y protège
  rien.
- Un envoi de fichier en plusieurs parties qui n'annonce pas sa taille est refusé (411). Les navigateurs
  l'annoncent toujours.
