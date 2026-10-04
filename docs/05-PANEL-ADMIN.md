# Panel d'administration

**Deux panels, deux rôles.**

| Route | Rôle | Écrans |
|---|---|---|
| `/adminCenter` | `ADMIN` | tableau de bord, utilisateurs, politique de mot de passe, captcha, OIDC, surveillance sécurité, journal d'audit |
| `/devCenter` | `DEV` | configuration realm, configuration base, transfert de base, documentation |

Le menu des comptes propose une entrée vers chacun, à qui détient le rôle correspondant.

La coupure suit le **rayon d'explosion**, pas la commodité : côté `DEV` ce qui touche à
l'installation — où vivent les données, les déplacer en bloc, comment le realm est déclaré ; côté
`ADMIN` ce qui touche aux utilisateurs et aux réglages d'un realm. Avant cette séparation,
repointer la base était à un onglet de « renommer l'application », et joignable par n'importe quel
administrateur de n'importe quel realm.

Chaque panel affiche un bouton vers l'autre **uniquement** si le compte détient l'autre rôle. Un
compte sans le rôle ne reçoit pas une vue vide : le filtre refuse la navigation.

> **Ce que `DEV` n'est pas.** Un rôle est une ligne en base, portée par un compte qui se connecte
> avec un mot de passe comme les autres. `DEV` sépare les responsabilités et les accidents, **pas
> les attaquants** : qui hameçonne un administrateur hameçonne un développeur. La frontière qui
> résiste à un attaquant est ailleurs et n'a besoin d'aucun rôle — les drapeaux JVM (kill switch,
> désactivation du compte de bootstrap) exigent un accès à la machine.

**Qui peut accorder `DEV` : seul un compte qui le détient, sur ce realm.** Sans cette règle, un
administrateur se promeut en deux clics et la séparation devient décorative. La case n'est même pas
proposée à qui n'a pas le rôle sur le realm administré, et `Admin.updateRoles` refuse l'escalade côté
serveur — un développeur d'un realm n'accorde pas `DEV` sur un autre realm qu'il administre. Symétriquement, un
enregistrement de rôles par un administrateur ordinaire **préserve** le `DEV` de sa cible : le
formulaire ne propose pas le rôle, donc chacun de ses envois l'omet, et enregistrer remplace le
jeu de rôles.

**Le compte primaire de chaque realm reçoit `DEV` à chaque démarrage** (voir
`AdminAccountBootstrap`) : c'est le compte que reçoit la personne qui installe l'application, et le
rôle ne peut donc pas lui être retiré depuis un navigateur. Il le reçoit parce qu'il porte l'adresse
du compte de bootstrap **et** le rôle `ADMIN` avec lequel ce compte est créé : l'adresse seule est
prévisible, et un compte qui l'aurait prise après la suppression de l'original ne reçoit rien. Une
installation qui n'en veut aucun désactive le compte de bootstrap — décision prise dans le code, là
où ce genre de décision appartient.

Un sélecteur de realm est présent sur tous les écrans **sauf** *Configuration base* et *Transfert
de base*, qui portent sur l'installation entière et non sur un realm. Il ne propose que **les realms
où le compte connecté détient le rôle du panel** : être connecté à un realm ne suffit pas à
l'administrer, et le panel s'ouvre toujours sur l'un de ces realms.

---

## Conventions communes

Trois règles tenues par tous les formulaires :

1. **Toute action qui persiste un secret externe** (base, clé Turnstile, secret OIDC) est gardée
   par un bouton **Test**. « Enregistrer » reste désactivé tant que le test n'a pas réussi pour les
   valeurs affichées.
2. **Toute action irréversible en un clic** (realm par défaut, suppression d'un provider OIDC,
   dépôt d'une restauration) passe par une boîte de confirmation.
3. **Toute action réussie est journalisée** via `AdminAuditLogger` — visible dans *Journal
   d'audit*.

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

Nom de l'application, thème sombre, **création de compte autorisée** (l'inscription publique),
**inscriptions validées par un administrateur** et **conservation d'une demande en attente**,
connexion activée, **expiration de session**, et le drapeau realm par défaut.

Les deux réglages d'inscription reprennent ce que le code déclare avec
`withAccountVerification(délai)`. Validées par un administrateur, les inscriptions attendent son
accord dans l'onglet *Inscriptions en attente* du panneau d'administration — et aussi celui du
titulaire quand l'adresse a déjà un compte ailleurs. Le changement vaut pour les inscriptions
déposées ensuite : une demande déjà en attente garde les accords avec lesquels elle a été déposée.
La conservation est la durée au-delà de laquelle une demande que personne n'a acceptée est
supprimée ; elle vaut aussi pour une inscription qui attend le titulaire de l'adresse.

Le drapeau realm par défaut est en lecture seule sur le realm qui le porte déjà, et demande une
confirmation explicite pour être déplacé : il ne peut appartenir qu'à un realm à la fois, et le
poser ici le retire de son porteur actuel.

L'expiration de session ne concerne que ce realm : un visiteur connecté aussi à d'autres realms
les garde. Le changement prend effet à la requête suivante, sans déconnexion générale.

### Politique de mot de passe

Sous la configuration du realm : longueur minimale, classes de caractères exigées, niveau de
hachage.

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

## Configuration base

