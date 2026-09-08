# Documentation T10

Bibliothèque d'authentification et de gestion de comptes **multi-realm** pour applications
Java 21 / Vaadin Flow 25 / Quarkus.

Choisissez un document dans le sélecteur ci-dessus.

---

## Les six documents

| Document | Répond à |
|---|---|
| **Intégration** | Comment brancher T10 dans mon application ? Comment protéger mes vues ? Quelle méthode appeler ? |
| **Configuration** | Quels réglages existent ? Où se règlent-ils ? Qui gagne quand deux sources se contredisent ? |
| **Sécurité** | Qu'est-ce qui protège quoi ? Comment sont stockés les mots de passe ? Qu'est-ce qui n'est **pas** couvert ? |
| **Exploitation** | Où sont les fichiers ? Comment sauvegarder, migrer, couper l'installation ? |
| **Panel d'administration** | À quoi sert chacun des dix écrans ? |
| **Langue et thème** | Comment la langue et le thème sont-ils résolus ? Où sont-ils stockés, et pourquoi globalement ? |
| **Architecture** | Comment ça marche à l'intérieur — pour contribuer au code. |

---

## Par où commencer

| Vous êtes… | Lisez |
|---|---|
| développeur qui intègre T10 | Intégration, puis Configuration |
| administrateur d'une installation | Panel d'administration, puis Exploitation |
| responsable d'un audit | Sécurité, en particulier la section *Ce qui n'est pas couvert* |
| contributeur au code | Architecture |

---

## En cas d'urgence

**L'installation doit cesser d'authentifier maintenant** (faille connue, incident en cours) :

```
-Dt10.disabled="motif"
```

puis redémarrer. Les routes publiques continuent d'être servies ; aucune authentification n'est
plus accordée et les sessions ouvertes se ferment à la navigation suivante. Détails dans
**Exploitation → Couper l'installation**.

---

*Les liens entre documents ne sont pas cliquables dans ce panel : utilisez le sélecteur.
La version de T10 affichée en titre est celle du build en cours d'exécution.*
