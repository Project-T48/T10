# Panel d'administration

**Deux panels, des onglets par permission (depuis 0.0.177).**

| Route | Entrée | Écrans, chacun avec sa permission |
|---|---|---|
| `/adminCenter` | `t10.surveillance` (modérateur, administrateur) | tableau de bord et surveillance sécurité (`t10.surveillance`), demandes d'inscription (`t10.demandes.valider`), journal d'audit (`t10.journal.lire`), utilisateurs (`t10.comptes.gerer`), politique de mot de passe, captcha, OIDC (`t10.realm.securite`) |
| `/devCenter` | `t10.installation.doc` (exploitant, realm par défaut seulement) | configuration realm et envoi de mails (`t10.installation.realms`), système actuel des bases (`t10.installation.bases`), structure des bases (`t10.installation.structure`), documentation (`t10.installation.doc`) |

Un onglet n'apparaît que si sa permission est détenue sur le realm affiché ; elle est redemandée à
chaque ouverture d'onglet. Un modérateur voit donc le tableau de bord, les demandes et le journal,
pas les utilisateurs ni la sécurité. Le menu des comptes propose une entrée vers chaque panel, à qui
détient la permission d'entrée.

La coupure suit le **rayon d'explosion**, pas la commodité : côté `DEV` ce qui touche à
l'installation — où vivent les données, les déplacer en bloc, comment le realm est déclaré ; côté
`ADMIN` ce qui touche aux utilisateurs et aux réglages d'un realm. Avant cette séparation,
repointer la base était à un onglet de « renommer l'application », et joignable par n'importe quel
administrateur de n'importe quel realm.

Chaque panel affiche un bouton vers l'autre **uniquement** si le compte détient la permission d'entrée de l'autre. Un
compte sans le rôle ne reçoit pas une vue vide : le filtre refuse la navigation.

> **Ce que `DEV` n'est pas.** Un rôle est une ligne en base, portée par un compte qui se connecte
> avec un mot de passe comme les autres. `DEV` sépare les responsabilités et les accidents, **pas
> les attaquants** : qui hameçonne un administrateur hameçonne un développeur. La frontière qui
> résiste à un attaquant est ailleurs et n'a besoin d'aucun rôle — les drapeaux JVM (kill switch,
> désactivation du compte de bootstrap) exigent un accès à la machine.

**Depuis 0.0.177, la règle est générale** : attribuer ou retirer un rôle demande `t10.comptes.roles`
et toutes les permissions que le rôle donne (`Permissions.canGrant`, qui remplace
`Admin.canGrantDevRole`). `DEV` (`t10.exploitant`) ne compte que sur le realm par défaut, et ne s'y
attribue donc qu'entre exploitants. Ce qui suit en est le cas d'origine.

**Rôle retiré du code (depuis 0.0.178)** : un id de rôle que le realm ne connaît plus reste en base
mais ne donne rien. La fiche du compte l'affiche à part, comme « rôle inconnu », et non parmi les
rôles conservés : il ne donne aucune permission, donc tout compte qui a `t10.comptes.roles` peut le
retirer, et l'enregistrement le retire.

**Qui peut accorder `DEV` : seul un compte qui le détient, sur ce realm.** Sans cette règle, un
administrateur se promeut en deux clics et la séparation devient décorative. La case n'est même pas
proposée à qui n'a pas le rôle sur le realm administré, et `Admin.updateRoles` refuse l'escalade côté
serveur — un développeur d'un realm n'accorde pas `DEV` sur un autre realm qu'il administre. Symétriquement, un
enregistrement de rôles par un administrateur ordinaire **préserve** le `DEV` de sa cible : le
formulaire ne propose pas le rôle, donc chacun de ses envois l'omet, et enregistrer remplace le
jeu de rôles. Depuis 0.0.155, `Admin.updateRoles(…, session)` refuse tout appel d'une session qui
n'est ni `ADMIN` ni `DEV` sur ce realm (`IllegalArgumentException`) : seul l'octroi de `DEV` était
contrôlé, et un `USER` pouvait se rendre `ADMIN` par l'API.

