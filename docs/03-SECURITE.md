# Sécurité

Ce que T10 protège, comment, et — plus important — ce qu'il ne protège pas.

---

## Les couches, dans l'ordre où elles s'appliquent

Une tentative de connexion traverse ces portes dans cet ordre. La première qui refuse arrête tout.

| # | Porte | Refuse quand |
|---|---|---|
| 1 | **Coupe-circuit** | l'exploitant a posé `-Dt10.disabled` |
| 2 | **Limite de débit IP** | plus de 20 tentatives en 60 s depuis cette IP |
| 3 | **Anti-bruteforce** | trop d'échecs récents sur cet identifiant |
| 4 | **Vérification du secret** | mot de passe, code TOTP, passkey ou jeton OIDC invalide |
| 5 | **Blocage de compte** | un administrateur a bloqué ce compte |
| 6 | **Compte admin désactivé** | l'hôte a coupé le compte de bootstrap |

L'ordre compte : le coupe-circuit est en premier parce que son intérêt est précisément de ne pas
atteindre le code dont la faille a motivé son engagement.

---

## Mots de passe

**Exigences par défaut** : 14 caractères minimum, une majuscule, une minuscule, un chiffre, un
caractère spécial parmi `@$!%*?&#_+=^§-`.

**La règle appartient au realm.** Elle se redéfinit en implémentant `PasswordPolicySupport`
(inclus dans `FullRealmDefinition`, tout a un défaut) :

```java
public class MonRealm implements FullRealmDefinition {
    @Override public int passwordMinLength()          { return 20; }
    @Override public boolean passwordRequiresDigit()   { return false; }
    @Override public String passwordSpecialCharacters(){ return "._-"; }   // "" = aucun exigé
    @Override public enumLevel passwordHashLevel()     { return enumLevel.critical; }
    @Override public enumTypeHash passwordHashType()   { return enumTypeHash.PBKDF2; }
}
```

Quatre conséquences valent d'être connues :

- **la règle s'applique à l'écriture, jamais à la vérification.** Durcir la règle ne verrouille
  personne dehors : un compte existant n'est jamais rejugé, la nouvelle règle vaut à partir de son
  prochain changement de mot de passe ;
- **le hachage suit la même logique.** Chaque hash stocké porte le niveau et l'algorithme avec
  lesquels il a été fabriqué, donc relever `passwordHashLevel()` ne coûte son compte à personne —
  ça coûte du CPU à la connexion, et c'est le but ;
- **le générateur obéit à la règle.** Le mot de passe du compte admin de bootstrap et celui d'un
  compte fédéré (OIDC) sont produits contre la politique du realm, jamais contre une règle figée :
  un realm ne peut pas se retrouver avec un mot de passe généré que sa propre règle refuse ;
- **le message affiché est construit à partir de la règle vivante**, dans la langue du visiteur
  (`Accounts.getPasswordRequirements(realmId, session)`) — il n'existe nulle part une copie de la
  règle à oublier de mettre à jour.

**L'administration peut durcir, jamais affaiblir.** L'écran *Configuration realm* du panel expose
la longueur minimale, les classes exigées et le niveau de hachage ; chaque valeur est fusionnée
avec celle du code en gardant **la plus stricte** (`EffectivePasswordPolicy`). Rien qui parte du
navigateur ne peut retirer une exigence écrite par le développeur — et c'est la fusion qui le
garantit, pas la validation du formulaire, donc un fichier modifié à la main ne le peut pas non
plus. L'inverse est aussi vrai : si le code durcit plus tard au-delà de ce qu'un administrateur
avait réglé, le code reprend la main tout seul, sans migration.

Une seule valeur n'est pas négociable : `passwordMinLength()` en dessous de **8** (minimum du NIST
SP 800-63B) fait **refuser le démarrage** plutôt que d'être corrigé en silence. Tout le reste, y
compris n'exiger aucune classe de caractères, est le choix du realm : c'est la longueur qui porte
l'entropie, et une règle qu'on ne peut respecter sans écrire le mot de passe sur un papier ne
protège rien.

