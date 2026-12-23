# Plan — permissions et rôles : la base des droits avant la v1

État : **livré en 0.0.177 (14 décembre 2026)**. Proposé le 22 novembre 2026, modèle validé le même jour, le reste décidé le 10 décembre 2026, l'annotation et l'escalade le 14 décembre 2026 (voir [Décidé](#décidé)). Une seule version : l'API d'abord, l'écran en dernier.

## Pourquoi

Aujourd'hui, les droits tiennent dans quatre valeurs fixes : `GUEST`, `USER`, `ADMIN`, `DEV`. Un realm ne peut pas créer ses propres niveaux d'accès (modération, par exemple) sans que T10 change.

Le modèle retenu est celui des **permissions et des rôles** :
- une permission est un droit précis ;
- un rôle regroupe des permissions ;
- un compte a des rôles.

T10 déclare ses permissions et livre des rôles qui reprennent les droits actuels, plus un modérateur. Un realm peut déclarer ses propres permissions et ses propres rôles, sans toucher à T10.

Ce qui relève d'une ressource précise reste dans l'application : la modération d'un groupe donné de HiF, par exemple.

## Un moteur, deux modes

Il n'y a **qu'un seul moteur** de droits (permissions et rôles) : chaque contrôle passe par lui, quel que soit le mode. Deux mécanismes côte à côte demanderaient deux chemins de contrôle à tester et à garder d'accord, et une page contrôlée d'un côté pourrait être oubliée de l'autre.

Ce qui change d'un mode à l'autre, c'est ce que le realm déclare et ce que l'écran montre.

| | Mode de base (par défaut) | Mode expert |
|---|---|---|
| Comment on y est | le realm ne fait rien | le realm implémente `RolesSupport` : c'est explicite et visible dans le code |
| Rôles | les rôles livrés par T10, nommés par l'enum `Role` | les rôles livrés, plus ceux que le realm déclare |
| Permissions | celles de T10, jamais montrées | celles de T10, plus celles du realm |
| Sur une vue ou une servlet | `@AccountRealm` seul (être membre, `t10.acces`), ou `@RequiredPermission` avec une permission de T10 | `@RequiredPermission` avec aussi les permissions du realm |
| Écran d'admin | une liste de rôles à cocher | les rôles, le détail de leurs permissions |

Un realm passe en mode expert en implémentant `RolesSupport` ; il revient au mode de base en le retirant. Ses rôles déclarés restent alors inertes (voir [Le stockage et la reprise](#5-le-stockage-et-la-reprise)).

## Relevé

Une cinquantaine de décisions sont prises aujourd'hui sur un rôle :
- 23 fichiers du cœur, 14 de T10-vaadin, 1 de T10-rest ;
- `Role.ADMIN` apparaît 25 fois, `DEV` 22, `GUEST` 18, `USER` 10.

Les principaux points :

| Où | Aujourd'hui |
|---|---|
| `AdminPageDisplay` | pages d'admin en `ADMIN` (tableau de bord, comptes, demandes, captcha, OIDC, surveillance, journal, mots de passe), pages d'exploitation en `DEV` (realm, bases, structure, doc) |
| `Admin.java` | contrôles `ADMIN`/`DEV`, `canGrantDevRole` |
| `MenuModel`, `Oidc` | entrées et liaisons selon le rôle |
| `AdminAccountBootstrap` | premier administrateur |
| `AccountVerifiedService`, `UserService` | `ADMIN` passe outre l'inscription fermée |
| `@AccountRealm` | `requiredRoleForNoPublicAccess`, `USER` par défaut |
| `T10Callbacks.onRoleChanged(Set<Role>)` | rappel vers l'hôte |
| `ApiTokenService` | un jeton porte un sous-ensemble de rôles |
| T10-vaadin | `RealmPortion`, `AdminCenter`, `DevCenter`, `AdminPanelBase`, `AdminDashboard`, `AuditLogViewer`, `ConfigHistoryViewer`, `UserAdminDetail` |
| Stockage | `confUserRole(idUser, idRealm, listRole)`, par exemple `"USER,ADMIN"` |

## Dessin

### 1. Les permissions

- Une permission est un identifiant `domaine.action`.
- Le préfixe `t10.` est réservé. En mode expert, un realm déclare les siennes sous son propre préfixe (`hif.message.supprimer`), chacune avec une clé de libellé `<Projet><Quelquechose>` présente dans les cinq langues. Une clé vide refuse le realm au démarrage ; une clé absente d'une langue du realm n'est qu'un avertissement au démarrage (depuis 0.0.179, `RoleCatalogs.missingLabels`), l'id s'affiche à sa place.
- Chaque permission a une **portée** :
  - **realm** : elle vaut sur ce realm seulement ;
  - **installation** : elle vaut pour toute l'installation, et ne peut jamais entrer dans un rôle déclaré par un realm. Elle ne compte **que pour une session connectée au realm par défaut** (celui qui donne l'instance) : un exploitant connecté sur HiF n'a pas les écrans d'installation, il doit se connecter au realm par défaut. C'est la règle des réglages globaux depuis la 0.0.161, et elle vaut dans les deux modes, puisque `t10.exploitant` (`DEV`) existe aussi en mode de base. **Changement par rapport à `DEV` aujourd'hui**, qui les donne depuis tout realm.

Catalogue de T10, granularité moyenne (suffisante puisqu'en mode de base personne ne voit les permissions) :

| Portée realm | Portée installation |
|---|---|
| `t10.comptes.gerer` : fiches, blocages | `t10.installation.bases` |
| `t10.comptes.roles` : attribuer les rôles | `t10.installation.structure` |
| `t10.demandes.valider` | `t10.installation.realms` |
| `t10.realm.securite` : captcha, OIDC, mots de passe | `t10.installation.journaux` : journaux et historique de tous les realms |
| `t10.surveillance` | `t10.installation.doc` |
| `t10.journal.lire` | |
| `t10.inscription.fermee` : créer un compte quand l'inscription est fermée | |

### 2. Les rôles livrés et l'enum `Role`

T10 livre quatre rôles. L'enum `Role` est **gardée** : elle n'est plus le moteur, mais le nom de ces rôles livrés, le vocabulaire du mode de base. Un invité est un compte sans rôle (`GUEST`).

| Enum | Rôle livré | Contenu |
|---|---|---|
| `GUEST` | aucun | compte sans rôle |
| `USER` | `t10.membre` | être membre du realm |
| `MODERATOR` (nouveau) | `t10.moderateur` | `t10.membre`, plus `t10.demandes.valider`, `t10.journal.lire` et `t10.surveillance` : valider les demandes et voir ce qui se passe, sans gérer les comptes, leurs rôles ni la sécurité du realm |
| `ADMIN` | `t10.admin` | toutes les permissions realm de T10, plus `t10.membre` (donc tout ce que peut le modérateur) |
| `DEV` | `t10.exploitant` | les permissions d'installation |

- Chaque valeur donne son identifiant (`Role.ADMIN.id()` donne `"t10.admin"`).
- `MODERATOR` demande sa clé de libellé `T10RoleModerator` dans les cinq langues.
- Le contenu exact du modérateur reste ajustable au moment du chantier.

### 3. Les rôles d'un realm (mode expert)

- Un rôle regroupe des permissions et peut en inclure d'autres (`includes`).
- **Un rôle du realm ne contient que des permissions du realm** (son préfixe), et peut inclure d'autres rôles du realm ou `t10.membre` — jamais `t10.moderateur`, `t10.admin`, `t10.exploitant` ni une autre permission `t10.`. Les droits de T10 s'attribuent toujours à part, par les rôles livrés : un chef de HiF qui doit aussi administrer reçoit `hif.chef` **et** `t10.admin`, deux cases visibles.
- Le realm les déclare en implémentant `RolesSupport` :

```java
public class HifRealm implements FullRealmDefinition, RolesSupport {
    @Override public Map<String, PermissionDefinition> permissions() { return Map.of(
        "hif.message.supprimer", PermissionDefinition.realm("HiFPermissionMessageSupprimer"),
        "hif.compte.avertir", PermissionDefinition.realm("HiFPermissionCompteAvertir")); }

    @Override public Map<String, RoleDefinition> roles() { return Map.of(
        "hif.moderation", RoleDefinition.of("HiFRoleModeration", "hif.message.supprimer", "hif.compte.avertir")
                                        .includes("t10.membre"),
        "hif.chef", RoleDefinition.of("HiFRoleChef").includes("hif.moderation")); }

    // Depuis 0.0.180 : les rôles que reçoit le compte d'installation.
    @Override public Set<String> initialRoles() { return Set.of("hif.chef"); }

    // Depuis 0.0.185 : le fichier qui porte les libellés ci-dessus (hif_fr.properties, hif_en.properties…).
    @Override public String labelBundle() { return "hif"; }
}
```

- **Les libellés** se lisent dans le fichier que donne `labelBundle()` : un bundle du classpath de l'application, ou un identifiant de ses `translationFiles()`. Une clé absente de ce fichier est cherchée dans `account`, puis l'id s'affiche. Sans `labelBundle()`, seul `account` est lu, comme avant la 0.0.185. Les rôles et permissions `t10.` sont toujours nommés par `account` : le fichier du realm ne les renomme pas.

### 4. Les vérifications

- **Dans le code :** `Permissions.has(realmId, session, "hif.message.supprimer")`, et `Permissions.hasRole(realmId, session, Role.MODERATOR)` en mode de base.
- **Sur une vue ou une servlet :** une seule règle, par permission. `@AccountRealm` dit le realm et l'accès ; `@RequiredPermission("…")`, posée à côté, dit la permission demandée. Sans elle, c'est `t10.acces` : être membre du realm. `requiredRoleForNoPublicAccess` a disparu de `@AccountRealm`.
- **Pas d'escalade, à la lettre :** pour attribuer ou retirer un rôle, il faut `t10.comptes.roles` et détenir soi-même toutes les permissions qu'il donne, celles du realm comprises. Le premier titulaire d'un rôle de realm est donc attribué par le code : depuis 0.0.180, `RolesSupport#initialRoles` le donne au compte d'installation. À chaque démarrage, un rôle initial que plus aucun compte du realm ne détient revient au compte d'installation. Un rôle que quelqu'un détient n'est pas touché, et un exploitant peut donc le déplacer. Sans cela, une installation neuve n'a personne pour attribuer les rôles du realm, et ses pages restent fermées à tous. Si l'hôte désactive le compte d'amorçage et crée lui-même ses administrateurs (`Admin.registerAdminAccount`), le premier qu'il crée reçoit les rôles initiaux que personne ne détient encore (depuis 0.0.181). Seul le compte d'installation reçoit les rôles initiaux, ou à défaut un administrateur créé par le code de l'hôte, jamais un compte ordinaire du realm. Le code peut aussi attribuer un rôle directement (`Roles.setRoleIds`). Un rôle que l'acteur ne peut pas attribuer n'est pas non plus retiré par omission : l'écran le garde. `t10.exploitant` ne s'attribue qu'entre exploitants, sur le realm par défaut ; `Admin.canGrantDevRole` est remplacée par `Permissions.canGrant`.
- **Jetons d'API :** un jeton porte un sous-ensemble de permissions. À chaque appel, ce sous-ensemble est recoupé avec ce que le compte détient à ce moment.
- **Au démarrage**, chacun de ces cas est refusé avec un message clair, inscrit dans le journal de T10 comme les autres refus depuis la 0.0.174 :
  - une permission inconnue ;
  - dans un rôle de realm, une permission `t10.` ou un rôle livré autre que `t10.membre` (donc aussi toute permission d'installation) ;
  - une boucle d'`includes` ;
  - un rôle initial (`initialRoles`) qui n'est pas un des `roles()` du realm ;
  - un identifiant `t10.` déclaré par un realm ;
  - `@RequiredPermission` avec une permission que le realm ne connaît pas (en mode de base, seules celles de T10 existent), ou sans `@AccountRealm`.

### 5. Le stockage et la reprise

- Pas de nouvelle table : `confUserRole.listRole` garde les identifiants des rôles du compte.
- Les anciennes valeurs `USER`, `ADMIN` et `DEV` sont relues comme les rôles livrés, puis réécrites à la première modification.
- Un rôle retiré du code (ou laissé par un realm revenu au mode de base) reste inerte. L'admin le signale et propose de le purger à la demande.

### 6. Les conséquences

- **L'API :**
  - l'enum `Role` reste, avec `MODERATOR` en plus ; un hôte en mode de base n'a rien à changer ;
  - `onRoleChanged` passe à des identifiants de rôles (les rôles livrés gardent leur valeur d'enum à côté) ;
  - `RealmPortion` décrit des permissions.

  HiF et le projet de test suivent de leur côté ; ils ne sont pas adaptés ici.
- **L'écran d'admin :** en mode de base, la fiche d'un compte montre une liste de rôles à cocher. En mode expert, elle liste les rôles du realm et ceux de T10, séparément, avec leurs permissions ; les rôles de T10 qui donnent des droits d'administration (`t10.moderateur`, `t10.admin`, `t10.exploitant`) sont marqués comme tels.

### 7. L'ordre de construction, dans une seule version

1. Les permissions internes de T10 remplacent les tests de rôle, sans changement visible ; l'enum devient le nom des rôles livrés, `MODERATOR` est ajouté.
2. Le mode expert : `RolesSupport`, la vérification au démarrage, `requiredPermission`, les jetons, la reprise du stockage.
3. L'écran, dans ses deux présentations.

## Décidé

- **14 décembre 2026 (pendant le chantier) :**
  - escalade « à la lettre » (voir [Les vérifications](#4-les-vérifications)) ;
  - une annotation à part, `@RequiredPermission`, valable dans les deux modes ;
  - une seule règle d'accès : la permission, `t10.acces` par défaut ; `requiredRoleForNoPublicAccess` retiré ;
  - ajout de la permission `t10.acces` (dans `t10.membre`), qui représente l'appartenance au realm.
- **10 décembre 2026 :**
  - un seul moteur, deux modes (base par défaut, expert par `RolesSupport`) ;
  - l'enum `Role` gardée comme vocabulaire du mode de base, ni supprimée ni dépréciée ;
  - un rôle modérateur livré ;
  - granularité moyenne du catalogue ;
  - **pas de droits de T10 dans les rôles d'un realm** : ils s'attribuent à part, par les rôles livrés (seul `t10.membre` peut être inclus) ;
  - **permissions d'installation depuis le realm par défaut seulement**, dans les deux modes.
- **22 novembre 2026 :** le modèle permissions et rôles, base définitive avant la v1.

Livré en 0.0.177.