**Le compte primaire de chaque realm reçoit `DEV` à chaque démarrage** (voir
`AdminAccountBootstrap`) : c'est le compte que reçoit la personne qui installe l'application, et le
rôle ne peut donc pas lui être retiré depuis un navigateur. Il le reçoit parce qu'il porte l'adresse
du compte de bootstrap **et** le rôle `ADMIN` avec lequel ce compte est créé : l'adresse seule est
prévisible, et un compte qui l'aurait prise après la suppression de l'original ne reçoit rien. Une
installation qui n'en veut aucun désactive le compte de bootstrap — décision prise dans le code, là
où ce genre de décision appartient.

Un sélecteur de realm est présent sur tous les écrans **sauf** *Envoi de mails*, *Système actuel des bases* et
*Structure des bases*, qui portent sur l'instance entière et non sur un realm. Il ne propose que **les realms
où le compte connecté détient le rôle du panel** : être connecté à un realm ne suffit pas à
l'administrer, et le panel s'ouvre toujours sur l'un de ces realms.

---

## Conventions communes

Trois règles tenues par tous les formulaires :

1. **Toute action qui persiste un secret externe** (base, clé Turnstile, secret OIDC) est gardée
   par un bouton **Test** (pour une base : « Tester et continuer »). « Enregistrer » reste
   désactivé tant que le test n'a pas réussi pour les valeurs affichées.
