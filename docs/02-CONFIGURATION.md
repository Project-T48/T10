# Configuration

Référence des réglages de T10 : ce qui se règle dans le code hôte, ce qui se règle depuis le panel
d'administration, et ce qui ne se règle qu'au lancement de la JVM.

---

## Priorité des sources

Trois sources peuvent définir la même valeur. L'ordre est **toujours** le même :

```
valeur enregistrée (écrans, API)  >  classe du realm (RealmSettingsSupport)  >  défaut T10
```

La valeur enregistrée l'emporte délibérément : un administrateur qui change le nom de l'application
depuis le panel ne doit pas voir sa modification écrasée au prochain redémarrage par une constante
oubliée dans le code.

La fusion a lieu **à l'enregistrement du realm** (`AppContext.mergeRealmOverride`), pas à chaque
lecture. Tous les getters d'`AppConfig` voient donc directement la valeur effective.

Si rien n'est encore enregistré pour un realm, ses valeurs sont **enregistrées à son premier
démarrage**, à partir de sa classe, et ce premier démarrage est la première ligne de son
historique de configuration (voir [Intégration](01-INTEGRATION.md#lhistorique-de-configuration)).

> **Conséquence à connaître.** Une fois qu'un realm a démarré une fois, changer ce que renvoie une
> méthode de sa classe n'a plus d'effet sur les valeurs enregistrées. L'instance, elle, est
> toujours celle que donne `instance()`.

### Reprendre la main : `configId()`

```java
@Override public String configId() { return "2026-10-renommage"; }
```

Un identifiant **jamais appliqué** à ce realm dans cette instance remplace, au démarrage, ce qui
est enregistré par les valeurs de la classe — **une fois**, inscrit dans l'historique avec les
champs qu'il a changés (avant → après) et le nom de l'application (`application()` de la classe du realm par défaut). Un
identifiant déjà appliqué, un ancien compris, ne l'est jamais une seconde fois : le laisser dans le
code est sans risque, et les écrans gardent la main ensuite.

Sa portée : les réglages du realm (nom, thème, inscription, connexion, durée de session, validation
des inscriptions et conservation des demandes), la règle de mot de passe durcie depuis le panel,
l'ouverture REST et la taille maximale des envois. Les clés captcha (stockage distinct, secrets
saisis par un administrateur — `Captcha.resetConfig`), les fournisseurs OIDC, les comptes, les
rôles et les jetons ne sont pas touchés. `null` (le défaut) : rien n'est imposé ; un identifiant
vide est refusé.

L'équivalent ponctuel, sans passer par le code, reste `Realms.resetRealmConfigOverride(realmId)`,
avec la même portée, tout de suite.

---

## La classe du realm — réglages par realm

Ce avec quoi un realm démarre se déclare sur sa classe (`RealmSettingsSupport`, partie de
`FullRealmDefinition`) ; on ne redéfinit que ce qui diffère du défaut. Ce qui est secret ou dépend
du déploiement (clés captcha, instance) se lit à l'exécution, jamais en dur.

```java
public class MonRealm implements FullRealmDefinition {
    @Override public List<Locale> getAvailableLocales() { return List.of(Locale.FRANCE); }
    @Override public String instance() { return System.getenv("T10_INSTANCE"); }
    @Override public String appName() { return "Mon Application"; }
    @Override public boolean darkTheme() { return true; }
    @Override public String adminEmail() { return "admin@mon-entreprise.fr"; }
    @Override public SessionTimeout sessionTimeout() { return SessionTimeout.FIFTEEN_MINUTES; }
}
```

| Méthode | Défaut | Effet | Éditable dans le panel |
|---|---|---|---|
| `appName()` | `"T10"` | nom affiché ; vide ou `null` retombe sur `"T10"` | oui |
| `darkTheme()` | `false` | thème par défaut du realm | oui |
| `compactDisplay()` | `false` | mode compact par défaut du realm ; `false` laisse l'application décider | oui |
| `accent()` | `null` | couleur d'accent par défaut du realm, par son nom dans vaadinUi : `Accent.INDIGO.name()` ; `null` pour celle de l'application | oui |
| `instance()` | `null` | non nul sur **un seul** realm : le realm par défaut, **et** l'identifiant de l'instance (son dossier, ses bases) | le realm par défaut oui (au démarrage suivant), l'instance **non** |
| `application()` | `null` | **realm par défaut seul** : le nom de l'application dans l'historique de configuration | **non** |
| `databases()` | `null` | **realm par défaut seul** : les trois bases au premier démarrage ([ci-dessous](#bases-de-données)) | *Structure des bases* |
| `icon()` | `null` | ce qui représente le realm : un nom Font Awesome ou l'adresse d'une image (chemin ou `https`) | oui, ou une image envoyée (PNG, JPEG, WebP, 256 Ko) |
| `selfRegistrationAllowed()` | `true` | inscription publique | oui |
| `loginAllowed()` | `true` | connexion sur ce realm | oui |
| `sessionTimeout()` | 30 min | expiration par inactivité | oui |
| `sessionKeptOnRestart()` | `false` | garder les sessions après un redémarrage de moins de 2 minutes, si le conteneur les a conservées ([Sécurité](03-SECURITE.md#arrêt-de-lapplication)) | oui (DevCenter) |
| `accountVerificationRequired()` / `accountRequestMaxKeep()` | non / un jour | validation des inscriptions, conservation d'une demande | oui (DevCenter) |
| `emergencyLock()` | `ONE_DAY` | durée du verrou d'urgence que le titulaire pose depuis *Mon compte* → *Connexions* ; `UNBLOCK` refusé au démarrage | **non** |
| `captcha()` | aucun | captcha des formulaires anonymes (`CaptchaSettings`) | oui (écran dédié) |
| `adminEmail()` | dérivée | adresse du compte admin de bootstrap | **non** |
| `technicalRealm()` | `false` | realm sans comptes : ni compte admin créé, ni présence dans les sélecteurs | **non** |
| `translationFiles()` | vide | fichiers de traduction supplémentaires | **non** |
| `configId()` | `null` | identifiant des valeurs de la classe, appliqué une fois (ci-dessus) | **non** |

### `technicalRealm()` — un realm sans comptes

Pour une application ou un module qui **ne doit pas posséder son propre système de comptes** :
il déclare un realm, ses vues y sont rattachées, il porte ses traductions — et il n'héberge aucun
utilisateur. Les administrateurs se connectent sur un realm applicatif et atteignent ses écrans
via `@AccountRealm(anyRealm = true)`.

```java
public class MaConsoleRealm implements FullRealmDefinition {
    @Override public List<Locale> getAvailableLocales() { return List.of(Locale.FRANCE); }
    @Override public String appName() { return "Console"; }
    @Override public boolean technicalRealm() { return true; }
}
```

**Le marqueur porte ses propres conséquences** — il n'y a rien à enchaîner derrière. Sur ce realm :

- **aucune création de compte** possible ;
- **aucune connexion** possible (`authenticate()` refuse toujours) ;
- **jamais le realm par défaut** : une `instance()` y est sans effet sur ce rôle, et le panel refuse
  de l'y poser.

C'est appliqué à la construction de la configuration du realm : ni ce que la classe déclare par
ailleurs, ni une valeur enregistrée depuis le panel ne peuvent en rouvrir un. Renvoyer aussi
`false` de `selfRegistrationAllowed()` et `loginAllowed()` reste possible — c'est redondant, pas faux.

Deux effets de plus, qui sont l'intérêt du marqueur et non des effets de bord : **aucun compte
administrateur n'est créé** pour ce realm (le bootstrap le saute), et il **n'apparaît dans aucun
sélecteur de realm** du panel. L'erreur à éviter est l'inverse : marquer ainsi un realm qui, lui,
porte des comptes — il enfermerait ses utilisateurs dehors et perdrait son administrateur.

Le realm interne de T10 est de cette forme, mais elle ne lui est pas réservée.

### `instance()` — le realm par défaut

Le code déclare **un** realm par défaut (deux : démarrage refusé). Le realm par défaut est le seul
qui modifie ce qui appartient à **toute l'installation** — les bases (*Système actuel des bases*,
*Structure des bases*), le choix du realm par défaut, la taille maximale des imports et exports :
depuis un autre realm, ces écrans sont en lecture seule et l'API refuse
(`GlobalSettingRefusedException`, règle `Realms.ownsGlobalSettings(realmId)`).

Depuis le panel du realm par défaut, un administrateur peut en choisir un autre
(`Realms.chooseDefaultRealmAtNextStart(depuis, cible)`) : le choix est **en attente** et ne
s'applique qu'au **prochain démarrage** de T10, jamais pendant qu'il tourne ; il s'annule
(`cancelPendingDefaultRealm`) et se garde ensuite démarrage après démarrage (base de configuration).
Sont refusés (`Realms.defaultRealmRefusal` / `refusalAsDefault`, enum `DefaultRealmRefusal`) :

- toute demande venant d'un autre realm que le realm par défaut ;
- comme cible, le realm technique
  (connexion désactivée, aucun compte : en faire la cible de repli enfermerait l'application).

Un choix qui ne tient plus au démarrage (cible absente ou devenue technique) laisse la
place au realm déclaré : jamais aucun, jamais deux.

Les pages dont `@AccountRealm` ne nomme aucun realm lui appartiennent (`DefaultRealm`, résolu à
chaque requête) : changer de realm par défaut déplace aussi ces pages.

L'identifiant qu'il porte nomme l'**instance** de T10 (voir [Intégration](01-INTEGRATION.md#linstance--lidentifiant-du-realm-par-défaut)) :
minuscules et chiffres, une lettre d'abord, 16 caractères au plus — nul, vide ou invalide est
refusé à l'appel. Changer de realm par défaut depuis le panel ne déplace pas l'instance.

### `adminEmail()` — et le multi-realm

Sans cette valeur, l'adresse du compte administrateur initial est celle **de l'installation** :
`admin@<instance>.t10.local` (`admin@shop.t10.local` pour l'instance `shop`), stable
comme l'instance, et gardée dans la base « configuration » au premier démarrage. Tous les realms
sans `adminEmail()` partagent donc **une seule identité** administrateur, rattachée à chacun
comme ci-dessous. Une installation d'avant la 0.0.164, dont le realm par défaut a déjà son
administrateur à l'ancienne adresse `admin-<realm>@t10.local`, garde celle-là.

Cette adresse est provisoire : personne ne la reçoit. À la connexion, T10 propose à cet
administrateur deux étapes à lui, par le système d'étapes supplémentaires des realms
(`RegistrationStepService#stepsFor`), facultatives et proposées une fois par realm : donner sa
vraie adresse (`Admin.changeInitialAdminEmail`, mot de passe du compte demandé — un code envoyé
à la nouvelle adresse est demandé en plus si le realm envoie des mails) et mettre en place sa double authentification. La vraie adresse
remplace la provisoire sur tous les realms, devient celle de l'installation (le compte reste
reconnu comme l'administrateur initial), s'inscrit dans `configAccountAdmin` et dans l'audit
(`admin.email`) ; elle ne se change qu'**une fois**. Le changement est refusé tant qu'une demande de
compte attend sur l'adresse provisoire. Une adresse donnée par `adminEmail()` n'est jamais
concernée.

Pour qu'**une même personne** administre plusieurs realms avec une adresse que vous choisissez,
configurez la **même adresse** sur chacun : T10 réutilise alors l'identité globale existante et la
rattache au nouveau realm. Ce
rattachement passe par une demande, avec tous ses contrôles, validée **silencieusement et seulement
au démarrage** — tant qu'aucune requête HTTP n'a atteint T10 (`StartupWindow`). Personne n'est là
pour l'approuver, et aucun visiteur ne peut l'avoir provoqué ; la demande validée reste comme trace.
Après le démarrage, le même appel à `Admin.registerAdminAccount` laisse la demande attendre son
titulaire, avec le délai du realm (`accountRequestMaxKeep`) ; expirée, elle est purgée, le realm
reste sans compte, et le démarrage suivant la refait — validée silencieusement cette fois.

> Attention : identité partagée ne veut pas dire identifiants partagés. Le mot de passe est stocké
> par realm ; chaque realm génère le sien au bootstrap. Une seule personne, une seule adresse, mais
> un mot de passe initial différent par realm.

Hors de ce provisionnement au démarrage, rien ne rattache une adresse déjà connue sans son
titulaire : ni une inscription publique, ni une arrivée par un fournisseur OIDC, ni le code de
l'hôte (`Accounts.validateAccountRequest` ne donne que l'accord **du realm**, et refuse une demande
qui n'attend que le titulaire). Elles déposent une demande qui attend l'accord du titulaire de
l'adresse — et aussi celui du realm s'il valide ses inscriptions — voir
[Sécurité](03-SECURITE.md#une-inscription-dépose-une-demande-elle-ne-crée-pas-un-compte).

### Validation des inscriptions

```java
@Override public boolean accountVerificationRequired() { return true; }
@Override public AutomaticDeleteVerifiedAccount accountRequestMaxKeep() { return AutomaticDeleteVerifiedAccount.ONE_HOUR; }
```

Avec ce réglage, une inscription sur ce realm **dépose une demande** au lieu de créer un compte :
c'est à l'hôte de confirmer l'adresse à sa façon, puis d'appeler
`Accounts.validateAccountRequest(realm, adresse, idDemande)` — T10 n'envoie un message que si un serveur de mails sert le realm
(voir [Envoyer des mails](01-INTEGRATION.md#envoyer-des-mails-00191)). Un ADMIN
du realm peut aussi valider depuis le panneau d'administration (onglet *Inscriptions en attente*)
ou l'API `Admin`.

Aucun compte n'arrive sur ce realm sans son accord, **pas même celui d'une identité déjà connue** :
l'inscription d'une adresse qui a déjà un compte ailleurs attend alors deux accords, celui de son
titulaire et celui du realm, et le dernier des deux crée le compte. De même, une identité qui
demande depuis *Mon compte* un compte sur ce realm dépose une demande qui n'attend plus que le
realm. La règle s'applique au dépôt : un realm qui se met à valider ne retient pas les demandes déjà
déposées.

Un compte `DEV` peut changer ce réglage et ce délai depuis le DevCenter (*Configuration realm* :
« Inscriptions validées par un administrateur », « Conservation d'une demande en attente »). Comme
les autres réglages du realm, ce qu'il enregistre l'emporte ensuite sur le code, jusqu'à
un `configId()` nouveau. Une configuration enregistrée avant que ces réglages existent les laisse au
code.

L'argument est la **durée maximale de conservation d'une demande en attente**. Passé ce délai, la
ligne est supprimée avec ses entrées de coffre et ne peut plus devenir un compte. Valeurs possibles :
`FIFTEEN_MINUTES`, `THIRTY_MINUTES`, `ONE_HOUR`, `FIVE_HOURS`, `TWELVE_HOURS`, `ONE_DAY` (défaut),
`SEVEN_DAYS`. `accountRequestMaxKeep()` seul change ce délai sans exiger de validation ; il
s'applique de toute façon, puisqu'une inscription sur une adresse déjà connue attend son titulaire
sur n'importe quel realm.

Une demande **réglée** — validée ou refusée — n'est pas supprimée : elle reste comme trace de ce qui
est arrivé à une adresse sur ce realm, et ne contient plus rien d'exploitable. Un refus, lui, ne
s'efface pas avec le délai : il tient l'adresse hors du realm jusqu'à ce que celui qui l'a écrit —
le titulaire ou un ADMIN du realm — le lève. Seul un effacement RGPD de l'adresse emporte ces
traces.

### `SessionTimeout` — jeu fermé

`FIVE_MINUTES`, `TEN_MINUTES`, `FIFTEEN_MINUTES`, `TWENTY_MINUTES`, `THIRTY_MINUTES`,
`SIXTY_MINUTES`. Défaut : 30 minutes, soit la valeur habituelle des conteneurs — une installation
existante ne change donc pas de comportement.

Un jeu fermé plutôt qu'un champ libre : c'est un paramètre de sécurité dont la plage de valeurs
sensées est étroite, et un champ libre invite autant l'inutile (2 secondes) que le dangereux
(une journée).

**Règle multi-realm : chaque realm expire seul.** Une session peut être authentifiée sur
plusieurs realms. Chacun est déconnecté quand l'inactivité atteint **sa** durée ; les autres
restent connectés. Le conteneur ne tient qu'une seule expiration : il reçoit la plus longue des
durées des realms connectés, et T10 ferme les realms plus stricts avant.

L'inactivité se compte comme Vaadin la compte : depuis le dernier message du navigateur (clic,
saisie, navigation), **battements exclus**. Une connexion et un appel à un servlet protégé
comptent aussi. La vérification précède chaque requête, Vaadin ou servlet : un realm arrivé à
échéance est fermé avant que la requête soit traitée, et sa page de connexion affiche « session
expirée ».

**L'activité se compte par realm.** Un message compte pour le realm de la page où il a lieu : celui
de la page, pour une page réservée à un realm comme pour une page publique d'un realm ; le realm sur
lequel la session travaille, pour une page qui les couvre tous (*Mon compte*, panels
d'administration). Un appel à un servlet compte pour le realm du servlet, une connexion pour le realm
connecté. Travailler sur Beta ne garde donc plus Alpha ouvert : l'activité était comptée pour toute
la session.

**Une page ouverte ne survit pas à son realm.** Une page privée dont le realm n'est plus
connecté — expiration, déconnexion depuis un autre onglet, blocage — est refusée par le filtre
HTTP à sa requête suivante, avant que Vaadin la traite. Un rôle retiré a le même effet, dans la
minute. L'action n'est pas exécutée ; le navigateur recharge la page, et la garde de navigation
l'envoie vers la connexion. Les pages des realms encore connectés ne sont pas touchées.

Trois façons de le régler : `sessionTimeout()` de la classe du realm, l'écran *Configuration realm*, ou
`Realms.setSessionTimeout(realmId, timeout)` à chaud (qui persiste comme une modification admin).

#### Le battement Vaadin et `heartbeatInterval`

Vaadin maintient chaque interface en vie par un **battement**, et chaque battement rafraîchit la
session HTTP. Tant qu'un onglet reste ouvert, `maxInactiveInterval` n'est donc **jamais atteint**.
L'expiration par realm n'en dépend pas : elle ne compte pas les battements.

T10 pose un réglage au démarrage : `vaadin.heartbeatInterval=60`, un battement par minute au lieu
de toutes les 5 minutes.

**Un hôte qui l'a déjà posé garde son choix**, qu'il l'ait posé en propriété système, en paramètre
du servlet Vaadin ou en paramètre de contexte. Seul un servlet Vaadin enregistré par code après le
démarrage échappe à cette détection : réglez-le alors en propriété système.

**T10 ne pose pas `vaadin.closeIdleSessions`.** Ce réglage fait fermer par Vaadin sa propre session
quand aucun clic n'est arrivé depuis la durée de la session HTTP : une seconde horloge d'inactivité,
qui ne compte pas ce que compte T10 (envois de fichiers, appels de servlets, connexions). Les deux
se faisaient concurrence : un onglet dont le realm expirait partait tantôt sur la connexion, tantôt
se rechargeait sur place avec son realm toujours connecté, et une page publique se rechargeait sans
raison. Sans lui, un onglet ne quitte l'écran que quand son realm se ferme.

La contrepartie : une session dont un onglet reste ouvert est gardée en mémoire par les battements,
comme dans toute application Vaadin ; fermer l'onglet la libère. Un hôte peut poser
`closeIdleSessions` lui-même — il retrouve alors ces rechargements.

**Quand un realm se ferme, ses onglets ouverts quittent l'écran d'eux-mêmes :**

- **avec le push**, dès la fermeture : T10 recharge les onglets de la session qui n'ont plus le
  droit de rester ouverts. Une déconnexion est donc immédiate ; une expiration ou un blocage l'est
  dès qu'une requête de la session les constate ;
- **sans le push**, à leur battement suivant, une minute au plus.

Entre-temps, plus rien n'y est exécuté : le filtre HTTP refuse toute action venue de ces onglets.

**À l'inverse, quand un realm s'ouvre**, les autres onglets de la session restés sur sa page de
connexion la quittent d'eux-mêmes, par le push, pour la page d'accueil. L'onglet où la connexion a
eu lieu suit son propre chemin — la vue d'arrivée de T10 d'abord quand la connexion apporte quelque chose (clés,
export, suppression, étapes d'inscription), puis la page demandée ; un onglet sur la connexion d'un autre realm garde sa saisie ; sans push, l'onglet reste sur le
formulaire jusqu'à sa prochaine action.

---

## Bases de données

T10 tient trois bases — **comptes**, **coffre**, **configuration** — chacune avec sa cible
(`databases()` de la classe du realm par défaut, qui rend `new T10DbTargets(accounts, vault,
configuration)` : une `DbTarget` par base, `null` pour le H2 local par défaut) — décidée au premier démarrage, puis gardée (voir plus bas).

```java
DbConfig.h2Local();   // défaut : un fichier H2 local chiffré par base
DbConfig.remote(type, host, port, user, password,
                       poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs);
```

| Type | Usage |
|---|---|
| `H2_LOCAL` | fichier local chiffré AES, dans le répertoire de données |
| `H2_REMOTE` | serveur H2 en TCP |
| `POSTGRESQL_REMOTE` | PostgreSQL |

Pour un serveur, deux réglages de plus :

- **`withDatabase(nom)`** — la base ouverte sur le serveur. Défaut : `t10` sur PostgreSQL, le nom de
  la base de T10 (`accounts`…) sur un serveur H2. Sur PostgreSQL, **T10 la crée si le serveur ne
  l'a pas**, quand le compte a le droit `CREATEDB` ; sinon le démarrage dit de la créer ou de donner
  ce droit. Un serveur H2 décide seul : il crée la base si on l'a lancé avec `-ifNotExists`. Le
  bouton « Tester et continuer » de l'écran *Structure des bases* ne crée rien : il dit si la base existe, ou si
  T10 pourra la créer au prochain démarrage.
- **`withSchema(nom)`** — le schéma où vivent ses tables. Défaut : le nom de la base de T10. Lettres
  minuscules, chiffres et `_` ; créé s'il manque, si le compte en a le droit.

### Trois bases séparées

Chaque base de T10 a **sa propre place, son propre compte de connexion et son propre mot de passe** —
une fuite ne doit pas en ouvrir deux. Avant d'ouvrir une base, T10 la compare aux autres et refuse
le démarrage si deux d'entre elles :

- sont au même endroit (même serveur, même base, même schéma) ;
- utilisent le même compte sur le même serveur ;
- ont le même mot de passe, même sur deux machines.

La règle vaut pour toutes : les trois H2 locaux ont chacun leur fichier et leur compte généré, et
deux `DataSource` fournies qui mènent au même endroit sont refusées comme le reste. Le premier
démarrage la fait avant d'enregistrer la structure, l'écran *Structure des bases* avant de valider un déplacement.

Le schéma est créé et migré par **Flyway** à la connexion : rien à installer manuellement, et une
base PostgreSQL vide suffit.

### Borner l'attente d'un serveur absent

Avec PostgreSQL sur une autre machine, donnez à chaque base des délais de connexion et de lecture,
en secondes :

```java
        .withParameter("connectTimeout", "5")
        .withParameter("socketTimeout", "30")
```

Sans `socketTimeout`, une requête en cours quand le serveur disparaît sans fermer la connexion
(machine suspendue, réseau coupé) peut attendre très longtemps : le pilote n'a pas de délai de
lecture par défaut. Depuis le panel, les deux paramètres s'écrivent dans le champ *Paramètres* du
bloc de la base (`connectTimeout=5`, `socketTimeout=30`). Ce que voit l'utilisateur pendant une
panne : [Sécurité](03-SECURITE.md#base-de-données-indisponible).

### Exiger une connexion TLS vérifiée

```java
DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE, "db.interne", 5432, "t10", motDePasse, 2, 10, 30_000L)
        .withParameter("sslmode", "verify-full")
        .withParameter("sslrootcert", "/etc/t10/root.crt");
```

Les paramètres sont transmis tels quels au pilote, pour `H2_REMOTE` et `POSTGRESQL_REMOTE`.

- **Ignorés pour `H2_LOCAL`** : son URL porte le chiffrement du fichier, qu'un paramètre pourrait
  désactiver. Le journal le signale.
- **Jamais de secret** : une clé contenant `password` est refusée. Les paramètres sont affichés dans
  l'écran d'administration et enregistrés en clair.
- **PostgreSQL sans `sslmode=verify-ca` ou `verify-full`** : T10 démarre, mais l'écrit dans le
  journal à chaque démarrage — identifiants et données des comptes sont alors exposés à une
  interception.
- **Depuis le panel, une liste fermée** (`DbTargetRules`). Pour PostgreSQL : TLS (`sslmode`,
  `sslrootcert`, `sslcert`, `sslkey`, `channelBinding`, `gssEncMode`), délais et identification
  (`connectTimeout`, `socketTimeout`, `loginTimeout`, `cancelSignalTimeout`, `tcpKeepAlive`,
  `ApplicationName`, `targetServerType`, `readOnly`, `prepareThreshold`). Aucun pour un serveur
  H2, dont les réglages comprennent `INIT`. L'hôte n'est qu'un nom d'hôte ou une adresse IP ; le
  nom de base et le schéma ont leurs propres champs, contrôlés (le schéma n'est plus le paramètre
  `currentSchema`). Un paramètre qui nomme une classe à charger (`socketFactory`, `sslfactory`…) ou
  un fichier à écrire (`loggerFile`) exécutait du code sur le serveur depuis un navigateur. Le code de
  l'application n'est pas concerné : il configure ce qu'il veut.
- **Le mot de passe enregistré depuis le panel est scellé** dans son fichier (`SecretCipher`).

### Fournir sa propre `DataSource`

```java
public class MonRealm implements FullRealmDefinition {
    @Override public T10DbTargets databases() {
        return new T10DbTargets(
                DbTarget.of(libertyDbApi.dataSource("T10-accounts")),
                DbTarget.of(libertyDbApi.dataSource("T10-vault")),
                DbTarget.of(libertyDbApi.dataSource("T10-configuration")));
    }
}
```

T10 utilise alors les pools de l'application au lieu de construire les siens — un par base, chacun
avec son compte : libertyDbConnect, la
`DataSource` d'un conteneur, n'importe quel pool JDBC.

- **H2 ou PostgreSQL uniquement.** Le moteur est lu à la première connexion ; tout autre est refusé
  avant la moindre écriture.
- **T10 ne ferme jamais ce pool**, et les réglages de pool d'`DbConfig` ne s'y appliquent pas.
- **Un historique Flyway par base de T10** (`t10_history_accounts`, `t10_history_vault`,
  `t10_history_configuration`), qui ne se mêle pas aux migrations de l'application. Des tables de
  T10 présentes sans l'historique de leur base (une ancienne base unique, une autre installation)
  font refuser le démarrage.
- **Une base dédiée reste recommandée** : les tables de T10 (`confUser`, `userKey`…) n'ont pas de
  préfixe.
- **L'application doit le redonner à chaque démarrage.** C'est le seul cas où son code compte encore
  après le premier démarrage : la structure enregistre « fourni par l'application », et un démarrage
  où le pool manque est refusé — jamais de repli sur un H2 local.
- **L'écran *Structure des bases* peut reprendre** une telle base vers une cible gérée par T10 ;
  ensuite, le pool que l'application donne encore est ignoré.

### Une graine, au premier démarrage seulement

Ce que le realm par défaut donne dans `databases()` est une **graine** : il décide où sont les bases au
**premier démarrage**, quand rien n'est enregistré — pour chaque base, la `DataSource` fournie, sinon
l'`DbConfig` décrite, sinon le H2 local chiffré. T10 teste d'abord les trois connexions, leur
séparation et ce que les cibles contiennent (rien, ou les trois bases d'une même installation) ; un
échec refuse le démarrage **sans rien enregistrer**, et le démarrage suivant relit le code corrigé.

Ensuite, la **structure enregistrée** prévaut (`DB/structure.xml`, mots de passe scellés), et seul
l'écran *Structure des bases* la change, au redémarrage suivant. Une valeur modifiée dans le code de
l'application ne déplace plus aucune base : T10 le dit (journal, et *Système actuel des bases*) et
garde la structure. Comme pour la classe d'un realm, les valeurs du code amorcent ; à la différence
d'un realm, **il n'y a pas d'équivalent de `configId()`** : le code ne reprend jamais la
main sur les bases. Voir [Exploitation](04-EXPLOITATION.md#structure-des-bases).

La structure est décidée **à la première utilisation d'une base**, pas à l'initialisation de T10 :
sous Quarkus, T10 s'initialise avant l'observateur de démarrage de l'application. `databases()` est
lu quand le realm par défaut s'enregistre, avant que rien de T10 ne s'ouvre : tant qu'il n'est pas
enregistré, T10 ne démarre pas.

---

## Propriétés système et variables d'environnement

Ces réglages ne sont pas éditables depuis le panel — c'est le point.

| Réglage | Type | Effet |
|---|---|---|
| `T10_DATA_DIR` | variable d'env. | répertoire de données. Défaut : `%ProgramData%\project-t48\T10` (Windows), `/var/lib/project-t48/T10` (Unix) |
| `-Dt10.disabled=<raison>` | propriété | **coupe-circuit exploitant** : refuse toute authentification. Voir [Exploitation](04-EXPLOITATION.md#couper-linstallation) |
| `-Dt10.cfg.*` | propriétés | usage interne : restauration des realms après un rechargement à chaud de Quarkus (mode dev). À ne pas poser à la main |

### Le coupe-circuit en détail

`-Dt10.disabled` est lu **une seule fois**, à l'initialisation de classe. Engager comme lever exige
un redémarrage — c'est une propriété du dispositif, pas une limite : un coupe-circuit qu'on peut
lever à chaud est un coupe-circuit qu'un attaquant peut lever.

L'absence du flag est la seule chose qui vaut « levé » implicitement. Seuls `false`, `off` et `no`
comptent comme un « non » explicite. **`-Dt10.disabled` sans valeur engage le coupe-circuit** : un
exploitant pressé l'écrira ainsi, et interpréter cela comme « désactivé » serait la pire lecture
possible de son intention.

---

## Réglages qui n'existent qu'en code

Certains leviers sont volontairement absents du panel et des propriétés système.

| Levier | Appel | Pourquoi hors du panel |
|---|---|---|
| Compte admin de bootstrap | `Admin.setBootstrapAdminEnabled(false)` | son mot de passe est en clair dans le répertoire de données ; qui atteint le panel pourrait le réactiver |
| Adresse de l'admin | `adminEmail()` | détermine quelle identité est reconnue comme administrateur |
| Realm technique | `technicalRealm()` | marquer un realm hôte ainsi lui ferait perdre son compte admin et le sortirait du panel |
| Placement du menu des comptes | `VaadinMenu.setAutomaticPlacement(false)` (T10-vaadin) | décision de mise en page : le panel ne peut pas placer un composant dans les layouts de l'application |
| Durée du verrou d'urgence | `emergencyLock()` | c'est le temps pendant lequel un compte reste fermé sans administrateur ; un réglage d'écran pourrait le raccourcir pour qui a volé une session admin |

---

## Suite

- [Sécurité](03-SECURITE.md) — ce que ces réglages protègent actuellement
- [Exploitation](04-EXPLOITATION.md) — où vivent les fichiers, comment sauvegarder
