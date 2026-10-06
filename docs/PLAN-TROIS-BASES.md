# Plan — T10 sur trois bases : comptes, coffre, configuration

État : **validé le 1ᵉʳ octobre 2026** (décisions en fin de document).

> Depuis la 0.0.144, l'écran « Configuration base » et l'écran de transfert n'existent plus : la
> place des bases se décide au premier démarrage, puis change par l'écran « Structure des bases »
> (voir [le plan de la structure](PLAN-STRUCTURE-BASES.md)). Ce plan reste l'historique du découpage.

Décisions du 1ᵉʳ octobre 2026 :

- trois bases : **comptes**, **coffre**, **configuration** ;
- chacune a son schéma, ses identifiants et sa machine ;
- le chantier se fait avant la v1.

## 1. Ce qui va où

| Base | Tables | Ce qu'elle dit |
|---|---|---|
| **Comptes** | `confUser`, `confUserRealm`, `confUserRole`, `confUserSetting`, `confUserRegistrationStep`, `confAccountBlobVerif`, `userBlock`, `userPendingOrder`, `userKey`, `userDeviceToken`, `userApiToken`, `userWebAuthnCredential` | qui existe, où, avec quels droits |
| **Coffre** | `confEncryptKeyVault`, `confHashValueVault`, `confHashParameterVault` | de quoi vérifier et déchiffrer, sans dire à qui |
| **Configuration** | `confCaptchaConfig`, `confOidcProvider`, `confRealmSetting` (les surcharges de realm et de politique de mot de passe) | comment l'installation se comporte |

### Ce qui change

- **Les surcharges de realm et de politique de mot de passe entrent dans la base de configuration.** Elles vivent aujourd'hui en XML sur la machine de l'application (`RealmConfigOverrideStore`, `PasswordPolicyOverrideStore`). Elles vont dans une table générique, `confRealmSetting` (realm, nom du réglage, valeur en JSON), qui remplace la table `confRealmConfigOverride` jamais utilisée. À la fin, toute la configuration est au même endroit.

### Ce qui ne change pas

**La clé reste à part de ce qu'elle chiffre.**

- **Secret du second facteur** : il est chiffré dans `confUserRealm`, donc dans la base des comptes. Sa clé est au coffre.
- **Secrets des fournisseurs OIDC et des captchas** : ils sont chiffrés dans la base de configuration. Leurs clés sont au coffre.
- **Empreintes** (mots de passe, clés de secours, appareils, jetons) : elles sont au coffre, sous un identifiant opaque.

Aucune base ne livre donc à elle seule un secret utilisable :

- les comptes sans le coffre : des chiffrés sans clés ;
- le coffre sans les comptes : des clés et des hashes que rien ne rattache à une personne ;
- la configuration sans le coffre : des secrets OIDC et captcha chiffrés.

### Ce qui reste en fichiers sur la machine de l'application

- l'accès aux trois bases : trois cibles, chaque mot de passe scellé par la clé maîtresse ;
- la clé maîtresse ;
- le journal d'audit des administrateurs ;
- le fichier du compte administrateur initial (voir la question 4).

## 2. Écrire dans plusieurs bases

Aucune opération ordinaire n'utilise une transaction qui couvre plusieurs tables : seul l'import le fait. Le découpage ne fait donc perdre **aucune** atomicité qui existe aujourd'hui.

Une seule règle, pour que tout échec entre deux bases ne laisse qu'une entrée orpheline au coffre, jamais une ligne qui nomme une entrée disparue :

- **Création** : d'abord le coffre, puis la ligne qui y renvoie.
- **Suppression** : d'abord la ligne, puis l'entrée du coffre. Ce qui la nomme est lu avant, puisque c'est parfois la ligne elle-même qui porte sa référence. *(Corrigé à l'étape 4 : le plan disait l'inverse. Le code mêlait les deux ordres ; avec le ramassage, celui-ci est le seul dont l'échec ne laisse rien de cassé.)*
- **Ramassage des orphelins** (`VaultOrphanSweep`, toutes les heures).
  - Il relit les colonnes qui nomment une entrée du coffre, déclarées en un seul endroit (`T10Databases.VAULT_REFERENCES`).
  - Il supprime au coffre ce que personne ne nomme, à deux conditions : l'entrée a plus d'une heure (date de création au coffre), et le passage précédent l'avait déjà trouvée sans référence. Une écriture en cours, ou une référence qui passe d'une demande au compte qu'elle devient entre deux lectures, n'est donc jamais prise pour une orpheline.
  - Une valeur chiffrée devenue illisible suspend la suppression de toute clé, tant qu'elle ne se relit pas.
- **Les tâches qui lisent les bases** (ce ramassage, la purge des demandes de compte) démarrent quand l'hôte a donné ses bases (fin de son `register()`, ou dernier observateur de démarrage sous Quarkus), jamais pendant l'initialisation de T10.

## 3. Le contrat avec l'hôte

