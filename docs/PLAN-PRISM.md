# Plan — T10 utilise Prism comme serveur de clés

État : **décidé et codé le 26 décembre 2026 (0.0.189).** Restent : le bilan de santé par le port hybride, attendu de vector et de Prism, et l'essai avec un vrai Prism (étape 8). Relu par la session Prism le même jour ; ses corrections sont intégrées. Relevé fait sur Prism 2.0.3 (`globalEncrypt-prism`, `-rest`, `-vaadin`), vector 1.12.3 et T10 0.0.188. Les trois choix ouverts sont tranchés, voir [Décidé](#décidé). Une seule version : l'API d'abord, l'écran en dernier.

## En bref

- T10 devient une **application cliente** de Prism, par `remoteKeyClient` de vector. Prism n'entre pas dans le `pom.xml`, même pour les tests.
- Prism protège **une seule clé de T10**, la clé d'instance. Cette clé protège à son tour les clés du coffre, aujourd'hui en clair dans leur base.
- Facultatif : sans Prism, T10 fonctionne exactement comme aujourd'hui.

## Ce que cela change pour la sécurité

| Ce qui est volé | Aujourd'hui | Avec Prism |
|---|---|---|
| la base du coffre seule | des clés, sans ce qu'elles ouvrent | rien d'utilisable |
| les trois bases, ou leur sauvegarde | secrets de double authentification, secrets OIDC et captcha **lisibles** | illisibles sans Prism |
| les bases **et** le dossier de T10 | tout est lisible | illisibles tant que Prism refuse : on révoque l'application `t10` |
| la mémoire du serveur en marche | tout est lisible | **tout est lisible** : Prism n'y change rien |

