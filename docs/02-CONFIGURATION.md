# Configuration

Référence des réglages de T10 : ce qui se règle dans le code hôte, ce qui se règle depuis le panel
d'administration, et ce qui ne se règle qu'au lancement de la JVM.

---

## Priorité des sources

Trois sources peuvent définir la même valeur. L'ordre est **toujours** le même :

```
override admin persistant  >  code hôte (AppConfig)  >  défaut T10
```

L'override admin l'emporte délibérément : un administrateur qui change le nom de l'application
depuis le panel ne doit pas voir sa modification écrasée au prochain redémarrage par une constante
oubliée dans le code de démarrage.

La fusion a lieu **à l'enregistrement du realm** (`AppContext.mergeRealmOverride`), pas à chaque
lecture. Tous les getters d'`AppConfig` voient donc directement la valeur effective.

Si aucun override n'existe encore pour un realm, il est **créé automatiquement** au premier
enregistrement, pré-rempli avec les valeurs du code hôte. Le fichier existe donc dès le départ,
sans attendre une première modification par un administrateur.

> **Conséquence à connaître.** Une fois qu'un realm a été enregistré une fois, changer une valeur
> dans le code hôte n'a plus d'effet sur les champs couverts par l'override : c'est le fichier qui
> décide. Retirer `withDefaultRealm()` du code ne retire donc rien — le realm reste par défaut.

### Reprendre la main : `withDeleteOldConfig()`

```java
.appPref(new AppConfig(MonRealm.class)
        .withAppName("Nouveau nom")
        .withDeleteOldConfig())
```

Efface l'override de ce realm **avant** la fusion, à chaque enregistrement : les valeurs du code
s'appliquent et un override neuf est réamorcé à partir d'elles. C'est la réponse déclarative au
piège ci-dessus, pour un développeur qui met son realm à jour.

Deux choses à savoir avant de le laisser en place :

- il agit **à chaque démarrage**, pas une fois. Tant qu'il est dans le code, chaque boot écrase ce
  qu'un administrateur a réglé depuis le panel sur les champs couverts par l'override. C'est
  cohérent (le code est la source de vérité pour ce realm), et c'est la raison de le retirer une
  fois la mise à jour passée ;
- sa portée : l'override de configuration du realm **et** la politique de mot de passe durcie
  depuis le panel (les deux sont la configuration de ce realm). Les clés captcha
  (stockage distinct, secrets saisis par un administrateur — `Captcha.resetConfig`), les comptes,
  les rôles et les jetons ne sont pas touchés.

L'équivalent ponctuel, sans passer par le code de démarrage, reste
`Realms.resetRealmConfigOverride(realmId)` puis un redémarrage.

---

## AppConfig — réglages par realm

`AppConfig` est **immuable** : chaque `withX()` renvoie une nouvelle instance. Le constructeur ne
prend que la classe du realm ; tout le reste s'ajoute explicitement.

```java
new AppConfig(MonRealm.class)
        .withAppName("Mon Application")
        .withDarkTheme(true)
        .withDefaultRealm()
        .withAdminEmail("admin@mon-entreprise.fr")
        .withSessionTimeout(SessionTimeout.FIFTEEN_MINUTES);
```

| Wither | Défaut | Effet | Éditable dans le panel |
|---|---|---|---|
| `withAppName(String)` | `"T10"` | nom affiché ; vide ou `null` retombe sur `"T10"` | oui |
| `withDarkTheme(boolean)` | `false` | thème par défaut du realm | oui |
| `withDefaultRealm()` / `withDefaultRealmCleared()` | non défaut | realm de repli quand aucun n'est résolu ; **un seul à la fois** | oui |
| `withSelfRegistrationEnabled()` / `Disabled()` | activée | inscription publique | oui |
| `withLoginEnabled()` / `withLoginDisabled()` | activée | connexion sur ce realm | oui |
| `withSessionTimeout(SessionTimeout)` | 30 min | expiration par inactivité | oui |
| `withCaptcha(provider, siteKey, secretKey)` | `NONE` | captcha des formulaires anonymes | oui (écran dédié) |
| `withAdminEmail(String)` | dérivée | adresse du compte admin de bootstrap | **non** |
| `withTechnicalRealm()` | `false` | realm technique : ni compte admin, ni présence dans le panel | **non** |
| `withTranslationFiles(Map)` | vide | fichiers de traduction supplémentaires | **non** |
| `withDeleteOldConfig()` | `false` | efface la configuration persistée du realm à l'enregistrement | **non** |

### `withDefaultRealm()` — le cas particulier

Le drapeau ne peut être porté que par un realm à la fois. Depuis le panel,
`AppContext.setDefaultRealm(realmId)` le déplace **atomiquement** : il le retire du porteur actuel
avant de le poser. Un realm technique est refusé — il a la connexion désactivée et ne possède
aucun compte, en faire la cible de repli enfermerait l'application.

### `withAdminEmail()` — et le multi-realm

Sans cette valeur, l'adresse du compte administrateur initial est **dérivée du realm** :
`admin-<realmid>@t10.local`. Chaque realm obtient donc une identité globale distincte.

Pour qu'**une même personne** administre plusieurs realms, configurez la **même adresse** sur
chacun : T10 réutilise alors l'identité globale existante et se contente de la rattacher au nouveau
realm.

