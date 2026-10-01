# Plan — T10 sur trois bases : comptes, coffre, configuration

État : **à valider**. Aucun code avant ta validation.

Décisions du 1ᵉʳ octobre 2026 :

- trois bases : **comptes**, **coffre**, **configuration** ;
- chacune a son schéma, ses identifiants et sa machine ;
- le chantier se fait avant la v1.

## 1. Ce qui va où

| Base | Tables | Ce qu'elle dit |
|---|---|---|
| **Comptes** | `confUser`, `confUserRealm`, `confUserRole`, `confUserSetting`, `confUserRegistrationStep`, `confAccountBlobVerif`, `userBlock`, `userPendingOrder`, `userKey`, `userDeviceToken`, `userApiToken`, `userWebAuthnCredential` | qui existe, où, avec quels droits |
| **Coffre** | `confEncryptKeyVault`, `confHashValueVault`, `confHashParameterVault` | de quoi vérifier et déchiffrer, sans dire à qui |
| **Configuration** | `confCaptchaConfig`, `confOidcProvider`, plus les surcharges de realm et de politique de mot de passe (aujourd'hui des fichiers XML) | comment l'installation se comporte |

### Ce qui change

- **Le hash d'un jeton d'API part au coffre.** `userApiToken.secretHash` est aujourd'hui le seul hash rangé à côté de son propriétaire. Les mots de passe, les clés de secours et les appareils passent déjà par `confHashValueVault`. Le jeton fera comme eux.
- **Les surcharges de realm et de politique de mot de passe entrent dans la base de configuration.** Elles vivent aujourd'hui en XML sur la machine de l'application (`RealmConfigOverrideStore`, `PasswordPolicyOverrideStore`). La table `confRealmConfigOverride` existe déjà, mais seul l'export la lit encore. À la fin, toute la configuration est au même endroit.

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

Les règles de l'ordre des écritures existent déjà dans le code (`V3__secret_vaults.sql` : « supprimer l'entrée du coffre avant la ligne qui la nomme »). Elles deviennent la règle commune.

- **Création** : d'abord le coffre, puis la ligne qui y renvoie. Un échec entre les deux laisse au pire une entrée orpheline au coffre, jamais une référence vers rien.
- **Suppression** : d'abord le coffre, puis la ligne, comme aujourd'hui.
- **Ramassage des orphelins.** Une tâche périodique liste les identifiants référencés par les comptes et par la configuration. Elle supprime au coffre ce que personne ne référence, mais seulement au-delà d'un délai de grâce, pour ne pas effacer une entrée qui vient d'être écrite. Le précédent existe : `findAbandonedVaultMaterial` le fait déjà pour les demandes de compte.

## 3. Le contrat avec l'hôte

- **Trois cibles au lieu d'une.** `register()` prend trois cibles : une configuration T10 (H2, H2 serveur, PostgreSQL) ou un `DataSource` fourni par l'application. Chaque base garde le mécanisme actuel « décidé au premier usage ».
- **Par défaut, sans cible** : trois fichiers H2 distincts dans le dossier de données (`DB/comptes`, `DB/coffre`, `DB/configuration`).
- **DevCenter** : l'écran « Configuration base » affiche trois blocs, chacun avec son hôte, ses identifiants et son bouton « Tester ».
- **Contrôle au démarrage** : il dit ce qui sépare réellement les trois bases (machines différentes, schémas, identifiants). La conduite face à des identifiants partagés est la question 2.

## 4. Les migrations

- Trois arborescences Flyway, chacune avec son historique : `db/migration/T10/comptes`, `…/coffre`, `…/configuration`.
- Avant la v1, chaque base repart d'un **V1 propre**, regroupant ce que V1 à V6 font aujourd'hui (question 1).

## 5. Les installations existantes

C'est le cas de tes bases d'essai et de globalEncryptPrism.

- **Au démarrage**, T10 détecte l'ancienne base unique (son historique Flyway). Il refuse de démarrer tant qu'elle n'est pas migrée, plutôt que de mélanger les deux modèles.
- **La migration** est volontaire, derrière un drapeau explicite, comme le coupe-circuit. Elle :
  1. copie chaque table vers sa base ;
  2. compare les nombres de lignes ;
  3. marque l'ancienne base comme migrée, **sans l'effacer**.

## 6. Quand une base manque

| Base absente | Effet |
|---|---|
| Comptes | rien ne fonctionne, comme aujourd'hui (réponse 500 « base en échec ») |
| Coffre | plus de connexion, d'inscription ni d'opération à clé, avec un message clair ; les sessions déjà ouvertes continuent leurs pages |
| Configuration | T10 garde en mémoire la dernière configuration lue ; l'écriture de réglages est refusée |

## 7. Export et import

- Un export par base.
- **Pas d'export du coffre depuis l'écran** : il se sauvegarde avec les outils de son serveur.
- L'import se fait base par base.

## 8. Ordre de réalisation

Une version et des tests verts à chaque étape :

1. **Trois gestionnaires dans `AppContext`** : chaque service reçoit le sien. Les trois visent encore la même base, donc le comportement ne change pas.
2. **Trois arborescences Flyway** et les trois fichiers H2 par défaut.
3. **Les déplacements** : hash des jetons d'API au coffre, surcharges de realm et de politique en base de configuration.
4. **Ordre des écritures et ramassage des orphelins.**
5. **Contrat de l'hôte** (`register`) et écran « Configuration base » à trois blocs.
6. **Migration des installations existantes.**
7. **Export et import par base.**
8. **Projet d'essai**, en trois paliers :
   - trois H2 ;
   - ton PostgreSQL local avec trois schémas et trois utilisateurs ;
   - tes trois machines virtuelles.

## Questions ouvertes

1. **Repartir d'un V1 propre par base** (avant la v1, aucune installation externe à préserver hors la migration de l'étape 6) ? Je propose oui.
2. **Deux bases avec les mêmes identifiants** : refuser de démarrer, ou seulement avertir ? Je propose de refuser hors H2, puisque des identifiants séparés sont précisément le but.
3. **La migration des installations existantes** : un drapeau au démarrage, ou un bouton du DevCenter ? Je propose le drapeau, parce que T10 ne démarre pas sans la migration.
4. **Le fichier du compte administrateur initial**, qui garde son mot de passe en clair : le traiter dans ce chantier ?
