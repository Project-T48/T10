# Sécurité

Ce que T10 protège, comment, et — plus important — ce qu'il ne protège pas.

---

## Les couches, dans l'ordre où elles s'appliquent

Une tentative de connexion par mot de passe traverse ces portes dans cet ordre. La première qui
refuse arrête tout.

| # | Porte | Refuse quand |
|---|---|---|
| 1 | **Coupe-circuit** | l'exploitant a posé `-Dt10.disabled` |
| 2 | **Captcha** | le realm en exige un et la session ne l'a pas résolu |
| 3 | **Limite de débit IP** | plus de 20 tentatives en 60 s depuis cette IP |
| 4 | **Blocage de compte** | un administrateur a bloqué ce compte, ou l'hôte a coupé le compte de bootstrap |
| 5 | **Anti-bruteforce** | trop d'échecs récents sur cet identifiant |
| 6 | **Vérification du secret** | mot de passe invalide |

L'ordre compte : le coupe-circuit est en premier parce que son intérêt est précisément de ne pas
atteindre le code dont la faille a motivé son engagement.

**Le blocage n'est annoncé qu'après la preuve** (depuis 0.0.155). « Compte bloqué » se lit après le
bon mot de passe, une passkey reconnue, le retour d'un fournisseur ou le bon secret d'un jeton d'API
(`ServletDenial.ACCOUNT_BLOCKED`, 403). Avant cela, un compte bloqué répond comme un autre : connaître
une adresse n'apprend pas qu'elle est bloquée.

---

## Mots de passe

**Exigences par défaut** : 14 caractères minimum, une majuscule, une minuscule, un chiffre, un
caractère spécial parmi `@$!%*?&#_+=^§-`.

**La règle appartient au realm.** Elle se redéfinit en implémentant `PasswordPolicySupport`
(inclus dans `FullRealmDefinition`, tout a un défaut) :

```java
public class MonRealm implements FullRealmDefinition {
    @Override public int passwordMinLength()          { return 20; }
    @Override public boolean passwordRequiresDigit()   { return false; }
    @Override public String passwordSpecialCharacters(){ return "._-"; }   // "" = aucun exigé
    @Override public enumLevel passwordHashLevel()     { return enumLevel.critical; }
    @Override public enumTypeHash passwordHashType()   { return enumTypeHash.PBKDF2; }
}
```

Quatre conséquences valent d'être connues :

- **la règle s'applique à l'écriture, jamais à la vérification.** Durcir la règle ne verrouille
  personne dehors : un compte existant n'est jamais rejugé, la nouvelle règle vaut à partir de son
  prochain changement de mot de passe ;
- **le hachage suit la même logique.** Chaque hash stocké porte le niveau et l'algorithme avec
  lesquels il a été fabriqué, donc relever `passwordHashLevel()` ne coûte son compte à personne —
  ça coûte du CPU à la connexion, et c'est le but ;
- **le générateur obéit à la règle.** Le mot de passe du compte admin de bootstrap et celui d'un
  compte fédéré (OIDC) sont produits contre la politique du realm, jamais contre une règle figée :
  un realm ne peut pas se retrouver avec un mot de passe généré que sa propre règle refuse ;
- **le message affiché est construit à partir de la règle vivante**, dans la langue du visiteur
  (`Accounts.getPasswordRequirements(realmId, session)`) — il n'existe nulle part une copie de la
  règle à oublier de mettre à jour.

**L'administration peut durcir, jamais affaiblir.** L'écran *Configuration realm* du panel expose
la longueur minimale, les classes exigées et le niveau de hachage ; chaque valeur est fusionnée
avec celle du code en gardant **la plus stricte** (`EffectivePasswordPolicy`). Rien qui parte du
navigateur ne peut retirer une exigence écrite par le développeur — et c'est la fusion qui le
garantit, pas la validation du formulaire, donc un fichier modifié à la main ne le peut pas non
plus. L'inverse est aussi vrai : si le code durcit plus tard au-delà de ce qu'un administrateur
avait réglé, le code reprend la main tout seul, sans migration.

Une seule valeur n'est pas négociable : `passwordMinLength()` en dessous de **8** (minimum du NIST
SP 800-63B) fait **refuser le démarrage** plutôt que d'être corrigé en silence. Tout le reste, y
compris n'exiger aucune classe de caractères, est le choix du realm : c'est la longueur qui porte
l'entropie, et une règle qu'on ne peut respecter sans écrire le mot de passe sur un papier ne
protège rien.

**Rotation obligatoire.** `passwordRotation()` (ensemble fermé : aucune, 30, 60, 90, 180 ou
365 jours), durcie depuis le panel comme le reste : la plus courte des deux s'applique. Elle se
contrôle **à la connexion par mot de passe**, et là seulement : ni une passkey, ni un fournisseur
OIDC, ni un jeton d'API ne la déclenchent. Il n'y a pas de préavis, et le délai d'un compte dont la
date est inconnue part de sa prochaine connexion. Deux gestes s'y ajoutent, dans *Gestion des
utilisateurs* : la demande pour un compte, et l'urgence pour tout le realm, qui concerne aussi
l'administrateur qui la déclenche. Tous deux ferment les connexions concernées.

Le remplacement passe par l'écran *Avant de continuer* et reprend le chemin du mot de passe perdu :
**une clé de secours, toujours**, puis un nouveau mot de passe, différent de celui qu'il remplace (il
n'y a pas d'historique des anciens). Rien d'autre n'est atteignable d'ici là. **Un compte sans clé
de secours restante reste bloqué** : aucune réparation par un administrateur n'existe pour ce cas,
c'est voulu. Un accès HTTP Basic expiré reçoit `403 password_expired` ; un client REST passe par le
navigateur (`HandOffStep.PASSWORD_ROTATION`) et doit se reconnecter ensuite.

**Stockage** : PBKDF2, niveau `high` par défaut, via globalEncrypt. Le hash n'est jamais dans la
ligne utilisateur — il est éclaté sur **trois emplacements** :

| Table | Contenu |
|---|---|
| `confUserRealm` | l'`idHash` seul — une référence, aucune matière |
| `confHashValueVault` | `idHash` → la valeur hachée |
| `confHashParameterVault` | `idHash` → sel, niveau, algorithme (JSON), compteur de vérifications |

Rejouer un hash exige donc de réunir trois tables. Une fuite partielle ne suffit pas.

**Réhachage automatique** : toutes les 15 vérifications réussies, l'entrée est réhachée sur place —
nouveau sel, nouvelle dérivation, **même `idHash`** (immuable, il est référencé ailleurs) — et le
compteur repart à zéro. Un mot de passe très utilisé ne reste donc pas éternellement sur le même
sel.

