# Plan — permissions et rôles : la base des droits avant la v1

État : **proposé le 22 novembre 2026**, choix du modèle validé le même jour (« une base définitive avant la version 1 »). Quatre décisions restent ouvertes, voir [À trancher](#à-trancher). Cible : **0.0.176**, une seule version, l'API d'abord et l'écran en dernier.

## Pourquoi

Aujourd'hui, les droits tiennent dans quatre valeurs fixes : `GUEST`, `USER`, `ADMIN`, `DEV`. Un realm ne peut pas créer ses propres niveaux d'accès (modération, par exemple) sans que T10 change.

Le modèle retenu est celui des **permissions et des rôles** :
- une permission est un droit précis ;
- un rôle regroupe des permissions ;
- un compte a des rôles.

T10 déclare ses permissions et livre des rôles qui reprennent exactement les droits actuels. Un realm déclare ses propres permissions et ses propres rôles, sans toucher à T10.

Ce qui relève d'une ressource précise reste dans l'application : la modération d'un groupe donné de HiF, par exemple.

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
- Le préfixe `t10.` est réservé. Un realm déclare les siennes sous son propre préfixe (`hif.message.supprimer`), chacune avec une clé de libellé `<Projet><Quelquechose>` présente dans les cinq langues.
- Chaque permission a une **portée** :
  - **realm** : elle vaut sur ce realm seulement ;
  - **installation** : elle vaut pour toute l'installation, et ne peut jamais entrer dans un rôle déclaré par un realm.

Catalogue de T10, proposé avec une granularité moyenne :

| Portée realm | Portée installation |
|---|---|
| `t10.comptes.gerer` : fiches, blocages | `t10.installation.bases` |
| `t10.comptes.roles` : attribuer les rôles | `t10.installation.structure` |
| `t10.demandes.valider` | `t10.installation.realms` |
| `t10.realm.securite` : captcha, OIDC, mots de passe | `t10.installation.journaux` : journaux et historique de tous les realms |
| `t10.surveillance` | `t10.installation.doc` |
| `t10.journal.lire` | |
| `t10.inscription.fermee` : créer un compte quand l'inscription est fermée | |

### 2. Les rôles

- Un rôle regroupe des permissions et peut en inclure d'autres (`includes`).
- T10 livre trois rôles qui reprennent exactement les droits d'aujourd'hui :

  | Rôle livré | Remplace | Contenu |
  |---|---|---|
  | `t10.membre` | `USER` | être membre du realm |
  | `t10.admin` | `ADMIN` | toutes les permissions realm de T10, plus `t10.membre` |
  | `t10.exploitant` | `DEV` | les permissions d'installation |

  Un invité est un compte sans rôle.
- Le realm déclare ses rôles dans son contrat. Un realm qui ne déclare rien fonctionne comme aujourd'hui.

```java
@Override public Map<String, RoleDefinition> roles() { return Map.of(
    "hif.moderation", RoleDefinition.of("HiFRoleModeration", "hif.message.supprimer", "hif.compte.avertir")
                                    .includes("t10.membre"),
    "hif.chef", RoleDefinition.of("HiFRoleChef").includes("hif.moderation", "t10.admin")); }
```

### 3. Les vérifications

- **Dans le code :** `Permissions.has(realmId, session, "hif.message.supprimer")`.
- **Sur une servlet :** `@AccountRealm(requiredPermission = "…")` remplace `requiredRoleForNoPublicAccess`. Par défaut, il faut être membre du realm.
- **Pas d'escalade :** on n'attribue qu'un rôle dont on détient soi-même toutes les permissions. `t10.exploitant` ne s'attribue qu'entre exploitants, comme `canGrantDevRole` aujourd'hui.
- **Jetons d'API :** un jeton porte un sous-ensemble de permissions. À chaque appel, ce sous-ensemble est recoupé avec ce que le compte détient à ce moment.
- **Au démarrage**, chacun de ces cas est refusé avec un message clair, inscrit dans le journal de T10 comme les autres refus depuis la 0.0.174 :
  - une permission inconnue ;
  - une permission d'installation dans un rôle de realm ;
  - une boucle d'`includes` ;
  - un identifiant `t10.` déclaré par un realm.

### 4. Le stockage et la reprise

- Pas de nouvelle table : `confUserRole.listRole` garde les identifiants des rôles du compte.
- Les anciennes valeurs `USER`, `ADMIN` et `DEV` sont relues comme les rôles livrés, puis réécrites à la première modification.
- Un rôle retiré du code reste inerte. L'admin le signale et propose de le purger à la demande.

### 5. Les conséquences

- **L'API change :**
  - l'enum `Role` disparaît (si la décision 3 est retenue) ;
  - `onRoleChanged` passe à des identifiants de rôles ;
  - `RealmPortion` décrit des permissions.

  HiF et le projet de test suivent de leur côté ; ils ne sont pas adaptés ici.
- **L'écran d'admin :** la fiche d'un compte liste les rôles du realm et de T10. Un badge « droits d'administration » marque un rôle qui contient des permissions realm `t10.`.

### 6. L'ordre de construction, dans une seule version

1. Les permissions internes de T10 remplacent les tests de rôle, sans changement visible.
2. Les rôles déclarés par le realm, la vérification au démarrage, `requiredPermission`, les jetons, la reprise du stockage.
3. L'écran.

## À trancher

1. **Granularité du catalogue de T10 :** une dizaine de permissions comme ci-dessus, plus fine (une par page), ou plus grossière ?
2. **Permissions realm de T10 dans les rôles d'un realm** (`hif.chef` ci-dessus) : recommandé oui, puisque c'est explicite et visible.
3. **L'enum `Role` :** suppression tout de suite (recommandé : base nette avant la v1), ou alias déprécié pendant un temps ?
4. **Portée des permissions d'installation :** valent-elles seulement depuis le realm par défaut, ou depuis tout realm où l'exploitant est connecté, comme `DEV` aujourd'hui ?
