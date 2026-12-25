# Plan — la structure des trois bases : trois places, un déplacement, une archive

État : **validé le 6 octobre 2026** (idée du 5 octobre, décisions 1 à 30 du 6 octobre). **Codé en 0.0.144**, les cinq étapes dans une seule version — voir [Ce que le code a précisé](#ce-que-le-code-a-précisé).

## Pourquoi

Le coffre est la seule source des empreintes de mots de passe et des clés (2FA, OIDC, captcha). Il ne sait pas à qui elles sont : seules les bases des comptes et de configuration les nomment. Le balayage (`VaultOrphanSweep`) supprime ce que ces deux bases ne nomment pas.

Confirmé par test (5 octobre 2026) : si la base des comptes que T10 ouvre n'est pas celle qui va avec le coffre (cible neuve, schéma vide, mauvaise machine), deux passes du balayage, espacées d'une heure, détruisent les empreintes et les clés des comptes. Définitif, sauf archive prise avant.

## Décisions

1. Les trois bases forment **un bloc** : trois places, chacune avec sa cible (H2 local, H2 distant, PostgreSQL, ou la base fournie par l'application) et sa migration Flyway.
2. **Le but est le mélange** : chaque place peut changer seule (par exemple PostgreSQL pour les comptes, H2 distant pour la configuration, le coffre conservé). **Une place non renseignée garde la base actuelle** (`null`).
3. **L'export et l'archive portent toujours les trois structures**, même quand une seule place change.
4. **L'hôte n'a la priorité qu'une fois, quand rien n'existe.** Ce que son code d'initialisation donne à `RealmRegister.databases(...)` est une **graine** : elle sert au premier démarrage, puis T10 garde la structure et le code de l'hôte ne la modifie plus. C'est la règle déjà appliquée à la classe d'un realm (`RealmSettingsSupport`) : les valeurs du code amorcent, ce qui est enregistré prévaut ensuite.
5. Après l'initialisation, **seul l'écran** change la structure.
6. L'import entre dans l'écran de choix de la configuration de la base.
7. L'archive est un **zip** par défaut, son format se choisit par une **enum**, pour tous les systèmes. Seul le coffre y est chiffré (clé de secours + phrase de passe, comme le `.gevf` actuel).
8. Ancien coffre injoignable : **refus explicite et notification d'abandon**.
9. La 0.0.143 est un build intermédiaire : on n'en garde ni le bloc « fichier H2 interne », ni l'écran de transfert séparé.
10. **Pas d'équivalent de `configId()`** pour les bases : le code de l'hôte ne reprend jamais la main sur la structure enregistrée.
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

### Reste ouvert après la 0.0.144

- **Déplacer une base avec ses données** demandait une archive déjà en main : l'archive que télécharge
  le déplacement n'est pas celle qu'il importe, et aucune archive ne se prend sans déplacement.
  Réglé par les décisions 31 à 38 (0.0.145).

## Décisions du 6 octobre, après la 0.0.144 (validées, 0.0.145)

31. **Une base déplacée vers une cible vide, sans import, démarre vide** — après la confirmation qui
    dit ce que cela coûte. Le contenu actuel ne suit jamais une base : pour le garder, on l'exporte,
    puis on l'importe.
32. **L'export est un jeu**, dans une vue de « Système actuel des bases » : une seule action écrit les
    trois bases **au même instant** — `accounts.sql`, `configuration.sql` (données seules, en-têtes de
    moteurs) et `vault.sql.gevf` (clé de secours et phrase de passe) —, chacune marquée de
    l'**identifiant du jeu** (et de l'installation), le tout dans un `.zip` ou un `.tar.gz`
    (`ArchiveFormat`). Revient sur la décision 24.
33. **L'import a sa vue, et il est tout ou rien.** Une vue « Import » regroupe les trois fichiers :
    `accounts.sql`, `configuration.sql` et `vault.sql.gevf` avec sa phrase de passe — **jamais une
    archive** (`.zip`, `.tar.gz`), qui n'a aucune permission d'import. Les trois fichiers doivent porter
    le **même identifiant de jeu** — trois bases du même instant, dont les liens tiennent —, sinon
    l'import est refusé. Import donné : dans les trois vues de base, « Passer » se désactive, chacune
    passe par « Tester et continuer » (la cible actuelle testée de nouveau, ou une autre), et l'import
    **remplace** le contenu de chaque cible au redémarrage. Son rôle : charger une version des données
    — le dev peut avoir plusieurs jeux. Revient sur les décisions 19 et 20 (plus d'import partiel, plus
    d'import dans les vues de base) et sur « l'import seulement dans une base vide ».
34. **« Passer » ignore tout** : ni place ni contenu ne changent.
35. **L'archive de « Exporter et initialiser » est la sauvegarde** : l'état des trois bases juste
    avant le déplacement, au format d'un jeu d'export (32) — un jeu comme un autre, qu'on réimporte
    pour revenir en arrière. Elle reste obligatoire (23) et ne se dépose pas dans l'écran qui la
    produit.
36. **On n'écrase pas la base d'une autre installation**, sauf bascule au Résumé « Écraser la base
    d'une autre installation », désactivée par défaut, montrée seulement quand une cible en contient
    une ; activée, la confirmation nomme l'installation écrasée.
37. ~~**Pas de suppression des anciennes données**~~ — **remplacée par les décisions 48 à 51 (0.0.151)**. Ce qu'un
    déplacement laissait derrière lui restait ; on le retirait à la main.
38. **Aucune API externe** pour la structure : c'est le cœur de T10. Export, import et déplacement
    passent seulement par les écrans du DevCenter ; le code reste dans le paquet interne `db` (non
    exporté par `module-info`). Prolonge la décision 15.
39. **La vue « Import » vient en premier** : Import → Comptes → Coffre → Configuration → Résumé. Sa
    présence décide ce que proposent les vues de base.
40. **La taille maximale se choisit** : un réglage du DevCenter, une seule borne pour **tous** les
    imports et exports de bases (fichiers déposés, jeux exportés, archive de sauvegarde). Par défaut
    64 Mo. Pour qu'une borne haute ne se paie pas en mémoire, imports et exports passent **en flux**
    (fichier par fichier, instruction par instruction), jamais un fichier entier en mémoire.
41. **L'instance, portée par le realm par défaut.** Chaque T10 qui tourne appartient à une
    **instance** ; son identifiant, c'est le realm déclaré par défaut dans le code qui le porte :
    `AppConfig#withDefaultRealm("…")` (minuscules et chiffres, une lettre d'abord, 16 caractères au
    plus) — `withDefaultRealm()` sans identifiant disparaît. Obligatoire et unique dans l'application :
    un seul realm est déclaré par défaut, les autres n'en donnent aucun — ils prennent celui de
    l'application. **Aucun ordre imposé** : un realm enregistré avant le realm par défaut attend
    (`PENDING`) ; T10 ne démarre, ne touche à ses fichiers et n'ouvre ses bases qu'à l'arrivée du realm
    par défaut. Refus explicites : identifiant nul, vide ou invalide (à l'appel) ; deux realms déclarés
    par défaut ; realm par défaut jamais enregistré — les requêtes attendent sur la page de
    démarrage, et le journal dit pourquoi. T10 ne stocke l'identifiant nulle part : il le reçoit à
    chaque démarrage. Le réglage enregistré qui change
    le realm par défaut en cours de route ne déplace pas l'instance : elle reste celle du realm déclaré
    dans le code.
42. **Un identifiant, pas une garantie d'unicité.** La ligne `confInstallation` des trois bases porte
    l'identifiant : l'« installation » des décisions précédentes est désormais l'instance. Des
    applications qui donnent le **même** identifiant sont **la même instance**, voulue comme telle :
    elles partagent son dossier et ses bases — un T10 qui sert de système d'administration à plusieurs
    applications, par exemple. Des bases qui portent l'identifiant d'une **autre** instance sont
    refusées, au premier démarrage comme aux suivants : des instances différentes ne partagent jamais
    les tables de T10. Pour deux déploiements séparés d'une même application, l'hôte lit l'identifiant
    dans sa propre configuration. Une instance partagée suit sa structure ensemble : un déplacement ou
    un import s'applique au premier redémarrage, les autres applications le suivent au leur. Le
    nettoyage du coffre ne touche que des bases de son instance. Un import inscrit l'instance qui
    importe dans les trois bases importées (le jeu ne dit plus que d'où il vient) ; un déplacement qui
    garde les trois bases d'une autre instance demande la bascule du Résumé (36), confirmée en nommant
    l'instance, et les inscrit à son nom — l'autre est alors refusée à son démarrage suivant, jamais
    servie en silence.
43. **Un dossier par instance** : `<racine T10>/<id>/` (la racine reste `T10_DATA_DIR`, sinon
    `%ProgramData%\project-t48\T10` ou `/var/lib/project-t48/T10` depuis la 0.0.187) tient tout ce qui est propre à l'instance — `DB` (structure,
    fichiers H2 locaux, taille maximale), `dbTargetConfig`, `dbRestorePending`, `configuration-file`
    (la clé maîtresse : chaque instance a la sienne), `configAccountAdmin`, `adminAudit`. Rien ne reste
    commun.
44. **L'identifiant dans les noms**, ~~en suffixe~~ **en préfixe obligatoire depuis la 0.0.146
    (décision 47)**, pour que plusieurs instances cohabitent sur un même serveur sans rien détruire.
    En 0.0.145 : un nom laissé vide devenait `accounts_<id>`, un nom donné était gardé tel quel.
45. **Un identifiant ne change pas.** Dossier de l'instance perdu : le même code donne le même
    identifiant, et le premier démarrage reprend ses bases. Identifiant changé dans le code : un autre
    dossier, donc un premier démarrage, et des bases qui portent l'ancien sont refusées en nommant les
    deux. Un autre identifiant est une autre instance — son dossier, ses bases ; ses données viennent
    d'un export.
46. **Passage à la 0.0.145** : des fichiers de l'ancien répertoire commun (`DB`, `dbTargetConfig`, …
    à la racine) sans dossier d'instance : démarrage **refusé**, en le disant — T10 ne sait pas à
    quelle application ils appartiennent, elles les partageaient toutes. On les déplace à la main dans
    `<racine>/<id>/` de l'application à qui ils reviennent, ou on les supprime. Une structure ainsi
    reprise garde ses noms (rien ne bouge) ; ses bases, qui portent une installation tirée avant les
    instances, reçoivent l'identifiant au démarrage si ce sont bien celles de la structure (leurs
    sceaux). Des bases déjà inscrites au nom d'une autre instance sont refusées comme ailleurs.
    **Amendé en 0.0.146 (décision 47)** : seulement si ses bases sont des fichiers H2 locaux ; une
    base sur un serveur sans le préfixe refuse le démarrage.

### Ce que le code a précisé (0.0.145)

- **L'instance** (`functions/T10Instance`) est donnée par `RealmRegister#register` dès que le realm
  déclaré par défaut arrive, avant tout accès aux fichiers ; sous Quarkus dev, un rechargement la
  relit des configurations gardées. `withDefaultRealmMarked()` pose le drapeau sans instance : c'est
  celui que T10 pose lui-même (réglage enregistré), l'instance reste celle du code.
- **Une autre instance prise, ou une installation d'avant** : `InstallationIdentity#establish`
  accepte des bases d'un autre identifiant seulement si le déplacement appliqué les importe ou les
  garde toutes les trois (`DbMove#takesOther`), ou si l'identifiant n'a pas la forme d'une instance
  (UUID de la 0.0.144) et que les sceaux sont ceux attendus. Elles sont alors réécrites au nom de
  l'instance, avec leur sceau (gardées) ou un nouveau (importées).
- **Les bases d'une autre instance se gardent toutes les trois** : `DbMove` refuse une autre
  instance dont une base resterait en place ou démarrerait vide, et `StructureMoves#plan` le dit
  (`INSTANCES_MIXED`). Avec un import, `plan` exige le jeu et ses trois bases (`IMPORT_INCOMPLETE`),
  et une cible d'une autre instance sans la bascule donne `OTHER_INSTANCE_NOT_CHOSEN`.
- **Un déplacement validé par une autre instance** (fichiers copiés à la main d'un dossier à
  l'autre) est mis de côté au démarrage, jamais appliqué.
- **Les noms de l'instance** (préfixés depuis la 0.0.146) sont écrits à l'enregistrement (`DbManager#withInstanceNames` : graine de
  l'hôte et formulaire de l'écran), jamais déduits à l'ouverture : une structure d'avant la 0.0.145
  garde ses noms. L'écran compare deux cibles sur leurs noms effectifs (`withEffectiveNames`).
- **L'export porte la ligne `confInstallation`**, qui doit dire l'instance de l'en-tête ; un export
  sans jeu (d'avant la 0.0.145) ou sans cette ligne est refusé.
- **Une clé de secours par export** dans *Système actuel des bases* : le formulaire de clé revient
  après chaque téléchargement.

## Décision du 6 octobre, après la 0.0.145 (validée, 0.0.146)

47. **Le préfixe de l'instance, obligatoire sur un serveur.** PostgreSQL n'a pas de fichier : seul le
    nom sépare deux instances sur un même serveur. Donc :
    - **Ce qui le porte** : sur PostgreSQL, le schéma seul (la base reste libre, `t10` par défaut) ;
      sur un serveur H2, le nom de la base. Le fichier H2 local n'en a pas besoin (dossier de
      l'instance).
    - **Un nom donné sans le préfixe le reçoit** : `accounts` devient `shop_accounts`,
      `shop_accounts` reste tel quel ; vide, `shop_<base>`. L'écran affiche `shop_` fixe devant le
      champ.
    - **Un pool de l'application** (`DbTarget.of`) dont le schéma courant ne commence pas par
      `<id>_` est refusé à sa première utilisation (T10 ne peut pas le renommer).
    - **Une structure enregistrée sans le préfixe** (0.0.144 reprise sur un serveur, `accounts_shop`
      de la 0.0.145) : démarrage refusé, en nommant la base et le nom attendu. Pas de reprise avant
      la v1 : on repart de bases neuves.

### Ce que le code a précisé (0.0.146)

- `T10Instance#prefix`, `isPrefixed` (sans tenir compte de la casse : H2 met les noms en
  majuscules) et `prefixed` (ajoute le préfixe s'il manque).
- `DbManager#withInstanceNames` préfixe la graine de l'hôte et le formulaire ; `prefixProblem`
  (configuration) et `suppliedPrefixProblem` (pool) disent le refus. Ouvrir une configuration non
  préfixée (`buildDescribed`) ou un pool hors préfixe (`useSupplied`) lève une
  `IllegalStateException`.
- `StructureBoot` : `connectionProblem` vérifie le préfixe au premier démarrage et pour un
  déplacement (mis de côté sinon) ; `requirePrefixedNames` refuse au démarrage une structure
  enregistrée sans lui, avant tout le reste.
- Une cible d'une autre instance reste possible si ses schémas ont été renommés à la main
  (`ALTER SCHEMA … RENAME`) : la bascule de la décision 36 s'applique comme avant.

## Décisions du 11 octobre : ce qu'un déplacement laisse (0.0.151)

L'identifiant d'instance et le sceau de chaque base rendent sûre la suppression que la décision 37
écartait : T10 prouve, avant d'effacer, que ce qu'il efface est bien la base qu'il a quittée.

48. **À la demande**, jamais automatique : une rubrique « Bases laissées par un déplacement » de
    *Système actuel des bases*, disponible **dès** le démarrage qui a réussi le déplacement — l'archive
    téléchargée, obligatoire, en garde la copie.
49. **Entièrement** : le fichier H2 local, le **schéma** PostgreSQL (`DROP SCHEMA … CASCADE` — jamais la
    base de données, qui reste libre), la base de l'instance sur un serveur H2 (`DROP ALL OBJECTS DELETE
    FILES`). Il ne reste que les journaux. Un compte qui ne possède pas son schéma : refus, « supprimez-le
    vous-même ».
50. **Groupée** : une action, une clé de secours, pour toutes les bases laissées. Tout ou rien sur les
    vérifications — une base qui n'est plus celle laissée (autre instance, autre sceau) ou dont le serveur
    ne répond pas retient tout ; on peut la **retirer de la liste sans supprimer**. Puis une par une : une
    suppression qui échoue reste dans la liste, le même bouton la reprend.
51. **Les vérifications** : chaque base laissée est ouverte et doit porter cette instance **et** le sceau
    noté au départ, **et** ce sceau n'est celui d'aucune base en usage — un déplacement qui garde la même
    base sous une autre adresse (un nom au lieu d'une IP) ne laisse rien. Déjà vide ou en usage : retirée
    de la liste sans rien effacer. Un pool de l'application : listé, à retirer à la main (T10 ne peut pas le
    rouvrir). Un déplacement défait ne laisse rien ; ceux faits avant la 0.0.151 non plus (rien n'a été noté).

### Ce que le code a précisé (0.0.151)

- `LeftDatabases` (paquet `db`) : `noteMove` (appelé par `StructureBoot#settle` quand le déplacement a
  réussi), `check`, `deleteAll`, `forget`. La liste vit dans `DB/left.json`, mots de passe scellés par la
  clé maîtresse comme `structure.json`.
- Écran : `LeftDatabasesPart`, dans `DbSystemView`, absent quand rien n'est laissé ; journal
  d'administration `db.left.delete`, `db.left.refused`, `db.left.forget`.

## Décisions du 11 octobre : les secrets perdus (0.0.152)

Le nettoyage du coffre retire ce que personne ne nomme ; l'inverse — une ligne qui nomme ce que le
coffre n'a plus — restait une exception au déchiffrement, sans recours.

52. **Une base restaurée seule depuis une sauvegarde plus ancienne d'elle-même** n'est pas un défaut :
    le nettoyage du coffre est une mesure de stabilité. Documenté (04-EXPLOITATION), rien de codé.
53. **Un secret perdu refuse toujours, n'éteint jamais une protection** : il se lit `LOST`
    (`SecretState`, à côté de `NONE` et `PRESENT`), jamais comme « rien de configuré » — une double
    authentification perdue reste demandée. Le marqueur `T10:LOST` s'écrit dans la colonne même : pas de
    colonne en plus.
54. **Un secret perdu ne ferme jamais la porte par laquelle on le répare** : le captcha passe à ALTCHA
    avec une clé de T10, pas en erreur (le développeur qui n'a que le web resterait dehors).
55. **La réparation est au développeur** : désactivée par défaut, une API (`RealmRegister#repairLostSecrets`,
    posée une fois) et un interrupteur à l'écran. Comptes et configuration, même règle.
56. **La clé ALTCHA suit la règle des mots de passe du realm** (écran, `Captcha.setConfig`, et `withCaptcha`
    au démarrage) ; l'écran en génère une.

### Ce que le code a précisé (0.0.152)

- `GlobalEncryptCipher#read` rend l'état et la valeur ; `PasswordHasher#verify` refuse un marqueur ou une
  empreinte absente au prix d'une vérification ; les lecteurs (comptes, OIDC, captcha) ne lèvent plus.
- `LostSecrets` (paquet `db`) : `scan` (les lignes d'abord, le coffre ensuite), passe horaire à deux
  observations et comparer-puis-écrire (`WHERE colonne = valeur lue`) ; `VaultReference#onLost` dit
  `MARK` ou `DELETE_ROW` par colonne. Choix dans `lost-secret-repair.txt`, à côté de la structure.
- `AltchaStandIn` : une clé par realm, tirée sous sa règle, gardée le temps de la JVM.
- Écrans : `LostSecretsPart` dans `DbSystemView` ; le captcha montre la clé perdue, la règle et
  « Générer une clé » ; un fournisseur OIDC perdu n'est plus proposé à la connexion, marqué pour
  l'administrateur ; journal `vault.lost.mark`, `vault.lost.delete`, `vault.lost.repair`.

## Les limites laissées en 0.0.146, tranchées le 11 octobre (0.0.153)

- **Dossier de l'instance perdu** : documenté (04-EXPLOITATION) — sur un serveur, les bases sont
  reprises avec leur contenu ; en H2 local, bases neuves.
- **Préfixe ajouté sans avertissement** à un nom donné par le code : comportement voulu, documenté.
- **Longueur restante** : 63 caractères au plus, préfixe compris (`DbTargetRules#NAME_MAX_LENGTH`) ; le
  champ préfixé est borné à ce qui reste et le dit ; un nom trop long est refusé en le disant.
- **« schema null »** : un pool qui ne travaille dans aucun schéma est refusé en disant que le schéma
  qu'il nomme n'existe pas.
- **Bases de la 0.0.145** : récupérables — renommées avec le préfixe, `DB/structure.json` supprimé, elles
  sont reprises avec leur contenu (`StructureBootTest#lostStructureTakesBackRenamedServerDatabases`) ; le
  refus du démarrage donne désormais ce chemin.
