# Plan — T10 dans la structure de bases inter-projets

État : **décidé le 14 décembre 2026, chantier reporté** (après les permissions). La règle commune est celle de HiF, `BASES-INTER-PROJETS.md` (HiF 2.0.0-beta-117, décisions du 13 décembre 2026) ; ce plan dit comment T10 la suit. Toutes les décisions sont prises, voir [Décidé](#décidé). Une seule version : l'API et la base d'abord, l'écran en dernier. Remplace, une fois livré, [PLAN-TROIS-BASES](PLAN-TROIS-BASES.md) et [PLAN-STRUCTURE-BASES](PLAN-STRUCTURE-BASES.md) pour tout ce qui touche à la forme des bases.

## Pourquoi

Aujourd'hui T10 a trois bases à lui (comptes, coffre, configuration), chacune à sa place, avec son login, son mot de passe, son historique Flyway et son sceau ; plusieurs instances sur un même serveur sont séparées par un préfixe obligatoire. La règle inter-projets met tous les systèmes d'une installation dans **une base PostgreSQL**, découpée en schémas, avec **un historique et un sceau par système**.

T10 la suit, mais **sans renoncer à sa séparation** : chaque partie de T10 garde son propre login, qui n'a de droits que sur elle. Un login volé n'ouvre toujours qu'une partie.

## La forme

| Schéma | Ce que T10 y met | Login qui y a droit |
|---|---|---|
| `T48partCommon` | `schemaHistoryT10` (l'historique Flyway), `installT10` (le sceau) | propriétaire (migration et sceau) |
| `T48partT10Common` | les comptes : `confUser`, `confUserRealm`, `confUserRole`, `confUserSetting`, `userBlock`, `userKey`, `userWebAuthnCredential`, `userDeviceToken`, `userApiToken`, `confAccountBlobVerif`, `confUserRegistrationStep`, `userPendingOrder`, `userOidcLink`, `userSessionRenewal` | login des comptes |
| `T48partT10Settings` | la configuration : `confRealmSetting`, `confOidcProvider`, `confCaptchaConfig`, `confConfigHistory`, `confRealmIcon` | login de la configuration |
| `T48partSecurity` | le coffre seul, préfixé `t10` : `t10EncryptKeyVault`, `t10HashValueVault`, `t10HashParameterVault` | login du coffre, sur ces trois tables seulement |

- Les clés de secours, passkeys et jetons restent avec les comptes (décision du 14 décembre : « coffre seul » dans `T48partSecurity`).
- Les trois tables `confInstallation` disparaissent : un seul sceau, `installT10` (`installationId`, `store`, `placeSeal`, `createdAt`, une ligne), comme `installHiF`.
- Noms en camelCase **entre guillemets**, tables et colonnes, listés dans `tools/sql-identifiers.txt` de T10. Les index et contraintes des tables de `T48partSecurity` portent le préfixe `t10`.
- Dates en `BIGINT` millisecondes, clés étrangères `ON DELETE CASCADE` où la suppression doit suivre (conventions §4 du document commun, déjà celles de T10).

## Les logins

| Login | Droits | Quand |
|---|---|---|
| propriétaire | crée les schémas `T48partT10Common` et `T48partT10Settings`, ses tables dans `T48partSecurity` et `T48partCommon`, pose les `GRANT` | au démarrage seulement : migration, sceau, droits ; puis fermé |
| comptes | `SELECT, INSERT, UPDATE, DELETE` sur les tables de `T48partT10Common` | pool des comptes |
| configuration | idem sur `T48partT10Settings` | pool de la configuration |
| coffre | idem sur les trois tables `t10…Vault` de `T48partSecurity`, rien d'autre de ce schéma | pool du coffre |

- PostgreSQL n'accorde pas par préfixe : les `GRANT` sont posés table par table, par le dernier script de migration et revérifiés à chaque démarrage.
- Chaque pool pose sur ses connexions le chemin de recherche de **son seul** schéma : ses requêtes s'écrivent sans préfixe de schéma.
- `DbSeparation` change de règle : trois parties dans la même base sont admises si leurs **schémas** et leurs **logins** diffèrent, et leurs mots de passe aussi ; un même login pour deux parties reste refusé.

## Comment T10 s'installe dans la base

1. Flyway : `schemas("T48partCommon", "T48partT10Common", "T48partT10Settings", "T48partSecurity")`, `defaultSchema("T48partCommon")`, `table("schemaHistoryT10")`, `baselineOnMigrate(true)`, `baselineVersion("0")`, avec le login propriétaire.
2. Avant de migrer, refus si **ses** tables sont là sans **son** historique ; les tables des autres systèmes (HiF…) ne le regardent pas.
3. Un seul arbre de scripts, `db/migration/T10` : un `V1` qui crée tout ce qui existe aujourd'hui (fusion des huit scripts actuels des trois bases), chaque table qualifiée par son schéma.
4. Après la migration : le sceau `installT10` posé ou vérifié, les `GRANT` vérifiés.
5. Puis les trois pools, chacun avec son login.

## H2 local

Gardé pour une installation autonome, **avec la même disposition** : un seul fichier chiffré dans le dossier de l'instance, les mêmes quatre schémas, les mêmes noms, le même `V1`, et trois utilisateurs H2 plus le propriétaire, générés par T10 comme aujourd'hui. Un seul jeu de scripts pour les deux moteurs.

## Ce qui disparaît

- Les trois historiques (`t10_history_accounts`…) et les trois `confInstallation`.
- Les données existantes : **on repart de zéro** (décision du 14 décembre). La nouvelle version refuse une base de l'ancienne forme avec un message clair ; elle n'en lit rien. Un jeu d'export de l'ancienne forme est refusé de même.
- La base T10 de HiF et celles de tes serveurs 8090/8091 sont donc à recréer au passage.

## L'ordre de construction, dans une seule version

1. Le `V1` unique (quatre schémas, noms guillemetés), l'historique et le sceau uniques, en H2 puis PostgreSQL.
2. Les requêtes des classes `…DataBase` réécrites avec les noms guillemetés ; les trois pools sur leurs schémas, avec leurs logins.
3. Les droits table par table, leur vérification au démarrage, la nouvelle règle de `DbSeparation`.
4. La structure enregistrée (`structure.json`), l'export et l'import, le refus de l'ancienne forme.
5. L'écran *Structure des bases* de T10-vaadin.
6. Un test sur PostgreSQL réel : T10 s'installe à côté d'un HiF déjà présent dans `T48partCommon` et `T48partSecurity` sans y toucher, et l'inverse.

## Décidé

- **14 décembre 2026 :**
  - T10 suit la structure inter-projets, dans ses schémas `T48partT10Common` et `T48partT10Settings`, et dans `T48partSecurity` pour le coffre seul ;
  - **pas une connexion unique** : un login par partie, chacun sans droit ailleurs ;
  - H2 local gardé, avec la même disposition ;
  - un historique `schemaHistoryT10` et un sceau `installT10`, comme le document commun ;
  - pas de reprise des données : on repart de zéro ;
  - **le préfixe d'instance disparaît** (fin de la décision 47) : deux instances de T10 vont dans deux bases, et une instance pointée sur une base scellée par une autre est refusée par `installT10` ;
  - **on ne déplace plus que T10 entier** : un déplacement vise une base et ses logins, par le mécanisme actuel (validé à l'écran, appliqué au redémarrage, export puis import) ;
  - **T10 crée lui-même ses trois logins d'usage** sur PostgreSQL : l'exploitant ne donne que le login propriétaire, avec le droit `CREATEROLE` ; les mots de passe sont générés et scellés dans la structure, comme en H2 local.
  - **un pool fourni par l'application reste possible, à quatre** : propriétaire, comptes, configuration, coffre, chacun avec son login. T10 n'en crée alors aucun, mais vérifie au démarrage que les quatre logins diffèrent et que chacun n'a de droits que sur sa partie ; sinon refus clair.

Le chantier est **reporté** (décision du 14 décembre : « un travail futur ») ; les permissions passent avant.
