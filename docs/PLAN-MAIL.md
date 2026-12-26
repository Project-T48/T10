# Plan — T10 envoie des messages (jakarta-mail)

État : **décidé le 26 décembre 2026, rien n'est codé.** Le code commence le lundi 28 décembre 2026, à la demande de l'utilisateur.

## En bref

- Un realm qui a un serveur d'envoi (SMTP) peut confirmer les adresses, renforcer « mot de passe oublié » et prévenir ses comptes.
- **Totalement facultatif** : sans serveur réglé, T10 fonctionne exactement comme aujourd'hui ([détail](#totalement-facultatif)).
- Une panne d'envoi ne bloque ni une connexion ni un écran de réparation.

## Décidé par l'utilisateur

1. **Messages :** confirmer l'adresse, mot de passe oublié, alertes de sécurité. Les messages sur les demandes de compte ne sont pas dans cette version.
2. **Mot de passe oublié :** le message reçu **et** une clé de secours. La boîte mail seule ne suffit jamais.
3. **La clé seule suffit encore** si l'envoi est en panne ou si l'adresse n'a jamais été confirmée ; c'est écrit au journal.
4. **Serveur SMTP :** une configuration est portée par les realms que le développeur choisit à l'écran, dans un assistant (`DynamicPanel`).
5. **Application hôte :** elle peut envoyer ses messages par T10. Elle ne remplace pas l'envoi de T10.
6. **Code seul par défaut.** Si le développeur le configure, le message porte aussi un simple lien vers la page publique où taper le code.
7. **Adresse non confirmée :** réglage par realm, désactivé par défaut. Si le realm l'exige, un nouveau compte confirme avant d'être créé et un compte existant confirme à sa prochaine connexion. Si l'envoi est en panne, le compte existant entre quand même.
8. **Alertes :** toujours envoyées, personne ne peut les couper : un voleur de compte ne doit pas pouvoir les faire taire.
9. **Réglage :** dans l'espace développeur seulement, puisqu'une configuration peut servir plusieurs realms.
10. **Mails du développeur :** il peut écrire sa propre version de chaque message de T10, comme HiF le fait pour les siens.
11. **Textes à l'écran :** ils se changent aussi à l'écran, par realm et par langue, en texte simple sans balise, avec retour au texte livré. Le modèle reste dans le code du développeur.
12. **Totalement facultatif :** aucun développeur n'est obligé d'avoir un système de mail.

## Totalement facultatif

Pour une application qui ne veut pas de mail :

- **Rien à ajouter :** la bibliothèque de mail est une dépendance facultative (`optional`) de T10. Seule une application qui envoie des mails l'ajoute à son `pom.xml` ; sans elle, T10 démarre normalement.
- **Rien à écrire :** `MailSupport` est facultative, et aucune autre interface ne gagne de méthode obligatoire.
- **Rien à voir :** les comptes ne voient ni « confirmer mon adresse » ni page de code, et aucun avertissement n'est écrit au démarrage. Seul l'espace développeur garde une entrée « Mail », qui dit que rien n'est réglé et, au besoin, quelle bibliothèque ajouter.
- **Rien ne change :** la clé de secours seule suffit pour un mot de passe oublié, les inscriptions et les connexions restent les mêmes.

Le choix se fait realm par realm : l'un peut avoir le mail et l'autre non. Retirer la configuration d'un realm le ramène à ce fonctionnement, même s'il exigeait des adresses confirmées ; l'écran le dit avant. Un test démarre T10 sans la bibliothèque de mail.

## Le serveur d'envoi

L'assistant a quatre étapes :

1. **Serveur :** adresse, port, chiffrement (STARTTLS ou TLS), identifiant, mot de passe.
2. **Expéditeur :** adresse et nom affiché.
3. **Essai :** un message envoyé à l'adresse de son choix. Rien n'est enregistré si le serveur refuse.
4. **Realms :** cases à cocher des realms qui portent cette configuration.

- Un realm porte **une** configuration au plus. Cocher un realm déjà servi par une autre le déplace, après l'avoir dit.
- La configuration vit dans `configurationT10` ; le mot de passe SMTP est scellé par le coffre, donc protégé par Prism si la protection est active. L'écran ne le remontre jamais.
- Chiffrement obligatoire et certificat vérifié. L'envoi en clair n'est accepté que vers la machine locale, pour les essais.
- Le code du développeur peut donner une configuration de départ ; ensuite, seul l'écran la change, comme pour le serveur de clés.
- Chaque changement est écrit au journal d'audit, sans le mot de passe.

## Le code reçu

- 8 chiffres, valable 10 minutes, utilisable une fois, 5 essais.
- Lié au realm, au compte, à l'action demandée et à la session qui l'a demandé : un code d'inscription n'ouvre pas une récupération.
- T10 n'en garde que l'empreinte. Il n'est jamais écrit dans un journal.
- Demander un nouveau code annule le précédent.
- Envois limités par compte, par adresse IP et par realm, pour qu'on ne puisse pas inonder une boîte. **Une limite atteinte n'est pas une panne :** elle n'ouvre pas le chemin de la clé seule, sinon il suffirait de demander trop de codes pour se passer du message.
- Le lien facultatif mène à la page et ne contient ni le code ni le compte. Son adresse est déclarée par le développeur, jamais déduite de la requête.