**Stockage** : PBKDF2, niveau `high` par défaut, via globalEncrypt. Le hash n'est jamais dans la
ligne utilisateur — il est éclaté sur **trois emplacements** :

| Table | Contenu |
|---|---|
| `confUserRealm` | l'`idHash` seul — une référence, aucune matière |
| `confHashValueVault` | `idHash` → la valeur hachée |
| `confHashParameterVault` | `idHash` → sel, niveau, algorithme (JSON), compteur de vérifications |

Rejouer un hash exige donc de réunir trois tables. Une fuite partielle ne suffit pas.

**Réhachage automatique** : toutes les 15 vérifications réussies, l'entrée est réhachée sur place —
nouveau sel, nouvelle dérivation, **même `idHash`** (immuable, il est référencé ailleurs) — et le
compteur repart à zéro. Un mot de passe très utilisé ne reste donc pas éternellement sur le même
sel.

**Normalisation du temps de réponse** : une authentification contre un email inconnu exécute quand
même un hachage factice, pour que la durée ne distingue pas « email inconnu » de « mot de passe
faux ». Même logique côté API : `login()` renvoie exactement `InvalidCredentials` dans les deux
cas — sinon le formulaire devient un oracle d'énumération de comptes.

---

## Anti-bruteforce

Backoff exponentiel par identifiant : `2^(échecs-1)` secondes, plafonné à **5 minutes**, remis à
zéro après **15 minutes** sans tentative.

La clé est l'identifiant (`login:REALM:email`), pas l'IP — un attaquant qui change d'IP à chaque
essai reste ralenti sur le compte visé. L'écran *Surveillance sécurité* liste les clés sous
verrouillage et permet de les lever.

---

## Limitation de débit par IP

Fenêtre fixe de 60 secondes, **20 tentatives** en régime strict, **100** en régime assoupli.

Le régime assoupli s'applique quand la requête porte un jeton d'appareil reconnu : un poste connu
n'a pas à subir le même plafond qu'un visiteur anonyme. Cette reconnaissance **assouplit
uniquement le plafond** — elle ne remplace jamais la vérification du mot de passe.

**Aucune IP n'est jamais écrite en clair, nulle part.** Une IP est réduite à un HMAC-SHA256 dès
qu'elle entre dans `IpRateLimiter`, sous une clé secrète qui :

- est générée au démarrage et ne quitte jamais la JVM,
- est **remplacée toutes les 24 heures**, ce qui rend les anciens condensats définitivement
  ininterprétables,
- n'est jamais persistée — un redémarrage la renouvelle aussi.

Rien n'atteint le disque. Le compteur vit en mémoire et disparaît avec le processus.

---

## Reconnaissance d'appareil, sans cookie

En-tête HTTP `X-T10-Device-Token`, injecté par le client. Le jeton est **à usage unique** : il est
rotationné à chaque connexion réussie, et le nouveau est renvoyé dans l'en-tête de réponse.

Un mot de passe faux ne consomme jamais le jeton — seul un succès déclenche la rotation. Sans quoi
un attaquant pourrait invalider l'appareil légitime d'un utilisateur en échouant volontairement.

---

## Sessions

**Rotation à l'authentification.** L'identifiant de session HTTP est renouvelé après chaque
authentification réussie — mot de passe, OTP, passkey et OIDC. C'est la protection contre la
fixation de session. Une application hôte qui appelle `Auth.login()` avec ses propres vues doit
appeler `VaadinService.reinitializeSession(...)` elle-même : la rotation exige la requête HTTP, que
`login()` ne reçoit pas.

