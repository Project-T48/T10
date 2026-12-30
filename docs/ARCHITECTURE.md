# Architecture

Fonctionnement interne de T10 — pour contribuer au code. Pour l'**utiliser**, commencez par
[Intégration](01-INTEGRATION.md) ; pour le **régler**, [Configuration](02-CONFIGURATION.md) ; pour
le **déployer**, [Exploitation](04-EXPLOITATION.md).

Bibliothèque d'authentification/compte multi-realm, en trois projets de même version : **T10**, le
cœur (sans Vaadin), **T10-vaadin**, ses pages Vaadin, et **T10-rest**, ses appels hors navigateur — voir [Cœur et front-end](#cœur-et-front-end). Trois bases —
comptes, coffre, configuration — partagées par tous les realms (pas d'isolation par tenant), chacune
à sa place, avec son compte et son mot de passe — voir [Bases de données](#bases-de-données).


## Cœur et front-end

Le cœur (`com.projectt48.T10`) ne dépend d'aucun front-end. Ce qu'il doit demander aux pages passe par
deux points d'extension (`com.projectt48.T10.spi`), trouvés par ServiceLoader (`Extensions`) :

| Point d'extension | Fourni par T10-vaadin | Sans lui |
|---|---|---|
| `FrontEnd` | `VaadinFrontEnd` : le trafic du servlet Vaadin (contrôle onglet par onglet), le realm de chaque onglet, les routes et la page d'arrivée | le filtre ne voit que des servlets ; une destination enregistrée est suivie telle quelle ; arrivée : la racine |
| `CaptchaComponent` | `VaadinCaptcha` : la règle de chaque realm (déclaration du code, sinon ce que l'écran a enregistré) | **aucun captcha ne s'applique** ; le démarrage le dit pour chaque realm qui en déclare un |

T10-vaadin (`com.projectt48.T10.vaadin`) tient le reste : les vues et leurs parties, la garde de
navigation (`AccountSecurityFilter`, `AccountSecurityInitializer`, `OpenTabs`, `TabRealm`, les
rechargements d'onglets), le menu (`VaadinMenu`), le captcha, et le pont `VaadinSessionBridge` — l'API
du cœur ne prend que des `HttpSession`. Le cœur lui ouvre ses paquets internes par des `exports … to
com.projectt48.T10.vaadin` : aucun paquet n'est partagé entre les deux modules.

### REST (T10-rest)

Un troisième point d'extension, `RestFront`, fourni par `RestGateway` : le filtre lui remet les
appels de `RestServlet` (`/t10/rest/v1/*`) **avant** de lire la session du conteneur, et lui
demande la forme de ses propres refus (démarrage, panne de base) — `problem+json`.

- **La session REST est une `HttpSession`** (`RestSession`, en mémoire, tenue par `RestSessions`),
  désignée par un jeton Bearer (`t10s_…`, gardé en condensé SHA-256) ou, avant l'ouverture, par un
  `pendingId`. Toute l'API du cœur s'y applique telle quelle : `Auth.login`, le second facteur,
  `SessionRules.enforce` (inactivité, blocage, coupures — appliqué à chaque appel et par un balayage
  chaque minute), `ConnectionRegistry` (attribut `ConnectionChannel` : « REST » et la description du
  client à la place du navigateur). L'appel tourne avec une `RestRequest` dont `getSession()` rend
  cette session (`CurrentHttpRequest.serveAs`) : ce que le cœur lit de « la session de la requête »
  est celle du client, et aucune session de conteneur n'est créée.
- **Les étapes de navigateur** passent par `HandOffRegistry` (cœur, RAM, 10 min, un code par
  session — la même pour l'étape suivante) et `api.HandOff`, que la page appelle : l'étape est faite
  pour la session du client. Captcha → `Captcha.markPassed` sur elle ; passkey et OIDC → la
  connexion y est enregistrée ; arrivée (ordres, étapes) → le navigateur est **prêté** au compte
  (`lend`), passe par `CompleteAccountView`, et `Arrival.done` le rend (`arrivalDone`) : déconnecté,
  la session du client libérée. `HandOff.isOidcReturn` vérifie le `state` gardé dans la session du
  client : un code resté dans le navigateur ne détourne pas une connexion à lui.
- **Le renouvellement par jeton** (0.0.172) : `api.SessionRenewals`, `SessionRenewalService`,
  table `userSessionRenewal` (base des comptes, empreintes au coffre, `VAULT_REFERENCES`). Une ligne
  par lignée ; le jeton `t10r_<publicId>_<secret>` ; `secretHash` courant et `previousSecretHash`
  (une copie présentée révoque la lignée) ; l'attribut de session `T10_RENEWAL_LINEAGE` relie la
  session à sa lignée. `renew` passe par `Auth.openRealm` comme toute connexion ; `ConnectionRegistry`
  révoque la lignée d'une connexion coupée (`logout`), ferme sans révoquer celle qu'un renouvellement
  remplace (`closeHolding`) ; `ConnectionCutService.cutAll` révoque en base toutes les lignées du
  compte sauf celle de la session gardée. Politique par realm (0.0.173) : `RestSupport#sessionRenewal`
  réglée une fois dans `confRealmSetting` « restRenewal » (`RenewalPolicy` : interrupteur, second
  facteur, durées), puis l'écran ; dans l'historique de configuration ; un `configId()` appliqué ou
  la désactivation révoquent les lignées du realm. Le jeton est dépensé dès qu'il est reconnu ; avec
  le second facteur, la session attend son code (`AWAITING_2FA`) et `Auth.verifyOtp` l'ouvre.
- **L'ouverture par realm** : `RestSupport#restCapable` réglé une fois par `RestAccessService`
  (`confRealmSetting`, « restOpen ») au moment où les réglages gardés s'appliquent
  (`mergeRealmOverride`), puis l'écran ; effacé par un `configId()` appliqué et la remise à zéro.

## Démarrage

```mermaid
sequenceDiagram
    participant Host as Code hôte
    participant RR as RealmRegister
    participant ALO as AppLifecycleObserver
    participant AC as AppContext

    Host->>RR: realm(MonRealm.class).register()
    RR->>RR: T10Instance.give(id) — realm par défaut<br/>(avant lui, les realms attendent en PENDING)
    RR->>ALO: initialize() (1er appel avec l'instance)
    ALO->>ALO: T10Databases.decidedAtFirstUse(effectiveDbTarget)<br/>(trois bases, cibles décidées à leur 1re utilisation)
    ALO->>AC: registerRealm(config, databases, keyService)
    RR->>AC: registerRealm(config) (appels suivants)
    RR->>ALO: databasesKnown()<br/>réglages stockés, purge, ramassage du coffre
```

- **`RealmRegister`** — point d'entrée public. `register()` est le seul chemin : l'hôte gère son propre serveur ; sous Quarkus, T10 démarre par son observateur CDI (`T10StartupListener`). Le realm dont la classe donne une `instance()` est le realm par défaut et nomme l'instance ; un realm enregistré avant lui attend, et T10 ne touche à rien avant.
- **`T10Instance`** — l'instance : l'identifiant (`[a-z][a-z0-9]{0,15}`), son dossier `<racine>/<id>/` sous lequel `I18n.getPath` résout tout, le préfixe `<id>_` obligatoire des noms sur un serveur (schéma PostgreSQL, base d'un serveur H2 ; `DbManager#withInstanceNames` l'ajoute, `prefixProblem` refuse ce qui ne l'a pas), le refus des dossiers communs d'avant la 0.0.145. Jamais stocké : redonné à chaque démarrage (sous Quarkus dev, relu des configurations gardées au rechargement).
- **`AppLifecycleObserver`** — construit les trois `DbManager` (`T10Databases`) + `AppContext` une seule fois (démarrage Quarkus ou 1er `register()`). La cible de chaque base n'est résolue qu'à sa première utilisation (`effectiveDbTarget` : `DataSource` fournie > cible du panel > `DbConfig` de l'hôte > H2 local), après le `databases()` du realm par défaut.
- **`AppContext`** — singleton applicatif. Détient les trois bases (`T10Databases`), tous les `AppConfig` par realm, et tous les Services (`OidcService`, `CaptchaConfigService`, etc.). `AppContext.get()` partout ailleurs.

---

## Filtre HTTP et garde de navigation

Deux couches : le filtre HTTP fait respecter les règles à chaque requête ; la garde de navigation
décide où mène une navigation Vaadin et déclare ce que l'onglet exige.

**`ServletSecurityFilter`** — filtre Jakarta enregistré sur `/*` au démarrage du conteneur. Il voit
chaque requête, et c'est lui qui refuse :

1. **toute requête** — `SessionRules` : coupure générale, expiration par realm, blocage, durée tenue
   par le conteneur ;
2. **requête d'un onglet Vaadin** (action, battement, push, fichier envoyé ou téléchargé) — l'exigence
   déclarée par l'onglet (`OpenTabs`) doit tenir encore. Sinon la requête est refusée dans la forme
   que le client Vaadin comprend (`VaadinProtocol`), et la page se recharge. Un onglet qui n'a rien
   déclaré est refusé ;
3. **servlet** — son `@AccountRealm` : `PUBLIC`, sinon session authentifiée, jeton Bearer ou HTTP
   Basic. Un Bearer est d'abord proposé au front REST (`RestFront#openSession`) : un jeton de
   session REST (`t10s_…`) y est lu comme sur `/t10/rest/v1`, et le servlet tourne avec cette
   session (`SessionTokenAccess`, `CurrentHttpRequest.serveAs`) ; sinon c'est un jeton d'API.

**`AccountSecurityFilter`** — `BeforeEnterListener` exécuté à **chaque navigation Vaadin**. Il décide
où mène la navigation — captcha, connexion, page demandée — et **déclare** ce que l'onglet exige ;
le filtre HTTP le fait respecter à chaque requête suivante de l'onglet. Dans cet ordre strict :

```mermaid
flowchart TD
    A[Navigation] --> B{@AccountRealm présent ?}
    B -->|non| X[IllegalArgumentException]
    B -->|oui| C[Résout realm + locale]
    C --> D{Captcha requis et<br/>pas encore passé ?}
    D -->|oui| E[forward → CaptchaChallengeView]
    D -->|non| F{Route PUBLIC ou LoginView ?}
    F -->|oui| OK1[Affichée<br/>onglet sans exigence]
    F -->|non| G{Session valide ?}
    G -->|non| H[forward → LoginView]
    G -->|oui| I{anyRealm = true ?}
    I -->|oui| J[Authentifié sur au moins<br/>un realm + rôle ?]
    I -->|non| K[Authentifié sur CE realm + rôle ?]
    J --> OK2[Affichée<br/>exigence de l'onglet déclarée]
    K --> OK2
```

- Le captcha est vérifié **avant** le contrôle PUBLIC/PRIVATE — couvre donc login, inscription, admin, tout.
- Il est aussi exigé **là où l'opération a lieu** (`CaptchaGuard`) : `Auth.login`, `Accounts.registerAccount`, `RescueKeys.verifyRescueKey`. Un formulaire de l'hôte ou un client HTTP ne passe donc pas à côté ; un servlet appelé par un programme s'en exempte par `@AccountRealm(captchaExempt = true)`.
- `@AccountRealm` (annotation) pilote tout : `access` (PUBLIC/PRIVATE), `anyRealm` (vue liée à un seul realm ou partagée) ; `@RequiredPermission` posée à côté dit la permission exigée (`t10.acces` sans elle).

---

## Realms & AppConfig

`AppConfig` est **immuable** (record-like, withers internes à T10, `new AppConfig(classe)` lit `RealmSettingsSupport`). Deux sources se combinent à l'enregistrement — un `configId()` jamais appliqué efface la seconde une fois (`AppContext.applyDeclaredConfiguration`, table `confConfigHistory`) :

1. Valeur de départ déclarée par la classe du realm (`RealmSettingsSupport` : `appName()`, `captcha()`, etc. — `new AppConfig(classe)` la lit)
2. Override admin persistant (`RealmConfigOverride`, table `confRealmSetting` de la base de configuration) — **prioritaire**, fusionné dans `AppContext.mergeRealmOverride()`. Il ne s'applique qu'une fois la cible de cette base connue (`AppContext.applyStoredSettings()` : fin du `register()` de l'hôte, dernier observateur de démarrage sous Quarkus, première requête, première modification admin) ; avant, un realm garde les valeurs de son code. Lue plus tôt, cette base serait ouverte sur la cible par défaut, avant que l'hôte ait donné la sienne.

Si aucun override n'existe encore pour un realm, il est **créé automatiquement** au premier enregistrement (pré-rempli avec les valeurs statiques) — pas besoin d'une première modif admin pour que le réglage existe.

Champs couverts par l'override : `appName`, `darkTheme`, `allowSelfRegistration`, `loginDisabled`, `defaultRealm` (le drapeau seul : l'instance reste celle du code).
`defaultRealm` n'est plus fusionné (le bit reste dans l'override, sans effet) : le realm par défaut est celui déclaré par le code, sauf choix d'un administrateur **appliqué au démarrage** (`DefaultRealmService`, ligne `_installation` de `confRealmSetting` : `defaultRealm.pending` promu en `defaultRealm.chosen` par `applyStoredSettings`). `resolveDefaultRealm()` retient le choix seulement si le realm est enregistré, et non technique — sinon le déclaré : jamais aucun, jamais deux. `ownsGlobalSettings(realmId)` / `requireGlobalSettingsOwner` : ce qui appartient à toute l'installation (bases, realm par défaut) ne change que depuis le realm par défaut — `db.InstallationActions` garde les actions des écrans des bases.

---

## Stockage : DB vs fichiers locaux

| Donnée | Stockage | Pourquoi |
|---|---|---|
| Comptes, rôles, jetons | Base des comptes (tables `conf*`/`user*`) | Données utilisateur, propres à l'environnement |
| Identifiant de l'instance et sceau de chaque base | Les trois bases, table `confInstallation` (une ligne) | Ce que la structure ne voit pas : une base remplacée derrière sa cible |
| Empreintes (mots de passe, clés de secours, jetons) et clés de chiffrement | Base du coffre | À part des lignes qui y renvoient (`idHash`, référence opaque) : une fuite d'une base ne livre pas l'autre |
| `confOidcProvider` (clientId/clientSecret) | Base de configuration, `clientSecret` chiffré (clé au coffre) | Liée à un environnement (redirect_uri déclarée chez l'IdP) |
| `confCaptchaConfig` (site/secret key) | Base de configuration, `secretKey` chiffré (clé au coffre) | Liée à un environnement (clé enregistrée pour un domaine) |
| `RealmConfigOverride` (appName, thème, etc.), règle de mot de passe ajoutée | Base de configuration, table `confRealmSetting` (JSON) | Intrinsèque au realm : vit dans la base de configuration, séparée des comptes et du coffre |
| Structure des bases (où se connecter) | `DB/structure.xml` (`DbStructureStore`), mots de passe scellés (`SecretCipher`), cibles bornées (`DbTargetRules`) ; le déplacement en attente dans `dbTargetConfig/move.xml` | Doit exister **avant** toute connexion DB — problème de l'œuf et la poule |
| Journal d'audit admin | Fichier `.log` local, append-only | Doit rester lisible même si l'action loguée a cassé la connexion DB |

Règle de décision : *"si je perds cette donnée en changeant de base, est-ce une vraie perte (config du realm) ou juste un retour à 'non configuré' (identifiants d'un service externe) ?"* — le second cas reste en DB.

Chiffrement des secrets : `GlobalEncryptCipher` — sépare physiquement la clé de chiffrement (coffre `EncryptKeyVaultDataBase`, en DB) du texte chiffré stocké dans la colonne. Une règle pour écrire dans deux bases : le coffre **d'abord** à la création, la ligne **d'abord** à la suppression (ce qui nomme l'entrée est lu avant) — un échec entre les deux ne laisse qu'une entrée orpheline au coffre, jamais une ligne qui nomme une entrée disparue. `VaultOrphanSweep` ramasse ces orphelines toutes les heures (`T10Databases.VAULT_REFERENCES`). Un secret remplacé emporte sa clé ; un mot de passe changé, son ancien haché.

---

## Les quatre chemins d'authentification

Quatre entrées réparties sur trois classes d'API (`Auth`, `Passkeys`, `Oidc`), un seul type de sortie : `AuthResult`, **interface
scellée**. Ajouter un cas casse la compilation de tous les `switch` — voulu sur un type qui décide
d'accorder une session.

| Entrée | Étapes | Jeton d'appareil |
|---|---|---|
| `login()` | mot de passe → `Success` ou `AwaitingOtp` si 2FA activé | émis et rotationné si le client envoie l'en-tête |
| `verifyOtp()` | code TOTP après `AwaitingOtp` | émis et rotationné si le client envoie l'en-tête |
| `loginWithPasskey()` | WebAuthn, credential découvrable (aucun email saisi) | non concerné |
| `handleOidcCallback()` | Authorization Code + PKCE, retour du fournisseur → `Success`, ou `AwaitingOtp` si le compte atteint a un second facteur | non concerné |

**Invariants tenus par les quatre :**

1. Le coupe-circuit est consulté **en premier**, avant toute lecture de secret ou de base.
2. Le blocage utilisateur est consulté **avant** le secret là où un secret se devine — mot de passe,
   code TOTP, jeton d'API —, le hachage dépensé quand même, et **annoncé seulement si le secret est juste** ;
   après la cérémonie pour la passkey et OIDC, qui n'ont rien à deviner ; toujours avant la session.
3. Le compte admin de bootstrap désactivé est refusé — sur les quatre, pas seulement le mot de
   passe : une identité fédérée portant son adresse ne doit pas être une porte de retour.
4. Un `Success` n'est jamais renvoyé sans que `SecurityContext.login()` ait été appelé.
5. Le second facteur d'un compte n'est sauté par aucun chemin : le retour OIDC répond `AwaitingOtp`
   comme le ferait un mot de passe correct. Un fournisseur dit quelle adresse se présente, il ne
   détient pas le second facteur du compte qui la porte.

La **rotation de l'identifiant de session** (protection contre la fixation) est faite par
`SecurityContext` dès qu'une session gagne des droits, sur les quatre chemins et sur le Basic des
servlets. Ces méthodes ne reçoivent que la session : la requête leur vient de `CurrentHttpRequest`,
que le filtre HTTP tient pour le thread le temps de la requête. Une application hôte avec ses
propres vues n'a donc rien à faire.

---

## Couches de protection

| Classe | Rôle | État |
|---|---|---|
| `KillSwitch` | refus global, `-Dt10.disabled` | constante, lue à l'init de classe |
| `IpRateLimiter` | fenêtre 60 s, 20 / 100 tentatives | RAM, HMAC-SHA256, clé rotationnée 24 h |
| `BruteForceGuard` | attente de `2^n` s, plafond 5 min, oubli 15 min | RAM, verrous par bande |
| `DeviceTokenService` | reconnaissance d'appareil, en-tête `X-T10-Device-Token` | DB, usage unique, 10 appareils au plus par compte et realm |
| `UserBlockService` | blocage admin, par realm ou global | DB |
| `SessionRules` | coupure générale, expiration par realm, blocage, durée du conteneur | filtre HTTP, avant chaque requête |
| `RealmIdleExpiry` | expiration par inactivité, chaque realm à sa durée et sur sa propre activité | dernière activité de chaque realm en session (`OpenTabs#activityRealmOf` dit à quel realm compte un message) |
| `OpenTabs` | exigence de chaque onglet (realm, rôle) ; onglet refusé quand elle ne tient plus | déclarée par la garde de navigation, vérifiée par le filtre HTTP |
| `SessionPolicy` | durée tenue par le conteneur : la plus longue des realms connectés | appliquée par `SessionRules` |
| `VaadinProtocol` | seule classe qui connaît le protocole Vaadin : type de requête, onglet visé, forme des refus | figée par un test de contrat |
| `PushTransportGuard` | refus du push en WebSocket pur | au démarrage, puis à chaque requête d'onglet |
| `VaadinDefaults` | battement Vaadin à 60 s par défaut, choix de l'hôte respecté ; `closeIdleSessions` volontairement non posé | au démarrage du conteneur |
| `StaleTabReloader` | recharge par le push les onglets qu'une fermeture de realm laisse sans droit | à chaque fermeture de realm |
| `LoginTabReloader` | retire par le push les autres onglets de la session de la page de connexion d'un realm qui vient d'être connecté | à chaque connexion complète, une fois sa réponse partie : rechargé avant, un onglet enverrait l'ancien identifiant de session et ferait perdre tous les realms |
| `CurrentHttpRequest` | requête HTTP servie par le thread, pour renouveler l'identifiant de session à la connexion ; retient aussi ce qui doit attendre l'envoi de la réponse (`afterResponse`) | tenue par le filtre HTTP le temps de la requête, qui envoie la réponse puis exécute ce qui attendait |

Deux points d'implémentation non évidents :

**`IpRateLimiter`** — l'IP est réduite à un HMAC dès l'entrée dans la classe. La clé ne quitte
jamais la JVM et est remplacée toutes les 24 h ; cette rotation vide aussi les compteurs, ce qui
règle d'un seul geste la contrainte « clé renouvelée » et la borne mémoire, sans logique
d'expiration séparée.

**`SessionPolicy`** — appliquée avant chaque requête par `SessionRules`, pas une fois à la
connexion : la durée du conteneur suit ainsi les realms ouverts et les changements faits par un
administrateur, sans attendre une déconnexion.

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

## Comptes en attente de validation

Une inscription écrit dans `confAccountBlobVerif`, pas dans `confUser`/`confUserRealm` : le compte
naît à la validation (`AccountVerifiedService`).

| Classe | Rôle |
|---|---|
| `AccountVerifiedService` | ce que déposer, valider, refuser et supprimer veut dire — jamais **qui** en a le droit, ce qui appartient à `api.Accounts`/`api.Admin`, qui voient la session |
| `AccountVerifiedDataBase` | les lignes ; deux familles de lecture, avec et sans le document (`findWithBlob` n'est appelé qu'aux deux endroits qui en ont besoin) |
| `PendingAccount` | le document : realm, adresse, identifiant, `idHash` du mot de passe, second facteur chiffré, rôle |
| `ConsumedDocument` | la copie volatile rendue quand le détail est lu — ce qui rend le refus déjà écrit encore retournable, et seulement tant que l'écran vit ; l'écran la reçoit dans un `api.ConsumedRequest`, qui n'en montre que ce qui s'affiche |
| `AccountRequestPurge` | balayage toutes les 5 min, tous realms, démon ; supprime les demandes en attente expirées, et libère le matériel de coffre des demandes réglées jamais reprises. Une base indisponible reporte la passe suivante |
| `BrowserContext` | la ligne « Firefox · Windows · fr-FR » relevée dans les en-têtes au dépôt : une indication pour le titulaire de l'adresse, jamais une preuve, et aucune adresse IP conservée |
| `view.part.AccountRequestTable` | le tableau de *Mon compte* → *Mes realms* : comptes présents et demandes, quatre issues, une clé de secours par ordre — quel qu'il soit |

Règles tenues ici :

- **Aucun mot de passe dans le document.** Il est haché au dépôt via `PasswordHasher` (coffre) et le
  document ne porte que l'`idHash`. `UserDataBase.linkUserToRealmPrepared` crée la ligne du compte à
  partir de ce matériel déjà haché — rien n'est re-haché, puisque rien ne détient le mot de passe.
- Le document est **scellé** (`SecretCipher.seal`) avant d'aller en base, et sort de la table
  (`blobAccount = NULL`) au moment exact où il devient un compte **ou** où son détail est remis à son
  destinataire : un document quitte cette table une fois.
- **Le refus est écrit d'abord.** `consumeDetails` passe la ligne en `rejected` et rend la seule
  copie restante (`ConsumedDocument`), que l'écran garde en session. Ce qui rend le retour en arrière
  possible n'est donc pas un état en base mais une copie volatile : tout ce qui interrompt laisse le
  refus, sans rien à finaliser plus tard.
- Les colonnes `passwordHashRef` / `secretVaultRef` gardent la trace du matériel de coffre qu'un
  document nommait, précisément parce qu'il n'est plus là pour le nommer. Elles sont vidées quand ce
  matériel est repris par le compte créé, ou supprimé ; le balayage s'occupe des écrans jamais
  revenus (fenêtre : la durée de session du realm).
- Suppression : la ligne d'abord, puis la clé de chiffrement et le haché du mot de passe qu'elle
  nommait (lus avant) — la règle commune aux deux bases.
- **Seule une demande en attente se supprime.** Une demande réglée est conservée comme trace, y
  compris quand son refus est levé — elle passe alors à `reopened` et cesse de bloquer. Ce qui
  empêche une nouvelle inscription est `blockedUntil` : un délai pour une demande en attente, et
  **aucune date de fin** pour un refus, que seul le titulaire de l'adresse lève. Le délai maximal
  vaut interdiction de garder : passé lui, toute lecture refuse la demande en attente et le balayage
  la supprime.

---

## Ordres par reconnexion

Ce qu'un compte demande pour lui-même et qui se paie par une reconnexion : clés (`addKey`,
`resetKey`), export (`exportData`), effacement (`eraseAccount`, `eraseIdentity`). Une ligne par
ordre dans `userPendingOrder`, jamais transitive : seul le realm qui l'a reçu l'exécute.

| Élément | Rôle |
|---|---|
| `enums.PendingOrderType` | les cinq ordres ; `expires()` (les clés, sur la rétention du realm), `needsTheHost()` (export et effacement), `isErasure()` |
| `service.PendingOrderService` | les règles : un même ordre une fois (premier `createdAt` gardé), un effacement seul et qui remplace les autres, `resetKey` remplace `addKey` ; `carryOut` revérifie en base avant d'agir |
| `api.Orders` | `ask` / `withdraw` / `waiting` ; `isReady` = marqué à la connexion **et** encore en base |
| `api.Auth` (`openRealm`) | la fin unique de toute connexion (mot de passe, code, OIDC, passkey, inscription) : relève les ordres prêts, puis ouvre le realm `AUTHENTICATED` (`Success`) ou `ARRIVAL_DUE` (`ArrivalRequired`) selon `Arrival.owedAtLogin` |
| `api.Arrival` | un état de connexion depuis 0.0.170 (`SecurityContext.AuthStatus.ARRIVAL_DUE`) : connecté, pas authentifié — `isAuthenticated` dit non, les filtres refusent, seules la vue d'arrivée et la déconnexion l'acceptent (`ApiSupport.requireArrivingAccount` pour ses API) ; `done` le passe `AUTHENTICATED`. Le filtre Vaadin envoie toute page — publique comprise — sur la vue d'arrivée, la page demandée gardée |
| `view.CompleteAccountView` | la vue d'arrivée : clés à noter (valables seulement au clic « J'ai noté mes clés », les anciennes valables jusque-là ; le même jeu remontré à chaque connexion d'ici là, gardé dans le document scellé de l'ordre, blobOrder), puis export et effacement proposés une fois, puis étapes d'inscription, puis la page demandée |
| `view.part.OrderActions` | l'export et la confirmation d'effacement, partagés par la vue d'arrivée et *Mon compte* |

Toute création de compte commande ses premières clés (`UserService.firstKeysAtFirstConnection`) : aucun
chemin ne génère de clés hors d'un ordre.

---


## Captcha

**Fichiers clés** (T10-vaadin, package `com.projectt48.T10.vaadin.captcha` ; la règle n'existe que si ce composant est là — voir [Cœur et front-end](#cœur-et-front-end)) :
- `CaptchaProvider` (enum du cœur, NONE/TURNSTILE/ALTCHA), `CaptchaVerifier` (interface scellée)
- `VaadinCaptcha` / `CaptchaConfigService` — le `CaptchaComponent` du cœur : déclaration du code, sinon ce que l'écran a enregistré, ALTCHA de remplacement si le secret est perdu (`AltchaStandIn`)
- `TurnstileVerifier` — relaie vers l'API `siteverify` de Cloudflare
- `AltchaVerifier` — émet ET vérifie lui-même (protocole Altcha 3 : PBKDF2/SHA-256, paramètres signés en HMAC, échéance, usage unique), aucun service externe ; widget 3.2.2 figé avec empreinte d'intégrité (`CaptchaWidget`)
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
- Le captcha d'une page est celui du realm qu'elle affiche. Pour une page qui ne fixe pas le realm (`bindsRealm = false`, la connexion), c'est le realm de la session, pas le realm par défaut de son annotation — celui-là même que `Auth.login` vérifie.
- `AppContext.resolveCaptchaConfig(realmConfig, allRealm)` — si `allRealm=false`, config du realm telle quelle. Si `allRealm=true` (vue admin partagée), cascade : realm par défaut → premier realm TURNSTILE trouvé → premier ALTCHA → sinon NONE.
- **Toujours** passer par `resolveCaptchaConfig()`, jamais lire `AppConfig.getCaptchaProvider()` directement — sinon un override admin devient invisible (bug déjà rencontré sur `AltchaChallengeServlet`).

---

## OIDC

**Fichiers clés** :
- `service/OidcService` — découverte (`.well-known/openid-configuration`), échange de code (PKCE), vérification du ID token (RS256/JWKS)
- `records/OidcProviderConfig` — config résolue d'un provider
- `db/OidcProviderDataBase` + `service/OidcProviderService` — persistance (`confOidcProvider`)
- `view/part/OidcConnector` — formulaire admin (test → connect)
- `view/OidcCallbackServlet` — servlet `/oidc-callback` : vérifie le retour, ouvre la session, redirige
- `service/OidcConnectivityTester` — vérifie clientId/clientSecret contre le `token_endpoint`, sans solve réel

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
    OC->>AppContext: discoverProvider() puis registerOidcProvider()
    Note over AppContext: persiste (confOidcProvider),<br/>clientSecret chiffré
```

### Connexion utilisateur

```mermaid
sequenceDiagram
    participant U as Utilisateur
    participant W as WidgetOidc
    participant T10 as Auth / Oidc
    participant IdP as Fournisseur externe
    participant CB as OidcCallbackServlet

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
    T10->>T10: second facteur sur ce compte ?<br/>oui → setAwaiting2Fa(), AwaitingOtp
    T10->>T10: sinon SecurityContext.login(),<br/>nouvel identifiant de session
    CB-->>U: Redirection vers la destination d'origine,<br/>vers l'étape du code si AwaitingOtp<br/>(échec : page de connexion, message à l'écran)
```

Points de sécurité à retenir :
- `email_verified` doit être explicitement `true` — sinon rejet (anti-prise de compte).
- Compte créé automatiquement seulement si `allowSelfRegistration` est actif sur le realm ; la
  création garde la correspondance par l'adresse, sans passer par une demande (il n'y aurait personne
  pour la valider).
- Un compte qui a un second facteur le voit demandé : le retour du fournisseur répond `AwaitingOtp`
  et `LoginView` reprend la session à l'étape du code.
- Compte fédéré = mot de passe aléatoire inutilisable ; seule la voie OIDC authentifie.

---

## Bases de données

`DatabaseType` : `H2_LOCAL` (fichier local chiffré AES), `H2_REMOTE` (TCP), `POSTGRESQL_REMOTE`.

- **`DbStore`** — une base : son nom, ses migrations Flyway (`db/migration/T10/<base>`), ses tables. `T10Databases` déclare les trois (`ACCOUNTS`, `VAULT`, `CONFIGURATION`) et détient leurs gestionnaires.
- **`DbManager`** — un gestionnaire généraliste par base : pool, migrations dans sa propre table d'historique (`t10_history_<base>`), schéma créé s'il manque.
- **`DbSeparation`** — avant d'ouvrir une base, la compare aux autres du même ensemble (`DbIdentity` : serveur, base, schéma, compte, mot de passe) : même endroit, même compte sur le même serveur ou même mot de passe → refus. H2 local compris (fichier et compte générés par base).
- **`DbConfig`** — record de config (type, host, port, user, password, pool, paramètres, `database`, `schema`).
- **`DbStructure`**, **`DbPlace`** — la structure : une place par base (cible `DbConfig`, ou pool fourni par l'application), qui l'a décidée (`DEFAULT`, `HOST`, `SCREEN`), et le sceau qu'elle attend.
- **`StructureBoot`** — décide la structure une fois, à la première utilisation d'une base : la graine de l'hôte au premier démarrage (connexions, séparation et contenu vérifiés avant d'enregistrer), la structure enregistrée ensuite (écarts du code de l'hôte signalés, jamais appliqués), le déplacement en attente vérifié puis appliqué — et défait si le démarrage échoue (`settle`, `structure.previous.xml`).
- **`DbStructureStore`** — les fichiers : `structure.xml`, `structure.previous.xml`, `move.xml`, `refused/`. Changement effectif **au redémarrage suivant**, jamais à chaud.
- **`InstallationIdentity`** — la ligne `confInstallation` de chaque base : vérifiée au démarrage (`establish` : cette instance seule ; une autre seulement prise par le déplacement appliqué ; une installation d'avant les instances reprise si ses sceaux sont attendus) et par `VaultOrphanSweep` avant chaque passe.
- **`StructureMoves`** — ce que l'écran fait : lire une cible (`inspect`), faire un déplacement de ses choix (`plan`, décisions 33, 36 et 42 : un jeu importé dans les trois bases, une autre instance prise sur demande), écrire l'archive de sauvegarde et déposer le jeu (`prepare`), armer (`arm`).
- **`DbMove`** — un déplacement : par base déplacée, sa place et son contenu (`KEEP`, `IMPORT`, `EMPTY`), l'instance des bases qu'il garde et celle sur laquelle il a été validé, le jeu qu'il importe, et s'il prend les bases d'une autre instance.
- **`T10Archive`**, **`ArchiveFormat`** (`ZIP`, `TAR_GZ`) — un jeu des trois bases, écrit en flux : manifeste, exports de données marqués du jeu (`ExportHeader`), coffre verrouillé (`LockedExport`). **`ImportSet`** — les trois fichiers d'un jeu que donne la vue « Import ». **`PendingRestore`** dépose le jeu qu'un déplacement importe et l'applique au démarrage. **`TransferLimit`** — la taille maximale des fichiers envoyés, par realm (`DB/upload-limits.txt`, `api.Uploads`) ; celle du realm par défaut borne tous ces fichiers. **`InstallationActions`** — ces actions, refusées hors du realm par défaut.
- **`DbConnectivityTester`** — teste une cible (H2 local : rien à joindre) ; ne renvoie que le type d'échec, jamais le message du serveur.
- **`view/part/DbSystemView`** — *Système actuel des bases* : l'état, l'export d'un jeu (lecture seule hors du realm par défaut). **`view/part/DbStructureWizard`** — *Structure des bases* : un `DynamicPanel` (vaadinUi) de cinq vues (Import d'abord), `DbTargetForm` par base, Résumé verrouillé par `NavigationGuard` une fois la clé de secours acceptée, une seule action (`DownloadHandler`) qui télécharge l'archive de sauvegarde, dépose le jeu importé puis arme le déplacement.

---

## Mail (0.0.191)

Paquet `mail`, facultatif de bout en bout. **`SmtpTransport`** est la seule classe qui touche
`jakarta.mail`, chargée seulement si **`MailLibrary`** la trouve. Tables `confMailServer`, `confMailRealm`,
`confMailText` (base configuration), mot de passe par `VaultReference`.

- **`MailService`** — disponible ou non pour un realm, envoi, panne retenue 10 minutes.
- **`MailComposer`**, `MailTexts`, `MailHtml` — le message de T10 (textes fournis, puis ceux de l'écran), et la version du realm (`MailSupport#mail`), écartée si elle est inutilisable.
- **`MailCodes`**, `MailQuota`, `MailCodeActions` — les codes, en session, et leurs limites.
- **`AddressRule`** — qui est retenu ; `api.AddressConfirmation` et `api.PasswordRecovery` tiennent les règles, quel que soit l'écran.
- **`SecurityAlerts`**, `KnownDevices` — envoyées en arrière-plan : une panne n'annule jamais l'action.
- **`MailActions`** — ce que fait l'écran, audité ; **`MailSeed`** — la graine de la classe du realm, une fois.
- L'adresse confirmée et les appareils connus sont dans le blob du compte (`AccountBlob`).

---

## Une remise au navigateur se confirme (0.0.192)

Un code donné par un client sans navigateur n'ouvre rien à lui seul : `HandOffView` montre d'abord quel
client l'a demandé et quand (`HandOffInfo.client`, `openedAt`), et demande « est-ce bien vous ? ». « Ce
n'est pas moi » (`HandOff.refuse`) ferme le code, et le client reçoit un refus. Sans cela, il suffisait
d'envoyer son propre code à quelqu'un pour lui faire ouvrir sa session à soi.

## Ce qu'une application voit

`module-info.java` exporte `api`, `interfaces`, `records`, `enums`, `exceptions`, `models`, `realm` et
`projectfiles` à tous. Le paquet `internal` (0.0.193) tient ce que T10, T10-vaadin et T10-rest partagent et
dont personne d'autre n'a besoin. `PublicApiTest` refuse qu'une méthode de `api` rende ou demande un type
qui n'est pas exporté.

**Onze classes de `records` sont internes et y restent** (`HashParameters`, `StoredPasskey`, `AccountBlob`…) :
globalModel écrit leur nom de classe dans ce que T10 enregistre, et refuse un document qui en nomme une
autre. C'est une protection — et la raison pour laquelle en déplacer une rendrait illisibles les mots de
passe et les passkeys déjà enregistrés. Le même test l'interdit.

## Panel admin

`AdminCenter` (route `/adminCenter`, ADMIN uniquement) — hub dont les onglets sont générés en
itérant `AdminPageDisplay`. Dix écrans : `AdminDashboard`, `RealmConfig`, `DbSystemView`,
`DbStructureWizard`, `CaptchaConfig`, `OidcConnector`, `UserManagement`, `AuditLogViewer`,
`SecurityMonitor`, `Documentation`. Détail fonctionnel : [Panel admin](05-PANEL-ADMIN.md).

Chaque `case` de `buildPageContent()` appelle `listRealm(rule)` si l'écran porte sur un realm, et
ne l'appelle pas si l'écran est global (`dbSystem`, `dbStructure`).

**Pattern commun** (respecté par tous les formulaires) :
- Toute action qui persiste un secret externe (DB, Captcha Turnstile, OIDC) est gardée par un bouton **Test** — Save reste désactivé tant que le test n'a pas réussi pour les valeurs actuelles.
- Toute action **irréversible en un clic** (realm par défaut, suppression d'un provider OIDC) passe par un `ConfirmDialog`.
- Chaque action réussie est journalisée **par l'API**, jamais par la vue : `AdminAuditLogger.record(realmId, action, détails)` est appelé dans `api.*` et `db.InstallationActions` après l'action, l'auteur lu dans la session de la requête (`code` hors requête) — fichier local append-only (`AdminAuditLogger.readAll()` pour relire). Une action refusée n'inscrit rien.

---

## i18n

`Prefs.translate(realmId, fileName, key, session)` — 4 fichiers `account_{fr,en,de,it}.properties` (nommage par langue, voir [Langue et thème](06-LANGUE-ET-THEME.md)), mêmes clés partout, toutes préfixées `T10`. Ne jamais coder une chaîne visible en dur dans une vue — toujours une clé + entrée dans les 5 fichiers.

---

## Journalisation

`LogAPI` (bibliothèque **logFacility**) — file d'attente asynchrone, lignes typées en JSON,
rotation et purge des fichiers. Tout passe par `LogAPI.infoFor/warnFor/errorFor/configFor("T10", canal, message)`,
où le canal est le nom de la classe émettrice. `LogAPI.setIdApp` n'est **jamais** appelé par T10 : ce réglage vaut
pour tout le processus et appartient à l'application hôte, dont les journaux partiraient sinon dans le dossier de T10
(c'était le cas jusqu'à la 0.0.201). `LogIdentityTest` refuse le retour de l'ancienne forme.

**Un événement, une ligne, écrite où il se produit** : les connexions, refus, échecs d'une action
(export, déplacement de base, retour OIDC, déconnexion chez le fournisseur…) sont journalisés dans
l'API ou le cœur, quel que soit le front qui l'a demandé — une vue ou une servlet ne les répète
pas. Les fronts (T10-vaadin, T10-rest) ne journalisent que ce qui n'existe que chez eux : garde des
onglets, servlets captcha, enregistrement d'une servlet, erreur d'écran non gérée.

Le **journal d'audit admin** est un dispositif séparé (`AdminAuditLogger` + `projectfiles.Journal`),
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
- **Le coffre s'écrit avant la ligne qui le nomme, et se vide après elle** : une panne ne laisse qu'une
  entrée orpheline (`VaultOrphanSweep`), jamais une ligne sans sa clé.
- **Ce qui s'écrit à plusieurs endroits d'une base passe par `JdbcSupport.inTransaction`.**
- **Une lecture en échec n'est pas une absence** : `JdbcSupport` lève `DatabaseAccessException` (jamais
  une `IllegalStateException`, prise ailleurs pour une session invalidée), et le filtre HTTP répond 500.
  `executeUpdateQuiet` est réservé à la tenue de compteurs — jamais une suppression.
- **Ajouter un champ à `AppConfig`** veut dire le propager dans les ~13 appels au constructeur
  privé. `AppConfigTest.everyWitherPreservesEveryOtherField()` est le garde-fou : il applique
  chaque wither et vérifie que rien d'autre n'a bougé.
- **Toute action d'un écran répond par une snackbar**, succès comme échec. `view.ViewErrorHandler`
  rattrape ce qu'un écran T10 laisse échapper, en dernier recours seulement.
- **Aller à l'accueil, c'est `view.Landing`** — jamais `navigate("/")`, qui n'est pas une route.
- **Les entrées non fiables ne doivent jamais laisser échapper d'exception non attrapée** —
  JSON de navigateur, réponse d'IdP, fichier importé. Deux bugs réels de cette nature ont été
  trouvés par les tests.

## Tests

Environ 650 tests, base H2 réelle et migrations Flyway réelles — pas de mock qui donnerait raison
au code. Chaque classe porte un **thème** (`@Tag`), et celles qui hachent réellement en PBKDF2 au
niveau de production portent en plus `slow` :

| Commande | Ce qui tourne | Durée indicative |
|---|---|---|
| `mvn install` | tout sauf `slow` (~440 tests) | ~1 min |
| `mvn install -Pfull` | tout (~650 tests) | ~5 min |
| `mvn test -Pfull -Dgroups=privacy` | un thème, lents compris | selon le thème |

Thèmes : `registration`, `authentication`, `credentials`, `access`, `captcha`, `administration`,
`privacy`, `platform`. **Les tests `slow` portent les invariants de sécurité** (demandes, ordres,
étapes, RGPD, filtres) : `-Pfull` avant chaque version, et après toute modification de sécurité.
Une nouvelle classe de test doit recevoir un thème, et `slow` si elle dépasse une dizaine de secondes.
`DatabaseTestBase` refuse de démarrer sans `T10_DATA_DIR` : sans ce garde-fou, la suite écrirait
dans une installation de production. Surefire le positionne sur `target/t10-test-data`, et
`T10TestInstance` (extension JUnit détectée d'office) donne l'instance `test` avant chaque classe.

Un test est ignoré par défaut : `KillSwitchTest.engagedRefusesEverything`, qui exige
`-Dt10.disabled` et désactiverait l'authentification pour toutes les autres classes. Il se lance
explicitement :

```
mvn -o test -Dtest=KillSwitchTest "-DargLine=-Dt10.disabled=verification"
```
