# T10

Bibliothèque d'authentification et de gestion de comptes **multi-realm** pour applications
Java 21 / Vaadin Flow 25 .

T10 fournit l'intégralité du cycle de vie d'un compte — inscription, connexion, 2FA, clés de
secours, passkeys, fédération OIDC — plus un panel d'administration complet, et se branche sur
l'application hôte en une ligne. L'hôte garde son serveur, ses routes et son thème.

```java
public class MonRealm implements FullRealmDefinition {
    @Override public List<Locale> getAvailableLocales() { return List.of(Locale.FRANCE); }
    @Override public String instance() { return "shop"; }   // l'instance de T10 : son dossier, ses bases
    @Override public String appName() { return "Mon Application"; }
}

new RealmRegister().realm(MonRealm.class).register();
```

## Ce que ça couvre

| | |
|---|---|
| **Authentification** | mot de passe, TOTP (2FA), clés de secours, passkeys WebAuthn, OIDC (Authorization Code + PKCE) |
| **Multi-realm** | plusieurs domaines d'authentification dans une même application, identité globale partagée, identifiants par realm |
| **Protection** | anti-bruteforce à backoff exponentiel, limitation de débit par IP (HMAC en RAM), reconnaissance d'appareil sans cookie, captcha (Turnstile / Altcha) |
| **Administration** | tableau de bord, realms, bases, captcha, OIDC, mails, serveur de clés, utilisateurs, rôles et permissions, inscriptions, audit, surveillance |
| **Exploitation** | export et import d'un jeu des trois bases (H2 ou PostgreSQL), déplacement des bases, journal d'audit, coupe-circuit exploitant, politique d'expiration de session |
| **Conformité** | export RGPD des données d'un utilisateur, suppression par realm ou globale |

## Documentation

| Document | Pour qui |
|---|---|
| [Intégration](docs/01-INTEGRATION.md) | brancher T10 dans une application hôte |
| [Configuration](docs/02-CONFIGURATION.md) | référence exhaustive des réglages |
| [Sécurité](docs/03-SECURITE.md) | ce qui protège quoi, et ce qui n'est pas protégé |
| [Exploitation](docs/04-EXPLOITATION.md) | déployer, sauvegarder, migrer, couper |
| [Panel admin](docs/05-PANEL-ADMIN.md) | les écrans d'administration |
| [Langue et thème](docs/06-LANGUE-ET-THEME.md) | résolution de la langue et du thème, et pourquoi elles sont globales |
| [Architecture](docs/ARCHITECTURE.md) | fonctionnement interne, pour contribuer |

La même documentation est consultable depuis le panel d'administration, onglet
**Documentation**.

## Prérequis

- **Java 21** (JPMS — T10 est un module nommé, `com.projectt48.T10`)
- **T10-vaadin** (`com.projectt48:T10-vaadin`, même version que T10) pour les pages en Vaadin :
  le cœur `T10` ne dépend plus de Vaadin — voir [Intégration](docs/01-INTEGRATION.md#0-trois-artefacts)
- **Vaadin Flow 25**, pour T10-vaadin
- **vaadinUi 3.7.1 ou plus** (`com.projectt48:vaadinUi`), fourni par l'application hôte : T10-vaadin le
  déclare `provided`. Une 2.x ne convient pas — onglets, panneaux d'étapes et lignes de formulaire n'y ont
  pas la même API, et l'écart ne se voit qu'à l'exécution.
- Une base **H2** (locale, chiffrée) ou **PostgreSQL**. Le schéma est créé par Flyway au premier
  démarrage : rien à installer à la main.

## Premier démarrage

Au tout premier lancement d'un realm sans aucun utilisateur, T10 crée un compte administrateur et
affiche son adresse sur la console. Ses identifiants sont écrits **en clair** dans le répertoire de
données — voir [Sécurité](docs/03-SECURITE.md#le-compte-admin-de-bootstrap) pour ce que cela
implique et comment s'en passer.

## Licence et statut

Version courante : voir `app.version` (le panel admin l'affiche sur le tableau de bord).
Bibliothèque interne project-t48.