## Mot de passe oublié

Aujourd'hui, la clé de secours est vérifiée par l'écran Vaadin, qui change ensuite le mot de passe. La règle « message et clé » doit être tenue par le cœur : une seule opération, qui demande le code et la clé et change le mot de passe. L'écran, puis REST s'il en a besoin un jour, passent par elle.

- La page répond la même chose, dans le même délai, que le compte existe ou non.
- La double authentification reste en place et sera demandée à la connexion.
- Un changement réussi coupe toutes les connexions du compte et envoie une alerte.
- Clé perdue : seul un administrateur peut débloquer le compte, comme aujourd'hui.

**Qu'est-ce qu'une panne ?** Le serveur ne répond pas, refuse l'identifiant ou refuse le message. Un message accepté puis perdu en route n'est pas visible de T10 : dans ce cas, l'administrateur reste le recours.

## Adresse confirmée

- La confirmation est propre à chaque realm et rangée dans `confUserRealm.blobAccount`, sans nouvelle colonne.
- Après la mise à jour, aucun compte existant n'est confirmé : tous gardent donc le chemin de la clé seule jusqu'à leur confirmation.
- Chacun peut confirmer son adresse depuis « Mon compte ».
- Un fournisseur OIDC qui dit l'adresse vérifiée ne vaut pas confirmation ici.
- T10 n'a pas de changement d'adresse pour un compte ordinaire, seulement pour l'administrateur initial : c'est le seul changement que cette version ferait confirmer.

## Alertes de sécurité

Nouvel appareil, mot de passe changé, double authentification ajoutée ou retirée, clés de secours renouvelées, compte bloqué, verrou d'urgence.

- Envoyées après l'action, en arrière-plan : une panne d'envoi n'annule rien et ne ralentit rien.
- Dans la langue du compte, sans lien et sans secret.
- Les échecs de connexion sont regroupés, pour qu'une attaque ne remplisse pas la boîte de la victime.

## Les mails du développeur

Une interface facultative, `MailSupport`, sur la classe du realm. Pour chaque message (confirmation d'adresse, mot de passe oublié, chaque alerte), T10 lui donne le type du message, la langue du destinataire, son nom, le nom du realm et, selon le cas, le code, sa durée, le lien, la date ou l'appareil. Elle rend :

- **rien** : le message de T10 part tel quel ;
- **un habillage** : les textes de T10 dans la présentation du développeur (logo, couleurs, pied de page) ;
- **un message entier** : son sujet, son texte et son HTML.

Chaque realm a ainsi ses propres mails, même quand plusieurs realms portent le même serveur SMTP.

- **Jamais de message inutilisable :** si la version du développeur échoue, est vide ou oublie le code, T10 envoie la sienne et l'écrit au journal. Une erreur de modèle ne doit enfermer personne dehors.
- **Texte seul :** si le développeur ne donne que du HTML, T10 en tire une version texte.
- **Valeurs venues des utilisateurs** (nom, appareil) : T10 les donne déjà échappées pour le HTML, pour que personne ne puisse glisser du contenu dans un mail du realm.
- **Aperçu :** l'espace développeur montre chaque message avec des valeurs d'exemple, dans chaque langue, et peut l'envoyer à une adresse d'essai.
- L'habillage sert aussi aux messages propres à l'application, envoyés par `Mail.send`.

## Pour l'application hôte

`Mail.send(realmId, destinataire, sujet, texte, html)`, par le serveur que porte le realm, et `Mail.isAvailable(realmId)`. L'appel rend un résultat clair : accepté, pas de serveur, refusé, injoignable. Une adresse ou un sujet contenant un retour à la ligne est refusé.

## Bibliothèques

`org.eclipse.angus:jakarta.mail` (API et implémentation réunies), comme dans HiF, en dépendance facultative du cœur : l'application qui veut le mail l'ajoute. À vérifier dès l'étape 1 sous Tomcat et sous Quarkus. Les tests utilisent un petit serveur SMTP écrit pour eux, sans dépendance de plus.

## Étapes

Une seule version, l'écran en dernier :

1. Envoi, configuration, mot de passe dans le coffre, faux serveur SMTP des tests.
2. Codes : création, vérification, limites ; messages de T10 et `MailSupport`.
3. Confirmation d'adresse, puis récupération « message et clé ».
4. Alertes de sécurité.
5. `Mail` pour l'application hôte, REST pour confirmer une adresse.
6. Écrans : assistant SMTP, aperçu et textes des messages, page du code, « Mon compte », page de récupération.
7. Textes en cinq langues, documentation, essai dans un navigateur.