**Expiration par inactivité.** Configurable par realm, plus court gagne en multi-realm — voir
[Configuration](02-CONFIGURATION.md#sessiontimeout--jeu-fermé). Réappliquée à chaque navigation,
parce que le renouvellement de session ci-dessus efface la valeur posée à la connexion.

**Blocage en cours de session.** Un compte bloqué par un administrateur ne l'est pas seulement à la
prochaine connexion : le filtre le déconnecte à la navigation suivante.

---

## Chiffrement des secrets stockés

`GlobalEncryptCipher` sépare **physiquement** la clé et le texte chiffré : la clé va dans un coffre
(`confEncryptKeyVault`), le chiffré reste dans la colonne. Concerne le secret TOTP, les
`clientSecret` OIDC, les clés secrètes captcha, le mot de passe de la base.

> Règle d'ordre à la suppression : **toujours supprimer le coffre avant la ligne**. L'inverse
> laisse une clé orpheline, irrécupérable.

---

## Fichiers sur disque

Tout ce que T10 écrit sous le répertoire de données est restreint au **seul compte propriétaire** :
mode POSIX 600/700 là où c'est possible, ACL réduite au propriétaire sous Windows. Le répertoire
est restreint à chaque écriture, le fichier temporaire l'est **avant** d'être écrit — le
déplacement atomique reporte ensuite les permissions, de sorte qu'un secret ne passe jamais par un
état lisible par tous.

C'est un durcissement , pas un remplacement de la protection du répertoire par
l'exploitant : un système de fichiers qui ne sait faire ni POSIX ni ACL fait échouer l'opération en
silence (journalisée), et l'écriture se poursuit.

---

## Le compte admin de bootstrap

Au tout premier démarrage d'un realm sans utilisateur, T10 crée un administrateur, affiche ses
identifiants sur la console **et les écrit en clair** dans `configAccountAdmin/<realmId>.json` —
mot de passe et clés de secours comprises.

**C'est le seul endroit de T10 où un secret n'est ni haché ni chiffré.** C'est délibéré : il faut
bien un moyen d'entrer la première fois. Ce que cela implique :

1. Changez ce mot de passe à la première connexion.
2. Le fichier est protégé par les permissions ci-dessus, mais reste lisible par le compte qui fait
   tourner T10.
3. si vous ne souhaiter pas ce mécanisme, coupez le via :

```java
Admin.setBootstrapAdminEnabled(false);   // avant register()
```

Le commutateur couvre **les deux moitiés** : aucun compte n'est créé, et un compte déjà existant
est refusé à la connexion sur les quatre chemins d'authentification. Il est volontairement absent
du panel et des propriétés système — sinon qui atteint le panel pourrait rallumer un compte dont le
mot de passe est en clair sur disque.

---

## Ce qui n'est pas couvert

Une bibliothèque d'authentification honnête dit aussi où elle s'arrête.

- **Pas d'isolation par tenant en base.** Tous les realms partagent une seule base. C'est un choix
  assumé, pas un oubli : ne comptez pas dessus pour cloisonner des clients distincts.
- **Pas de changement de mot de passe forcé.** Rien n'oblige l'administrateur de bootstrap à
  changer le sien. Voir ci-dessus.
- **Pas de rotation du fichier admin.** Il n'est jamais supprimé après la première connexion.
- **Pas de révocation distante, jamais.** Aucun mécanisme ne permet de désactiver une installation
  depuis l'extérieur. Le seul coupe-circuit est local, et c'est un refus de conception : un
  interrupteur distant ferait dépendre chaque installation d'un point de défaillance unique et
  donnerait à qui le contrôle le pouvoir d'éteindre tous les déploiements.
- **Le captcha Altcha est auto-hébergé** : il émet et vérifie ses propres défis. Cela protège du
  script naïf, pas d'un attaquant qui accepte de payer le coût de calcul.

---

## Suite

- [Exploitation](04-EXPLOITATION.md) — couper, sauvegarder, migrer
- [Panel admin](05-PANEL-ADMIN.md) — surveillance et blocage