**Normalisation du temps de réponse** : une authentification contre un email inconnu exécute quand
même un hachage factice, pour que la durée ne distingue pas « email inconnu » de « mot de passe
faux ». Même logique côté API : `login()` renvoie exactement `InvalidCredentials` dans les deux
cas — sinon le formulaire devient un oracle d'énumération de comptes. Seule exception, voulue : un
compte bloqué (voir plus haut).

---

## Anti-bruteforce

Attente par identifiant : **2 secondes** après le premier échec, doublée à chaque suivant, plafonnée à **5 minutes**, remise à
zéro après **15 minutes** sans tentative.

La clé est l'identifiant (`login:REALM:email`), pas l'IP — un attaquant qui change d'IP à chaque
essai reste ralenti sur le compte visé. L'écran *Surveillance sécurité* liste les clés sous
verrouillage **sur le realm administré** et permet de les lever.

Chaque connexion refusée est écrite **une fois** dans le journal de T10 (canal `Auth`), par l'API,
quel que soit le chemin : navigateur, REST, requête isolée. Sont couverts le mot de passe, le second
facteur, la passkey, le fournisseur OIDC et le jeton de renouvellement. La ligne donne :
- le realm ;
- le moyen et le canal (par exemple `REST — client`) ;
- la raison : identifiants invalides, compte bloqué, trop d'essais, compte en attente de
  validation, connexion fermée sur le realm, compte du fournisseur non lié ;
- l'identité quand elle est connue, ou « unknown address ».

Elle ne contient jamais l'adresse, le mot de passe, le code ou le jeton. Un compte bloqué ou trop
d'essais s'écrivent en avertissement, le reste en information.

Côté T10-rest, un jeton de session refusé est écrit lui aussi, avec le statut que reçoit le
client (`SESSION_EXPIRED`, `CONNECTION_CLOSED`, `ACCOUNT_BLOCKED`) et l'état de la session. Un
jeton inconnu du serveur (`INVALID_TOKEN`) s'écrit au niveau `config`, car un client peut le
présenter en boucle.

---

## Limitation de débit par IP

Fenêtre fixe de 60 secondes, **20 tentatives** en régime strict, **100** en régime assoupli.

Le régime assoupli s'applique quand la requête porte un jeton d'appareil reconnu : un poste connu
n'a pas à subir le même plafond qu'un visiteur anonyme. Cette reconnaissance **assouplit
uniquement le plafond** — elle ne remplace jamais la vérification du mot de passe.

**Aucune IP n'est jamais écrite en clair, nulle part.** Une IP est réduite à un HMAC-SHA256 dès
qu'elle entre dans `IpRateLimiter`, sous une clé secrète qui :

- est générée au démarrage et ne quitte jamais la JVM,
- est **remplacée toutes les 24 heures**, ce qui rend les anciens condensats définitivement
  ininterprétables,
- n'est jamais persistée — un redémarrage la renouvelle aussi.

Rien n'atteint le disque. Le compteur vit en mémoire et disparaît avec le processus. Une adresse IPv6
compte par son réseau (/64) : en changer d'une unité ne donne pas vingt nouveaux essais.

**Derrière un proxy**, l'adresse vue est celle du proxy : tout le monde partagerait le même compteur. T10
ne croit `X-Forwarded-For` que d'un proxy nommé, par la propriété Java `t10.trustedProxies` ou la variable
`T10_TRUSTED_PROXIES` (adresses ou réseaux, séparés par des virgules) :

```
-Dt10.trustedProxies=10.0.0.5,192.168.10.0/24
```

Sans ce réglage, l'en-tête est ignoré : n'importe qui peut l'écrire. Sont limités ainsi la connexion, le
code du second facteur, la passkey, la clé de secours, le renouvellement, le code navigateur, la réponse
au captcha et l'émission des défis ALTCHA.

---

## Requêtes venues d'un autre site

Un formulaire ou un script d'un autre site peut faire envoyer au navigateur du visiteur une requête avec
sa session. Le filtre HTTP la refuse (`ServletDenial.CROSS_SITE`, 403) pour tout servlet gardé : il lit
`Sec-Fetch-Site`, ou `Origin` pour un navigateur ancien. Les lectures (GET, HEAD) passent : un servlet ne
doit rien changer sur un GET. Un appel qui porte un jeton (`Authorization: Bearer`) n'est pas
concerné ; un mot de passe Basic, qu'un navigateur peut rejouer seul, l'est.

Un servlet fait pour être appelé d'ailleurs le déclare :
`@AccountRealm(allowCrossSite = true)`. `/logout` suit la même règle : un autre site ne peut pas
déconnecter le visiteur.

---

## Reconnaissance d'appareil, sans cookie

Les secrets tirés au hasard (jeton d'appareil, d'API, de renouvellement) sont gardés sous un condensat
SHA-256 salé : personne ne les a choisis, il n'y a rien à deviner, et une vérification ne coûte pas une
dérivation lente. Les anciens, dérivés comme un mot de passe, restent acceptés.

En-tête HTTP `X-T10-Device-Token`, injecté par le client. Le jeton est **à usage unique** : il est
rotationné à chaque connexion réussie, et le nouveau est renvoyé dans l'en-tête de réponse.

**Seul un client qui envoie l'en-tête reçoit un jeton** — une valeur quelconque, vide comprise, pour
s'enrôler. Une connexion sans l'en-tête, page de navigateur ou appel HTTP Basic, n'en reçoit aucun :
elle ne saurait pas le conserver, et en émettre un à chacune coûtait un hachage et une ligne en base
à chaque fois. Au plus **10 appareils** par compte et par realm : au-delà, les plus anciens sont
oubliés, avec leur haché.

Un mot de passe faux ne consomme jamais le jeton — seul un succès déclenche la rotation. Sans quoi
un attaquant pourrait invalider l'appareil légitime d'un utilisateur en échouant volontairement.

---

## Sessions

**Rotation à l'authentification.** L'identifiant de session HTTP est renouvelé dès qu'une session
gagne des droits : connexion réussie par mot de passe, OTP, passkey, OIDC ou Basic, et mot de passe
accepté en attente du second facteur. C'est la protection contre la fixation de session. T10 le
fait lui-même (`changeSessionId()`), y compris quand une application hôte appelle `Auth.login()`
depuis ses propres vues, pourvu que la connexion ait lieu pendant une requête HTTP passée par son
filtre. Hors requête — depuis un thread d'arrière-plan —, l'identifiant ne peut pas être renouvelé,
et le journal le signale.