> Attention : identité partagée ne veut pas dire identifiants partagés. Le mot de passe est stocké
> par realm ; chaque realm génère le sien au bootstrap. Une seule personne, une seule adresse, mais
> un mot de passe initial différent par realm.

### `SessionTimeout` — jeu fermé

`FIVE_MINUTES`, `TEN_MINUTES`, `FIFTEEN_MINUTES`, `TWENTY_MINUTES`, `THIRTY_MINUTES`,
`SIXTY_MINUTES`. Défaut : 30 minutes, soit la valeur habituelle des conteneurs — une installation
existante ne change donc pas de comportement.

Un jeu fermé plutôt qu'un champ libre : c'est un paramètre de sécurité dont la plage de valeurs
sensées est étroite, et un champ libre invite autant l'inutile (2 secondes) que le dangereux
(une journée).

**Règle multi-realm : le plus court gagne.** Une session peut être authentifiée sur plusieurs
realms, mais le conteneur ne tient qu'une seule expiration. Toute autre règle laisserait un realm
permissif prolonger une session qu'un realm strict détient aussi.

Trois façons de le régler : `withSessionTimeout()` au démarrage, l'écran *Configuration realm*, ou
`Realms.setSessionTimeout(realmId, timeout)` à chaud (qui persiste comme une modification admin).

#### Ce que fait T10 pour que l'expiration se produise réellement

Vaadin maintient chaque interface en vie par un **battement toutes les 5 minutes**, et chaque
battement rafraîchit la session HTTP. Avec le réglage Vaadin par défaut
(`closeIdleSessions = false`), `maxInactiveInterval` n'est donc **jamais atteint** tant qu'un
onglet reste ouvert : une session réglée sur trente minutes ne se ferme pas.

T10 pose `-Dvaadin.closeIdleSessions=true` au démarrage. Vaadin ferme alors une session dont les
interfaces sont restées inactives au-delà du délai, au lieu de la maintenir par battements.

Deux conséquences :

- **Un hôte qui a déjà posé ce paramètre garde son choix** — T10 ne comble qu'un vide.
- **La fermeture a lieu sur un battement**, donc au premier battement *après* l'expiration du
  délai : jusqu'à un intervalle de battement de retard (5 minutes par défaut). Une expiration à
  5 minutes peut donc se produire au bout de 10.

---

## Base de données

```java
AccountDbConfig.h2Local();   // défaut : fichier H2 local chiffré
AccountDbConfig.update(type, host, port, user, password,
                       poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs);
```

| Type | Usage |
|---|---|
| `H2_LOCAL` | fichier local chiffré AES, dans le répertoire de données |
| `H2_REMOTE` | serveur H2 en TCP |
| `POSTGRESQL_REMOTE` | PostgreSQL |

Le schéma est créé et migré par **Flyway** à la connexion : rien à installer manuellement, et une
base PostgreSQL vide suffit.

La cible peut être changée depuis le panel (écran *Configuration base*). Ce réglage est stocké dans
un fichier local, pas en base — il doit être lisible **avant** toute connexion. Le changement ne
prend effet **qu'au redémarrage suivant** : `AppContext.dbManager` est `final`, jamais rebranché à
chaud.

---

## Propriétés système et variables d'environnement

Ces réglages ne sont pas éditables depuis le panel — c'est le point.

| Réglage | Type | Effet |
|---|---|---|
| `T10_DATA_DIR` | variable d'env. | répertoire de données. Défaut : `%ProgramData%\T10` (Windows), `/var/lib/t10` (Unix) |
| `-Dt10.disabled=<raison>` | propriété | **coupe-circuit exploitant** : refuse toute authentification. Voir [Exploitation](04-EXPLOITATION.md#couper-linstallation) |
| `-Dt10.testMode=true` | propriété | autorise `AccountModuleInitializer.run()` (tests internes T10) |
| `-Dt10.cfg.*` | propriétés | usage interne : transport de la configuration vers le contexte Quarkus isolé. À ne pas poser à la main |

### Le coupe-circuit en détail

`-Dt10.disabled` est lu **une seule fois**, à l'initialisation de classe. Engager comme lever exige
un redémarrage — c'est une propriété du dispositif, pas une limite : un coupe-circuit qu'on peut
lever à chaud est un coupe-circuit qu'un attaquant peut lever.

L'absence du flag est la seule chose qui vaut « levé » implicitement. Seuls `false`, `off` et `no`
comptent comme un « non » explicite. **`-Dt10.disabled` sans valeur engage le coupe-circuit** : un
exploitant pressé l'écrira ainsi, et interpréter cela comme « désactivé » serait la pire lecture
possible de son intention.

---

## Réglages qui n'existent qu'en code

Certains leviers sont volontairement absents du panel et des propriétés système.

| Levier | Appel | Pourquoi hors du panel |
|---|---|---|
| Compte admin de bootstrap | `Admin.setBootstrapAdminEnabled(false)` | son mot de passe est en clair dans le répertoire de données ; qui atteint le panel pourrait le réactiver |
| Adresse de l'admin | `AppConfig.withAdminEmail(...)` | détermine quelle identité est reconnue comme administrateur |
| Realm technique | `AppConfig.withTechnicalRealm()` | marquer un realm hôte ainsi lui ferait perdre son compte admin et le sortirait du panel |

---

## Suite

- [Sécurité](03-SECURITE.md) — ce que ces réglages protègent actuellement
- [Exploitation](04-EXPLOITATION.md) — où vivent les fichiers, comment sauvegarder