Un bloc par base de T10 — comptes, coffre, configuration. Pour chacune : type (`H2_LOCAL`,
`H2_REMOTE`, `POSTGRESQL_REMOTE`), hôte, port, nom de base, schéma, identifiants, réglages du pool.
Une base que l'application fournit elle-même (`DbTarget.of`) s'affiche en lecture seule.

« Enregistrer » refuse une cible qui partagerait sa place, son compte ou son mot de passe avec une
autre base de T10 — celle en service ou celle enregistrée pour le prochain démarrage. Le démarrage
fait la même vérification.

« Enregistrer » exige un « Tester » réussi. Pour H2 local, le test vérifie simplement que le
dossier est inscriptible.

> Le changement ne prend effet **qu'au redémarrage suivant**. La connexion n'est jamais rebranchée
> à chaud.

---

## Configuration captcha

Fournisseur (`NONE`, `TURNSTILE`, `ALTCHA`) et clés. La clé de site part dans le navigateur ; la
clé secrète ne quitte jamais le serveur et est chiffrée en base.

Le test de connectivité Turnstile vérifie que Cloudflare reconnaît la clé secrète, sans résoudre de
défi réel. Altcha est auto-hébergé : il n'a aucune clé externe à valider.

Activer un captcha ne concerne pas que les pages : la connexion, la création de compte et la
récupération par clé de secours l'exigent aussi quand elles arrivent par un servlet ou un client
HTTP. Un servlet appelé par un programme — une application mobile, un autre service — doit alors
déclarer `@AccountRealm(captchaExempt = true)`, sinon ses connexions sont refusées.

---

## Configuration OIDC

Enregistrement des fournisseurs d'identité. Découverte automatique via
`.well-known/openid-configuration` à partir de l'`issuer`.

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
- Si le jeton d'identité ne porte pas l'email, T10 interroge `/userinfo` avant de refuser.

Suppression d'un fournisseur : confirmation obligatoire.

---

## Gestion des utilisateurs

Liste paginée avec recherche par **email**, **nom d'utilisateur** ou **idUser**.

L'administrateur connecté est **exclu de sa propre liste** — c'est ce qui l'empêche de se bloquer
ou de se retirer le rôle `ADMIN` et de s'enfermer dehors.

Sur un utilisateur sélectionné :

**Rôles** — groupe de cases à cocher (`USER`, `ADMIN`, et `DEV` pour qui détient `DEV` sur ce
realm), appliqué en un enregistrement.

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
`Admin.unblockAccount` avec session).

Un compte bloqué l'apprend à sa tentative de connexion, **quel que soit le mot de passe** saisi.

Un blocage ne vaut pas seulement à la prochaine connexion : la session en cours est fermée à sa
requête suivante, dans la minute, avec un message dédié.

**Verrou d'urgence.** Un titulaire peut bloquer lui-même son compte depuis *Mon compte* →
*Connexions*, pour la durée choisie par le développeur. La liste le distingue d'un blocage
d'administrateur : « **Verrou d'urgence** jusqu'au … » (ou « permanent »). Il se lève ici, comme un
blocage : **Gérer** → *Débloquer*. Le titulaire, lui, ne peut pas le lever. Voir
[Sécurité](03-SECURITE.md#sessions).

### Demandes de création de compte

L'onglet **Inscriptions en attente** montre, pour le realm administré, les inscriptions qui
attendent **l'accord du realm** — celles d'un realm déclaré `withAccountVerification(...)` —, avec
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

## Transfert de base

Pour les comptes et la configuration : export H2 et export des données (format PostgreSQL). Pour le
coffre : un export chiffré seulement. Puis la restauration des trois bases. Voir
[Exploitation](04-EXPLOITATION.md#sauvegarder-et-restaurer) pour les formats et la migration.

- **Export du coffre.** Il consomme une clé de secours, puis demande une phrase de passe, soumise à
  la même règle qu'un mot de passe du realm. Le fichier (`.gevf`) est chiffré par cette phrase, que
  T10 ne conserve nulle part.
- **Restauration.** On dépose les trois exports : comptes, configuration, puis le coffre, avec une
  clé de secours et sa phrase de passe. Rien ne change sur le moment : chaque base est
  **remplacée** au prochain démarrage du serveur, et l'on se reconnecte avec les identifiants de
  l'installation exportée. Un dépôt incomplet attend. Un dépôt s'annule tant que le serveur n'a pas
  redémarré.
- La restauration ne lit **que des données** : aucune instruction SQL du fichier n'est exécutée, et
  chaque base est remplacée en entier ou pas du tout. Elle est proposée sur tous les moteurs.

**Configuration base, bornée.** L'hôte n'accepte qu'un nom d'hôte ou une adresse IP, les paramètres
de pilote une liste fermée (voir [Configuration](02-CONFIGURATION.md#exiger-une-connexion-tls-vérifiée)).
Le test de connexion ne renvoie que le type d'échec — authentification refusée, serveur injoignable,
base introuvable —, jamais le message du serveur contacté : le formulaire servait à sonder le réseau
du serveur. Le mot de passe enregistré est scellé.

Les exports contiennent tous les secrets de l'installation. Ils sont générés au moment où le
navigateur demande le fichier, jamais à l'ouverture de l'onglet, et le fichier temporaire est
supprimé aussitôt.

---

## Documentation

Cette documentation, consultable depuis le panel.

---