**Expiration par inactivité.** Configurable par realm, et chaque realm expire seul, sur **sa propre
activité** : travailler sur les pages d'un realm ne garde pas un autre realm ouvert — voir
[Configuration](02-CONFIGURATION.md#sessiontimeout--jeu-fermé). Vérifiée avant chaque requête,
Vaadin comme servlet : un realm arrivé à échéance est fermé avant que la requête soit traitée.
Une page déjà ouverte dont le realm n'est plus connecté est refusée par le filtre HTTP à sa
requête suivante — l'action n'est pas exécutée, la page se recharge vers la connexion. La durée
tenue par le conteneur (la plus longue des realms connectés) est réappliquée à chaque requête :
elle suit les realms ouverts et les changements faits par un administrateur.

**Blocage en cours de session.** Un compte bloqué par un administrateur ne l'est pas seulement à la
prochaine connexion : le filtre HTTP le déconnecte à sa requête suivante, dans la minute. Un rôle
retiré s'applique de même aux pages ouvertes qui l'exigeaient.

**Compte supprimé en cours de session.** Une session encore ouverte sur un compte supprimé
ailleurs — par son titulaire depuis un autre navigateur, ou par un effacement — est fermée à sa
requête suivante, avec le message « session expirée ».

**Les connexions d'un compte, entre les mains de son titulaire.** *Mon compte* → onglet
*Connexions* liste, pour le realm affiché, chaque navigateur ou appareil connecté avec ce compte :
appareil déclaré (« Firefox · Windows · fr-FR »), ouverture, dernière activité, et la mention
*Cette connexion*. Aucune adresse IP n'est conservée.

- **Couper une connexion** la ferme aussitôt : ses onglets à push se rechargent sur la connexion,
  qui dit pourquoi. Cela **consomme une clé de secours** — qui tient une session volée n'en a pas,
  et ne peut donc pas éjecter le titulaire, alors que le titulaire peut l'éjecter, lui.
- **Le verrou d'urgence** coupe toutes les connexions du compte à ce realm, celle qui le pose
  comprise, puis le bloque pour la durée choisie par le développeur
  (`emergencyLock()` de la classe du realm, un jour par défaut). Une clé de secours, après confirmation. Le
  titulaire **ne peut pas le lever** : un administrateur du realm le peut (*Gestion des
  utilisateurs* → *Débloquer*, où il apparaît comme « Verrou d'urgence »), sinon la durée y met
  fin. Pendant ce temps, le compte est refusé partout : mot de passe, second facteur, OIDC,
  passkeys, jetons d'API. Ce realm seulement : le verrou se pose realm par realm.
- **Changer de mot de passe coupe toutes les autres connexions** du compte à ce realm, toujours,
  sans réglage — par la récupération (clé de secours) comme par `Accounts.updatePasswordWithoutProof`. La
  session qui fait le changement, s'il y en a une, reste ouverte.

Le registre des connexions est **en mémoire, par serveur** : le tableau ne montre que les
connexions de ce serveur, et le bouton *Couper* ne vise qu'elles. Une coupure de toutes les
connexions (verrou, mot de passe) est en revanche **datée en base** (`connectionsCutAt`) : toute
session ouverte avant cette date est fermée à sa requête suivante — dans la minute sur un autre
serveur, le même délai que pour un blocage —, et après un redémarrage qui aurait restauré les
sessions.

> Un administrateur qui pose un verrou d'urgence sur son propre compte s'enferme dehors comme
> n'importe qui : si c'est le seul administrateur du realm, rien ne lève le verrou avant sa fin —
> et rien du tout si le développeur a choisi `PERMANENT`.
>
> De même pour un compte plus fort que tous les autres, comme l'administrateur initial : un simple
> administrateur ne lève pas le blocage de plus fort que lui. Il reste la fin du verrou, ou le code de
> l'application : `Admin.unblockAccountWithoutProof(realm, idUser)`.

**Push : le WebSocket pur est refusé.** Avec `@Push(transport = Transport.WEBSOCKET)`, les
messages du navigateur passent par le websocket et échapperaient au filtre HTTP. Déclaré sur
l'AppShell, T10 refuse de démarrer ; posé en code sur un onglet, cet onglet est fermé avec une
erreur dans le journal. `WEBSOCKET_XHR` (le défaut de Vaadin) et `LONG_POLLING` fonctionnent.

**Captcha exigé par l'API.** Quand un realm a un captcha, il n'est pas seulement affiché avant les
pages : `Auth.login` (résultat `CaptchaRequired`), `Accounts.registerAccount` et
`RescueKeys.verifyRescueKey` (exception `CaptchaRequiredException`) le vérifient eux-mêmes, avant
de regarder le moindre secret. Un formulaire de l'hôte ou un client HTTP ne passe donc pas à côté.
Ne sont pas concernés : la connexion par passkey ou OIDC, sans secret à deviner ; la vérification
d'une clé de secours depuis une session déjà connectée ; le code qui tourne hors de toute requête
HTTP. Un servlet appelé par un programme incapable de résoudre un captcha le déclare :
`@AccountRealm(captchaExempt = true)`.

### Arrêt de l'application

Depuis la 0.0.199, un arrêt déconnecte tout le monde et cache ce qui était à l'écran.

- **À l'écran.** Chaque onglet demande à l'application, toutes les 3 secondes, si elle répond. Sans réponse, le
  navigateur remplace la page par la page d'accueil de T10 et son bandeau « Système hors ligne ». Elle est
  envoyée d'avance avec chaque page, puisque plus personne ne pourrait la servir à ce moment-là. Le navigateur
  ralentit les onglets cachés : ceux-ci vérifient dès qu'on les regarde.
- **Au retour, sans redémarrage** (coupure réseau, veille). Avant 2 minutes, la page est rendue telle quelle,
  saisie comprise. Ensuite, son contenu a été retiré du navigateur : elle est rechargée, et le serveur décide
  entre la page et la connexion.
- **Au retour, après un redémarrage.** La page se recharge et la connexion est redemandée, même si le conteneur
  avait conservé les sessions. La page de connexion en donne la raison et ramène ensuite à la page demandée.
- **Garder les sessions**, par realm : `sessionKeptOnRestart()`, puis l'écran *Configuration globale du domaine*. Cela
  ne vaut que si l'arrêt a duré moins de 2 minutes **et** si le conteneur conserve les sessions (Tomcat le
  fait si on le lui demande, au cours d'un arrêt propre).

Pendant les 2 premières minutes, le contenu caché reste dans la mémoire du navigateur : c'est ce qui permet de le
rendre. La surveillance n'envoie pas le cookie de session et ne compte pas comme une activité. Un proxy qui
exige sa propre authentification sur `/t10-status` la désactive. Les clients REST et leurs jetons ne changent pas.

### Le cookie de session porte le nom de l'application

Un navigateur garde les cookies par nom d'hôte, **sans tenir compte du port**. Jusqu'à la 0.0.199, deux applications
ouvertes sur `localhost` posaient toutes deux `JSESSIONID` : chacune effaçait la session de l'autre, et leurs pages
(connexion comprise) se rechargeaient seules, déconnectées.

Depuis la 0.0.200, T10 nomme ce cookie `T10_SESSION_<empreinte>` au démarrage, et le rend illisible par les scripts
de la page (`HttpOnly`). L'empreinte vient du dossier de lancement, du programme, de `T10_DATA_DIR`, du chemin
de l'application et des packages de ses pages : elle ne change pas d'un démarrage à l'autre. Si l'un d'eux
change, les visiteurs se reconnectent une fois.

Un nom choisi par l'application passe avant, qu'il vienne du `web.xml`, de `Context.setSessionCookieName` (Tomcat)
ou de `getSessionCookieConfig().setName` dans un `ServletContextListener`. Choisissez-en un si un répartiteur de
charge lit `JSESSIONID`, ou pour lancer deux fois la même application sur la même machine depuis le même dossier.

---

## Deux preuves, et elles ne s'échangent pas

Quand un compte décide quelque chose **sur lui-même**, T10 lui demande une preuve. Il y en a deux, et
le choix entre elles n'est pas une question de confort.

### Preuve par clé de secours — `RescueKeys`

Une clé à usage unique, dépensée maintenant, pour quelque chose qui arrive maintenant : régler une
inscription déposée sur votre adresse, révoquer un jeton, changer d'identifiant, poser ou révoquer une
passkey. Chaque geste en coûte une, et les clés s'épuisent — c'est le principe, et c'est pourquoi en
manquer doit rester sans gravité.

### Preuve par reconnexion — `Orders`

Le compte demande, et la réponse lui est remise à sa **prochaine connexion**. Rien ne se produit dans
la session qui demande.

> **Pourquoi la seconde existe.** Une clé de secours est une chose qu'il faut vous avoir remise. Un
> compte né d'une première arrivée par fournisseur d'identité n'en a jamais reçu : T10 lui a généré
> un mot de passe que personne n'a jamais vu. Il ne pouvait donc rien prouver, n'obtenait aucune
> clé — et ne pouvait pas non plus en poser un, cela coûte une clé. Il était fermé à double tour,
> définitivement et en silence.
>
> La preuve n'a jamais été le mot de passe, ni la clé. C'est l'**authentification**, sous la forme
> dont le compte dispose : un mot de passe, un fournisseur, une passkey. Toutes finissent au même
> entonnoir, donc toutes paient.

Trois règles tiennent ce second bloc :

- **Demander n'accorde rien.** L'ordre est une requête, la reconnexion est ce qui paie. Ce qu'une
  session peut récolter est relevé à son ouverture ; un ordre déposé pendant cette session n'y est
  pas, sinon une session laissée ouverte redeviendrait un moyen d'obtenir des clés.
- **Un ordre n'est pas transitif.** Il nomme le realm depuis lequel il a été demandé, et seul ce
  realm l'exécute. Les realms n'exigent pas la même chose de qui s'y connecte : un ordre récoltable
  partout laisserait le plus permissif payer l'exigence du plus strict.
- **Demander n'est pas révoquer.** Les clés actuelles restent valables jusqu'à la remise du nouveau
  jeu — sinon qui échoue ensuite à se reconnecter se retrouverait sans rien.

---

## Ce qui passe par le mail

Seulement sur un realm qui a un serveur d'envoi ([Envoyer des mails](01-INTEGRATION.md#envoyer-des-mails-00191)).

- **Une boîte mail seule n'ouvre jamais un compte.** Un mot de passe oublié demande le code reçu **et** une
  clé de secours. La clé seule suffit dans trois cas, écrits au journal : le realm n'envoie pas de mail,
  l'envoi est en panne, l'adresse n'a jamais été confirmée. Une limite atteinte n'est **pas** une panne.
- **Le code** : 8 chiffres, 10 minutes, un usage, 5 essais ; lié au realm, au compte, à l'action et à la
  session qui l'a demandé. Seule son empreinte est gardée. En demander un autre annule le précédent.
- **Limites par heure** : 15 par boîte dont 5 depuis une même adresse IP, 20 par adresse IP, 300 par realm. Ce
  que le titulaire demande une fois connecté compte à part. Trois adresses IP suffisent donc à épuiser les
  codes d'une boîte pour l'heure : c'est le prix d'une boîte que personne ne peut inonder. Le mot de passe
  oublié attend alors l'heure suivante, sans rien ouvrir d'autre.
- **Personne n'apprend si un compte existe** : même réponse, même délai, mêmes limites ; un refus ne dit pas
  laquelle des deux preuves était fausse.
- **Adresse confirmée exigée** (par realm, désactivé par défaut) : une panne d'envoi ne bloque pas un compte
  existant, et qui peut changer les réglages de mail n'est jamais retenu. Un nouveau compte, lui, attend.
- **Alertes** : nouvel appareil, mot de passe changé, double authentification ajoutée ou retirée, clés
  renouvelées, compte bloqué, verrou d'urgence, connexions refusées en série. Personne ne peut les couper.
  Elles ne portent ni lien ni secret. Un appareil est reconnu par un cookie `T10_BROWSER`, posé uniquement
  sur les realms qui envoient des mails.
- **Le mot de passe du serveur** est chiffré par le coffre, jamais réaffiché ni écrit au journal. Une
  connexion sans chiffrement n'est acceptée que vers la machine locale, et STARTTLS ne redescend jamais en clair.

---

## Réponses à usage unique

**Algorithme du second facteur** (0.0.192). `otpAlgorithm()` de la classe du realm, puis l'écran
*Configuration realm* : SHA-1 (défaut), SHA-256 ou SHA-512. SHA-1 est le seul que toutes les applications
calculent, Microsoft Authenticator compris, et ses collisions connues ne touchent pas ces codes ; une
application qui ignore les deux autres se voit refuser à la mise en place, avant que rien n'en dépende. Le
choix est gardé avec chaque secret : changer celui du realm ne touche pas les seconds facteurs en place. Le
secret est aussi long que ce que calcule l'algorithme (160, 256 ou 512 bits).

**Refaire un second facteur.** Un compte dont le secret est trop court (ceux d'avant la 0.0.192) en met un
nouveau en place à sa prochaine connexion. Le même geste s'exige : d'un compte ou de tout un realm depuis
*Gestion des utilisateurs* (`Admin.demandSecondFactorRenewal`), et par le code de l'application avec
`Otp.demandRenewal(realm, idUser)`, `demandRenewalOfRealm(realm)` et `demandRenewalEverywhere()`. Les
connexions ouvertes se ferment ; l'ancien facteur reste demandé jusqu'au nouveau, le compte n'est jamais
sans protection. C'est une action, pas un réglage : ne l'appelez pas à chaque démarrage.

Un code TOTP ouvre **une** connexion. Il reste valable pendant toute sa fenêtre de 30 secondes, et le
même code — lu par-dessus une épaule, ou intercepté — ouvrait une seconde connexion dans cette
fenêtre. T10 retient la dernière fenêtre acceptée par compte et par realm, et refuse un code d'une
fenêtre déjà utilisée (RFC 6238, §5.2).

Même principe pour le captcha Altcha : une réponse n'ouvre la porte qu'**une fois**, et dans les
**dix minutes** qui suivent l'émission du défi — l'échéance voyage dans les paramètres signés. Une
réponse résolue une fois se rejouait auparavant dans autant de sessions qu'un script voulait en ouvrir.

---

## Chiffrement des secrets stockés

`GlobalEncryptCipher` sépare **physiquement** la clé et le texte chiffré : la clé va dans un coffre
(`confEncryptKeyVault`), le chiffré reste dans la colonne. Concerne le secret TOTP, les
`clientSecret` OIDC, les clés secrètes captcha.

> Règle d'ordre : l'entrée du coffre s'écrit **avant** la ligne qui la nomme, et se supprime **après**
> elle. Une panne entre les deux ne laisse qu'une entrée orpheline, que le balayage retire — jamais une
> ligne dont la clé a disparu. Un secret TOTP remplacé ou retiré emporte aussi sa clé.

**Les mots de passe des bases** ne peuvent pas vivre en base : ce sont eux qui y mènent. Ils sont
**scellés** dans la structure (`DB/structure.xml`) et dans le déplacement en attente
(`dbTargetConfig/move.xml`) — `SecretCipher`, AES-GCM, clé dans son propre fichier du répertoire de
données. Un fichier modifié à la main n'est pas cru davantage : chaque cible relue est revérifiée
comme une cible saisie à l'écran.

---

## Suppression d'un compte

Supprimer un compte sur un realm supprime **tout ce qui s'y rattache**, pas seulement ses lignes : le
haché de son mot de passe, ceux de ses clés de secours et de ses jetons d'API (coffre de hachage), la
clé de son secret TOTP, ses passkeys, ses jetons d'appareil, ses rôles et ses blocages sur ce realm.
Les hachés restaient auparavant dans le coffre, pour toujours. Un changement de mot de passe supprime
de même l'ancien haché.

L'identité globale, ses préférences et ses blocages globaux partent quand plus aucun realm ne s'y
rattache. Les sessions encore ouvertes sur le compte, ailleurs, sont fermées à leur requête suivante.
Le journal d'audit est conservé : c'est la trace des actions d'administration.

---

## Base de données indisponible

Une lecture qui échoue **n'est jamais une réponse**. Elle revenait vide — pas de blocage, pas de
rôle, pas de compte — et la requête continuait comme si c'était la réponse : pendant une panne, un
compte bloqué passait pour débloqué, et un bon mot de passe pour un mauvais. Elle lève maintenant
`DatabaseAccessException`, et le filtre HTTP répond **503** (`unavailable`, `Retry-After: 60` ; 500 avant 0.0.150), pour un servlet comme
pour Vaadin. Une navigation Vaadin affiche sa page d'erreur ; une action dans une page déjà ouverte
passe par le gestionnaire d'erreurs Vaadin de l'application. Une suppression qui échoue échoue
aussi : elle ne se déclare plus faite.

**Une base qui ne s'ouvre pas est une panne, pas une erreur de configuration.** Serveur injoignable,
connexion refusée au compte, base absente du serveur : T10 le dit comme une panne
(`DatabaseAccessException`), qu'il s'agisse d'une requête ou de l'ouverture même de la base — et le
journal dit laquelle et pourquoi (« Base « vault » injoignable (serveur injoignable) : … »). Un
écran T10 affiche alors « **Service momentanément indisponible : réessayez dans quelques
minutes.** », sans dire quelle base. Rien à redémarrer : la base est rouverte à la demande
suivante, sur la structure en vigueur — un déplacement validé entre-temps attend le
redémarrage, comme toujours. L'écran *Système actuel des bases* s'affiche même quand une
base qu'il décrit est injoignable.

**Le coffre injoignable.**

- **Inscription :** l'empreinte du mot de passe s'écrit au coffre avant la ligne qui y renvoie : rien n'est écrit dans la
  base des comptes, le visiteur recommence plus tard. Une panne au milieu ne laisse que des entrées
  orphelines au coffre, que le ramassage supprime une fois le coffre revenu.
- **Finaliser une inscription déjà déposée** n'écrit pas au coffre : le compte est créé, mais il ne
  se connecte par mot de passe qu'une fois le coffre revenu, et la remise de ses clés de secours
  attend aussi.
- **Connexion, second facteur, clé de secours :** refusés tant que le coffre manque — jamais
  acceptés faute de pouvoir vérifier.

**Combien de temps on attend.** Une requête attend une connexion au plus le délai du pool (30 s
par défaut, réglable par un déplacement dans *Structure des bases*). Avec PostgreSQL, posez aussi
`connectTimeout` et `socketTimeout` dans les paramètres de chaque base : sans `socketTimeout`, une
requête en cours quand un serveur disparaît sans fermer la connexion (machine suspendue, réseau
coupé) peut attendre très longtemps.

---

## Une inscription dépose une demande, elle ne crée pas un compte

Une inscription n'écrit plus directement dans `confUser`/`confUserRealm` : elle dépose une **demande**
dans `confAccountBlobVerif`, et le compte naît quand cette demande est validée.

Ce que la demande contient : un document scellé (`SecretCipher.seal`) décrivant le compte à créer.
**Pas de mot de passe.** Il a été haché au dépôt, avec la politique du realm et par le même
`PasswordHasher` qu'un vrai compte ; le coffre détient le haché, le document ne porte que l'`idHash`
opaque qui y mène. Le second facteur suit la règle inverse — il doit rester lisible pour calculer les
codes — donc il est chiffré au dépôt (`GlobalEncryptCipher`, clé au coffre) et passe tel quel dans le
compte. Rien, nulle part, ne détient le mot de passe en clair, à aucun moment du parcours.

Qui valide, et quand :

| Situation | Ce qui se passe |
|---|---|
| Realm sans validation exigée, adresse inconnue | T10 valide au résumé : le compte existe à la fin de l'inscription, se connecter y est proposé sans être imposé, et ses clés de secours sont remises à la première connexion |
| Realm qui valide ses inscriptions (`accountVerificationRequired()`) | La demande attend **l'accord du realm**. L'hôte confirme l'adresse à sa façon puis appelle `Accounts.validateAccountRequest`, ou un ADMIN du realm valide depuis le panneau (*Inscriptions en attente*) ou `Admin.validateAccountRequest` |
| Adresse déjà connue sur un autre realm | La demande attend **son titulaire**. Ni l'hôte ni un administrateur ne décident à sa place |
| Les deux à la fois | La demande attend **les deux accords**, dans n'importe quel ordre ; le dernier crée le compte. Le titulaire ne fait pas entrer son identité sur un realm qui valide ses inscriptions, et le realm ne rattache pas une adresse sans son titulaire |

**Un accord par partie, une colonne chacun.** `requestApprovalUser` porte la décision du titulaire,
`requestApprovalAdmin` celle du realm, toutes deux en `StatusAccountInVerify` : `noVerified` tant
qu'elle est attendue, `verified` une fois donnée — ou d'office au dépôt quand elle n'est pas requise
—, `rejected` pour un refus, `reopened` pour un refus levé. Chaque partie ne touche que sa colonne.
L'état de la demande n'est plus stocké : elle attend tant qu'elle détient son document, et une fois
réglée, ses deux colonnes disent si elle a été acceptée, refusée — **et par qui** — ou si le refus a
été levé. Rien ne peut donc les contredire.

**Une seule inscription par adresse et par realm.** Une deuxième tentative ne dépose rien : elle
répond avec la demande déjà là — « validation en cours » ou « refusée ». Personne ne réessaie avec un
autre identifiant, personne n'empile des documents contre une adresse qui n'est pas la sienne, et la
personne dont c'est l'adresse n'est sollicitée qu'une fois.

Ce qui bloque dépend de **qui a décidé quoi**. Une demande en attente bloque jusqu'à son délai :
personne n'a tranché, c'est donc le temps qui tranche. Une demande **refusée bloque sans date de
fin**, et seul **celui qui a refusé** lève ce refus : le titulaire de l'adresse
(`Accounts.reopenRefusedRequest`, depuis *Mon compte* → *Mes realms*), ou un ADMIN du realm pour un
refus du realm (`Admin.reopenAccountRequest`, depuis *Inscriptions en attente*). Une demande validée
ne bloque rien, puisque ce qui empêche de s'inscrire est alors le compte lui-même : un compte
supprimé ne condamne pas son adresse.

Un compte qui ne peut plus être créé au dernier accord — son identifiant a été pris pendant
l'attente — ne refuse personne : la demande est supprimée avec ses entrées de coffre, et l'adresse
peut déposer de nouveau. En faire un refus aurait tenu l'adresse hors du realm sans que personne
n'ait rien refusé.

> **Pourquoi le refus n'expire pas.** Il a expiré, jusqu'en 0.0.91, au bout du même délai qu'une
> demande en attente. Celui qui déposait contre l'adresse de quelqu'un n'avait donc qu'à attendre la
> fin du délai et recommencer, aussi longtemps qu'il le voulait — chaque refus coûtant **une clé de
> secours** à la personne visée, et chaque nouvelle tentative ne lui coûtant rien. Le rapport était
> à l'envers. Le refus est une décision : seule la personne qui l'a prise la reprend.
>
> La ligne refusée n'est pas effacée quand le refus est levé : elle passe à `reopened`. Ce qui a été
> déposé et refusé reste lisible, et une nouvelle inscription écrit une nouvelle ligne à côté.

**Conservé d'un côté, supprimé de l'autre.** Le dev fixe par realm combien de temps une demande
**en attente** peut rester en table (`AutomaticDeleteVerifiedAccount` : 15 min, 30 min, 1 h, 5 h,
12 h, 1 jour, 7 jours). Ce n'est pas une intention : passé ce délai la ligne **doit** être partie.
Elle l'est des deux côtés — un balayage la supprime toutes les cinq minutes avec ses entrées de
coffre (`AccountRequestPurge`), et d'ici là toute lecture la refuse.

Une demande **réglée** — validée ou refusée — est au contraire **conservée** : c'est la trace de ce
qui est arrivé à une adresse sur un realm, elle ne contient plus rien d'exploitable (le document est
vidé au moment du règlement), et seul un effacement RGPD de l'adresse l'emporte. Seule une demande
en attente se supprime, ce qui garde la règle vraie des états qu'on ajoutera plus tard.

**Le refus est écrit avant qu'on demande quoi que ce soit.** Ouvrir le détail d'une demande
(« plus d'information ») la refuse dans le même geste et sort le document de la table : la seule
copie restante vit dans l'écran qui l'a lue. Fenêtre fermée, session perdue, serveur redémarré — le
refus tient, sans que rien n'ait à être défait et sans que la sécurité repose sur l'attention de
quelqu'un. Valider depuis cet écran est le seul geste qui le retourne.

« Dans le même geste » est littéral : **un seul `UPDATE`** vide le document et pose le refus. Les
deux moitiés ne doivent pas pouvoir se séparer — un document sorti alors que la ligne dit encore
« en attente » serait une demande que plus rien ne peut régler : plus de document pour bâtir le
compte, et un état qui refuse chaque ordre comme si c'était encore possible.

**Un administrateur ne règle que les demandes de son realm.** `Admin.validateAccountRequest` et
`Admin.rejectAccountRequest` vérifient les deux choses séparément : le rôle ADMIN sur le realm
nommé, *et* que la demande a bien été déposée sur ce realm-là. Sans la seconde, le realm passé en
argument déciderait qui a le droit et la demande déciderait sur quoi — deux realms différents dès
qu'ils divergent.

L'identité globale reste une adresse email que personne n'a vérifiée : c'est précisément pourquoi
une inscription sur une adresse connue ne rejoint plus rien toute seule. Son titulaire voit ses
comptes et les demandes déposées sur son adresse dans *Mon compte* → onglet *Mes realms*, avec le
realm, l'identifiant demandé, le navigateur déclaré au dépôt et le temps restant. Les comptes
listés sont **tous ceux de l'identité**, pas seulement les realms où la session est connectée : la
table montre ce qui existe à côté de ce qui est demandé, et un compte sur un realm où personne ne
s'est connecté aujourd'hui existe tout autant. Quatre issues :
valider, invalider, plus d'information, ou — depuis le détail — **invalider et créer le compte
soi-même**, avec un identifiant et un mot de passe de son choix. Cette dernière est aussi la manière
de se donner un compte sur un realm de plus sans attendre personne.

**Une clé de secours par demande.** Chaque ordre en consomme une, quel qu'il soit — valider,
invalider, ouvrir le détail qui refuse de lui-même, ou lever un refus. Régler ce que quelqu'un a
déposé sur votre adresse est une décision, et T10 demande une clé à usage unique pour une décision.
Un export ou une suppression de vos données, eux, passent par une reconnexion (voir plus haut). Ce
qui suit l'ouverture d'un détail ne repaie rien : l'ordre a été payé en le donnant.

Manquer de clés n'est pas un mur — on en redemande — **mais la demande se paie par une
reconnexion** (`Orders`, *Mon compte* → *Sécurité* → *Demandes à la prochaine connexion*) : le jeu
est remis à la connexion suivante, jamais dans la session qui l'a demandé. Sans cela, toutes les
actions gardées par une clé ne tenaient à rien : qui s'assied devant une session laissée ouverte
fabriquait un jeu neuf, le lisait à l'écran, et détenait exactement ce que ces clés protègent.

Le code de l'hôte, lui, garde une variante sans preuve (`regenerateRescueKeysWithoutProof(realm, idUser)`), pour
agir de sa propre autorité. Aucun écran ne doit l'utiliser, et T10 ne l'utilise plus nulle part :
un compte, quelle que soit sa création, reçoit ses premières clés à sa première connexion.

**Depuis 0.0.116, plus rien ne rattache une adresse sans son titulaire**, à une exception près. Une
arrivée par un fournisseur OIDC dépose une demande comme une inscription (un fournisseur se porte
garant d'une adresse, pas du droit de rejoindre l'identité qui la porte) ; `Accounts.validateAccountRequest`,
l'API du code de l'hôte, ne donne que l'accord du realm et refuse une demande qui n'attend que le
titulaire ; `UserService.registerNewAccount` refuse une adresse déjà connue, et le titulaire qui se
crée lui-même un compte ailleurs est rattaché par son identité prouvée, jamais par son adresse — sur
un realm qui valide ses inscriptions, cette création devient une demande qui attend le realm. L'exception : l'administrateur que le code de l'hôte
provisionne **au démarrage** (`withAdminEmail`, `Admin.registerAdminAccount`) — sa demande est validée
silencieusement tant qu'aucune requête HTTP n'a atteint T10, et reste comme trace. Après, elle attend
son titulaire.

---

## Connexion par un fournisseur OIDC : le second facteur reste demandé

Un fournisseur dit **quelle adresse** se présente. Il ne détient pas le second facteur du compte qui
porte cette adresse. Tant que le retour du fournisseur ouvrait directement la session, un fournisseur
qu'un realm accepte — ou n'importe qui capable de lui faire affirmer une adresse — passait devant un
2FA qu'il n'a jamais protégé.

Depuis 0.0.74, le partage est explicite :

- **Création** : un compte créé au retour du fournisseur n'a pas de second facteur, donc rien à
  demander. Depuis 0.0.116, elle passe par une demande : immédiate pour une adresse inconnue, en
  attente du titulaire pour une adresse qui porte déjà une identité (ou de la validation du realm),
  et le retour répond alors `AwaitingValidation` sans ouvrir de session.
- **Connexion** : si le compte atteint a un second facteur, le retour ne connecte pas. Il répond
  `AuthResult.AwaitingOtp`, comme après un mot de passe correct, et la page de connexion reprend la
  session à l'étape du code (`OidcCallbackServlet` → `LoginView`).

**Un compte existant ne s'ouvre que lié** (depuis 0.0.156). Le lien tient sur l'émetteur et le sujet du
fournisseur (`userOidcLink`), jamais sur l'adresse seule. Il se fait à la première connexion quand le
fournisseur dit l'adresse vérifiée, sinon par le titulaire depuis *Mon compte*. N'enregistrez tout de
même que des fournisseurs qui vérifient les adresses qu'ils affirment, et gardez `requireEmailVerified`
activé.

### Ce que T10 ne maîtrise pas chez un fournisseur

Quatre choses relèvent du fournisseur et d'aucun réglage de T10. Les connaître évite de chercher un
bug là où il n'y en a pas.

**Un mot de passe refusé ne revient jamais à l'application.** Le formulaire de connexion appartient
au fournisseur : une mauvaise saisie y reste, il la redemande chez lui, et T10 ne voit rien. Ce que
l'application reçoit, c'est un retour réussi, ou un retour d'erreur si la personne **annule**
(`error=access_denied`). Il n'existe donc aucun compteur T10, aucun blocage T10 et aucun message T10
sur un mot de passe de fournisseur — la politique de tentatives est la sienne. T10 ne compte que ce
qu'il voit : le retour, réussi ou refusé.

**L'adresse n'est pas toujours dite vérifiée.** Microsoft, d'ordinaire, n'envoie pas `email_verified` : avec
le réglage par défaut (« Exiger un email vérifié »), une première connexion y est refusée. Pour le locataire
de votre organisation, dont vous connaissez les comptes, décochez-le ; un compte T10 déjà ouvert à cette
adresse n'est pas repris pour autant, son titulaire le lie depuis *Mon compte*.

**`prompt` est une demande, pas un ordre.** « Redemande les identifiants », « choisis un compte »,
« redemande le consentement » (voir `OidcPrompt`) sont transmis dans l'adresse d'autorisation, et la
spécification laisse le fournisseur les ignorer. Beaucoup le font, et la même valeur donne deux
comportements chez deux fournisseurs. Le réglage vaut donc la peine d'être posé, mais il ne se
vérifie que chez le fournisseur visé.

**Les noms des claims varient.** OIDC appelle une adresse `email`, sa vérification `email_verified`
et le nom affichable `preferred_username`. Un fournisseur est libre d'envoyer `upn`, `mail`,
`unique_name`. T10 ne lisait que les noms standard, et un fournisseur nommant autrement faisait
échouer la connexion au tout dernier pas — avec « Identifiants incorrects » pour un échange où tout
avait fonctionné. Depuis 0.0.83 les noms se déclarent, dans l'ordre d'essai :

```java
config.withClaimNames(List.of("email", "upn", "mail"), null, null)
```

Le premier nom présent gagne ; `null` garde le nom standard. Et quand aucun ne répond, le journal
`…Oidc.log` nomme maintenant **les deux côtés** — ce que T10 a cherché, et ce que le fournisseur a
réellement envoyé :

```
Connexion OIDC refusée … : aucune adresse utilisable. Noms cherchés [email],
vérification cherchée sous [email_verified] … — claims reçus : [sub, upn, name, given_name].
```

C'est la ligne à lire en premier devant un fournisseur qui « ne marche pas ».

---

## Fichiers sur disque

Tout ce que T10 écrit sous le répertoire de données est réservé au **compte qui le lance** : mode POSIX
600/700 ; sous Windows, ce compte, Système et Administrateurs. Les dossiers et les fichiers temporaires
sont **créés** avec ces droits, et les dossiers les transmettent à ce qu'ils contiennent, bases H2
comprises : un secret ne passe jamais par un état lisible par tous.

- **Un secret lisible par d'autres est refusé** : clé maîtresse, identifiants des bases, compte
  administrateur initial, dépôt de restauration. Sans sa clé maîtresse ou les identifiants d'une base, T10 ne
  démarre pas ; les deux autres refus sont journalisés. L'erreur donne les commandes qui referment le fichier. Cela
  arrive surtout après une copie à la main du dossier.
- **Windows : à la main, puis en service.** Un compte précis (une personne, un service) que le dossier nomme déjà peut
  aussi lire ses secrets : l'application lancée à la main par un administrateur, puis installée comme service, garde
  ses fichiers, et l'inverse. Le journal nomme ce compte une fois. Un groupe, ou un compte ajouté à un seul fichier,
  reste refusé. Pour retirer un compte : `icacls "<dossier>" /remove:g "<compte>" /T /C /Q`.
- **Si les droits ne peuvent pas être posés** (système de fichiers sans droits, dossier d'un autre compte),
  un secret n'est pas écrit ; le reste l'est, et le journal le dit une fois.

C'est un durcissement, pas un remplacement de la protection du répertoire par l'exploitant.

---

## Le compte admin de bootstrap

Au tout premier démarrage d'un realm sans utilisateur, T10 crée un administrateur, affiche ses
identifiants sur la console **et les écrit en clair** dans `configAccountAdmin/<realmId>.xml` —
mot de passe compris. Ses clés de secours lui sont remises à sa première connexion, comme à tout
compte.

**Seulement une fois les bases établies** (0.0.149) : après l'application d'un déplacement et de son
import, et une fois les trois bases reconnues comme allant ensemble. Avant, une base de comptes vide
peut être la cible d'un déplacement que l'import n'a pas encore remplie : un administrateur créé là
n'aurait été celui de personne, et son fichier aurait remplacé le vrai. Un démarrage qui ne peut pas
lire les trois bases ne crée aucun administrateur ; le suivant le fera.

**C'est le seul endroit de T10 où un secret n'est ni haché ni chiffré.** C'est délibéré : il faut
bien un moyen d'entrer la première fois. Ce que cela implique :

1. Changez ce mot de passe à la première connexion.
2. Le fichier est protégé par les permissions ci-dessus, mais reste lisible par le compte qui fait
   tourner T10.
3. si vous ne souhaiter pas ce mécanisme, coupez le via :

```java
Admin.setBootstrapAdminEnabled(false);   // avant register()
```

Le commutateur couvre **les deux moitiés** : aucun compte n'est créé, et un compte déjà existant
est refusé à la connexion sur les quatre chemins d'authentification. Il est volontairement absent
du panel et des propriétés système — sinon qui atteint le panel pourrait rallumer un compte dont le
mot de passe est en clair sur disque.

---

## Ce qui n'est pas couvert

Une bibliothèque d'authentification honnête dit aussi où elle s'arrête.

- **Pas d'isolation par tenant en base.** Tous les realms partagent les mêmes trois bases (comptes, coffre,
  configuration). C'est un choix assumé, pas un oubli : ne comptez pas dessus pour cloisonner
  des clients distincts.
- **L'administrateur de bootstrap n'est pas forcé de changer son mot de passe** tant que personne ne le
  demande : *Gestion des utilisateurs* le fait pour un compte ou pour tout le realm. Voir ci-dessus.
- **Pas de rotation du fichier admin.** Il n'est jamais supprimé après la première connexion.
- **Ce qui n'est pas un servlet.** Une ressource JAX-RS ou une route du serveur de Quarkus ne passe pas par le
  filtre de T10 : `@AccountRealm` n'y protège rien. Voir
  [Intégration](01-INTEGRATION.md#3-protéger-les-vues).
- **Un seul serveur par jeu de bases.** Voir [Exploitation](04-EXPLOITATION.md#un-seul-serveur-par-jeu-de-bases).
- **Pas de révocation distante, jamais.** Aucun mécanisme ne permet de désactiver une installation
  depuis l'extérieur. Le seul coupe-circuit est local, et c'est un refus de conception : un
  interrupteur distant ferait dépendre chaque installation d'un point de défaillance unique et
  donnerait à qui le contrôle le pouvoir d'éteindre tous les déploiements.
- **`DEV` reste un rôle de confiance** : il déplace les bases, télécharge leur archive et en importe
  une. Mais cet écran ne lui ouvre pas le serveur : l'import ne lit que des données (aucune instruction
  SQL du fichier n'est exécutée), une base cible n'accepte qu'un nom d'hôte ou une adresse IP et une
  liste fermée de paramètres de pilote, le test de connexion ne renvoie que le type d'échec, et chaque
  déplacement consomme une clé de secours. Voir [Panel admin](05-PANEL-ADMIN.md#structure-des-bases).
- **Le captcha Altcha est auto-hébergé** : il émet et vérifie ses propres défis. Cela protège du
  script naïf, pas d'un attaquant qui accepte de payer le coût de calcul — à chaque défi, puisqu'une
  réponse ne sert qu'une fois (voir *Réponses à usage unique*). T10 suit le protocole d'**Altcha 3** :
  PBKDF2/SHA-256, 5 000 itérations par essai, une clé dérivée qui doit commencer par un octet nul
  (256 essais en moyenne). Le widget est chargé en **version figée** (3.2.2), avec son empreinte
  d'intégrité. La bibliothèque d'Altcha, dans sa vérification, ne contrôle pas ce préfixe : le
  compteur 0 et sa clé y passent sans travail. T10, lui, le contrôle.

---

## Suite

- [Exploitation](04-EXPLOITATION.md) — couper, sauvegarder, migrer
- [Panel admin](05-PANEL-ADMIN.md) — surveillance et blocage