2. **Toute action irréversible en un clic** (realm par défaut, suppression d'un provider OIDC,
   dépôt d'une archive, base démarrée vide) passe par une boîte de confirmation.
3. **Toute action réussie est journalisée** — par l'API de T10 elle-même, pas par l'écran :
   une action est inscrite une fois, qu'elle vienne du panel, d'un appel REST ou du code de
   l'application (auteur `code`). Visible dans *Journal d'audit*.

---

## Tableau de bord

Vue d'ensemble en lecture seule : nombre de realms authentifiés sur la session, nombre
d'utilisateurs du realm courant, fournisseur captcha, **version de T10**, **état du système**, et
les 5 dernières entrées d'audit.

L'état du système affiche `Actif`, ou `DÉSACTIVÉ par l'exploitant` suivi de la raison saisie. C'est
le seul écran où cette raison apparaît : y accéder exige déjà d'être administrateur authentifié, et
un administrateur devant une installation qui refuse toute connexion doit savoir que c'est
délibéré et ce qu'elle attend.

---

## Configuration realm

Nom de l'application, **icône du realm**, thème sombre, mode compact et couleur d'accent par défaut, **création de compte autorisée** (l'inscription publique),
**inscriptions validées par un administrateur** et **conservation d'une demande en attente**,
connexion activée, **expiration de session**, et le drapeau realm par défaut.

Les deux réglages d'inscription reprennent ce que la classe du realm déclare
(`accountVerificationRequired()`, `accountRequestMaxKeep()`). Validées par un administrateur, les inscriptions attendent son
accord dans l'onglet *Inscriptions en attente* du panneau d'administration — et aussi celui du
titulaire quand l'adresse a déjà un compte ailleurs. Le changement vaut pour les inscriptions
déposées ensuite : une demande déjà en attente garde les accords avec lesquels elle a été déposée.
La conservation est la durée au-delà de laquelle une demande que personne n'a acceptée est
supprimée ; elle vaut aussi pour une inscription qui attend le titulaire de l'adresse.

L'icône est un nom Font Awesome ou l'adresse d'une image (un chemin, ou `https`), ou une image
envoyée : PNG, JPEG ou WebP, 256 Ko au plus, son type lu sur son contenu. Elle remplace ce que la
classe du realm déclare (`icon()`). Une image envoyée reste en base de configuration ; elle se
retire par son bouton, un champ laissé vide ne l'efface pas. Elle apparaît sur la page de connexion,
dans le menu des comptes, les sélecteurs de realm et, pour une image, dans l'onglet du navigateur.

Le drapeau realm par défaut est en lecture seule sur le realm qui le porte déjà, et demande une
confirmation explicite pour être déplacé : il ne peut appartenir qu'à un realm à la fois. Le changement
est noté, affiché « en attente », et prend effet **au prochain démarrage** ; il s'annule d'ici là.

L'expiration de session ne concerne que ce realm : un visiteur connecté aussi à d'autres realms
les garde. Le changement prend effet à la requête suivante, sans déconnexion générale.

*Garder les sessions après un redémarrage* est désactivé par défaut : un arrêt de l'application déconnecte tout le
monde. Activé, il garde les sessions de ce realm si l'arrêt a duré moins de 2 minutes et si le serveur les
a conservées ([Sécurité](03-SECURITE.md#arrêt-de-lapplication)).
### Politique de mot de passe

Sous la configuration du realm : longueur minimale, classes de caractères exigées, niveau de
hachage, **rotation obligatoire**.

**On ne peut que durcir.** Chaque valeur est fusionnée avec celle que le realm déclare dans son
code (`PasswordPolicySupport`) en gardant **la plus stricte** — rien d'enregistré ici ne peut
retirer une exigence écrite par le développeur. C'est la fusion qui le garantit, pas le formulaire :
un fichier modifié à la main ou restauré d'une sauvegarde ne peut pas davantage affaiblir la règle.
Une exigence déjà imposée par le code s'affiche cochée et verrouillée, plutôt que modifiable et
sans effet.

Deux réglages ne sont pas proposés, parce que « plus strict » n'y veut rien dire : l'ensemble des
caractères spéciaux et l'algorithme de hachage. Ils sont affichés, et restent dans le code.

Le changement s'applique immédiatement — à la validation des formulaires **et** aux mots de passe
que T10 génère. « Rétablir la règle du realm » efface tout ce que le panel a ajouté.

---

## Système actuel des bases

Un encadré par base de T10 — comptes, coffre, configuration : ce qui est en service à ce démarrage
(fichier H2 local, serveur H2, serveur PostgreSQL ou pool fourni par l'application ; serveur, base,
schéma, utilisateur, moteur) et **qui l'a décidé** — personne (le fichier local par défaut), le code
d'initialisation de l'application au premier démarrage, l'application qui redonne son pool à chaque
démarrage, ou l'écran *Structure des bases*. Jamais de mot de passe.

S'ajoutent, quand il y a lieu :

- l'**instance** — l'identifiant que portent les trois bases — et son dossier ;
- un avertissement quand le code de l'application déclare autre chose que la structure enregistrée —
  sans effet : il n'a la main qu'au premier démarrage ;
- le déplacement validé, en attente du prochain redémarrage ;
- la raison du dernier déplacement refusé ou défait au démarrage ;
- les **bases laissées par un déplacement** (0.0.151) : chacune telle qu'elle est trouvée maintenant
  (vérifiée, déjà absente, en usage, changée, serveur muet, pool de l'application), et **Supprimer les
  bases laissées** — une clé de secours, toutes ensemble, effacées entièrement (fichier, schéma, base de
  l'instance sur un serveur H2). Une base qui ne passe pas la vérification retient tout ; **Retirer de la
  liste sans supprimer** la sort de la liste ;
- les **secrets introuvables dans le coffre** (0.0.152) : groupés par sorte (mot de passe, double
  authentification, clé de secours, appareil, jeton API, demande, secret OIDC, clé du captcha), marqués
  perdus ou non, et **Réparer automatiquement** — désactivé par défaut, voir 04-EXPLOITATION.

Deux actions :

- **Exporter un jeu** : une clé de secours (consommée au téléchargement seulement — une par export),
  la phrase de passe du coffre (deux champs, règle d'un mot de passe du realm) et le format (ZIP ou
  TAR.GZ). Les trois bases, écrites au même instant, arrivent dans `t10-export-<date>` ; ses trois
  fichiers se donnent à la vue « Import » de *Structure des bases*.

La taille maximale des imports et exports est celle des fichiers envoyés du realm par défaut
(*Configuration du realm*). Depuis un autre realm, l'écran est en lecture seule (« modifiable
seulement depuis le realm par défaut ») et n'offre pas l'export.

Voir [Exploitation](04-EXPLOITATION.md#structure-des-bases) pour les règles.

---

## Structure des bases

Le seul endroit où une base change de place après le premier démarrage, et où un jeu s'importe. Un
panneau de cinq vues :

| Vue | Contenu |
|---|---|
| Import | facultatif : `accounts.sql`, `configuration.sql`, `vault.sql.gevf` et sa phrase de passe — les trois fichiers d'un même jeu, jamais l'archive ; chaque fichier confirmé, lu et vérifié ; **Retirer l'import** |
| Comptes, Coffre, Configuration | en tête, le système actuel de cette base ; le formulaire de la cible (type `H2_LOCAL`, `H2_REMOTE`, `POSTGRESQL_REMOTE`, hôte, port, base, schéma, identifiants, réglages du pool) ; **Passer** (la base reste où elle est — désactivé quand un import est donné) ou **Tester et continuer** |
| Résumé | ce qui change et ce qui reste ; la bascule « Prendre les bases d'une autre instance » quand il y a lieu ; la clé de secours, puis la phrase de passe et le format de l'archive de sauvegarde ; **Exporter et initialiser** |

- **Tester et continuer** essaie la connexion, refuse une cible qui partagerait sa place, son compte
  ou son mot de passe avec une autre base de T10 (telle que le déplacement la laisse) — ou dont le
  moteur ne convient pas au jeu importé —, puis lit ce que la cible contient. Sans import : cette
  base (gardée), rien (démarrer vide après confirmation), une ancienne copie (refusée), la base
  d'une autre instance (gardée seulement avec les deux autres). Avec import : la cible reçoit le
  fichier du jeu, quoi qu'elle contienne — la base d'une autre instance seulement avec la bascule.
- **Sur un serveur, le nom commence par l'instance** (le schéma sur PostgreSQL, la base sur un
  serveur H2) : le formulaire affiche le préfixe `<instance>_` fixe devant le champ, on tape le
  reste ; vide, c'est le nom de la base (`<instance>_accounts`).
- **Le Résumé** refuse des bases gardées de deux instances, un import incomplet, et une autre
  instance prise sans la bascule. La bascule est désactivée par défaut ; l'activer demande une
  confirmation qui nomme l'instance, et elle ne bouge plus une fois la clé acceptée.
- **La clé de secours** n'est consommée qu'à l'action finale. Une fois acceptée, la navigation reste
  sur le Résumé ; la phrase de passe (deux champs, règle d'un mot de passe du realm) et le format
  (ZIP ou TAR.GZ) apparaissent, et le bouton s'active quand tout est rempli.
- **Exporter et initialiser** télécharge l'archive de sauvegarde des trois bases telles qu'elles
  sont, dépose le jeu importé, puis valide le déplacement. Un échec l'abandonne : rien n'attend,
  l'écran propose de recommencer.
- Le déplacement s'applique **au prochain redémarrage** ; un déplacement en attente s'annule depuis
  cet écran.

**Le formulaire est borné.** L'hôte n'accepte qu'un nom d'hôte ou une adresse IP, les paramètres de
pilote une liste fermée (voir [Configuration](02-CONFIGURATION.md#exiger-une-connexion-tls-vérifiée)).
Le test de connexion ne renvoie que le type d'échec — authentification refusée, serveur injoignable,
base introuvable —, jamais le message du serveur contacté : le formulaire servirait à sonder le
réseau du serveur. Le mot de passe de la base actuelle n'est jamais renvoyé à l'écran ; celui d'un
déplacement est scellé sur le disque.

Voir [Exploitation](04-EXPLOITATION.md#déplacer-importer) pour ce qui se passe au redémarrage, et
[Les jeux et l'archive](04-EXPLOITATION.md#les-jeux-et-larchive) pour leur contenu.

---

## Envoi de mails

Pour toute l'installation, depuis le realm par défaut seulement (0.0.191). Facultatif : l'écran dit quand rien
n'est réglé et, au besoin, quelle bibliothèque ajouter.

- **Ajouter ou modifier un serveur**, en quatre étapes : le serveur, l'expéditeur, l'essai, les realms.
  Sans essai accepté, rien n'est enregistré. Un mot de passe laissé vide garde l'actuel.
- **Un realm n'a qu'un serveur** : coché ici, il quitte le précédent ; l'écran le demande avant.
- **Exiger une adresse confirmée**, realm par realm.
- **Les textes des messages**, par realm et par langue, en texte simple ; retour aux textes fournis ; aperçu,
  et envoi de l'aperçu. Chaque texte propose **ses** variables (0.0.194) : un clic ou `{` les insère. La liste
  est celle de T10, personne n'y ajoute.

  | Variable | Où | Obligatoire dans |
  |---|---|---|
  | `{realm}` | partout | — |
  | `{name}` | salutation, « Si ce n'est pas vous », objet et texte (sauf confirmation d'adresse : pas encore de compte) | la salutation |
  | `{minutes}` | messages à code | la durée du code |
  | `{date}`, `{device}` | alertes | le détail des alertes |
  | `{count}` | « Tentatives refusées » | son texte |

  Un texte enregistré avant la 0.0.194 continue de partir tel quel, même s'il ne suit pas ce tableau :
  l'écran le signale, et le demande au prochain changement. Le code n'est pas une variable : T10 l'ajoute
  lui-même, aucun texte ne peut l'oublier.
- **Retirer un serveur** ramène ses realms au fonctionnement sans mail ; l'écran le dit avant.

Chaque changement va au journal d'audit et à l'historique de configuration, sans le mot de passe.

---

## Configuration captcha

Fournisseur (`NONE`, `TURNSTILE`, `ALTCHA`) et clés. La clé de site part dans le navigateur ; la
clé secrète ne quitte jamais le serveur et est chiffrée en base : son champ reste vide, et vide il garde
celle qui est enregistrée. ALTCHA n'a pas de clé de site.

Le test de connectivité Turnstile vérifie que Cloudflare reconnaît la clé secrète, sans résoudre de
défi réel. Altcha est auto-hébergé : il n'a aucune clé externe à valider. Sa clé est une clé HMAC
qui suit la **règle des mots de passe du realm** (rappelée sous le champ, refusée en dessous) ;
**Générer une clé** en tire une conforme.

Une clé secrète perdue du coffre est signalée en tête : le realm est alors protégé par ALTCHA avec
une clé de T10, jamais bloqué, jusqu'à ce que la clé soit saisie et enregistrée à nouveau.

Activer un captcha ne concerne pas que les pages : la connexion, la création de compte et la
récupération par clé de secours l'exigent aussi quand elles arrivent par un servlet ou un client
HTTP. Un servlet appelé par un programme — une application mobile, un autre service — doit alors
déclarer `@AccountRealm(captchaExempt = true)`, sinon ses connexions sont refusées.

---

## Configuration OIDC

Enregistrement des fournisseurs d'identité. Découverte automatique via
`.well-known/openid-configuration` à partir de l'`issuer`. Un fournisseur dont le secret est perdu du
coffre n'est plus proposé à la connexion ; ici, son nom porte « secret introuvable dans le coffre » :
le modifier pour saisir à nouveau le secret.

- **Le secret** n'est jamais renvoyé au navigateur : laissé vide, l'enregistré est gardé. Si l'adresse du
  fournisseur change, il est redemandé — il n'est jamais envoyé ailleurs qu'à celle pour laquelle il a été
  donné. Le mot de passe d'un serveur de mails et le secret d'un serveur de clés suivent la même règle.
- **Microsoft** demande l'identifiant du locataire (tenant) de votre organisation : l'émetteur en dépend. Il n'envoie d'ordinaire pas l'information « adresse vérifiée » : avec le réglage
  *strict* ci-dessous, une première connexion est refusée. Passez en *souple* pour votre propre organisation
  seulement.
- **https est exigé**, sauf pour `localhost` et une adresse IP écrite telle quelle.
- **L'identifiant du fournisseur est généré aléatoirement et non modifiable.** Il apparaît dans
  l'URL de retour : le laisser éditable casserait une intégration déjà déclarée chez l'IdP.
- **`requireEmailVerified`** — politique par fournisseur :
  - *strict* (défaut) : le claim `email_verified` doit être explicitement `true` ; absent ou faux
    → refus ;
  - *souple* : un claim **absent** passe (tous les fournisseurs conformes n'en émettent pas), mais
    un claim explicitement `false` refuse toujours — un fournisseur qui a un avis et dit « non
    vérifié » n'est jamais contredit.
- **Invite du fournisseur (`prompt`)** — ce que le fournisseur fait à chaque connexion :
  - *reprend sa propre session* (défaut) : rien n'est demandé ; un fournisseur encore connecté
    renvoie aussitôt le même compte, sans rien afficher — l'authentification unique habituelle, et
    la raison pour laquelle se déconnecter de T10 ne suffit pas à changer de compte ;
  - *redemande les identifiants* (`prompt=login`) : le mot de passe est ressaisi à chaque connexion ;
  - *propose de choisir le compte* (`prompt=select_account`) : tous les fournisseurs ne le prennent
    pas en charge, ceux qui l'ignorent se comportent comme par défaut ;
  - *redemande le consentement* (`prompt=consent`).
- **Déconnecter aussi chez le fournisseur** (depuis 0.0.156, désactivé par défaut) : la déconnexion
  de T10 ferme aussi la session du fournisseur, puis il renvoie sur la page de connexion. L'aide du
  réglage donne l'adresse de retour à déclarer chez le fournisseur **avant** de l'activer — sans quoi
  il affiche une erreur. Un fournisseur qui ne publie pas d'adresse de déconnexion le dit ; le réglage
  y reste sans effet.
- Si le jeton d'identité ne porte pas l'email, T10 interroge `/userinfo` avant de refuser.
- **Un compte existant n'est ouvert par un fournisseur que lié** (depuis 0.0.156) : à sa première
  connexion par le fournisseur quand celui-ci dit l'adresse vérifiée, sinon par son titulaire depuis
  *Mon compte* → *Sécurité* → *Fournisseurs d'identité liés* (mot de passe du compte). Le lien tient
  sur l'émetteur et le sujet du fournisseur : supprimer puis réenregistrer un fournisseur du même
  émetteur ne le défait pas.

Suppression d'un fournisseur : confirmation obligatoire.

---

## Gestion des utilisateurs

Liste paginée avec recherche par **email**, **nom d'utilisateur** ou **idUser**.

L'administrateur connecté est **exclu de sa propre liste** — c'est ce qui l'empêche de se bloquer
ou de se retirer le rôle `ADMIN` et de s'enfermer dehors.

Sur un utilisateur sélectionné :

**Rôles** — groupe de cases à cocher : les rôles du realm (ceux de T10, et les siens en mode
expert) que l'acteur peut attribuer, appliqué en un enregistrement. Ceux que la cible détient au-delà
sont listés à part et gardés tels quels.

**Blocage** — durée choisie dans une liste fermée :

| Choix | Effet |
|---|---|
| Débloquer | lève le blocage en cours |
| 1 heure / 1 jour / 7 jours / 30 jours | blocage temporaire |
| Définitif | blocage sans échéance |

La case **global** bloque sur *tous* les realms ; décochée, le blocage ne vaut que pour le realm
courant. Elle n'est proposée qu'à une session **administratrice de chacun des realms du compte** : un
administrateur d'un seul realm coupait sinon le compte de realms sur lesquels il n'a aucune autorité.
Le serveur refuse de même un blocage ou un déblocage hors de ces droits (`Admin.blockAccount` et
`Admin.unblockAccount`).

Un compte bloqué l'apprend à sa connexion, **une fois le bon mot de passe donné** : avant, la réponse est
celle de n'importe quel échec.

**Un compte plus puissant que vous est refusé** (0.0.192) : bloquer, exiger un nouveau mot de passe ou un
nouveau second facteur demande de détenir toutes les permissions T10 que ce compte détient sur ce realm.

Un blocage ne vaut pas seulement à la prochaine connexion : la session en cours est fermée à sa
requête suivante, dans la minute, avec un message dédié.

**Demander un nouveau mot de passe.** Sur chaque ligne : le titulaire devra en choisir un à sa
prochaine connexion par mot de passe, avec une clé de secours, et ses connexions à ce realm se
ferment aussitôt. Voir [Sécurité](03-SECURITE.md#mots-de-passe).

**Rotation d'urgence de tous les mots de passe.** Le même geste pour tous les comptes du realm,
ceux de date inconnue compris, y compris l'administrateur qui la déclenche : il est déconnecté. Elle
est écrite au journal d'audit et ne s'annule pas.

**Verrou d'urgence.** Un titulaire peut bloquer lui-même son compte depuis *Mon compte* →
*Connexions*, pour la durée choisie par le développeur. La liste le distingue d'un blocage
d'administrateur : « **Verrou d'urgence** jusqu'au … » (ou « permanent »). Il se lève ici, comme un
blocage : **Gérer** → *Débloquer*. Le titulaire, lui, ne peut pas le lever, ni un administrateur moins fort
que lui : le verrou de l'administrateur initial attend sa fin, ou le code de l'application. Voir
[Sécurité](03-SECURITE.md#sessions).

### Demandes de création de compte

L'onglet **Inscriptions en attente** montre, pour le realm administré, les inscriptions qui
attendent **l'accord du realm** — celles d'un realm qui valide ses inscriptions —, avec
l'adresse, l'identifiant demandé, le navigateur déclaré, la date de dépôt, le délai restant et la
colonne *Attend aussi*, qui dit quand il faut encore l'accord du titulaire de l'adresse. **Valider**
donne l'accord du realm : le compte est créé si c'était le dernier accord attendu, sinon la demande
attend le titulaire. **Refuser** tient l'adresse hors du realm. Le second tableau, **Refusées**,
liste les refus écrits par un administrateur, avec **Lever le refus**. Chaque action passe au journal
d'audit, par identifiant de demande.

Derrière l'écran, `Admin.listAccountRequests(realm, session)`,
`Admin.validateAccountRequest(realm, adresse, idDemande, session)`,
`Admin.rejectAccountRequest(...)`, `Admin.listRefusedAccountRequests(...)` et
`Admin.reopenAccountRequest(...)` exigent le rôle ADMIN **sur ce realm**.

Deux limites sont tenues par le serveur, et vérifiées séparément.

La première : la demande doit avoir été **déposée sur ce realm**. Le rôle dit qui a le droit, la
demande dit sur quoi — ce sont deux realms différents dès qu'ils divergent, et administrer l'un ne
donne pas voix sur l'autre.

La seconde : un administrateur ne décide **jamais à la place du titulaire** d'une adresse qui
appartient déjà à une identité. Administrer un realm ne rend personne fondé à décider qu'une adresse
est celle de quelqu'un : sur un realm qui ne valide pas ses inscriptions, ces demandes
n'appartiennent qu'à leur titulaire (*Mon compte* → onglet *Mes realms*) et n'apparaissent pas ici ;
sur un realm qui valide, l'accord de l'administrateur s'ajoute à celui du titulaire, il ne le
remplace pas. De même, l'administrateur ne lève que les refus d'un administrateur, jamais ceux du
titulaire. Voir
[Sécurité](03-SECURITE.md#une-inscription-dépose-une-demande-elle-ne-crée-pas-un-compte).

---

## Journal d'audit

Les actions d'administration **du realm administré** : date, administrateur, realm, action, détails.
Les actions qui ne visent aucun realm — la base cible, par exemple — ne sont montrées qu'à un compte
`DEV`. Le tableau de bord reprend les cinq dernières entrées selon la même règle. Fichier local
append-only, hors base — il doit rester lisible même si l'action journalisée a cassé la connexion à
la base.

---

## Surveillance sécurité

Ce que les protections font **en ce moment**, sur le realm administré : les verrous et les fenêtres
des autres realms n'y figurent pas.

**Comptes verrouillés (anti-bruteforce)** — clés sous backoff, nombre d'échecs, temps restant, et
une action pour lever le verrou. Utile quand un utilisateur légitime s'est verrouillé lui-même.

**Limitation de débit par IP** — nombre de tentatives par clé dans la fenêtre de 60 secondes, et
les deux plafonds en vigueur (strict / assoupli). Les clés sont des condensats HMAC : aucune IP
n'est lisible ici, par construction.

---

## Documentation

Cette documentation, consultable depuis le panel.

---