Les empreintes de mots de passe ne sont pas chiffrées avec Prism dans cette version ([Décidé](#décidé), point 1).

## Ce que Prism offre à une application

Par son port hybride (`tcp://`, fermé par défaut, 9021 dans ses exemples) : sceller un secret, l'ouvrir, et donner une carte de clés. Rien d'autre : ce n'est **pas** un transport. Le chiffrement de bout en bout entre T10-rest et ses clients viendrait du canal de vector (`channelHttpEndpoint`), sans Prism. C'est un autre chantier.

Vérifié le 26 décembre avec un serveur de clés d'essai écrit avec vector (pas avec un vrai Prism) :

| Essai | Résultat |
|---|---|
| sceller puis ouvrir une clé de 32 octets, avec les seules bibliothèques de T10 | identique, ouverture en 89 ms |
| taille de la clé scellée par Prism | 2 291 octets |
| serveur arrêté | `UNAVAILABLE`, distinct d'un refus ou d'une clé inconnue |
| clé du coffre scellée par la clé d'instance | 140 caractères au plus ; la colonne en accepte 500 |
| fichier d'application exporté par Prism, relu par un autre type que le sien | **`null`** : il porte le nom de la classe de Prism |

## Le dessin

### Une clé d'instance, et non une demande par secret

T10 tire au hasard une clé de 32 octets, la fait sceller par Prism, et garde le résultat dans la base du coffre. Au démarrage, Prism l'ouvre une fois ; elle reste en mémoire.

Demander à Prism chaque secret du coffre ne convient pas :
- chaque connexion avec double authentification dépendrait du réseau ;
- 2 291 octets ne tiennent pas dans la colonne ;
- surtout, Prism n'accepte une clé remplacée que pendant un délai de grâce (8 jours au moins). Il faudrait resceller tout le coffre à chaque rotation, sous peine de ne plus rien ouvrir sans un geste d'administrateur dans Prism. Avec la clé d'instance, il n'y a qu'une ligne à resceller.

### Ce qui est protégé

- `confEncryptKeyVault.keySymmetric` : scellé par la clé d'instance, lié à son `idTransaction`, et marqué, pour qu'une valeur en clair et une valeur scellée ne se confondent pas.
- **Pas** la clé maîtresse locale (`T10secretMasterKey`) : elle ouvre les mots de passe des bases, donc avant tout le reste. Si Prism tourne dans le même serveur, il démarre **après** T10 ; attendre Prism à cet endroit bloquerait les deux.

### Une panne n'est pas une perte

C'est le point le plus dangereux. Aujourd'hui, un secret illisible est `LOST` : la réparation peut alors l'effacer, et l'écran demande de le ressaisir. Une clé d'instance pas encore ouverte ne doit **jamais** mener là.

- Nouvel état `SecretState.UNAVAILABLE` : refus, jamais « non configuré » ni « perdu ».
- La réparation des secrets perdus ne fait rien tant que la clé d'instance n'est pas ouverte.
- Un échec de Prism n'écrit jamais rien dans le coffre.

| Prism | T10 en marche | T10 qui démarre |
|---|---|---|
| répond | normal | normal |
| en panne | normal, la clé est en mémoire | démarre et réessaie seul. Mot de passe seul : fonctionne. Double authentification et OIDC : « momentanément indisponible » |
| refuse (application révoquée) | la clé reste en mémoire jusqu'au redémarrage | comme une panne, avec le refus nommé, sans insister |

### Ne pas s'enfermer dehors

Les écrans de Prism sont **derrière la connexion de T10**. Si Prism doit être réactivé à la main et que l'administrateur a une double authentification, il ne pourrait plus entrer pour réparer. Deux sorties :
1. la clé de secours avec le mot de passe, qui retire déjà la double authentification sans lire son secret ;
2. le **code de récupération** ci-dessous.

### Le code de récupération

À l'activation, T10 scelle aussi la clé d'instance avec un code affiché une seule fois, à garder hors du serveur. L'activation n'est terminée que sur « J'ai noté le code ». Il rouvre l'installation si Prism est perdu ou si sa clé est détruite.

### Suivre les rotations de Prism

À chaque démarrage puis **toutes les heures**, T10 fait sceller de nouveau la clé d'instance qu'il a en mémoire, relit le résultat, et ne remplace l'ancien qu'ensuite. Il ne rouvre jamais l'ancien scellé pour cela : après une compromission, Prism peut refuser l'ancienne clé aussitôt, sans délai de grâce.

- Reste une fenêtre d'une heure au plus : si T10 redémarre entre une telle rotation et le rescellement suivant, Prism refuse.
- De même si T10 est resté arrêté au-delà du délai de grâce. **Rien n'est perdu** dans les deux cas : Prism garde la clé remplacée jusqu'à ce qu'on demande sa destruction. Un administrateur l'accepte de nouveau dans Prism, ou le code de récupération sert.
- La carte de clés n'est pas nécessaire : avec la clé en mémoire, T10 chiffre déjà sans Prism.

### Renouveler la clé d'instance

Resceller n'est pas renouveler : la clé d'instance reste la même. Une vieille sauvegarde des bases avec l'ancienne clé de Prism suffirait donc à la retrouver. Après une compromission, un geste dans T10 en tire une nouvelle et rescelle le coffre par lots, les deux clés étant lisibles pendant le passage. Un nouveau code de récupération est affiché.

### Le bilan de santé (« carte de santé »)

Deux sources, qui ne répondent pas à la même question :

| Source | Ce qu'elle dit | Sans dépendance |
|---|---|---|
| l'essai de T10 | sceller puis ouvrir une valeur au hasard : Prism me sert-il, **moi** ? | oui, c'est lui qui décide |
| `prismHealthCheck.inspect(…)` | pourquoi cela ne va pas | T10 ne peut pas le lire : l'hôte le lui donne |

L'hôte qui embarque Prism le passe en une ligne ; T10 le recopie dans son propre type :

```java
@Override public KeyServerHealth keyServerHealth() {
    var health = prismHealthCheck.inspect(instance);   // celle que l'hôte a enregistrée
    return new KeyServerHealth(health.permitsHostOperation(), health.summary());
}
```

### Le réglage

Une interface facultative, `KeyServerSupport`, sur la classe du **realm par défaut** seulement, comme `databases()`. C'est une première valeur : ensuite, seul l'écran de T10 la change.

| Champ | D'où il vient |
|---|---|
| adresse `tcp://hôte:port` | le port hybride de Prism |
| identifiant, zone, secret, clé publique de zone | les quatre valeurs que Prism donne en créant l'application |

- Le secret est gardé scellé par la clé maîtresse locale, jamais montré ni journalisé.
- T10 lira aussi le fichier exporté par Prism (JSON), en prenant ces quatre champs lui-même, sans passer par le type de Prism.
- **Une zone à T10 seul :** toutes les applications d'une même zone peuvent ouvrir ce qui est scellé pour elle.
- La clé publique de zone ne tourne pas dans Prism. Elle ne change que si elle a été perdue : l'opérateur donne alors la nouvelle à l'écran de T10.
- Côté Prism : créer l'application `t10`, puis sa clé **hybride avant toute première connexion** (sinon la zone reçoit une clé classique), et ouvrir le port hybride.

### Activer, puis revenir en arrière

- **Activer :** l'essai réussit, la clé d'instance est créée, le code noté, puis les entrées du coffre sont scellées par lots. Une coupure au milieu est sans effet : les deux formes se lisent.
- **Désactiver :** les entrées sont remises en clair, puis la clé d'instance est supprimée. Refusé tant qu'elle n'est pas ouverte.
- **Exporter ou déplacer les bases :** la clé d'instance scellée voyage avec le coffre. Un jeu restauré ailleurs demande donc le même Prism, ou le code.

## L'ordre de construction, dans une seule version

1. `KeyServerSupport`, le réglage, le client et l'essai. Tests avec `remoteKeyTcpServer` de vector : **aucun Prism nécessaire**.
2. La table de la clé d'instance dans la base du coffre (`V2`), son ouverture au démarrage et les nouvelles tentatives.
3. `SecretState.UNAVAILABLE` partout où un secret se lit, réparation des secrets perdus comprise.
4. Le scellement du coffre, l'activation, le retour en arrière, le code de récupération.
5. Le rescellement toutes les heures, le renouvellement de la clé d'instance ; l'export et l'import.
6. Le journal d'audit et la documentation.
7. L'écran du DevCenter, en dernier : état, bilan, activer, désactiver, changer le secret.
8. Un essai avec un vrai Prism : panne, révocation, rotation, redémarrage.

## Ce qui dépend de Prism

- **Le port hybride n'a pas encore été essayé sur un vrai OpenBao** (partie 6 de son `ESSAI-REEL-V2.md`, qui attend un programme client). L'étape 1 de T10 peut servir de programme client ; la session post-quantique tient le banc, et il n'en faut qu'un.
- **Rien ne bloque T10.** Les améliorations proposées à Prism attendent l'accord de l'utilisateur dans sa session :

| Amélioration | Avis de la session Prism | Ce que T10 y gagne |
|---|---|---|
| créer une application hybride en un seul geste | retenue, la plus utile | une erreur d'installation en moins |
| un code d'erreur par cause (pas de clé, clé absente, clé remplacée) | retenue, vector d'abord | un message exact à l'écran |
| export d'application sans nom de classe Java | retenue, à décider | moins de saisie |
| bilan de santé par le port hybride | possible, à décider | la raison d'un refus, sans l'hôte |
| dire qu'un secret a été ouvert avec une clé remplacée | pas prioritaire | rien, grâce au rescellement |
| rotation de la clé de zone | manque signalé | pouvoir la changer après une compromission |

## À brancher quand vector 1.13.0 et Prism 2.1.0 seront publiés

Écrits par la session Prism le 26 décembre 2026 (branche `feature/health-card`), ni fusionnés ni publiés :

- **Carte de santé** : `remoteKeyClient.healthCard()` → `remoteHealthCard` (`cause`, `detail`, `observedAt`, `key`, `canServe()`). À lire à l'écran et au passage horaire, jamais avant une opération. `canServe()` faux n'empêche pas de demander une ouverture ; `UNSUPPORTED` vient d'un serveur plus ancien et n'est pas une panne ; magasin muet, une connexion neuve ne reçoit que `UNAVAILABLE`. Prism ferme une connexion inactive au bout de 30 secondes par défaut : à un rythme horaire, T10 verra donc `UNAVAILABLE`, comme pour un Prism arrêté. Même conduite dans les deux cas : attendre et réessayer, ne rien jeter, ne recréer aucune clé.
- **Causes** `NO_KEY`, `KEY_LOST`, `KEY_REPLACED` : T10 0.0.189 les range déjà sous « clé absente ou refusée ». `KEY_REPLACED` est une présomption : ne jamais rien jeter là-dessus.
- **Fichier d'accès** : `remoteKeyAccess.read(document, ExportFormat.JSON)`, avec l'adresse (`host`, `hybridPort`) en plus : elle n'aura plus à être saisie.
- **Application hybride en un geste** : case « Clé hybride » dans Prism.

## Décidé

Le 26 décembre 2026, par l'utilisateur :

1. **Seules les clés du coffre sont protégées.** Pas les empreintes de mots de passe : plus personne ne pourrait se connecter, administrateur compris, si T10 démarre pendant une panne de Prism.
2. **Le code de récupération est obligatoire.** Sans lui, un Prism perdu emporterait la double authentification de tous les comptes et les secrets OIDC et captcha. Contrepartie : quelqu'un qui a le code et les bases se passe de Prism.
3. **T10 démarre même si Prism est en panne**, et refuse seulement ce qui a besoin d'un secret. Tout refuser fermerait aussi les écrans qui réparent Prism.
