# Intégration

Comment brancher T10 dans une application hôte. Pour la liste exhaustive des réglages, voir
[Configuration](02-CONFIGURATION.md).

---

## 0. Trois artefacts

T10 est livré en trois projets Maven, **toujours à la même version** :

| Artefact | Ce qu'il apporte |
|---|---|
| `com.projectt48:T10` | le cœur : comptes, sessions, sécurité HTTP, bases, API (`com.projectt48.T10.api`) — sans Vaadin |
| `com.projectt48:T10-vaadin` | les pages de T10 en Vaadin (connexion, compte, panels), le menu des comptes, le captcha, la garde de navigation |
| `com.projectt48:T10-rest` | facultatif : la connexion et les données du compte pour les clients **hors navigateur** (CLI, applis, serveurs), sous `/t10/rest/v1` — voir [7. REST](#7-rest--les-clients-hors-navigateur) |

Une application Vaadin dépend de `T10-vaadin`, qui amène le `T10` de même version. Le cœur trouve
T10-vaadin tout seul (ServiceLoader) : rien à déclarer. Sans lui, T10 sert son API et ses servlets,
mais **aucun captcha ne s'applique** — un captcha que personne ne peut afficher bloquerait les
formulaires qu'il garde ; le démarrage le signale pour chaque realm qui en déclare un.

```xml
<dependency>
    <groupId>com.projectt48</groupId>
    <artifactId>T10-vaadin</artifactId>
    <version>0.0.202</version>
</dependency>
```

---

## 1. Déclarer un realm

Un **realm** est un domaine d'authentification. Il est identifié par une classe qui implémente
`FullRealmDefinition` — c'est cette classe qui donne son `realmId` (son nom simple), et c'est elle
que les vues référencent dans `@AccountRealm`.

```java
public final class MonRealm implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRANCE, Locale.US);
    }
}
```

T10 fournit une seule implémentation : `T10` (realm technique interne, a usage interne uniquement sans connexion ni création de compte possible)

`FullRealmDefinition` regroupe tout ce qu'un realm peut décider — **chaque méthode a un défaut**,
un realm ne déclare donc que ce qu'il veut changer :

| Interface | Ce que le realm décide |
|---|---|
| `RealmDefinition` | son identité |
| `LocaleSupport` | ses langues et sa langue par défaut |
| `RegistrationStepsSupport` | les étapes qu'une inscription doit franchir — voir plus bas |
| `ServletGuardSupport` | les servlets dispensés de `@AccountRealm`, et le JSON d'erreur |
| `PasswordPolicySupport` | la règle de mot de passe et son hachage — voir [Sécurité](03-SECURITE.md#mots-de-passe) |

Un en-tête et un pied de page autour des pages de T10 relèvent du front-end : la classe du realm
implémente en plus `ViewHeaderFooterSupport` de T10-vaadin (`com.projectt48.T10.vaadin.interfaces`),
`createHeader()` / `createFooter()` rendant chacun un composant Vaadin ou `null`.

---

## 2. Enregistrer

Ce avec quoi un realm démarre se déclare **sur sa classe**, avec tout le reste
(`RealmSettingsSupport`, dans `FullRealmDefinition`) — on ne redéfinit que ce qui diffère du défaut :

```java
public class MonRealm implements FullRealmDefinition {
    @Override public List<Locale> getAvailableLocales() { return List.of(Locale.FRANCE); }
    @Override public String instance() { return System.getenv("T10_INSTANCE"); }  // ex. "shop" : realm par défaut
    @Override public String application() { return "boutique"; }  // facultatif, realm par défaut seul : son nom dans l'historique
    @Override public String appName() { return "Mon Application"; }
}

new RealmRegister()
        .realm(MonRealm.class)
        .register();
```

`register()` est **le seul chemin** : T10 s'initialise, l'hôte garde la main sur son propre
serveur — Quarkus, Tomcat ou tout autre conteneur servant Vaadin. T10 ne démarre jamais de serveur
lui-même. Les anciens `appPref(new AppConfig(...).with…())` n'existent plus (0.0.166).

Ce que déclare la classe : `instance()`, `configId()`, `appName()`, `darkTheme()`,
`translationFiles()`, `selfRegistrationAllowed()`, `loginAllowed()`, `adminEmail()`,
`sessionTimeout()`, `accountVerificationRequired()`, `accountRequestMaxKeep()`, `emergencyLock()`,
`captcha()`. **Ce sont des valeurs de départ** (voir plus bas). Ce qui est secret ou dépend du
déploiement — les clés captcha, l'instance — se **lit à l'exécution** (variable d'environnement,
configuration de l'application) : jamais écrit en dur dans la classe.

### L'instance : l'identifiant du realm par défaut

`instance()` — `"shop"` par exemple — désigne le realm par défaut **et** nomme l'**instance** de T10 :
minuscules et chiffres, une lettre d'abord, 16 caractères au plus. Il est obligatoire — sans lui,
T10 ne démarre pas — et un seul realm le porte ; les autres n'en donnent aucun.

- **Son dossier** : `<racine T10>/shop/` tient tout ce qui est propre à l'instance (structure et
  fichiers H2 des bases, clé maîtresse, compte administrateur, audit). La racine reste
  `T10_DATA_DIR`, sinon `%ProgramData%\project-t48\T10` ou `/var/lib/project-t48/T10`.
- **Ses bases** portent l'identifiant ; celles d'une autre instance sont refusées, en nommant les
  deux. Sur un serveur, **leur nom commence par l'identifiant, obligatoirement** — le schéma sur
  PostgreSQL (la base reste libre, `t10` par défaut), la base sur un serveur H2 : `accounts` donné
  devient `shop_accounts`, `shop_accounts` reste tel quel, un nom vide devient `shop_accounts`, etc.
  Un pool de l'application (`DbTarget.of`) doit travailler dans un schéma qui commence par `shop_`,
  sinon il est refusé à sa première utilisation. Le fichier H2 local n'a pas besoin du préfixe : il
  est déjà dans le dossier de l'instance.
- **Le même identifiant, c'est la même instance**, voulu : deux applications qui le donnent
  partagent son dossier et ses bases (un T10 d'administration commun, par exemple). Pour deux
  déploiements séparés d'une même application, lisez l'identifiant dans la configuration de chacun.
- **Il ne change pas** : un autre identifiant est une autre instance — un autre dossier, d'autres
  bases. Ses données viennent d'un export (DevCenter, *Système actuel des bases*).
- **Aucun ordre imposé** : un realm enregistré avant le realm par défaut attend ; T10 ne touche à
  ses fichiers et n'ouvre ses bases qu'à l'arrivée de celui-ci. S'il n'arrive jamais, les requêtes
  attendent sur la page de démarrage et le journal dit pourquoi.

> **Passage à la 0.0.145.** Les fichiers de l'ancien répertoire commun (`DB`, `dbTargetConfig`, …
> directement sous la racine) bloquent le démarrage tant qu'ils y sont : déplacez-les dans
> `<racine>/<id>/` de l'application à qui ils reviennent, ou supprimez-les. Leurs bases reçoivent
> l'identifiant au démarrage suivant.

### La configuration est vérifiée toute seule

Rien à appeler : une configuration que T10 sait cassée ne laisse pas démarrer le serveur.

| Quand | Ce qui est vérifié |
|---|---|
| dans `register()` | ce qui est conclusif dès l'enregistrement d'un realm : realm par défaut technique et sans connexion possible, captcha déclaré sans clé, deux realms prétendant être le realm par défaut |
| fin du démarrage (`StartupEvent`, `PLATFORM_AFTER`) | qu'un et un seul realm donne une `instance()` — question qui n'a de réponse qu'une fois tous les `register()` passés |
| première navigation | filet pour un conteneur sans `StartupEvent` |

`Realms.validateConfiguration()` reste disponible pour obtenir le verdict au moment de votre choix
(il répond sans condition, là où la vérification automatique s'abstient tant qu'aucun realm hôte
n'est enregistré).

Ce qu'un administrateur peut produire depuis les écrans d'administration est **journalisé, jamais
bloquant** : refuser de démarrer sur une valeur enregistrée depuis l'application enfermerait
dehors la personne qui doit la corriger.

### Plusieurs realms

Appelez `.realm(...)` (ou `.realms(A.class, B.class)`) autant de fois que nécessaire avant
`register()`, ou appelez `register()` plusieurs fois. **Un seul** realm peut donner une
`instance()` — deux prétendants sont refusés à l'enregistrement.

### Modifier un realm déjà enregistré : `configId()`

La configuration d'un realm est **persistée à son premier démarrage**, et cette copie gagne
ensuite sur le code (c'est ce qui rend les écrans d'administration durables) : changer ce que
renvoie une méthode de la classe ne change rien à lui seul. Pour que le code reprenne la main,
**une fois**, la classe donne un identifiant de configuration :

```java
@Override public String configId() { return "2026-10-renommage"; }   // texte libre, jamais vide
```

- **`null` (défaut)** : les valeurs de la classe amorcent le realm à son premier démarrage, la
  valeur enregistrée prévaut ensuite.
- **Un identifiant jamais appliqué** à ce realm dans cette instance : au démarrage, ce qui est
  enregistré (nom, thème, création de compte, validation des inscriptions et conservation des
  demandes, connexion, durée de session, règle de mot de passe, ouverture REST, taille maximale des
  fichiers envoyés) est **remplacé par les valeurs de la classe, une fois**. Les écrans gardent
  ensuite la main, redémarrages compris.
- **Un identifiant déjà appliqué**, un ancien compris, ne l'est **jamais** une seconde fois : le
  laisser dans le code est sans risque.

La clé est le realm **et** l'instance : deux applications partageant une instance appliquent chacune
un identifiant une seule fois pour le realm, et l'historique dit laquelle (`application()`).
Les clés captcha (saisies par un administrateur, stockage distinct) et les données de comptes ne
sont pas touchées. Le realm par défaut n'est plus concerné : il se change depuis les écrans, au
démarrage suivant (voir [Configuration](02-CONFIGURATION.md)).

### L'historique de configuration

Chaque changement de configuration est écrit **une fois, par l'API**, dans la base de
configuration (`confConfigHistory`), quelle que soit son origine : les valeurs du premier démarrage
(sans identifiant), un `configId` appliqué (avec le nom de l'application), un changement fait
depuis un écran, le REST ou le code de l'application (l'auteur est le compte de la session, `code`
hors requête). Chaque ligne dit **les champs modifiés, avant → après** ; une valeur secrète (clé
captcha, secret client OIDC) est notée « modifiée », jamais conservée.

Sont concernés : les réglages du realm, la règle de mot de passe, l'ouverture REST, la taille
d'envoi, le captcha, les fournisseurs OIDC, et pour l'installation le realm par défaut du prochain
démarrage et la réparation des secrets perdus. Ces changements **ne vont plus au journal d'audit**,
qui garde les actions (exports, déplacements et imports des bases, bases délaissées, comptes,
sécurité).

Lecture : `Admin.configHistory(realmId, session)` pour un ADMIN du realm (celui du realm par défaut
voit aussi l'installation), `Admin.allConfigHistory(session)` pour un DEV. T10-vaadin les montre
sous le journal d'audit.

### Taille maximale des fichiers envoyés

Chaque realm a la sienne (*Configuration du realm*, de 1 à 16 384 Mo, 64 par défaut) :
**T10 refuse tout envoi plus grand** depuis une page du realm — le filtre la lit pour le realm de
l'onglet, quel que soit le composant (413 quand la taille est annoncée, lecture coupée sinon). Une
page la donne à son composant pour prévenir avant l'envoi :

```java
upload.setMaxFileSize(Uploads.maxBytesAsInt(realmId));   // api.Uploads : maxBytes, setMaxBytes
```

Celle du realm par défaut borne aussi les imports et exports des bases.

### Bases de données

T10 tient **trois bases** : les **comptes**, le **coffre** (empreintes et clés de chiffrement, à
part des données qu'elles protègent) et la **configuration** (réglages des realms, captcha, OIDC).
Par défaut : trois fichiers H2 locaux chiffrés, dans le répertoire de données. Pour autre chose,
une cible par base, déclarée sur la classe du **realm par défaut** (celui qui donne `instance()`) ;
un autre realm qui déclare `databases()` ou `application()` est refusé à l'enregistrement :

```java
public class MonRealm implements FullRealmDefinition {
    @Override public T10DbTargets databases() {
        return new T10DbTargets(
                new DbTarget(DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE,
                        "pg-accounts.interne", 5432, "t10_accounts", accountsPassword, 2, 10, 30_000L)),
                new DbTarget(DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE,
                        "pg-vault.interne", 5432, "t10_vault", vaultPassword, 2, 10, 30_000L)),
                new DbTarget(DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE,
                        "pg-config.interne", 5432, "t10_configuration", configurationPassword, 2, 10, 30_000L)));
    }
}
```

Une cible laissée à `null` garde le H2 local de sa base.

> **H2 : 2.6.260 au minimum.** Les versions 2.5.x perdent la dernière écriture validée quand le
> programme est tué brutalement après un moment d'inactivité. Votre application fournit H2 : T10 le
> signale au journal, en erreur, s'il trouve une 2.5.

**Chaque base a sa propre place, son propre compte de connexion et son propre mot de passe.**
Deux bases au même endroit, avec le même compte sur le même serveur, ou avec le même mot de passe,
font refuser le démarrage : une fuite ne doit pas en ouvrir deux. Trois machines sont l'idéal ; un
seul serveur suffit avec trois comptes (le schéma de chaque base porte son nom par défaut).

Le schéma est créé par Flyway à la première connexion. Pour exiger un TLS vérifié, ajoutez
`.withParameter("sslmode", "verify-full")` à l'`DbConfig`. Pour que T10 utilise un pool de
l'application — libertyDbConnect par exemple — passez-le à la place : `DbTarget.of(dataSource)`,
un pool distinct par base, dont le schéma courant commence par l'identifiant de l'instance (par
exemple `currentSchema=shop_accounts` sur PostgreSQL).

**Ce code ne compte qu'au premier démarrage.** C'est une graine : T10 teste les trois connexions,
enregistre la structure obtenue, et la garde. Le modifier ensuite ne déplace aucune base — T10 le
signale et continue sur la structure enregistrée ; une base se déplace depuis l'écran *Structure des
bases* du DevCenter, au redémarrage suivant. Seul un pool de l'application (`DbTarget.of`) est relu
à chaque démarrage, et doit l'être (voir [Configuration](02-CONFIGURATION.md#une-graine-au-premier-démarrage-seulement)).

### Protéger le coffre par un serveur de clés (0.0.189)

Facultatif. Un serveur **Prism** peut sceller la clé qui protège les secrets relisibles du coffre :
doubles authentifications, fournisseurs OIDC, captcha. Une copie des bases ne suffit alors plus
pour les lire. T10 n'a besoin d'aucune dépendance de plus : il parle à Prism par vector, mais votre
application doit avoir **BouncyCastle 1.85 au minimum** (T10 le dit à l'écran sinon).

1. Dans Prism, créez une application **pour T10 seul, dans une zone à lui** — toutes les
   applications d'une zone peuvent ouvrir ce qui y est scellé —, avec une clé hybride, et ouvrez le
   port hybride.
2. Dans T10, *Système actuel des bases* du realm par défaut : collez le fichier exporté par Prism,
   donnez l'adresse `tcp://hôte:port`, enregistrez. T10 essaie le serveur d'abord.
3. Activez la protection et **notez le code de récupération**, montré une seule fois : il ouvre le
   coffre si Prism est perdu. Sans Prism ni code, les secrets protégés sont perdus.

L'application peut aussi donner l'adresse et le secret, sur la classe du realm par défaut. C'est une
graine : elle n'est lue que si rien n'a jamais été enregistré, et n'active pas la protection.

```java
public class MonRealm implements FullRealmDefinition, KeyServerSupport {
    @Override public KeyServerSettings keyServer() {
        return new KeyServerSettings("tcp://prism.interne:9021", applicationId, zoneId, secret, zonePublicKey);
    }
}
```

Prism n'est appelé qu'au démarrage, puis toutes les heures : aucune connexion d'utilisateur n'en
dépend. S'il est en panne **au démarrage**, T10 démarre quand même ; les mots de passe marchent, et
ce qui a besoin d'un secret protégé répond « service momentanément indisponible » (503 en REST)
jusqu'à son retour. Rien n'est jamais déclaré perdu ni écrit en clair pendant ce temps.

### Envoyer des mails (0.0.191)

**Totalement facultatif.** Sans serveur d'envoi, T10 fonctionne comme avant : rien à ajouter, rien à
écrire, rien de visible pour les comptes. Avec un serveur, un realm peut confirmer les adresses, demander
un code **en plus** de la clé de secours pour un mot de passe oublié, et envoyer des alertes de sécurité.

1. Ajoutez la bibliothèque à votre application (T10 la déclare `optional`) :

```xml
<dependency>
    <groupId>org.eclipse.angus</groupId>
    <artifactId>jakarta.mail</artifactId>
    <version>2.0.5</version>
</dependency>
```

2. Dans l'espace développeur du realm par défaut, *Envoi de mails* : serveur, expéditeur, essai, realms
   servis. Rien n'est enregistré tant que l'essai n'a pas été accepté. Voir
   [Panel admin](05-PANEL-ADMIN.md#envoi-de-mails).

Pour vos propres messages, par le même serveur :

```java
if (Mail.isAvailable(realmId)) {
    MailResult envoi = Mail.send(realmId, "client@example.com", "Votre commande", texte, html);
    // envoi.outcome() : ACCEPTED, NO_SERVER, REFUSED, UNREACHABLE — jamais d'exception
}
```

L'appel attend la réponse du serveur (25 secondes au pire) : lancez-le hors de la requête si personne
n'attend le résultat. Échappez vous-même ce qui vient d'une personne dans `html`.

La classe du realm peut implémenter `MailSupport`. Tout y est facultatif :

```java
public class MonRealm implements FullRealmDefinition, MailSupport {
    // Graine : lue une fois, puis l'écran décide seul.
    @Override public MailServerSettings mailServer() {
        return new MailServerSettings("smtp.example.com", 587, MailEncryption.STARTTLS,
                "compte", motDePasse, "noreply@example.com", null);
    }
    @Override public boolean confirmedAddressRequired() { return true; }

    // La page publique où taper le code : ajoutée en lien au message. https seulement.
    @Override public String codePage() { return "https://app.example.com/login"; }

    // Votre version des messages : null = celle de T10.
    @Override public MailVersion mail(MailRequest demande) {
        return MailVersion.wrapping(ENTETE_HTML, PIED_HTML);           // les textes de T10, votre habillage
        // ou MailVersion.message(sujet, texte, html)                  // un message entier
    }
}
```

`MailRequest` donne le type de message, la langue, le code et des valeurs **déjà échappées** pour le HTML
(`name()`, `device()`…). Si votre version échoue, est vide ou oublie le code, T10 envoie la sienne et
l'écrit au journal.

**Pour vos propres pages :** `AddressConfirmation` (demander, confirmer, `isRequiredToRegister`) et
`PasswordRecovery` (`start`, `check`, `complete`). Un realm qui exige des adresses confirmées refuse
`Accounts.commitRegistration(…, session)` par `AddressNotConfirmedException` tant que le code n'a pas été
rendu, et retient à l'arrivée (`HandOffStep.CONFIRM_ADDRESS`) un compte existant qui n'a pas confirmé.

---

## 3. Protéger les vues

Toute vue de l'application **doit** porter `@AccountRealm` — une vue sans annotation fait lever une
exception à la navigation. C'est délibéré : une vue oubliée serait une vue non protégée.

exemple :
```java
@Route("factures")
@AccountRealm(valueRealm = MonRealm.class, access = PRIVATE)
public class FacturesView extends Composite<VerticalLayout> { }

@Route("remboursements")
@AccountRealm(valueRealm = MonRealm.class)
@RequiredPermission(T10Permissions.ACCOUNTS_MANAGE)   // ou "monrealm.remboursement" en mode expert
public class RemboursementsView extends Composite<VerticalLayout> { }
```

| Attribut | Défaut | Rôle |
|---|---|---|
| `valueRealm` | `DefaultRealm.class` | classe du realm ; omis, c'est le **realm par défaut** de l'application, résolu à chaque requête |
| `access` | `PRIVATE` | `PUBLIC` = accessible sans authentification |
| `anyRealm` | `false` | `true` = authentifié sur **n'importe quel** realm suffit (vues d'admin partagées). La vue s'ouvre sur le realm que suit l'onglet si la session y est connectée avec la permission exigée, sinon sur un realm où elle l'est — l'onglet suit alors celui-là |
| `bindsRealm` | `true` | persiste la classe du realm dans la session |
| `allowPendingTwoFactor` | `false` | sans effet sur une vue ; réservé aux servlets |
| `captchaExempt` | `false` | `true` = les connexions, créations de compte et vérifications de clé de secours faites par ce servlet ne passent pas par le captcha du realm ; sans effet sur une vue |

**Une seule règle d'accès, par permission (depuis 0.0.177).** Une vue ou un servlet privé exige, en plus de
l'authentification, une permission **sur le realm résolu** :

- `@RequiredPermission("…")`, posée à côté de `@AccountRealm`, quand elle est là : une permission
  de T10 (`T10Permissions`) dans les deux modes, ou une permission du realm en mode expert ;
- sinon `t10.acces`, être membre du realm, que donne le rôle `t10.membre` (l'ancien `USER`).

`requiredRoleForNoPublicAccess` a disparu : `= Role.ADMIN` s'écrit maintenant
`@RequiredPermission(T10Permissions.ACCOUNTS_MANAGE)` (ou la permission qui dit ce que la page fait),
`= Role.DEV` une permission d'installation, qui ne compte que sur le realm par défaut. Une permission
que le realm ne connaît pas, ou `@RequiredPermission` sans `@AccountRealm`, refuse le démarrage
(servlets) ou la navigation (vues), avec la raison dans le journal.

> **Un jeton d'API porte des permissions**, choisies parmi celles que le compte détient, et
> recoupées à chaque appel avec ce qu'il détient alors. Un jeton qui ne porte rien n'entre dans
> aucun endpoint privé. Le jeton « générique » d'autrefois (`GUEST`, authentifié sans pouvoir) se
> fait maintenant avec la seule permission `t10.acces` : il entre là où être membre suffit, et
> nulle part ailleurs.
>
> **Les rôles livrés s'emboîtent par leurs permissions** : `t10.admin` inclut `t10.moderateur`, qui
> inclut `t10.membre`. `t10.exploitant` (l'ancien `DEV`) reste à part : administrer l'installation
> n'est pas administrer un realm.

**Un servlet sans déclaration est refusé** à tout le monde (500, raison au journal). Un servlet public que
vous n'écrivez pas, d'une bibliothèque par exemple, se nomme dans la classe du realm : `unguardedServlets()`
par classe, `unguardedServletPackages()` par paquet, `unguardedServletNames()` par nom d'enregistrement
quand sa classe ne se retrouve pas.

> **Ce que `@AccountRealm` protège : un servlet ou une vue Vaadin, rien d'autre.** Une ressource JAX-RS, un
> contrôleur, ou une route posée directement sur le serveur de Quarkus (`@Route`, `quarkus-rest`) répond sans
> passer par le filtre de T10 : l'annotation y est sans effet, et T10 l'écrit au journal au démarrage
> (« @AccountRealm guards nothing on … »). Vérifiez l'appelant dans son code (`Auth.isAuthenticated`,
> `Permissions.has`), ou servez-la depuis un servlet.

**Servlets du conteneur.** Certains serveurs en déclarent eux-mêmes ; T10 les compte comme les vôtres, et
l'erreur du démarrage les nomme. À laisser libres dans la classe du realm, seulement si vous les rencontrez :

```java
@Override
public Set<String> unguardedServletPackages() {
    return Set.of("org.apache.catalina.servlets", "org.apache.jasper.servlet",   // Tomcat
            "io.undertow.servlet.handlers", "io.quarkus.undertow.runtime");     // Undertow, Quarkus
}
```

La protection tient au filtre HTTP de T10, qui voit chaque requête adressée à un servlet — pages, onglets
Vaadin ouverts, vos servlets. À chaque navigation, `AccountSecurityFilter` décide où elle mène (captcha, connexion, page
demandée) et déclare ce que l'onglet exige ; le filtre refuse ensuite toute requête de cet onglet
dès que l'exigence ne tient plus. Rien à écrire de votre côté : la déclaration est faite pour
chaque vue annotée — voir [Architecture](ARCHITECTURE.md#filtre-http-et-garde-de-navigation).

### Une portion de page qui dépend d'un autre realm

`RealmPortion` (T10-vaadin) pose dans une page une partie qui appartient à un autre realm que cette
page, avec ou sans permission exigée sur ce realm :

```java
add(new RealmPortion(Billing.class, () -> new InvoicesCard()));
add(new RealmPortion(Billing.class, T10Permissions.ACCOUNTS_MANAGE, () -> new RefundsCard()));
```

- **Sans connexion terminée à ce realm, rien** : le contenu n'est pas construit, rien n'en part vers
  le navigateur. Une connexion qui doit encore passer son arrivée ne compte pas
  (`Auth.holdsConnection`).
- **Une fois montrée, elle lie l'onglet à cette connexion.** Si la connexion se ferme, change de
  compte ou perd le rôle, T10 recharge l'onglet — aussitôt avec le push, à la requête suivante de
  l'onglet sinon — et la page revient sans elle. Ses boutons ne survivent pas à la connexion.
- **Tant qu'elle est montrée, l'activité de l'onglet compte aussi pour son realm** : son titulaire
  est devant l'écran.

---

## 4. Piloter depuis le code

L'API publique est faite d'**une classe par domaine**, dans `com.projectt48.T10.api`.
L'opération se lit dans l'appel : `Auth.login(...)`, `Roles.addRole(...)`.

Les méthodes qui prennent une session prennent une `HttpSession`, et elle seule : l'API ne connaît
aucun front-end. Depuis une vue Vaadin, le pont de T10-vaadin la donne :

```java
HttpSession session = VaadinSessionBridge.currentHttpSession();   // com.projectt48.T10.vaadin.api
Auth.isAuthenticated(realmId, session);
```

`VaadinSessionBridge.toHttpSession(vaadinSession)` convertit une `VaadinSession` déjà en main ;
`currentHttpSessionOrNull()` rend `null` hors d'une requête Vaadin au lieu de lever une exception.

```java
AuthResult result = Auth.login(realmId, email, motDePasse, clientIp, deviceToken, session);

switch (result) {
    case AuthResult.Success s          -> allerVersApplication(s.idUser());
    case AuthResult.ArrivalRequired r  -> passerParLArrivee(r.step());   // jamais de jeton ici
    case AuthResult.AwaitingOtp a      -> demanderCode2Fa(a.idUser());
    case AuthResult.Locked l           -> tropDeTentatives(l.retryAfterSeconds());
    case AuthResult.Blocked b          -> compteBloque(b.unblockAtEpochMs());
    case AuthResult.InvalidCredentials i -> identifiantsInvalides();
    case AuthResult.AwaitingValidation w -> inscriptionEnAttente();
    case AuthResult.LoginDisabled d    -> connexionFermeeSurCeRealm();
    case AuthResult.SystemDisabled d   -> installationDesactivee();
    case AuthResult.CaptchaRequired c  -> passerParLeCaptcha();
    case AuthResult.LinkRequired l     -> lierDepuisMonCompte();   // retour OIDC seulement
}
```

`AuthResult` est une **interface scellée** : ajouter un cas casse la compilation de tous les
`switch`, ce qui est exactement l'effet recherché sur un type qui décide d'accorder une session.
**Une version 1.x pourra en ajouter un**, annoncé dans ses notes : votre `switch` ne compilera plus tant
que vous n'aurez pas dit quoi en faire. Pour ne pas en dépendre, finissez-le par un `default` qui refuse la
connexion — jamais par un qui l'accorde.

> **Avec ou sans preuve (0.0.193).** Quand un geste existe des deux façons, le nom simple est celui qui
> **demande une preuve** — une clé de secours et la session du titulaire, ou les droits de l'administrateur
> qui agit. L'autre finit par `WithoutProof` : `Tokens.revokeWithoutProof`, `Admin.blockAccountWithoutProof`…
> Il est fait pour le code de votre application, qui a déjà vérifié qui demande.

> **Un realm inconnu est une erreur (0.0.196).** Un nom qu'aucun realm ne porte lève
> `UnknownRealmException`, au lieu de rendre les réglages du realm par défaut. Aucun nom (`null`) désigne
> toujours le realm par défaut.

> **Les refus d'un servlet protégé (0.0.196)** ont la forme de ceux de T10-rest
> ([Les appels](#les-appels)) : `application/problem+json`, avec `type`, `title`, `status` et `code`
> (`UNAUTHORIZED`, `INVALID_CREDENTIALS`, `INVALID_TOKEN`, `ACCOUNT_BLOCKED`, `FORBIDDEN`,
> `TOO_MANY_ATTEMPTS`… : les noms de `ServletDenial`). `errorBody(denial)` dans la classe du realm rend un
> autre corps, en `application/json`, si votre API a déjà le sien.

> **Un seul ordre.** Une demande d'inscription se nomme toujours par `(realmId, email, idRequest)`.

> **Aucun secret n'est rendu.** `Realms.getRealmConfig`, `Captcha.resolveConfig` et `storedConfig`,
> `Oidc.getOidcProvider` et ses listes viennent sans la clé du captcha ni le secret du fournisseur.
> `Captcha.hasSecret` et `Oidc.hasClientSecret` disent s'il y en a un.

> **`ArrivalRequired`, depuis 0.0.170 — `Success` veut dire « rien n'est dû ».** Quand la connexion
> laisse quelque chose à faire avant d'utiliser le compte (mot de passe à remplacer, clés de secours
> à noter, ordre à recueillir, étape d'inscription), T10 ne répond plus `Success` mais
> `ArrivalRequired(idUser, step, deviceToken)`, sur tous les chemins : mot de passe, code à usage
> unique, OIDC, passkey, inscription. La session est alors **connectée mais pas authentifiée**
> (état `ARRIVAL_DUE`) : `Auth.isAuthenticated` répond non, le filtre des servlets refuse
> (`ARRIVAL_DUE`, `PASSWORD_EXPIRED` d'abord si le mot de passe est en cause), T10-rest ne donne pas
> de jeton, et seules les pages de l'arrivée de T10 et la déconnexion l'acceptent ; `Arrival.done`
> la rend utilisable. Une application qui donne son propre jeton sur `Success` ne peut donc plus en
> donner un à un compte qui doit encore quelque chose, même écrite sans y penser. Une requête isolée
> (HTTP Basic) n'ouvre rien dans ce cas : elle est refusée.

> **`AwaitingValidation`, depuis 0.0.116.** Pas encore de compte : une inscription attend sa
> validation, par le titulaire de l'identité ou par le realm. Après un mot de passe, il n'est répondu
> qu'à qui tape le mot de passe déposé avec l'inscription — les autres reçoivent
> `InvalidCredentials`, dans le même temps. Le retour d'un fournisseur OIDC le répond aussi quand son
> arrivée a déposé une demande.

> **Captcha.** Si le realm a un captcha, `Auth.login` répond `CaptchaRequired` tant que la session
> ne l'a pas résolu — avant même de regarder les identifiants —, et `Accounts.registerAccount` comme
> `RescueKeys.verifyRescueKey` lèvent `CaptchaRequiredException`. Une vue, de T10 ou de l'hôte, n'a
> rien à faire : la garde de navigation montre le captcha avant la page. Un servlet appelé par un
> programme incapable d'en résoudre un déclare `@AccountRealm(captchaExempt = true)`.

> **Renouvellement de session.** Rien à appeler : T10 renouvelle lui-même l'identifiant de session
> dès qu'une session gagne des droits — connexion réussie, ou mot de passe accepté en attente du
> second facteur —, y compris quand la connexion part de vos propres vues. C'est la protection
> contre la fixation de session. Seule condition : la connexion doit avoir lieu pendant une requête
> HTTP passée par le filtre de T10, pas depuis un thread d'arrière-plan.

> **Jeton d'appareil.** `deviceToken` est l'en-tête `X-T10-Device-Token` tel que le client l'a envoyé,
> ou `null` s'il n'en a envoyé aucun. Un jeton n'est émis (`Success.deviceToken()`) qu'à un client
> qui envoie l'en-tête — une valeur quelconque, vide comprise, pour s'enrôler. Une page de navigateur
> ou un appel HTTP Basic n'en reçoit donc pas.

> **Rôles sur plusieurs realms.** Une session peut être connectée à chaque realm avec un compte
> différent. `Roles.authenticatedRealmsWithRole(session, role)` interroge chaque realm sur SON compte :
> c'est la question à poser avant d'agir sur un realm depuis un écran qui les couvre tous. Un rôle
> détenu sur un realm ne donne rien sur un autre.

> **Données personnelles.** Un export ou un effacement se **demande** (`Orders.ask`) et s'exécute à la
> connexion suivante sur le même realm (`Rgpd.export`, `Rgpd.eraseAccount`, `Rgpd.eraseIdentity`),
> après l'accord de l'application (`Events.onDataExportRequested`, `Events.onAccountErasureRequested`).
> Un effacement d'identité couvre le realm qui l'a demandé et les autres realms où cette session est
> connectée **avec le même compte** — jamais tous les realms de l'identité : elle repose sur une
> adresse email que personne n'a vérifiée.

> **Une inscription dépose une demande.** `Accounts.registerAccount` renvoie un `AccountRequest`, pas
> un identifiant de compte. `isCreated()` — le compte existe et `idUser()` le nomme ; ses clés de secours lui
> seront remises à sa première connexion, T10 les a commandées à la création. `isPending()` — la demande attend :
> l'adresse appartient déjà à une identité d'un autre realm, ou le realm valide
> ses inscriptions (`accountVerificationRequired()`). Dites-le clairement (« compte en cours de validation ») et ne
> promettez pas de compte.
>
> Une adresse s'inscrit **une fois** par realm : une deuxième inscription ne dépose rien et répond
> avec la demande déjà là (`alreadyFiled()`, `isRejected()`). L'adresse redevient libre quand cette
> demande est supprimée — au plus tard au bout de la durée maximale de conservation du realm.
>
> **Deux accords possibles, un par partie.** Une demande attend l'accord du **titulaire de
> l'adresse** quand celle-ci appartient déjà à une identité (`awaitsUser()`), et celui **du realm**
> quand il valide ses inscriptions (`awaitsAdmin()`) — les deux à la fois pour une
> adresse connue sur un realm qui valide. Chaque accord a sa colonne (`requestApprovalUser`,
> `requestApprovalAdmin`) ; celui qui n'est pas requis est donné d'office au dépôt, et c'est le
> **dernier** accord attendu, d'où qu'il vienne, qui crée le compte.
>
> Accord du realm : `Accounts.validateAccountRequest(realm, adresse, idDemande)` après votre propre
> confirmation de l'adresse (T10 n'écrit à personne sans serveur de mails), ou `Admin.validateAccountRequest(..., session)` pour
> un ADMIN du realm — l'écran de T10 est l'onglet *Inscriptions en attente* du panneau
> d'administration. Accord du titulaire : `Accounts.approveAccountRequest(realm, idDemande,
> cléDeSecours, session)`, depuis *Mon compte* → onglet *Mes realms*. Les deux renvoient l'identité
> quand le compte est créé, et **vide tant que l'autre accord manque**. Les clés de secours du compte
> créé lui sont remises à sa première connexion sur son realm, comme à tout compte.
>
> Une clé de secours est consommée par **chaque ordre** sur une demande — `approveAccountRequest`,
> `refuseAccountRequest`, `consumeAccountRequestDetails`, `reopenRefusedRequest` — et une seule : ce
> qui suit l'ouverture d'un détail (`approveConsumedAccountRequest`,
> `createAccountForConsumedRequest`) ne repaie rien.
>
> **Un refus n'expire pas, et on sait qui l'a écrit** (`refusedByUser()`, `refusedByAdmin()`). Il
> tient l'adresse hors du realm jusqu'à ce que **celui qui l'a écrit** le lève — le titulaire par
> `reopenRefusedRequest`, un ADMIN du realm par `Admin.reopenAccountRequest` : un délai voudrait dire
> que déposer contre l'adresse de quelqu'un ne coûte que de la patience. Seule une demande **en
> attente** est tenue par un délai.
>
> Un compte qui ne peut plus être créé au dernier accord (son identifiant a été pris pendant
> l'attente) ne refuse personne : la demande est **supprimée**, l'erreur est remontée à celui qui a
> donné cet accord, et l'adresse peut déposer de nouveau avec un autre identifiant.
>
> **Des clés se redemandent par reconnexion** : `Orders.ask(realm, PendingOrderType.addKey, session)`
> (compléter) ou `resetKey` (tout remplacer), remises à la connexion suivante sur la vue d'arrivée (`Orders.keysToNote`, valables seulement une fois `Orders.keysNoted` appelé ; d'ici là l'ordre les garde dans son document scellé (`PendingOrderBlob`, colonne `blobOrder`) et chaque connexion remontre les mêmes).
> `RescueKeys.regenerateRescueKeysWithoutProof(realm, idUser)` ne demande rien et reste réservée à votre code
> agissant de sa propre autorité — jamais à un écran.
>
> `Auth.consumePendingAccountRequestsNotice(session)` rend, une fois, le nombre de demandes en
> attente sur l'adresse du compte qui vient de se connecter : de quoi le dire sur votre page
> d'accueil. T10 le dit sur les siennes.

> **Compte bloqué, depuis 0.0.155.** `Blocked` n'est répondu qu'**après** un mot de passe juste : un
> mauvais reçoit `InvalidCredentials`, comme pour un compte inconnu, et n'apprend ni que le compte
> existe ni qu'il est bloqué. De même pour un jeton : `Tokens.check(jeton)` ne répond `BLOCKED`
> qu'au secret juste, `INVALID` sinon. Un servlet protégé répond alors `403 ACCOUNT_BLOCKED`, au Basic
> comme au jeton. L'anti-bruteforce compte les essais d'un compte bloqué comme les autres.
>
> **Connexion désactivée.** Un realm dont la connexion est coupée refuse aussi la passkey
> (`loginWithPasskey`) et le retour d'un fournisseur OIDC (`handleOidcCallback`) : `LoginDisabled`,
> comme pour le mot de passe.

> **Fournisseurs OIDC, depuis 0.0.156 — l'identité, pas l'adresse.** Un retour de fournisseur ouvre
> le compte que **son identité** — l'émetteur (`iss`) et le sujet (`sub`) — ouvre déjà sur ce realm
> (table `userOidcLink` de la base des comptes), quelle que soit l'adresse qu'il annonce ce jour-là.
> Sans lien :
>
> - l'adresse a déjà un compte et le fournisseur dit l'avoir **vérifiée** (`email_verified=true`) :
>   le compte est ouvert et lié ;
> - l'adresse a déjà un compte et il ne le dit pas (silence ou `false`) : `AuthResult.LinkRequired`,
>   rien n'est ouvert — le titulaire se connecte avec son mot de passe et lie le fournisseur depuis
>   *Mon compte* → *Sécurité* (`Oidc.startLinking`, mot de passe du compte ; `Oidc.unlink`, une clé de
>   secours) ;
> - l'adresse est nouvelle : le compte est créé et lié ; une inscription qui attend garde l'identité
>   avec la demande, le lien est posé quand le compte est créé.
>
> `AuthResult` gagne donc un cas : un `switch` exhaustif ne compile plus sans `LinkRequired`. Seul le
> retour d'un fournisseur le répond. Le retour de `/oidc-callback` dit aussi `Blocked`,
> `LoginDisabled` et `LinkRequired` (au lieu d'une erreur générique).
>
> **Jetons.** La vérification de l'ID token est celle de globalEncrypt-vector (`jwtVerifier`) :
> signature RS256, PS256 ou ES256 selon ce que la découverte du fournisseur annonce, émetteur,
> audience et `azp`, `exp`, `nbf` et `iat` à une minute près, `nonce`. Un ID token sans `iat` est
> refusé (OIDC l'exige). Le secret client part dans l'en-tête `Authorization` (`client_secret_basic`)
> sauf si le fournisseur ne prend que le corps. Un fournisseur enregistré avant 0.0.156 est redécouvert
> une fois, à son premier usage, et sa réponse enregistrée ; injoignable, il sert comme avant jusqu'au
> démarrage suivant.
>
> **Continuer, ou un autre compte.** Le retour réussi est noté dans la session (`Oidc.lastSignIn`) ;
> le bouton du fournisseur sur la page de connexion demande alors, **avant de partir**,
> « Continuer en tant que … » ou « Autre compte » (`buildOidcAuthorizationUrl(..., true)` envoie
> `prompt=select_account`). `/logout` le garde dans la nouvelle session du navigateur, sans le jeton.
>
> **Déconnexion chez le fournisseur** — réglage par fournisseur, **désactivé** par défaut
> (`OidcProviderRequest.withLogoutAtProvider(true)`). Activé, `/logout` termine
> T10 puis envoie le navigateur à l'`end_session_endpoint` du fournisseur, avec `id_token_hint`, et
> le fournisseur le renvoie sur `/login`. Déclarez cette adresse de retour chez lui d'abord.

> **HTTP Basic, depuis 0.0.115.** Un servlet protégé accepte toujours Basic, mais ne l'annonce plus :
> son `401` porte `WWW-Authenticate: Bearer realm="T10"` seul. Annoncé, Basic faisait ouvrir au
> navigateur sa propre fenêtre de connexion, puis rejouer ce qu'on y avait tapé à chaque requête,
> déconnexion comprise. Un client qui envoie Basic d'emblée (curl `-u`) n'est pas concerné ; un
> client qui attend le défi avant d'envoyer ses identifiants (l'`Authenticator` de `java.net.http`)
> ne s'authentifie plus, qu'il passe à un jeton.
>
> Un appel Basic qui arrive **avec une session** n'authentifie que sa requête : la session d'un
> visiteur n'est jamais connectée par une servlet. Sans session, il en ouvre une, une fois le mot
> de passe accepté seulement : un appel refusé n'en laisse aucune (`Auth.authenticateRequest`, qui
> prend depuis 0.0.155 un `Supplier<HttpSession>` appelé à ce moment-là — `() -> req.getSession(true)`
> —, ou `null` pour authentifier la requête seule). Un compte à second facteur y reçoit `403 SECOND_FACTOR_REQUIRED` — un appel seul ne peut
> pas porter le code, un jeton d'API le peut — et rien n'est noté dans la session. Un compte qui doit
> encore une étape d'inscription au realm reçoit `403 REGISTRATION_INCOMPLETE`, plus `FORBIDDEN`.

> **Base indisponible.** Une lecture en échec lève `DatabaseAccessException` au lieu de répondre
> « rien », et le filtre HTTP de T10 répond 503 avec `Retry-After`. Ne l'interceptez pas pour continuer comme si de rien
> n'était : c'est exactement ce qu'elle empêche.

### Les groupes

| Groupe | Ce qu'on y trouve |
|---|---|
| `Auth` | `login` · `verifyOtp` · `logout` · `logoutAll` · `isAuthenticated` · `getAuthenticatedRealms` · `consumeSessionExpired` · `consumeAccountBlocked` · `consumePendingAccountRequestsNotice` |
| `Accounts` | inscription : `registerAccount` · `registerAccountAndOpenSession` · `fileRegistration` · `commitRegistration` · `commitRegistrationWithoutProof` · `discardRegistration` · `signInAfterRegistration` · `checkRegistrationAllowed` · `existsByUsername` · `isFirstRun` — demandes : `validateAccountRequest` · `rejectAccountRequest` · `getAccountRequest` · `listAccountRequests` · `listAccountRequestsAwaitingAdmin` · `listRefusedAccountRequests` · `myAccountRequests` · `myPendingAccountRequests` · `approveAccountRequest` · `refuseAccountRequest` · `reopenRefusedRequest` · `consumeAccountRequestDetails` · `approveConsumedAccountRequest` · `dismissConsumedAccountRequest` · `createAccountForConsumedRequest` · `joinRealm` — compte : `getCurrentUser` · `getUserInfo` · `getUsername` · `updateUsername` · `updateUsernameWithoutProof` · `updatePasswordWithoutProof` · `verifyPassword` · `idUserForRescue` · `isRegistrationComplete` · `pendingRegistrationStep` — mot de passe : `isPasswordValid` · `getPasswordRequirements` · `getPasswordPolicy` · `getDeclaredPasswordPolicy` · `setPasswordPolicyOverride` · `resetPasswordPolicyOverride` · `getPasswordPolicyOverride` |
| `Otp` | `generateNewOtpSecret` · `generateOtpQrCode` · `verifyTemporaryOtp` · `updateTwoFactorSecretWithoutProof` · `isUseOtp` — à refaire : `demandRenewal` · `demandRenewalOfRealm` · `demandRenewalEverywhere` · `isRenewalDue` · `renew` |
| `Connections` | `list` · `listFor` · `close` · `emergencyLock` · `emergencyLockDuration` · `isEmergencyLock` — les connexions ouvertes d'un compte (*Mon compte* → *Connexions*) : les voir, en fermer une, tout verrouiller en urgence |
| `RescueKeys` | `verifyRescueKey` · `countRemainingRescueKeys` · `getRescueKeyLength` · `regenerateRescueKeysWithoutProof` (code de l'hôte seulement) |
| `Passkeys` | `isPasskeyLoginAvailable` · `startPasskeyRegistration` · `finishPasskeyRegistrationWithoutProof` · `registerPasskey` · `startPasskeyLogin` · `loginWithPasskey` · `listPasskeys` · `revokePasskey` · `revokePasskeyWithoutProof` |
| `Oidc` | `listOidcProviders` · `getOidcProvider` · `hasClientSecret` · `discoverOidcProvider` · `registerOidcProvider` · `tryProvider` (les trois avec un `OidcProviderRequest`) · `unregisterOidcProvider` · `buildOidcAuthorizationUrl` · `handleOidcCallback` · `consumeCallbackFailure` · `buildOidcProbeUrl` · `isProbe` · `handleOidcProbe` · `consumeProbeResult` — liens : `startLinking` · `isLinking` · `handleOidcLink` · `consumeLinkResult` · `myLinks` · `unlink` — session : `lastSignIn` · `signInsOf` · `endSessions` · `rememberAfterSignOut` |
| `Roles` | `getRoles` · `hasRole` · `addRole` · `removeRole` · `setRoles` · `getRoleIds` · `setRoleIds` · `addRoleId` · `removeRoleId` · `hasRoleOnAnyAuthenticatedRealm` · `authenticatedRealmsWithRole` |
| `Permissions` | `has` · `of` · `realmsWith` · `hasOnAnyRealm` · `roles` · `permissions` · `canGrant` · `roleLabel` · `permissionLabel` |
| `Realms` | `getRealmConfig` · `getAllRealmIds` · `isRealmRegistered` · `validateConfiguration` · `isSelfRegistrationAllowed` · `getCurrentRealmConfig` · `getCurrentRealmId` · `setRequestedRealm` · `setReturnLocation` · `consumeReturnLocation` · `defaultLandingPath` · `getDefaultRealmId` · `ownsGlobalSettings` · `defaultRealmRefusal` · `refusalAsDefault` · `defaultRealmCandidates` · `pendingDefaultRealm` · `chooseDefaultRealmAtNextStart` · `cancelPendingDefaultRealm` · `setSessionTimeout` · `getSessionTimeout` · `setRealmConfigOverride` · `resetRealmConfigOverride` |
| `Uploads` | `maxBytes` · `maxBytesAsInt` · `setMaxBytes` · `DEFAULT_BYTES` · `MIN_BYTES` · `MAX_BYTES` — la taille maximale des fichiers envoyés, par realm |
| `Admin` | `registerAdminAccount` · `listAccountRequests` · `validateAccountRequest` · `rejectAccountRequest` · `listRefusedAccountRequests` · `reopenAccountRequest` · `setBootstrapAdminEnabled` · `isBootstrapAdminEnabled` · `searchUsers` · `countUsers` · `getActiveBlock` · `blockAccount` · `unblockAccount` · `blockAccountWithoutProof` · `unblockAccountWithoutProof` · `canBlockGlobally` · `updateRoles` · `updateRoleIds` |
| `Prefs` | `getPreferences` · `updatePreferences` · `setDarkTheme` · `setCompactDisplay` · `setAccent` · `getAccent` · `getRealmDisplay` · `setLanguage` (chacun sans toucher aux autres) · `isCompactDisplay` · `isDarkTheme` · `getLocale` · `translate` |
| `Rgpd` | `export` · `eraseAccount` · `eraseIdentity` — chacun exécute un ordre prêt, voir `Orders` |
| `Orders` | `ask` · `withdraw` · `waiting` · `isReady` · `keysToNote` · `keysNoted` · `hasOffer` · `takeOffer` |
| `Captcha` | `isEnabled` · `resolveConfig` · `storedConfig` · `hasSecret` · `setConfig` · `resetConfig` · `markPassed` · `isPassed` · `peekChallengeTargetRealm` · `peekChallengeConfigRealm` · `clearChallenge` |
| `Tokens` | `issue` · `verify` · `check` · `list` · `revoke` · `revokeAll` — par le code de l'application : `issueWithoutProof` · `revokeWithoutProof` · `revokeAllWithoutProof` |
| `SessionRenewals` | `issue` · `renew` · `revoke` · `touch` · `isRenewalToken` · `policy` · `setPolicy` — le renouvellement des sessions sans navigateur, par jeton jamais par mot de passe (T10-rest l'appelle) |
| `Events` | les sept écouteurs — voir la section suivante |
| `T10Menu` | `accountMenu` — le menu des comptes en données, pour tout front-end ; le dessiner et agir : `VaadinMenu` de T10-vaadin, voir ci-dessous |

> **Une cérémonie reste entière.** `loginWithPasskey` et `handleOidcCallback` renvoient un
> `AuthResult` mais vivent dans `Passkeys` et `Oidc`, pas dans `Auth` : séparer `startPasskeyLogin`
> de `loginWithPasskey` couperait en deux un unique appel WebAuthn. `Auth` tient la machine à états
> mot de passe et l'état de session.

### Placer le menu des comptes

Par défaut, T10 ajoute lui-même le menu des comptes à chaque page, en superposition dans un coin.
Une application qui a sa propre navigation peut le placer elle-même :

```java
VaadinMenu.setAutomaticPlacement(false);   // à côté de register()
enTete.add(VaadinMenu.create());           // là où le menu doit vivre
```

- **Il se tient à jour tout seul** : reconstruit à l'attachement et après chaque navigation. Un
  layout qui survit aux navigations n'affiche donc jamais un état de connexion périmé.
- **Un seul menu à la fois.** Là où la page porte le vôtre, le menu flottant de T10 s'efface — même
  si votre layout est construit après son premier affichage. `setAutomaticPlacement(false)` le retire
  en plus des écrans de T10 (connexion, compte, panels), qui ne portent pas votre layout : sans cet
  appel, il y réapparaît.
- **Il reste où vous l'avez mis.** T10 le remet dans le flux de la page (`position: relative`), quoi
  que dise la feuille de style. Son apparence ouverte relève de vaadinUi : classe `is-embedded` sur
  l'élément `.menuT10`, à styler dans `menuT10Rule.css`. Sans règle dédiée, le menu s'agrandit dans
  son conteneur quand on l'ouvre.

### Clair ou sombre, habituel ou compact, couleur d'accent

Le menu de T10 porte deux interrupteurs : clair/sombre, et le **mode compact** — surfaces opaques, espacement
serré, sans les bulles de fond (la densité `COMPACT` de vaadinUi). « Mon compte » a les mêmes.
Depuis la 0.0.190, une palette y donne aussi le choix de la **couleur d'accent** : les huit de vaadinUi
(`Accent`), ou la couleur par défaut. **T10-vaadin demande vaadinUi 3.7.1 au minimum.** Pour en mettre
ailleurs :

```java
enTete.add(VaadinTheme.createToggle(), VaadinTheme.createCompactToggle(), VaadinTheme.createAccentPicker());
VaadinTheme.setToggleInMenu(false);        // à côté de register(), pour les retirer du menu
VaadinTheme.setCompactToggleInMenu(false);
VaadinTheme.setAccentPickerInMenu(false);  // une marque dont la couleur ne change pas dans le menu
```

- **Un seul état** : tous les interrupteurs, « Mon compte » et tous les onglets de la session suivent.
- **Les choix sont retenus**, l'un sans toucher à l'autre : pour le compte s'il est connecté, pour la
  session sinon. À la connexion, ceux du compte s'appliquent aussi aux pages de l'application.
- **Sans choix**, le realm décide : `darkTheme()`, `compactDisplay()`, `accent()` dans sa classe, puis
  l'écran de configuration du realm. T10 l'applique sur ses propres pages ; une vue de l'application le
  fait avec `VaadinTheme.apply(session)`.
- **Si le realm ne dit rien**, l'application décide du mode compact : `T48Theme.defaultDensity(…, COMPACT)`
  ou la propriété `vaadinui.density=compact`.
- **La couleur de l'application** se donne au démarrage, dans un `VaadinServiceInitListener` :
  `T48Theme.defaultAccent(event.getSource().getContext(), Accent.INDIGO)`. Elle vaut quand
  ni la personne ni le realm n'en a choisi une. « Mon compte » garde le choix, palette retirée ou non.
- `choose(boolean)`, `chooseCompact(boolean)`, `chooseAccent(Accent)`, `isDark()`, `isCompact()` et
  `chosenAccent()` servent à une application qui dessine
  les siens ; `addListener` la prévient d'un choix fait ailleurs.

### La page « système hors ligne »

Depuis la 0.0.199, un onglet ouvert ne garde plus à l'écran les données d'une application arrêtée. Dès que
celle-ci ne répond plus, la page d'accueil de T10, sous un bandeau « Système hors ligne », remplace tout. Il n'y
a rien à écrire. Le détail est dans [Sécurité](03-SECURITE.md#arrêt-de-lapplication).

Une application qui a déjà sa propre page hors ligne retire celle de T10 à son démarrage :

```java
VaadinPages.setOfflinePage(false);
```

Le navigateur interroge `/t10-status`, un servlet public de T10-vaadin. Avec un Tomcat embarqué, il arrive avec le
jar de T10-vaadin monté dans `/WEB-INF/lib`, comme `/logout`. S'il n'est pas joignable, T10 ne surveille rien
et les pages se comportent comme avant.

### Dessiner son propre menu des comptes
Une application qui ne veut pas du menu de T10 — ni flottant, ni intégré — lit ce qu'il contiendrait et
le dessine à sa manière. T10 fournit les lignes et ce que chaque choix fait ; l'application fournit
le dessin :

```java
VaadinMenu.setAutomaticPlacement(false);   // à côté de register() : le menu de T10 reste à l'écart

AccountMenu menu = T10Menu.accountMenu(VaadinSessionBridge.currentHttpSession());
for (AccountMenu.Group group : menu.groups()) {
    titre(group.label());
    for (MenuEntry entry : group.entries()) {
        ligne(entry.icon(), entry.label(), entry.current(),   // l'icône du realm, null pour un panel ou sans icône
                () -> VaadinMenu.open(entry),                            // ouvre, reprend ou va se connecter
                entry.canLogout() ? () -> VaadinMenu.logout(entry) : null);
    }
}
if (menu.canLogoutAll()) {
    bouton(menu.logoutAllLabel(), VaadinMenu::logoutAll);
}
```

- **Une photographie, pas un flux.** `accountMenu` décrit le menu au moment de l'appel : relisez-le
  après chaque navigation et chaque connexion (`AfterNavigationObserver`, ou à l'attachement).
  Vide (`AccountMenu.isEmpty()`) tant que T10 démarre, et quand aucun realm n'a rien à offrir —
  n'affichez alors rien.
- **Les sections ont un ordre fixe** : `ADMIN`, `DEV`, `ACTIVE`, `AVAILABLE`, quel que soit l'ordre
  des realms. Une section sans ligne est absente. `ADMIN` et `DEV` sont les panels, proposés une seule
  fois, par le premier realm où le visiteur est connecté avec le rôle ; `ACTIVE` regroupe les realms
  où il est connecté, `AVAILABLE` ceux où il peut se connecter. Un realm technique n'est jamais
  listé ; un realm dont la connexion est désactivée n'apparaît que si le visiteur y est connecté ou
  peut s'y inscrire.
- **Les textes sont déjà traduits** — le titre et les libellés de déconnexion dans la langue du
  realm où travaille le visiteur, chaque panel dans celle du realm par lequel on l'atteint.
  `MenuEntry.current()` marque le realm de la page affichée (pour `aria-current`, pas pour la
  couleur seule).
- **L'icône** se dessine avec `RealmIconView.of(entry.icon())` : un nom Font Awesome ou une image,
  à la même taille.
- **Les trois gestes** s'exécutent dans la requête Vaadin du visiteur qui a cliqué :
  `open(entry)` ouvre le panel, reprend le compte ouvert ou va à la connexion (et revient à la page
  courante ensuite) ; `logout(entry)` déconnecte d'un realm (`IllegalArgumentException` si
  `entry.canLogout()` est faux) ; `logoutAll()` déconnecte de tous.
- **Rien ici n'accorde d'accès.** Afficher ou masquer une ligne n'est que de la présentation : la
  page atteinte applique ses propres contrôles, comme pour le menu de T10.

---

## 5. Réagir aux événements

Sept points d'accroche. Les cinq premiers sont appelés de façon **asynchrone** sur des threads
virtuels : une exception levée par votre écouteur est journalisée et ne remonte jamais dans T10. Les
deux derniers sont **synchrones**, et c'est leur raison d'être : T10 attend l'accord de l'application
avant d'exporter ou d'effacer. Revenir sans exception vaut accord ; lever une exception refuse, rien
n'est fait, et la demande reste proposée à la connexion suivante.

```java
Events.onLoginSuccess((realmId, user) -> auditMetier.connexion(user.idUser()));
Events.onAccountLocked((realmId, essai, delai) -> alerter(essai.idUser(), delai));
```

`onLoginFailure` et `onAccountLocked` reçoivent, depuis 0.0.155, un `LoginAttempt` aux mêmes champs
quel que soit le chemin : `path()` (`PASSWORD`, `OTP`, `PASSKEY`, `OIDC`), `idUser()` — le compte,
dès que T10 le connaît, `null` sinon —, `identifier()` — ce qui a été présenté : le nom ou l'adresse
tapés, l'adresse envoyée par le fournisseur — et `providerId()` pour OIDC. Comptez les échecs par
`idUser()` : un mot de passe et un code faux du même compte tombent sous la même clé.

| Écouteur | Déclenchement |
|---|---|
| `onUserRegistered` | compte créé |
| `onLoginSuccess` | session accordée |
| `onLoginFailure` | identifiants refusés |
| `onAccountLocked` | seuil anti-bruteforce atteint |
| `onRoleChanged` | rôles modifiés (avec l'état avant et après) |
| `onDataExportRequested` | export demandé, avant que T10 le produise — **synchrone** |
| `onAccountErasureRequested` | effacement demandé, avant que T10 efface — **synchrone**, une fois par realm couvert |

---

## 6. Traductions

```java
Prefs.translate(realmId, I18nName.account.getValue(), "maCle", session);
```

T10 embarque actuellement quatre langues (fr, en, de, it). Pour les remplacer, fournissez vos propres
fichiers — un chemin local ou une URL. **Un fichier déclaré remplace celui de T10 en entier, pour sa
langue : il ne le complète pas.** Une clé qu'il n'a pas s'affiche donc en `[account: …]`, même si T10
la connaît. Depuis 0.0.184, T10 le dit une fois par fichier et par langue dans son journal : il
nomme les clés qui manquent, et prévient quand le fichier déclaré est introuvable et que celui de
T10 est pris à sa place. Le chargement ne crée plus de dossier.

exemple pour T10 :
```java
@Override public Map<String, String> translationFiles() {   // sur la classe du realm
    return Map.of(I18nName.account.getValue(), "https://exemple/monApp_fr_FR.properties");
}
```

exemple pour pour vos traductions :
```java
@Override public Map<String, String> translationFiles() {
    return Map.of("idTraduction", "https://exemple/monApp_fr_FR.properties");
}
```

**Les noms de vos rôles et permissions** (mode expert, `RolesSupport`) n'obligent pas à recopier le
fichier de T10 : depuis 0.0.185, `labelBundle()` donne votre propre fichier, `account` restant le repli.

```java
@Override public String labelBundle() { return "hif"; }   // hif_fr.properties, hif_en.properties…
```

**Ne codez jamais une chaîne visible en dur dans une vue.** Une clé absente d'un seul fichier de
langue s'affiche en `[account: maCle]` à l'exécution, uniquement dans cette langue — un test du
projet (`TranslationConsistencyTest`) refuse la dérive entre les cinq fichiers.

---

## 7. REST : les clients hors navigateur

`T10-rest` est un client du cœur au même titre que T10-vaadin : une CLI, une appli, un serveur se
connectent à un realm et lisent le compte, en HTTP + JSON. **Connexion et données du compte
seulement** : l'inscription, Mon compte et l'administration restent dans le navigateur. Sans
l'artefact, aucune adresse REST n'existe.

```xml
<dependency>
    <groupId>com.projectt48</groupId>
    <artifactId>T10-rest</artifactId>
    <version>0.0.202</version>
</dependency>
```

### Ouvrir un realm

Fermé par défaut. Le realm le déclare sur sa classe (`RestSupport`, dans `FullRealmDefinition`) :

```java
public final class MonRealm implements FullRealmDefinition {

    @Override
    public boolean restCapable() {
        return true;                      // amené une fois ; ensuite l'écran de T10 décide
    }

    @Override
    public Map<HandOffStep, String> handOffPages() {
        // La page où le navigateur fait chaque étape qu'un client ne peut pas faire : celle de
        // T10-vaadin, ou une page à vous. Relu dans le code à chaque démarrage.
        Map<HandOffStep, String> pages = new EnumMap<>(HandOffStep.class);
        for (HandOffStep step : HandOffStep.values()) {
            pages.put(step, VaadinPages.HAND_OFF);   // "/t10-code"
        }
        return pages;
    }
}
```

- `restCapable()` suit la règle des réglages : la valeur du code est **amenée une fois**, la valeur
  gardée prévaut ensuite, seul le panel (« Joignable en REST ») la change ; `Realms.setRestOpen`.
  Jamais pour le realm technique.
- `handOffPages()` est un branchement, pas un réglage : une étape absente est **refusée** aux clients
  de ce realm (`BROWSER_STEP_UNAVAILABLE`), et le démarrage le dit, une ligne par étape.
- Un realm qui déclare REST alors que T10-rest n'est pas installé : dit au démarrage, sans effet.

### Les appels

Base : `/t10/rest/v1/realms/{realmId}/`. Corps et réponses en JSON. Un appel portant un en-tête
`Origin` (une page web d'une autre origine) est refusé : pas de CORS, le navigateur a les pages de T10.

| Appel | Corps | Réponse |
|---|---|---|
| `POST login` | `{email, password, rememberDevice?, deviceToken?, pendingId?}` | un **état** (ci-dessous) |
| `POST login/otp` | `{pendingId, code, rememberDevice?, deviceToken?}` | un état |
| `POST login/browser` | `{method: "PASSKEY" \| "OIDC"}` | `BROWSER` |
| `POST handoff/poll` | `{pollId}` | `PENDING` / `SLOW_DOWN` (+`interval`) / `EXPIRED`, ou l'état atteint |
| `POST orders` | `{pendingId}` | `ORDERS` à nouveau |
| `POST orders/keys` | `{pendingId}` | `{keys: [...]}` — les mêmes jusqu'à ce qu'elles soient notées, aucune valable avant |
| `POST orders/keys/noted` | `{pendingId}` | `{noted: true}` |
| `POST orders/export` | `{pendingId, format?: JSON\|XML\|YAML, categories?: [...]}` | `{format, content}` (une fois) |
| `POST orders/erase` | `{pendingId, order: "eraseAccount"\|"eraseIdentity", confirm: true}` | `ERASED` |
| `POST orders/withdraw` | `{pendingId, order}` | `{withdrawn}` |
| `POST orders/done` | `{pendingId}` | un état : `OPEN`, ou `BROWSER` si des étapes d'inscription restent ; `KEYS_NOT_NOTED` (409) tant que les clés ne sont pas notées |
| `POST session/renew` | `{renewToken}` — jamais de mot de passe | un état : `OPEN` (avec le `renewToken` suivant), `OTP_REQUIRED` si le realm exige le second facteur, ou ce qui est dû d'abord ; `RENEWAL_REFUSED` (401) pour un jeton inconnu, déjà utilisé, expiré ou révoqué |
| `GET session` | — (Bearer) | `realmId, idUser, openedAt, lastActivityAt, idleSeconds, expiresAt` |
| `GET me` | — (Bearer) | le compte (`PublicUserInfo`) : `idUser, realmId, username, roles, roleIds, permissions, darkTheme, language, registrationComplete` ; `roles` sont les rôles livrés, `roleIds` tous les rôles par leur identifiant, `permissions` ce qu'ils donnent ensemble — à lire de préférence ; `darkTheme` et `language` se rabattent sur le realm quand le compte n'a rien enregistré (compte créé depuis un autre système, par exemple) |
| `GET me/address` | — (Bearer) | `{email, confirmed, available}` (0.0.191) |
| `POST me/address/request` | — (Bearer) | `{code}` : `SENT`, `LIMITED`, `OUTAGE`, `NOT_AVAILABLE` ou `NOT_NEEDED` |
| `POST me/address/confirm` | `{code}` (Bearer) | comme `me/address` ; `CODE_REFUSED` (403) |
| `POST address` | `{pendingId}` | `CONFIRM_ADDRESS` à nouveau |
| `POST address/request` | `{pendingId}` | `{code}`, comme `me/address/request` |
| `POST address/confirm` | `{pendingId, code}` | un état ; `CODE_REFUSED` (403) |
| `POST address/skip` | `{pendingId}` | un état, seulement si l'envoi vient d'échouer (`OUTAGE`) ; sinon `ADDRESS_NOT_CONFIRMED` (409) |
| `POST logout` | — (Bearer) | 204 — le `renewToken` de la session est révoqué avec elle |

Les états :

| `state` | Ce que le client fait |
|---|---|
| `OPEN` | `token` (Bearer, donné une fois), `idleSeconds`, `renewToken` et `renewUntil` si le realm renouvelle (0.0.172–0.0.173), `deviceToken` s'il l'a demandé |
| `OTP_REQUIRED` | envoie le code à `login/otp` avec `pendingId` |
| `BROWSER` | affiche `verificationUri` et `code` (ou `verificationUriComplete`), puis interroge `handoff/poll` avec `pollId` tous les `interval` secondes |
| `CONTINUE` | le captcha a été passé dans le navigateur : renvoie `login` avec le même `pendingId` |
| `ORDERS` | des ordres attendent à la connexion (0.0.171) : `keys` (des clés à noter), `offered` (export, effacements proposés une fois), `pendingId` — le client les fait par les appels `orders/…`, ou dans un navigateur avec `browser` (`code`, `verificationUri`, `pollId`… comme `BROWSER`) |
| `CONFIRM_ADDRESS` | le realm exige une adresse confirmée (0.0.191) : `pendingId`, `email`, `canSkip` — le client demande le code et le renvoie par les appels `address/…`, ou dans un navigateur avec `browser` si le realm donne une page |
| `ERASED` | un effacement confirmé par `orders/erase` : le compte et la connexion n'existent plus |

Un refus est en **RFC 9457** (`application/problem+json`) : `type` (`urn:t10:problem:…`), `code`
stable (`INVALID_CREDENTIALS`, `TOO_MANY_ATTEMPTS` + `Retry-After`, `ACCOUNT_BLOCKED`,
`SESSION_EXPIRED`, `CONNECTION_CLOSED`, `BROWSER_STEP_UNAVAILABLE`, `REALM_NOT_FOUND`…), `title` dans
la langue d'`Accept-Language`. Toute réponse a cette forme, erreur imprévue comprise (`SERVER_ERROR`). Les refus du filtre sur ces adresses (démarrage, panne de base) ont
la même forme ; le `errorBody()` du realm ne s'y applique pas.

**Derrière un proxy**, `verificationUri` est faite de l'adresse que le conteneur donne à la requête : dites-lui
de lire celle du proxy, sinon le client reçoit une adresse interne. Tomcat : `RemoteIpValve` ; Quarkus :
`quarkus.http.proxy.proxy-address-forwarding=true` avec `quarkus.http.proxy.trusted-proxies`.

### La session

Un jeton vaut **un realm**, celui de l'adresse. La session est gardée en mémoire comme celles des
navigateurs (perdue au redémarrage : le client se reconnecte), expire après l'inactivité du realm,
et suit les mêmes règles : déconnexion, changement de mot de passe, verrouillage d'urgence, blocage,
« tout déconnecter ». Elle apparaît dans **Mon compte → Connexions**, marquée « Application (REST) »
et décrite par le `User-Agent` du client — et s'y coupe.

### Le renouvellement par jeton (0.0.172, politique 0.0.173)

Une session qui finit d'elle-même (inactivité du realm, redémarrage du serveur) se renouvelle **par
jeton, jamais par mot de passe** : le client garde le `renewToken` (`t10r_…`) à la place du mot de
passe et l'envoie à `session/renew`. Ce qu'il faut savoir :

- **Désactivé par défaut**, déclaré par la classe du realm :

  ```java
  @Override public RenewalPolicy sessionRenewal() { return RenewalPolicy.enabled(7, 24); }
  ```

  Apporté une fois, comme `restCapable()` : ensuite la valeur gardée prévaut et seul le panel la
  change (interrupteur « Renouvellement des sessions REST par jeton », « Exiger le second facteur »,
  jours, heures) ; `SessionRenewals.setPolicy(realmId, policy)`. Désactiver révoque toutes les lignées
  du realm, réactiver n'en fait revivre aucune ; un `configId()` appliqué les révoque aussi.
- **Second facteur** (`requireOtp`, oui avec `RenewalPolicy.enabled`) : un compte qui en a un reçoit
  `OTP_REQUIRED` et envoie le code à `login/otp` avec le `pendingId`, comme à une connexion ; un compte
  sans second facteur renouvelle sur son jeton seul.
- **Usage unique, consommé dès qu'il est reconnu** — quoi qu'il arrive ensuite : code refusé, compte
  bloqué ou supprimé, lignée expirée. Seule la session que l'appel ouvre reçoit le suivant (`OPEN`) ;
  trop de codes refusés révoquent la lignée. Un jeton déjà dépensé qui revient est une copie : toute la lignée est révoquée et la
  session qu'elle tient est fermée — le client se reconnecte par mot de passe.
- **Les contrôles d'une connexion, sauf le mot de passe** : compte bloqué (`ACCOUNT_BLOCKED`, le
  jeton est dépensé : reconnexion par mot de passe après le blocage) ou supprimé, connexion désactivée sur le realm, kill
  switch. Ce qui est dû passe avant : ordres (`ORDERS`), étapes ou mot de passe expiré (`BROWSER`),
  jamais une session utilisable.
- **Une session par lignée** : renouveler ferme la session que la lignée tient encore.
- **Révoqué** par la déconnexion du client, par une coupure (mot de passe changé, verrouillage
  d'urgence, connexion coupée dans **Mon compte → Connexions**, où la lignée apparaît même quand
  aucune session n'est ouverte), par l'effacement du compte. Une fin d'inactivité ne la révoque pas :
  c'est à cela qu'elle sert.
- **Durée** (dans la politique) : au plus N jours depuis la connexion d'origine (1 à 365) et au plus
  N heures sans usage. L'usage compte la session tenue qui sert, pas seulement les renouvellements.
  Le réglage vaut aussitôt, lignées déjà données comprises.

Côté serveur, la lignée est une ligne de `userSessionRenewal` (base des comptes), les empreintes de
ses secrets dans le coffre : rien de ce qui est gardé ne renouvelle une session.

Seuls `session`, `me` et `logout` lisent le jeton : un ancien jeton resté dans l'en-tête ne gêne
pas la connexion qui le remplace. Une session qui doit une étape (`REGISTRATION_INCOMPLETE`) ou un
changement de mot de passe (`PASSWORD_EXPIRED`) n'atteint plus rien, sa déconnexion exceptée.

### Le jeton ailleurs que sur `/t10/rest/v1` (0.0.169)

**Le même jeton ouvre les servlets gardés de l'application** (`@AccountRealm`, non `PUBLIC`) de son
realm : le filtre de T10 le lit comme T10-rest lit le sien — règles de session, connexion, étapes
dues, mot de passe à changer — puis le servlet tourne avec la session REST comme session de la
requête (`request.getSession()`, et ce que T10 lit pour le fil). Rien à appeler : un servlet
écrit pour les navigateurs sert aussi un client REST. Un jeton d'API (`t10_…`) reste lu comme avant.

Hors filtre — un WebSocket, un code qui n'a qu'un jeton —, `com.projectt48.T10.rest.api.RestTokens` :

```java
TokenCheck check = RestTokens.verify(realmId, token);   // compte comme activité du client
TokenCheck beat  = RestTokens.peek(realmId, token);     // battement : ne garde pas la session en vie
if (check.isValid()) { String idUser = check.idUser(); long fin = check.expiresAt(); }
String token = RestTokens.bearerToken(request);         // l'en-tête Authorization: Bearer …
```

`realmId` à `null` accepte le realm du jeton (`check.realmId()` le dit). `TokenStatus` : `VALID`,
`INVALID_TOKEN`, `SESSION_EXPIRED`, `ACCOUNT_BLOCKED`, `CONNECTION_CLOSED`, `REGISTRATION_INCOMPLETE`,
`PASSWORD_EXPIRED`, `ARRIVAL_DUE`, `REALM_NOT_FOUND` (realm fermé au REST), `STARTING`, `UNAVAILABLE`. Une session
que T10 a fermée est terminée par la lecture même : son jeton cesse d'ouvrir quoi que ce soit.

Le login natif d'une application (le sien, hors T10-rest) : depuis 0.0.170, `Auth.login` ne répond
`Success` que si rien n'est dû ; sinon `ArrivalRequired`, et la session n'est pas authentifiée tant
que l'arrivée n'est pas passée. Donner son propre jeton sur `Success`, et seulement sur lui, suffit.
`TokenStatus.ARRIVAL_DUE` dit la même chose d'une session REST (en pratique, T10-rest ne donne pas
de jeton avant).

### Ce qui se fait dans un navigateur

Captcha, passkey, OIDC, mot de passe à remplacer, étapes d'inscription dues. Les **ordres en
attente** (dont les clés de secours de la première connexion) se font depuis 0.0.171 par l'API
(`ORDERS`) ou, au choix, dans un navigateur sur le code que la même réponse donne. Le client reçoit
un code de 15 caractères valable 10 minutes ; la personne l'ouvre dans n'importe quel navigateur
(page de T10-vaadin `/t10-code`, ou la vôtre via `api.HandOff`), fait l'étape **pour la session du
client**, et le navigateur finit déconnecté. Pour une page à vous : `HandOff.find`, `passCaptcha`,
`startPasskeyLogin`/`loginWithPasskey`, `oidcAuthorizationUrl`/`oidcCallback`, `lend` (arrivée).

Un client de test d'un seul fichier, sans aucun artefact T10 : `T10RestCli.java` (projet
`T10-rest-cli`).

---

## Suite

- [Configuration](02-CONFIGURATION.md) — tous les réglages .
- [Sécurité](03-SECURITE.md) — les couches de protection, et leurs limites actuelles

---

## Les étapes d'une inscription

Une inscription franchit **trois étapes**, et T10 ne sait en construire que la première.

| Étape | Qui la fait | Où elle vit |
|---|---|---|
| 1. Le compte minimaliste | T10 | une identité, des identifiants, un lien au realm |
| 2. La validation | le titulaire de l'adresse, un administrateur, ou personne | tant qu'elle n'est pas faite, il n'y a **aucun compte** — seulement un document scellé |
| 3. Les champs supplémentaires | l'application hôte | ce que vous déclarez ci-dessous |

Les étapes 1 et 2 se distinguent par **où le compte vit** : une demande en attente n'a pas de ligne
de compte du tout. Rien à déclarer de votre côté — voir
[Sécurité](03-SECURITE.md#une-inscription-dépose-une-demande-elle-ne-crée-pas-un-compte).

### Déclarer l'étape 3

```java
public final class MonRealm implements FullRealmDefinition {
    @Override
    public List<RegistrationStep> registrationSteps() {
        return List.of(
                RegistrationStep.required(ProfilView.class).titled("monAppli", "ProfilTitre"),
                RegistrationStep.optional(NewsletterView.class).titled("monAppli", "NewsletterTitre"));
    }
}
```

Le cœur ne nomme une étape que par sa classe (`RegistrationStep(Class<?> view, …)`) ; T10-vaadin
l'affiche, elle doit donc y être un composant Vaadin qui implémente `RegistrationStepView` — sinon
l'étape s'affiche en panne et le journal le dit :

```java
public class ProfilView extends VerticalLayout implements RegistrationStepView {
    @Override
    public void initialise(NewAccount account, Runnable onComplete) {
        // account.idUser() est l'identité durable : c'est à elle qu'on rattache ses données.
        // onComplete.run() quand c'est fini — et seulement là. Appelé dans initialise lui-même
        // (rien à demander à cette personne), c'est permis : l'appeler deux fois vaut une fois.
    }
}
```

**Refusé à l'enregistrement du realm, pas découvert à l'écran.** T10 ne construit jamais vos vues
pour les vérifier, mais il en lit la forme : une vue qui n'implémente pas `RegistrationStepView`,
abstraite, non publique, ou sans constructeur public sans argument (une classe interne non statique
en est une) fait échouer `register()` avec la liste de **toutes** les fautes d'un coup. Une étape
`required` mal déclarée bloquerait sinon le realm entier, et ne se verrait qu'au premier compte qui
l'atteint. La même vue déclarée deux fois à l'identique est ignorée (avertissement) ; déclarée une
fois `required` et une fois `optional`, elle est refusée — T10 ne devine pas laquelle vous vouliez.

**Le nom de l'étape dans le fil d'Ariane.** Sans titre, c'est le nom simple de la classe, dans
aucune langue. `titled(fichier, clé)` donne le texte de **votre** fichier de traductions, dans la
langue de la personne : `fichier` est la clé que vous déclarez avec
`translationFiles()` de la classe du realm (`Map.of("monAppli", "chemin/monAppli")`) (sans déclaration, la clé
est lue comme le chemin du fichier). Le fichier et la clé vont ensemble : l'un sans l'autre est
refusé.

**Complet, ou non exploitable.** Deux questions, deux réponses, et elles ne se confondent pas :

| Question | Réponse | Qui la pose |
|---|---|---|
| Le compte est-il **exploitable** ? | oui quand toutes les étapes `required` sont franchies | les pages, servlets et endpoints à jeton, et `Accounts.isRegistrationUsable` |
| Reste-t-il **quelque chose à proposer** ? | oui tant qu'une étape déclarée, `optional` comprise, n'a pas été répondue | l'écran de complétion, et `Accounts.isRegistrationComplete` |

Tant qu'une étape `required` est due, le compte n'atteint rien de privé sur ce realm : ni page, ni
servlet, ni endpoint répondant à un jeton. T10 renvoie vers l'écran qui enchaîne les étapes,
exactement comme il renvoie vers le second facteur.

Une étape `optional` ne bloque rien, mais elle est **proposée une fois** : après les obligatoires,
l'écran la montre avec un bouton **Passer cette étape**. La finir et la passer sont la même chose
pour T10 — elle est répondue, et ne revient plus. Un bouton de passage n'existe jamais sur une
étape `required`.

Il y a une **porte de sortie** : cet écran porte un bouton de déconnexion. Quelqu'un qui ne veut pas
donner ce qu'on lui demande doit pouvoir partir — le compte reste inutilisable, mais rester bloqué
sur un écran n'est pas la même chose que choisir de ne pas finir.

**Ce que T10 stocke** : rien de vos données. Une ligne par étape répondue — finie ou passée —,
identifiée par le nom de classe de la vue. Ce que vous collectez reste chez vous, dans vos tables.
Renommer la vue redemande son étape — rien d'autre ne peut dire si l'ancienne question et la
nouvelle sont la même.

### Une étape franchie ailleurs

Un compte peut avoir répondu à votre question **sans passer par l'écran** : créé par votre propre
code (`Accounts.registerAccount`, une importation), ou existant déjà quand vous avez commencé à
déclarer l'étape — administrateurs compris. T10 ne peut pas le deviner ; vous le lui dites :

```java
// Une étape précise, identifiée par sa vue : faux si l'identité n'a pas de compte sur ce realm.
Accounts.completeRegistrationStep(realmId, idUser, ProfilView.class);

// Toutes celles que le realm déclare ; rend combien viennent d'être enregistrées (0 : rien à faire).
int n = Accounts.completeRegistration(realmId, idUser);
```

Les deux sont **idempotentes** et ne touchent que ce compte sur ce realm. Une vue que le realm ne
déclare pas lève `IllegalArgumentException` : c'est une faute de frappe, pas un « rien à faire ».

T10 n'offre **pas** de « tout marquer fait pour ce realm » : appelé à chaque démarrage, il
annulerait l'étape pour les comptes qui n'ont pas encore répondu. Parcourez vos propres comptes,
une fois, au moment où vous commencez à exiger l'étape.

### Demandez avant de décider

Un compte **existe avant d'être exploitable**. T10 lui refuse tout ce qui est privé sur son realm,
mais votre code, lui, voit un compte d'apparence ordinaire. S'il en tire une conclusion de son côté
— écrire une ligne, ouvrir un droit, considérer l'inscription faite —, il accorde ce que T10 refuse.

Posez la question :

```java
if (!Accounts.isRegistrationUsable(realmId, session)) {
    // Une étape obligatoire n'est pas franchie : ne rien accorder ici — ce que T10 fait lui-même.
    Accounts.pendingRegistrationStep(realmId, idUser)   // pour nommer la prochaine étape due
            .ifPresent(step -> …);
}
```

Deux méthodes, deux questions (voir le tableau plus haut) :

- `isRegistrationUsable` : les étapes **obligatoires** sont franchies. C'est la question de l'accès,
  celle des servlets et des jetons ; c'est la bonne pour un code qui n'a pas d'écran à montrer.
- `isRegistrationComplete` : **plus rien n'est à proposer**, facultatives comprises. Elle est vraie
  exactement quand `pendingRegistrationStep` est vide, et `PublicUserInfo.registrationComplete()`
  dit la même chose — la réponse voyage avec le compte, là où on lit le compte.

Un realm qui ne déclare aucune étape répond `true` aux deux : il n'y a rien à devoir.

> **Où passe la frontière.** T10 garantit **l'accès** — rien de privé n'est atteignable tant que
> votre étape n'a pas dit « fini » — et il garantit que **sa réponse est vraie** : l'API ne décrit
> pas comme utilisable un compte qu'il refuse par ailleurs. Il ne garantit pas **vos données** :
> `onComplete.run()` est votre parole, et T10 n'a aucun vocabulaire pour vérifier vos tables.
>
> Écrire le compte en dernier, après vos étapes plutôt qu'avant, n'y changerait rien : ce serait
> encore votre code qui dirait quand l'écrire. Cela déplacerait le moment, pas l'autorité. C'est
> pourquoi T10 ne le fait pas — la garantie qu'on en attendrait n'existe pas.

> **Remplace `AccountCreationSupport`, supprimée en 0.0.85.** L'ancienne interface rendait un
> composant : savoir si un realm avait une étape exigeait d'en construire une, donc l'étape ne
> pouvait qu'être **proposée**, jamais exigée. Et elle n'était appelée que par la page de
> connexion — les trois autres façons dont un compte naît ne passaient pas par elle : l'arrivée
> par un fournisseur d'identité, la validation d'une demande de compte, et le fait de se donner un
> compte sur un realm de plus. Ces comptes existaient, se connectaient, et n'avaient pas ce que
> l'hôte avait déclaré nécessaire.
>
> **Ajouter une étape `required` à un realm en service** rend incomplets tous ses comptes existants
> jusqu'à ce qu'ils la franchissent. C'est la règle qui fait ce qu'elle dit : l'hôte vient de
> déclarer que ses comptes ont besoin de quelque chose qu'ils n'ont pas.
