# Panel d'administration

**Deux panels, deux rôles.**

| Route | Rôle | Écrans |
|---|---|---|
| `/adminCenter` | `ADMIN` | tableau de bord, utilisateurs, politique de mot de passe, captcha, OIDC, surveillance sécurité, journal d'audit |
| `/devCenter` | `DEV` | configuration realm, configuration base, transfert de base, documentation |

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
> `t10.testMode`, désactivation du compte de bootstrap) exigent un accès à la machine.

**Qui peut accorder `DEV` : seul un compte qui le détient.** Sans cette règle, un administrateur se
promeut en deux clics et la séparation devient décorative. La case n'est même pas proposée à qui
n'a pas le rôle, et `Admin.updateRoles` refuse l'escalade côté serveur. Symétriquement, un
enregistrement de rôles par un administrateur ordinaire **préserve** le `DEV` de sa cible : le
formulaire ne propose pas le rôle, donc chacun de ses envois l'omet, et enregistrer remplace le
jeu de rôles.

**Le compte primaire de chaque realm reçoit `DEV` à chaque démarrage** (voir
`AdminAccountBootstrap`) : c'est le compte que reçoit la personne qui installe l'application, et le
rôle ne peut donc pas lui être retiré depuis un navigateur. Une installation qui n'en veut aucun
désactive le compte de bootstrap — décision prise dans le code, là où ce genre de décision
appartient.

Un sélecteur de realm est présent sur tous les écrans **sauf** *Configuration base* et *Transfert
de base*, qui portent sur l'installation entière et non sur un realm.

---

## Conventions communes

Trois règles tenues par tous les formulaires :

1. **Toute action qui persiste un secret externe** (base, clé Turnstile, secret OIDC) est gardée
   par un bouton **Test**. « Enregistrer » reste désactivé tant que le test n'a pas réussi pour les
   valeurs affichées.
2. **Toute action irréversible en un clic** (realm par défaut, suppression d'un provider OIDC,
   import de base) passe par une boîte de confirmation.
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

Nom de l'application, thème sombre, inscription publique, connexion activée, **expiration de
session**, et le drapeau realm par défaut.

Le drapeau realm par défaut est en lecture seule sur le realm qui le porte déjà, et demande une
confirmation explicite pour être déplacé : il ne peut appartenir qu'à un realm à la fois, et le
poser ici le retire de son porteur actuel.

Baisser l'expiration de session peut raccourcir des sessions ouvertes sur **d'autres** realms —
c'est le plus court qui gagne. Le changement prend effet à la navigation suivante, sans
déconnexion générale.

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

Type (`H2_LOCAL`, `H2_REMOTE`, `POSTGRESQL_REMOTE`), hôte, port, identifiants, réglages du pool.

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
- Si le jeton d'identité ne porte pas l'email, T10 interroge `/userinfo` avant de refuser.

Suppression d'un fournisseur : confirmation obligatoire.

---

## Gestion des utilisateurs

Liste paginée avec recherche par **email**, **nom d'utilisateur** ou **idUser**.

L'administrateur connecté est **exclu de sa propre liste** — c'est ce qui l'empêche de se bloquer
ou de se retirer le rôle `ADMIN` et de s'enfermer dehors.

Sur un utilisateur sélectionné :

**Rôles** — groupe de cases à cocher (`GUEST`, `USER`, `ADMIN`), appliqué en un enregistrement.

**Blocage** — durée choisie dans une liste fermée :

| Choix | Effet |
|---|---|
| Débloquer | lève le blocage en cours |
| 1 heure / 1 jour / 7 jours / 30 jours | blocage temporaire |
| Définitif | blocage sans échéance |

La case **global** bloque sur *tous* les realms ; décochée, le blocage ne vaut que pour le realm
courant.

Un blocage est effectif immédiatement, pas seulement à la prochaine connexion : la session en cours
est fermée à la navigation suivante, avec un message dédié.

---

## Journal d'audit

Toutes les actions d'administration : date, administrateur, realm, action, détails. Fichier local
append-only, hors base — il doit rester lisible même si l'action journalisée a cassé la connexion à
la base.

---

## Surveillance sécurité

Ce que les protections font **en ce moment**.

**Comptes verrouillés (anti-bruteforce)** — clés sous backoff, nombre d'échecs, temps restant, et
une action pour lever le verrou. Utile quand un utilisateur légitime s'est verrouillé lui-même.

**Limitation de débit par IP** — nombre de tentatives par clé dans la fenêtre de 60 secondes, et
les deux plafonds en vigueur (strict / assoupli). Les clés sont des condensats HMAC : aucune IP
n'est lisible ici, par construction.

---

## Transfert de base

Export H2, export PostgreSQL, import H2. Voir [Exploitation](04-EXPLOITATION.md#sauvegarder-et-restaurer)
pour les formats, la migration, et l'avertissement sur l'import — qui est **additif, pas une remise
à zéro**.

Les exports contiennent tous les secrets de l'installation. Ils sont générés au moment où le
navigateur demande le fichier, jamais à l'ouverture de l'onglet, et le fichier temporaire est
supprimé aussitôt.

---

## Documentation

Cette documentation, consultable depuis le panel.

---
