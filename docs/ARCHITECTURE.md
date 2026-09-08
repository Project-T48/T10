# Architecture

Fonctionnement interne de T10 — pour contribuer au code. Pour l'**utiliser**, commencez par
[Intégration](01-INTEGRATION.md) ; pour le **régler**, [Configuration](02-CONFIGURATION.md) ; pour
le **déployer**, [Exploitation](04-EXPLOITATION.md).

Bibliothèque d'authentification/compte multi-realm (Vaadin + Quarkus). Une seule base de
données partagée par tous les realms (pas d'isolation par tenant) — voir [Base de données](#base-de-données).


## Démarrage

```mermaid
sequenceDiagram
    participant Host as Code hôte
    participant AMI as AccountModuleInitializer
    participant ALO as AppLifecycleObserver
    participant AC as AppContext

    Host->>AMI: appPref(config).register()
    AMI->>ALO: initialize() (1er appel)
    ALO->>ALO: DbTargetConfigStore.load()<br/>(override admin > config hôte)
    ALO->>AC: new AppContext(dbManager, keyService)
    AC->>AC: mergeRealmOverride(config)<br/>par realm (XML > statique)
    AMI->>AC: registerRealm(config) (appels suivants)
```

- **`AccountModuleInitializer`** — point d'entrée public. `register()` = chemin production (l'hôte gère son propre serveur). `run()` = tests internes T10 uniquement (`-Dt10.testMode=true`).
- **`AppLifecycleObserver`** — construit `AccountDbManager` + `AppContext` une seule fois (1er `register()`/`run()`), résout la config DB via `DbTargetConfigStore` en priorité.
- **`AppContext`** — singleton applicatif. Détient `dbManager`, tous les `AppConfig` par realm, et tous les Services (`OidcService`, `CaptchaConfigService`, etc.). `AppContext.get()` partout ailleurs.

---

## AccountSecurityFilter

Un seul filtre (`BeforeEnterListener`), exécuté à **chaque navigation Vaadin**, dans cet ordre strict :

```mermaid
flowchart TD
    A[Navigation] --> B{@AccountRealm présent ?}
    B -->|non| X[IllegalArgumentException]
    B -->|oui| C[Résout realm + locale]
    C --> D{Captcha requis et<br/>pas encore passé ?}
    D -->|oui| E[forward → CaptchaChallengeView]
    D -->|non| F{Route PUBLIC ou loginView ?}
    F -->|oui| OK1[Accès autorisé]
    F -->|non| G{Session valide ?}
    G -->|non| H[forward → loginView]
    G -->|oui| I{allRealm = true ?}
    I -->|oui| J[Authentifié sur au moins<br/>un realm + rôle ?]
    I -->|non| K[Authentifié sur CE realm + rôle ?]
    J --> OK2[Accès autorisé]
    K --> OK2
```

- Le captcha est vérifié **avant** le contrôle PUBLIC/PRIVATE — couvre donc login, inscription, admin, tout.
- `@AccountRealm` (annotation) pilote tout : `access` (PUBLIC/PRIVATE), `allRealm` (vue liée à un seul realm ou partagée), `requiredRole`.

---

## Realms & AppConfig

`AppConfig` est **immuable** (record-like, withers). Deux sources se combinent à l'enregistrement :

1. Valeur statique fournie par le code hôte (`new AppConfig(...).withCaptcha(...)`, etc.)
2. Override admin persistant (`RealmConfigOverride`, fichier XML local) — **prioritaire**, fusionné dans `AppContext.mergeRealmOverride()` à chaque `registerAppConfig()`.

Si aucun override n'existe encore pour un realm, il est **créé automatiquement** au premier enregistrement (pré-rempli avec les valeurs statiques) — pas besoin d'une première modif admin pour que le fichier existe.

