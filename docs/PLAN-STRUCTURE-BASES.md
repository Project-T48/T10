# Plan — la structure des trois bases : trois places, un déplacement, une archive

État : **validé le 6 octobre 2026** (idée du 5 octobre, décisions 1 à 30 du 6 octobre). **Codé en 0.0.144**, les cinq étapes dans une seule version — voir [Ce que le code a précisé](#ce-que-le-code-a-précisé).

## Pourquoi

Le coffre est la seule source des empreintes de mots de passe et des clés (2FA, OIDC, captcha). Il ne sait pas à qui elles sont : seules les bases des comptes et de configuration les nomment. Le balayage (`VaultOrphanSweep`) supprime ce que ces deux bases ne nomment pas.

Confirmé par test (5 octobre 2026) : si la base des comptes que T10 ouvre n'est pas celle qui va avec le coffre (cible neuve, schéma vide, mauvaise machine), deux passes du balayage, espacées d'une heure, détruisent les empreintes et les clés des comptes. Définitif, sauf archive prise avant.

## Décisions

1. Les trois bases forment **un bloc** : trois places, chacune avec sa cible (H2 local, H2 distant, PostgreSQL, ou la base fournie par l'application) et sa migration Flyway.
2. **Le but est le mélange** : chaque place peut changer seule (par exemple PostgreSQL pour les comptes, H2 distant pour la configuration, le coffre conservé). **Une place non renseignée garde la base actuelle** (`null`).
3. **L'export et l'archive portent toujours les trois structures**, même quand une seule place change.
4. **L'hôte n'a la priorité qu'une fois, quand rien n'existe.** Ce que son code d'initialisation donne à `RealmRegister.databases(...)` est une **graine** : elle sert au premier démarrage, puis T10 garde la structure et le code de l'hôte ne la modifie plus. C'est la règle déjà appliquée à `appPref(new AppConfig())` : les valeurs du code amorcent, ce qui est enregistré prévaut ensuite.
5. Après l'initialisation, **seul l'écran** change la structure.
6. L'import entre dans l'écran de choix de la configuration de la base.
7. L'archive est un **zip** par défaut, son format se choisit par une **enum**, pour tous les systèmes. Seul le coffre y est chiffré (clé de secours + phrase de passe, comme le `.gevf` actuel).
8. Ancien coffre injoignable : **refus explicite et notification d'abandon**.
9. La 0.0.143 est un build intermédiaire : on n'en garde ni le bloc « fichier H2 interne », ni l'écran de transfert séparé.
10. **Pas d'équivalent de `withDeleteOldConfig()`** pour les bases : le code de l'hôte ne reprend jamais la main sur la structure enregistrée.
11. **L'écran peut reprendre une base fournie par l'application** (`DataSource`) et la déplacer vers une cible gérée par T10. Ensuite, la connexion que l'application continue de donner est ignorée.
12. **La structure dit « fournie par l'application » et l'application ne la donne plus** : démarrage refusé, avec un message explicite. Jamais de repli sur H2 local.
13. **Le code de l'hôte diffère de la structure enregistrée** : avertissement dans le journal et `Callout` dans « Système actuel », sans effet.
14. **Installations existantes** : rien de prévu, T10 est en construction (les bases de test se recréent).
15. **Import par l'API** : non, l'import passe seulement par l'écran.
16. **Premier démarrage : les connexions d'abord.** T10 teste les trois connexions avant d'enregistrer quoi que ce soit. Un échec refuse le démarrage et **n'enregistre rien**, pour qu'une graine fausse ne bloque pas les démarrages suivants : l'hôte corrige son code et redémarre.
17. **L'identifiant d'installation est gardé** : il couvre ce que la graine ne voit pas (contenu derrière une connexion de l'application, fichier de cible modifié à la main, sauvegarde restaurée, base remplacée derrière la même adresse). Il est créé avec la structure, une fois les trois connexions du premier démarrage réussies.
18. **Il s'écrit dans le V1** de chacune des trois bases : les bases de test sont à recréer (la somme de contrôle Flyway change).
19. **Import partiel** : accepté seulement depuis une archive de **la même installation**. Une archive d'une autre installation ne s'importe qu'en remplaçant les trois bases ensemble.
20. **Les imports se placent dans chaque vue de base**, après « Tester et continuer ». Le fichier d'archive se dépose une fois, au premier import demandé, et sert aux autres vues.
21. **« Tester et continuer » lit l'identifiant de la nouvelle cible** : vide → « Importer » ou « Démarrer vide » ; même installation → « Garder son contenu », sans import ; autre installation → refusé, sauf si les trois bases sont remplacées ensemble.
22. **Le Résumé, dans cet ordre** : clé de secours → clé valide → le champ de la clé disparaît → la navigation est verrouillée sur le Résumé → apparaissent la phrase de passe (deux champs, règle d'un mot de passe du realm) et le choix du format d'archive → tout rempli : le bouton **Exporter et initialiser** s'active.
23. **L'archive est toujours obligatoire** et liée à l'initialisation : une seule action l'exporte et initialise le déplacement.
24. **L'archive est aussi le format d'import.** Les exports séparés par base disparaissent avec l'écran de transfert de 0.0.143.
25. **L'enum d'archive a deux valeurs : `ZIP` et `TAR_GZ`** (pour Linux). `commons-compress` passe de dépendance de test à dépendance d'exécution.
26. **Les en-têtes de moteurs de 0.0.143 restent**, dans chaque fichier SQL de l'archive.
27. **Pas de garde dans le balayage** : son comportement est sain, et c'est pour ne pas le modifier que la structure est réécrite. L'identifiant, vérifié avant chaque passe, suffit.
28. **Le déplacement s'applique au redémarrage suivant.** C'est une opération de coupure : le redémarrage est indispensable. Après « Exporter et initialiser », un message demande de redémarrer le serveur.
29. **Aucune copie de l'archive sur le serveur** : elle n'existe que par le téléchargement. Les comptes en clair ne restent pas sur le disque du serveur applicatif.
30. **Règle générale** : tout ce qui demande un redémarrage suit la règle de la graine. Le code de l'hôte n'a la priorité qu'à l'initialisation ; ensuite la valeur enregistrée prévaut et seul l'écran de T10 la change. Aujourd'hui, cela concerne les cibles des bases et la restauration en attente ; le bouton d'arrêt d'urgence reste un réglage local de la JVM, pas du code de l'hôte.

## La structure et le code de l'hôte

### Aujourd'hui

À chaque démarrage, T10 choisit, pour chaque base : la base fournie par l'hôte (`DataSource`), sinon la cible enregistrée depuis l'écran, sinon la cible décrite par l'hôte (`DbConfig`), sinon H2 local. Le code de l'hôte est donc relu à chaque démarrage, et une valeur modifiée dans ce code change une base sans que personne ne le voie dans l'écran.

### Avec la règle de la graine

- **Premier démarrage** (aucune structure enregistrée) : pour chaque place, ce que l'hôte donne à `.databases(...)`, sinon H2 local. T10 teste d'abord les trois connexions (et leur séparation). Toutes réussies : il enregistre la structure obtenue (les mots de passe scellés, comme aujourd'hui). Une seule échoue : démarrage refusé, avec la base et la raison, et **rien n'est enregistré** ; le démarrage suivant relit le code de l'hôte, corrigé.
- **Démarrages suivants** : la structure enregistrée, et elle seule. Ce que l'hôte donne à `.databases(...)` est ignoré. S'il diffère de la structure, T10 le dit (journal, et `Callout` dans l'écran « Système actuel ») sans rien changer.
- **Déplacement** : par l'écran uniquement ; la structure enregistrée change au redémarrage qui suit la validation.

Le risque de l'API est fermé par construction : une valeur modifiée dans le code de l'hôte ne déplace plus aucune base.

### La seule exception : la base fournie par l'application (`DataSource`)

Un pool fourni par l'hôte n'est pas un réglage que T10 peut enregistrer : c'est un objet que l'hôte doit lui redonner à chaque démarrage. La structure enregistre alors « fournie par l'application » pour cette place, et T10 utilise ce que l'hôte lui donne. C'est le seul cas où le code de l'hôte compte encore après l'initialisation, et c'est là que l'identifiant d'installation protège.

- L'application ne la donne plus à un démarrage : **démarrage refusé**, avec la base et la marche à suivre (`.databases(...)` avant `register()`). Jamais de repli sur H2 local : ce serait une base vide devant un coffre plein.
- L'écran peut la **reprendre** et la déplacer vers une cible gérée par T10. Ensuite, la connexion que l'application donne encore est ignorée (avertissement, comme tout écart du code). C'est sans retour : ni l'écran ni le code ne remettent une place sous une connexion de l'application.

### L'identifiant d'installation

Il reste utile pour ce que la règle de la graine ne voit pas : une `DataSource` qui pointe ailleurs, un fichier de cible modifié à la main, une sauvegarde de serveur restaurée, une base remplacée derrière la même adresse.

- Un identifiant aléatoire, créé au premier démarrage, écrit dans une ligne de **chacune des trois bases**, et transporté par les exports et l'archive.
- Vérifié au démarrage, une fois la restauration en attente appliquée et avant les réglages stockés, la purge et le balayage. Le balayage le revérifie juste avant de supprimer.

| Ce que T10 trouve | Effet |
|---|---|
| Trois bases neuves | l'identifiant est créé et écrit dans les trois |
| Trois identifiants égaux | normal : une base qui change d'adresse en gardant ses données ne déclenche rien |
| Une ou deux bases neuves, les autres égales | démarrage refusé, sauf déplacement validé dans l'écran pour cette base : import (qui apporte l'identifiant) ou « démarrer vide » confirmé |
| Identifiants différents | démarrage refusé, avec les bases concernées : deux installations mélangées |

## Le déplacement, base par base

Pour chaque place changée, le dev choisit son contenu :

- **Importer** depuis l'archive. Un import qui ne remplace qu'une partie des bases n'est accepté que si l'archive vient de **la même installation** (même identifiant que les bases conservées). Sinon les trois sont remplacées ensemble.
- **Démarrer vide**, après une confirmation qui dit ce que cela entraîne pour cette base :
  - comptes vides : les entrées du coffre qu'ils nommaient seront supprimées par le nettoyage ;
  - coffre vide : les comptes restent, mais plus personne ne peut se connecter ni lire un second facteur ;
  - configuration vide : les réglages sont perdus, et les clés de ses secrets deviennent orphelines.

Les vérifications de 0.0.143 (moteurs des exports, refus d'un dépôt qui ne convient pas) restent.

## L'écran (décidé le 6 octobre 2026)

Deux écrans, l'un nouveau, l'autre en lecture seule.

**Système actuel (lecture seule).** Un `Callout` par base : ce qui est en service (type, serveur, base, schéma, utilisateur, moteur) et d'où cela vient (graine de l'application, base fournie par l'application, écran, H2 local par défaut). Un `Callout` d'avertissement quand le code de l'hôte déclare autre chose que la structure enregistrée. Rien ne s'y modifie.

**Nouvelle structure.** Un `DynamicPanel` (vaadinUi) de quatre vues :

| Vue | Contenu |
|---|---|
| Comptes, Coffre, Configuration | en tête, un `Callout` du système actuel de cette base ; le formulaire de la nouvelle cible ; deux boutons : **Passer** (la base actuelle est conservée, `null`) et **Tester et continuer** (essai de connexion, séparation des bases, puis vue suivante) |
| Résumé | ce qui change et ce qui est conservé ; demande d'une **clé de secours**. Clé valide : le champ de la clé disparaît, la navigation est **verrouillée** sur le Résumé (`NavigationGuard`), puis apparaissent la phrase de passe et le choix du format d'archive ; tout rempli, le bouton **Exporter et initialiser** s'active (décision 22) |

Si le coffre actuel est injoignable : rien n'est enregistré ni armé, et un message dit que le déplacement est abandonné.

## L'archive

- `t10-archive-<date>.<extension>` : `manifest.txt` (version de T10, date, moteurs, identifiant d'installation), `accounts.sql`, `configuration.sql`, `vault.sql.gevf`.
- **Le format est une enum** (`ArchiveFormat`) : chaque valeur porte son extension, son écriture et sa lecture. Ajouter un format plus tard ne touche ni l'écran ni la restauration.
- **Pour que le même fichier s'ouvre partout** (Windows, Linux, macOS) : noms d'entrées en `/`, sans accent ni espace, en UTF-8, sans chemin absolu ni `..`, sans droits Unix ni dates locales. Une lecture refuse toute entrée qui sort du dossier. Manifeste en UTF-8, fins de ligne `\n`.
- Deux valeurs : `ZIP` (avec le JDK) et `TAR_GZ` (avec `commons-compress` 1.27.1, qui passe en dépendance d'exécution). Le format se choisit dans le Résumé.

## Un hôte sans écran

Sa structure ne change plus après le premier démarrage. Pour la v1, c'est voulu. Prism n'est pas adapté (il retarde de plusieurs versions).

## Étapes

1. **Structure enregistrée et graine** : premier démarrage, structure gardée, code de l'hôte ignoré ensuite (avec avertissement), exception `DataSource`.
2. **Identifiant d'installation** : création, écriture dans les trois bases, transport par les exports, contrôle au démarrage et avant le balayage.
3. **Archive** : enum `ZIP` / `TAR_GZ`, écriture et lecture, manifeste, coffre verrouillé ; l'archive comme format d'import.
4. **Écrans** : « Système actuel », puis le `DynamicPanel` (vues, Résumé, verrouillage, action unique, abandon) ; retrait du bloc « fichier H2 interne » et du dépôt séparé.
5. Questions de test, documentation d'exploitation, puis commit.

Chaque étape : une version, des tests verts, des questions dans `QUESTIONS-NOUVELLES.md`.

Réalisé autrement, à la demande : **une seule version (0.0.144)**, de l'API à l'écran — étapes 1 à 3
(back end et tests), puis l'étape 4 (écrans), puis l'étape 5.

## Ce que le code a précisé

- **Un sceau par base**, à côté de l'identifiant d'installation (`confInstallation(installationId,
  placeSeal, createdAt)`). L'identifiant dit « même installation » ; le sceau dit « cette base-ci » :
  la structure enregistrée attend le sceau de chaque base, et refuse une ancienne copie de la même
  installation (par exemple ce qu'un déplacement a laissé derrière lui). Une base importée reçoit un
  nouveau sceau.
- **Décision 21** : un déplacement porte deux installations — celle qu'il laisse (`installationId`)
  et celle sur laquelle il a été validé (`validatedOn`). Elles ne diffèrent que si les trois bases
  sont remplacées ensemble (`DbMove` le refuse sinon). `StructureMoves.plan` fait le déplacement
  des choix de l'écran : les bases gardées d'une seule installation, l'archive importée de celle-ci ;
  rien de gardé, l'installation de l'archive.
- **Défaire** : la structure remplacée est gardée (`structure.previous.json`) jusqu'à ce que le
  démarrage qui applique le déplacement aboutisse. Un échec pendant ce démarrage — ou un démarrage
  interrompu, constaté au suivant — remet la structure d'avant et met le déplacement de côté avec sa
  raison.
- **« Exporter et initialiser »** : la clé est consommée, l'archive écrite dans le téléchargement,
  les imports déposés, puis le déplacement armé. Il n'est armé qu'une fois l'archive entièrement
  écrite vers le navigateur.
- **L'import ne se fait que dans une base vide** : un déplacement remplit une nouvelle cible, il ne
  remplace jamais une base en place (la restauration sur place de 0.0.143 disparaît).
- **L'export H2 natif disparaît** avec l'écran de transfert : l'archive ne porte que des exports de
  données, valables sur H2 comme sur PostgreSQL.

### Reste ouvert

- **Déplacer une base avec ses données** demande une archive déjà en main : l'archive que télécharge
  le déplacement n'est pas celle qu'il importe, et aucune archive ne se prend sans déplacement. À
  décider : une copie de l'ancienne place vers la nouvelle au redémarrage, ou l'archive du
  déplacement comme source d'import.