- **Trois cibles au lieu d'une.** `RealmRegister#databases(new T10DbTargets(accounts, vault, configuration))`, avant `register()` : pour chaque base une `DbTarget` — une configuration T10 (H2, H2 serveur, PostgreSQL ; nom de base et schéma réglables) ou un `DataSource` fourni par l'application —, ou `null` pour le H2 local. Chaque base garde le mécanisme « décidé au premier usage ».
- **Par défaut, sans cible** : trois fichiers H2 distincts dans le dossier de données (`DB/accounts`, `DB/vault`, `DB/configuration`).
- **DevCenter** : l'écran « Configuration base » affiche trois blocs, chacun avec son hôte, ses identifiants et son bouton « Tester ».
- **Contrôle au démarrage** : deux bases qui partagent les mêmes identifiants, ou la même base, font refuser le démarrage, **H2 compris**.
  - Les trois fichiers H2 par défaut reçoivent donc chacun leur propre utilisateur et leur propre mot de passe, générés à la création et scellés par la clé maîtresse.
  - Le contrôle porte aussi sur une même cible donnée deux fois (même URL et même schéma).
  - Réalisé à l'étape 5 (`DbSeparation`) : même endroit (serveur, base, schéma), même compte sur le même serveur, ou même mot de passe → refus. L'écran « Configuration base » refuse aussi d'enregistrer une telle cible.

## 4. Les migrations

- Trois arborescences Flyway, chacune avec son historique : `db/migration/T10/accounts`, `…/vault`, `…/configuration`.
- Chaque base repart d'un **V1 propre**, regroupant ce que V1 à V6 font aujourd'hui.

## 5. Les installations existantes

**Aucun code de migration** : T10 n'est qu'en phase de test. Les bases d'essai (`data\tomcat`, `data\quarkus`) et celle de globalEncryptPrism se recréent : on supprime leur dossier de données.

Au démarrage, une ancienne base unique (son historique Flyway V1 à V6) **fait refuser le démarrage**, avec un message qui dit de la supprimer. Cette base n'est jamais ouverte comme si elle était l'une des trois nouvelles.

## 6. Quand une base manque

| Base absente | Effet |
|---|---|
| Comptes | rien ne fonctionne, comme aujourd'hui (réponse 500 « base en échec ») |
| Coffre | plus de connexion, d'inscription ni d'opération à clé, avec un message clair (« Service momentanément indisponible », réalisé en 0.0.135, le même pour toute base injoignable) ; les sessions déjà ouvertes continuent leurs pages |
| Configuration | T10 garde en mémoire la dernière configuration lue ; l'écriture de réglages est refusée |

## 7. Export et import

- Un export par base ; chaque export nomme sa base (`-- T10 base : <nom>`) et, depuis la 0.0.143, les moteurs qu'il convient (`-- T10 moteurs : h2-postgres`) : voir `docs/04-EXPLOITATION.md`, « Moteurs et vérifications ».
- **Le coffre s'exporte chiffré** *(révisé à l'étape 6 : le plan l'excluait de l'écran, ce qui rendait la migration H2 → PostgreSQL incomplète)*.
  - Une clé de secours est consommée.
  - Une phrase de passe, soumise à la même règle qu'un mot de passe du realm, chiffre le fichier (`fileLock` de globalEncrypt-vector 1.7.0). T10 ne la garde nulle part.
- **La restauration remplace les trois bases, ensemble, au redémarrage suivant** (`PendingRestore`).
  - Les trois exports sont déposés depuis l'écran et vérifiés au dépôt. Le coffre demande une clé de secours et sa phrase de passe, aussitôt remplacée par un secret scellé de T10.
  - Au démarrage, une fois les bases connues et avant les réglages stockés, la purge et le ramassage : tout est relu et vérifié, puis comptes, configuration, coffre sont remplacés.
  - Un dépôt incomplet attend. Une restauration refusée est mise de côté avec sa raison, jamais réessayée.
  - Le ramassage démarre après : il trouve des bases cohérentes, sans délai de grâce particulier.

## 8. Ordre de réalisation

Une version et des tests verts à chaque étape :

1. **Trois gestionnaires dans `AppContext`** : chaque service reçoit le sien. Les trois visent encore la même base, donc le comportement ne change pas.
2. **Trois arborescences Flyway** et les trois fichiers H2 par défaut.
3. **Le déplacement** : surcharges de realm et de politique de mot de passe en base de configuration. (Les jetons d'API passent déjà par le coffre : leur colonne `secretHash` n'en garde que la référence.)
4. **Ordre des écritures et ramassage des orphelins.**
5. **Contrat de l'hôte** (`register`), contrôle des identifiants au démarrage, et écran « Configuration base » à trois blocs.
6. **Export et import par base.**
7. **Projet d'essai**, en trois paliers :
   - trois H2 ;
   - ton PostgreSQL local avec trois schémas et trois utilisateurs ;
   - tes trois machines virtuelles.

## Décisions

1. Un V1 propre par base : **oui**.
2. Deux bases avec les mêmes identifiants : **démarrage refusé, H2 compris**.
3. Migration des installations existantes : **aucune**, les bases de test se recréent.
4. Fichier du compte administrateur initial (mot de passe en clair) : **pas dans ce chantier**.