Champs couverts par l'override : `appName`, `darkTheme`, `allowSelfRegistration`, `loginDisabled`, `defaultRealm`.
`defaultRealm` a un traitement spécial : `AppContext.setDefaultRealm(realmId)` bascule atomiquement le flag (retire l'ancien, pose le nouveau) — jamais deux realms par défaut à la fois (`resolveDefaultRealm()` lève sinon).

---

## Stockage : DB vs fichiers locaux

| Donnée | Stockage | Pourquoi |
|---|---|---|
| Comptes, mots de passe, clés, rôles | DB (tables `conf*`/`user*`) | Données utilisateur, propres à l'environnement |
| `confOidcProvider` (clientId/clientSecret) | DB, `clientSecret` chiffré (coffre) | Liée à un environnement (redirect_uri déclarée chez l'IdP) |
| `confCaptchaConfig` (site/secret key) | DB, `secretKey` chiffré (coffre) | Liée à un environnement (clé enregistrée pour un domaine) |
| `RealmConfigOverride` (appName, thème, etc.) | Fichier XML local (`utilSave`) | Intrinsèque au realm, doit **survivre** un changement de base cible |
| `DbTargetConfigStore` (où se connecter) | Fichier JSON/XML local | Doit exister **avant** toute connexion DB — problème de l'œuf et la poule |
| Journal d'audit admin | Fichier `.log` local, append-only | Doit rester lisible même si l'action loguée a cassé la connexion DB |

Règle de décision : *"si je perds cette donnée en changeant de base, est-ce une vraie perte (config du realm) ou juste un retour à 'non configuré' (identifiants d'un service externe) ?"* — le second cas reste en DB.

Chiffrement des secrets : `GlobalEncryptCipher` — sépare physiquement la clé de chiffrement (coffre `EncryptKeyVaultDataBase`, en DB) du texte chiffré stocké dans la colonne. Toujours supprimer le coffre **avant** la ligne (sinon clé orpheline, irrécupérable).

---

## Les quatre chemins d'authentification

Quatre entrées réparties sur trois classes d'API (`Auth`, `Passkeys`, `Oidc`), un seul type de sortie : `AuthResult`, **interface
scellée**. Ajouter un cas casse la compilation de tous les `switch` — voulu sur un type qui décide
d'accorder une session.

| Entrée | Étapes | Jeton d'appareil |
|---|---|---|
| `login()` | mot de passe → `Success` ou `AwaitingOtp` si 2FA activé | émis et rotationné |
| `verifyOtp()` | code TOTP après `AwaitingOtp` | émis et rotationné |
| `loginWithPasskey()` | WebAuthn, credential découvrable (aucun email saisi) | non concerné |
| `handleOidcCallback()` | Authorization Code + PKCE, retour du fournisseur | non concerné |

**Invariants tenus par les quatre :**

1. Le coupe-circuit est consulté **en premier**, avant toute lecture de secret ou de base.
2. Le blocage utilisateur est consulté après vérification du secret, jamais avant.
3. Le compte admin de bootstrap désactivé est refusé — sur les quatre, pas seulement le mot de
   passe : une identité fédérée portant son adresse ne doit pas être une porte de retour.
4. Un `Success` n'est jamais renvoyé sans que `SecurityContext.login()` ait été appelé.

La **rotation de l'identifiant de session** (protection contre la fixation) n'est pas dans
l'API : elle exige la requête HTTP, que ces méthodes ne reçoivent pas. Elle est appliquée par
les vues (`loginView`, `OidcCallbackView`) via `VaadinService.reinitializeSession()`, sur les
quatre chemins. Une application hôte avec ses propres vues doit le faire elle-même.

---

## Couches de protection

| Classe | Rôle | État |
|---|---|---|
| `KillSwitch` | refus global, `-Dt10.disabled` | constante, lue à l'init de classe |
| `IpRateLimiter` | fenêtre 60 s, 20 / 100 tentatives | RAM, HMAC-SHA256, clé rotationnée 24 h |
| `BruteForceGuard` | backoff `2^(n-1)` s, plafond 5 min, oubli 15 min | RAM, verrous par bande |
| `DeviceTokenService` | reconnaissance d'appareil, en-tête `X-T10-Device-Token` | DB, usage unique |
| `UserBlockService` | blocage admin, par realm ou global | DB |
| `SessionPolicy` | expiration par inactivité, le plus court gagne | appliquée à chaque navigation |

Deux points d'implémentation non évidents :

**`IpRateLimiter`** — l'IP est réduite à un HMAC dès l'entrée dans la classe. La clé ne quitte
jamais la JVM et est remplacée toutes les 24 h ; cette rotation vide aussi les compteurs, ce qui
règle d'un seul geste la contrainte « clé renouvelée » et la borne mémoire, sans logique
d'expiration séparée.

**`SessionPolicy`** — réappliquée à chaque navigation et non une fois à la connexion, parce que
`maxInactiveInterval` n'est pas un attribut de session : `reinitializeSession()` ne le reporte pas,
et une valeur posée à la connexion serait perdue quelques millisecondes plus tard.

---

## Coffre de hachage

Depuis globalEncrypt 3.0, un hachage n'est plus une colonne mais un `idHash` réparti sur **trois
emplacements** :

| Table | Contenu |
|---|---|
| `confUserRealm` | l'`idHash` seul |
| `confHashValueVault` | `idHash` → valeur hachée |
| `confHashParameterVault` | `idHash` → paramètres (JSON via modelUnify) + `verifyCount` |

`PasswordHasher.verify()` réhache l'entrée toutes les **15** vérifications réussies : nouveau sel,
nouvelle dérivation, **même `idHash`** — il est immuable parce que référencé ailleurs — et
`verifyCount` repart à zéro (sinon le compteur croîtrait sans borne).

Un email inconnu déclenche quand même un hachage factice, pour que la durée de réponse ne
distingue pas « compte inexistant » de « mot de passe faux ».

---

## Captcha

**Fichiers clés** (package `com.projectt48.T10.captcha`) :
- `CaptchaProvider` (enum NONE/TURNSTILE/ALTCHA), `CaptchaVerifier` (interface scellée)
- `TurnstileVerifier` — relaie vers l'API `siteverify` de Cloudflare
- `AltchaVerifier` — émet ET vérifie lui-même (preuve de travail + HMAC), aucun service externe
- `CaptchaWidget` — composant Vaadin, rend le bon widget JS selon le provider
- `CaptchaChallengeView` — vue bloquante où le visiteur résout le captcha
- `CaptchaConnectivityTester` — vérifie qu'une clé secrète Turnstile est reconnue par Cloudflare, sans solve réel (voir `view/part/CaptchaConfig.java`)

```mermaid
sequenceDiagram
    participant U as Visiteur
    participant F as AccountSecurityFilter
    participant CV as CaptchaChallengeView
    participant P as Cloudflare / Altcha (self)

    U->>F: Navigue vers une route
    F->>F: resolveCaptchaConfig(realm, allRealm)
    alt captcha requis et pas encore passé
        F->>CV: forward + sauvegarde (target, config realm)
        CV->>U: Affiche le widget
        U->>P: Résout le challenge
        P-->>U: Token
        U->>CV: Soumet le token
        CV->>P: Vérifie (verify())
        CV->>F: Marque "passé" pour ce (session, realm)<br/>puis renvoie vers la route initiale
    end
```

- Une fois passé, valable pour **toute la session**, tant que le realm ne change pas (`TargetUrlCache.isCaptchaPassed`).
- `AppContext.resolveCaptchaConfig(realmConfig, allRealm)` — si `allRealm=false`, config du realm telle quelle. Si `allRealm=true` (vue admin partagée), cascade : realm par défaut → premier realm TURNSTILE trouvé → premier ALTCHA → sinon NONE.
- **Toujours** passer par `resolveCaptchaConfig()`, jamais lire `AppConfig.getCaptchaProvider()` directement — sinon un override admin devient invisible (bug déjà rencontré sur `AltchaChallengeServlet`).

---

## OIDC

**Fichiers clés** :
- `Service/OidcService` — découverte (`.well-known/openid-configuration`), échange de code (PKCE), vérification du ID token (RS256/JWKS)
- `records/OidcProviderConfig` — config résolue d'un provider
- `db/OidcProviderDataBase` + `Service/OidcProviderService` — persistance (`confOidcProvider`)
- `view/part/OidcConnector` — formulaire admin (test → connect)
- `view/OidcCallbackView` — route générique `/oidc-callback`
- `Service/OidcConnectivityTester` — vérifie clientId/clientSecret contre le `token_endpoint`, sans solve réel

### Configuration admin

```mermaid
sequenceDiagram
    participant A as Admin
    participant OC as OidcConnector
    participant OS as OidcService
    participant IdP as Fournisseur externe

    A->>OC: Saisit issuer/clientId/clientSecret
    A->>OC: Clic "Test"
    OC->>OS: discoverProvider() → endpoints résolus
    OC->>IdP: POST token_endpoint (code bidon)
    IdP-->>OC: invalid_client (creds faux) ou autre (creds OK)
    OC->>A: Active "Connect" si OK
    A->>OC: Clic "Connect"
    OC->>AppContext: registerOidcProviderByDiscovery()
    Note over AppContext: persiste (confOidcProvider),<br/>clientSecret chiffré
```

### Connexion utilisateur

```mermaid
sequenceDiagram
    participant U as Utilisateur
    participant W as WidgetOidc
    participant T10 as Auth / Oidc
    participant IdP as Fournisseur externe
    participant CB as OidcCallbackView

    U->>W: Clic "Se connecter avec X"
    W->>T10: buildOidcAuthorizationUrl()
    T10->>T10: génère state/nonce/PKCE, stocke en session
    T10-->>U: URL d'autorisation
    U->>IdP: Redirection (login chez l'IdP)
    IdP-->>CB: Redirection + code + state
    CB->>T10: handleOidcCallback()
    T10->>T10: vérifie state (anti-CSRF)
    T10->>IdP: échange code → tokens (PKCE)
    T10->>T10: verifyIdToken() : signature RS256,<br/>issuer, audience, nonce, expiry
    T10->>T10: email_verified=true requis (sinon rejet)
    T10->>T10: compte existant (email) réutilisé,<br/>sinon créé (mot de passe opaque)
    T10-->>U: Session authentifiée
```

Points de sécurité à retenir :
- `email_verified` doit être explicitement `true` — sinon rejet (anti-prise de compte).
- Compte créé automatiquement seulement si `allowSelfRegistration` est actif sur le realm.
- Compte fédéré = mot de passe aléatoire inutilisable ; seule la voie OIDC authentifie.

---

## Base de données

`DatabaseType` : `H2_LOCAL` (fichier local chiffré AES), `H2_REMOTE` (TCP), `POSTGRESQL_REMOTE`.

- **`AccountDbConfig`** — record de config (type, host, port, user, password, pool, `h2Path`).
- **`DbTargetConfigStore`** — override admin, fichier local (XML), lu **avant** toute connexion DB (voir [Stockage](#stockage--db-vs-fichiers-locaux)). Changement effectif **au redémarrage suivant**, jamais à chaud (`AppContext.dbManager` est `final`).
- **`DbConnectivityTester`** — teste host/port/credentials avant sauvegarde (H2 local : vérifie juste que le dossier est inscriptible).
- **`view/part/DbConfig`** — formulaire admin, "Save" désactivé tant que "Test" n'a pas réussi pour les valeurs actuelles.

---

## Panel admin

`AdminCenter` (route `/adminCenter`, ADMIN uniquement) — hub dont les onglets sont générés en
itérant `AdminPageDisplay`. Neuf écrans : `AdminDashboard`, `RealmConfig`, `DbConfig`,
`CaptchaConfig`, `OidcConnector`, `UserManagement`, `AuditLogViewer`, `SecurityMonitor`,
`DbTransfer`, `Documentation`. Détail fonctionnel : [Panel admin](05-PANEL-ADMIN.md).

Chaque `case` de `buildPageContent()` appelle `listRealm(rule)` si l'écran porte sur un realm, et
ne l'appelle pas si l'écran est global (`dbConf`, `dbTransfer`).

**Pattern commun** (respecté par tous les formulaires) :
- Toute action qui persiste un secret externe (DB, Captcha Turnstile, OIDC) est gardée par un bouton **Test** — Save reste désactivé tant que le test n'a pas réussi pour les valeurs actuelles.
- Toute action **irréversible en un clic** (realm par défaut, suppression d'un provider OIDC) passe par un `ConfirmDialog`.
- Chaque action réussie est journalisée via **`AdminAuditLogger.log(idUser, realmId, action, détails)`** — fichier local append-only (`AdminAuditLogger.readAll()` pour relire).

---

## i18n

`Prefs.translate(realmId, fileName, key, session)` — 4 fichiers `account_{fr,en,de,it}.properties` (nommage par langue, voir [Langue et thème](06-LANGUE-ET-THEME.md)), mêmes clés partout, toutes préfixées `T10`. Ne jamais coder une chaîne visible en dur dans une vue — toujours une clé + entrée dans les 5 fichiers.

---

## Journalisation

`LogAPI` (bibliothèque **logFacility**) — file d'attente asynchrone, lignes typées en JSON,
rotation et purge des fichiers. Tout passe par `LogAPI.info/warn/error(canal, message)`, où le
canal est le nom de la classe émettrice. `LogAPI.setIdApp("T10")` est posé une fois, au démarrage.

Le **journal d'audit admin** est un dispositif séparé (`AdminAuditLogger` + `utilSave.appendLine`),
volontairement hors base et hors logFacility : il doit rester lisible même si l'action journalisée
a cassé la connexion à la base, ce qu'un stockage en base ne pourrait pas garantir.

---

## Écrire du code dans T10 — points à respecter

- **Toute vue porte `@AccountRealm`.** Sans annotation, `AccountSecurityFilter` lève. Une vue
  oubliée serait une vue non protégée.
- **Aucune chaîne visible en dur** : une clé + une entrée dans les **cinq** fichiers
  `account*.properties`. `TranslationConsistencyTest` refuse la dérive et les clés orphelines.
- **Toute nouvelle fonction de `UserDataBase` passe par une classe `Service`** — les vues et
  les classes d'API ne parlent jamais directement à la couche DB.
- **Toujours `AppContext.resolveCaptchaConfig()`**, jamais `AppConfig.getCaptchaProvider()`
  directement : sinon un override admin devient invisible.
- **Supprimer le coffre de clés avant la ligne** qu'il chiffre, jamais l'inverse.
- **Ajouter un champ à `AppConfig`** veut dire le propager dans les ~13 appels au constructeur
  privé. `AppConfigTest.everyWitherPreservesEveryOtherField()` est le garde-fou : il applique
  chaque wither et vérifie que rien d'autre n'a bougé.
- **Les entrées non fiables ne doivent jamais laisser échapper d'exception non attrapée** —
  JSON de navigateur, réponse d'IdP, fichier importé. Deux bugs réels de cette nature ont été
  trouvés par les tests.

## Tests

280 tests, base H2 réelle et migrations Flyway réelles — pas de mock qui donnerait raison au code.
`DatabaseTestBase` refuse de démarrer sans `T10_DATA_DIR` : sans ce garde-fou, la suite écrirait
dans une installation de production. Surefire le positionne sur `target/t10-test-data`.

Un test est ignoré par défaut : `KillSwitchTest.engagedRefusesEverything`, qui exige
`-Dt10.disabled` et désactiverait l'authentification pour toutes les autres classes. Il se lance
explicitement :

```
mvn -o test -Dtest=KillSwitchTest "-DargLine=-Dt10.disabled=verification"
```
