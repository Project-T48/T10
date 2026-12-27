# Langue et thème

Les deux préférences visuelles de T10 : comment elles sont résolues, où elles sont stockées, et
qui décide quand plusieurs sources se contredisent.

---

## En un coup d'œil

| | Langue | Thème |
|---|---|---|
| Portée du stockage | **globale par utilisateur** | **globale par utilisateur** |
| Table | `confUserSetting`, clé `language` | `confUserSetting`, clé `themeMode` |
| Défaut si non choisi | défaut déclaré par le realm | `AppConfig.isDarkTheme()` du realm |
| Langues/valeurs proposées | **par realm** (`LocaleSupport`) | binaire |
| Appliqué | à chaque navigation, dans `AccountSecurityFilter` | par la vue, via `VaadinTheme.apply` |

Les deux sont **globales à la personne, pas au realm** : un utilisateur a une langue et un thème,
qui le suivent sur tous les realms où il est connu. Voir [Pourquoi global](#pourquoi-global-et-non-par-realm).

---

## Langue : la chaîne de résolution

`I18n.getLocale(session)` répond en quatre temps :

1. **Normalisation.** Toute locale est réduite à sa langue seule : `fr_FR`, `fr_CA` et `fr`
   deviennent `fr`. Sans cela, trois sources qui ne peuvent pas s'accorder — ce que le navigateur
   envoie (`de-AT`), ce que le realm déclare (`Locale.GERMANY`), ce qui est enregistré en base
   (`de-DE`) — ne tomberaient jamais sur le même fichier.

2. **Liste réellement disponible.** Intersection de ce que le realm **déclare**
   (`LocaleSupport.getAvailableLocales()`) et de ce qui a **du contenu derrière** — le bundle
   `account` de T10, plus les fichiers de traduction de l'hôte. C'est la même liste que celle
   affichée dans le sélecteur de langue : une préférence acceptée mais absente du sélecteur ne
   peut pas exister.

3. **Préférence de l'utilisateur**, si elle figure dans cette liste. Elle est normalisée à la
   lecture, donc une préférence enregistrée avant le passage aux noms de fichiers par langue
   (`fr-FR`, `en-US`) continue de fonctionner sans migration.

4. **Défaut du realm** (`LocaleSupport.getDefaultLocale()`), s'il figure lui aussi dans la liste.
   Rien n'oblige un realm à déclarer un défaut qu'il sait rendre ; si le sien n'a pas de
   traduction, T10 prend la première langue disponible plutôt que d'obéir à une déclaration
   intenable et d'afficher des clés brutes.

Un visiteur **anonyme** n'a pas de préférence : il obtient directement l'étape 4.

---

## Nommage des fichiers de traduction

```
account.properties        ← sans suffixe, dernier recours
account_fr.properties
account_en.properties
account_de.properties
account_it.properties
```

**Par langue, sans pays.** Les traductions ne sont pas spécifiques à un pays : il n'y a rien de
français-de-France dans `account_fr`. Un nom en `fr_FR` promettrait une spécificité régionale qui
n'existe pas, et obligerait à choisir un pays arbitraire pour chaque langue future.

Conséquence pratique : `fr_CA`, `de_AT`, `en_GB` tombent naturellement sur la bonne langue. Le jour
où une vraie différence régionale apparaît, `account_fr_CA.properties` peut être ajouté à côté —
c'est le mécanisme standard de `ResourceBundle`, il n'a pas été désactivé.

### Le repli JVM, supprimé

`ResourceBundle` cherche par défaut `base_<demandé>`, puis **`base_<Locale.getDefault()>`**, puis
`base`. Cette étape du milieu faisait dépendre la langue servie à un visiteur non reconnu de la
**configuration du serveur** :

| Demandé | Avant (serveur en `fr_FR`) | Après |
|---|---|---|
| `en` | Enregistrer | Save |
| `de` | Enregistrer | Speichern |
| `it` | Enregistrer | Salva |
| `de_AT` | Enregistrer | Speichern |
| `es` (non traduit) | français, par la JVM | défaut du realm |

Le même build sur une machine configurée en anglais changeait de comportement, sans qu'une ligne
de code ne le dise. Un `ResourceBundle.Control` qui renvoie `null` sur `getFallbackLocale` a
supprimé l'étape : la décision « quelle langue afficher » est prise explicitement, contre ce que
le realm déclare.

---

## Thème : la chaîne de résolution

`PreferenceByContext.isDarkTheme(session)` :

1. **La préférence de l'utilisateur**, si la clé `themeMode` existe pour lui.
2. Sinon, **`AppConfig.isDarkTheme()`** du realm courant.

Un visiteur anonyme a donc toujours le thème du realm.

C'est bien la **clé** qui est lue, pas l'enregistrement de préférences : une ligne de réglages sans
clé de thème (écriture partielle, ligne antérieure au réglage) répondait « clair » — indiscernable
d'un vrai choix, et le `withDarkTheme()` du realm devenait inatteignable pour cette personne, sur
tous les realms.

Le **mode compact** (clé `compactDisplay`) et la **couleur d'accent** (clé `accentColor`, depuis la
0.0.190) suivent la même règle, chacun de son côté : le choix de la personne, sinon celui du realm
(`AppConfig.getDisplay()`), sinon celui de l'application (`T48Theme.defaultDensity`, `defaultAccent`).

Contrairement à la langue, le thème n'est pas appliqué par le filtre : chaque vue appelle
`VaadinTheme.apply(session)`, qui applique les trois. Une vue de l'application hôte qui ne le fait pas garde le thème appliqué par
la vue précédente — et c'est aussi pourquoi un **sélecteur de realm** doit réappliquer le thème
lui-même : changer de realm sans changer de route ne repasse par le `beforeEnter` d'aucune vue
(`AdminCenter` et `ResumeAccountView` le font après `Realms.setRequestedRealm`, dans cet ordre).

---

## Ce que les deux préférences partagent

**Elles sont écrites par paire.** `Prefs.updatePreferences(idUser, darkTheme, language)` persiste
les deux clés en une fois. Changer l'une réenregistre donc la valeur effective de l'autre.

**Conséquence à connaître :** tant que l'utilisateur n'a touché à rien, il suit les défauts du
realm — y compris si un administrateur les change. Dès qu'il exprime **une** préférence, les deux
deviennent explicites et figées pour lui, et les défauts du realm ne le concernent plus.

---

## Pourquoi global, et non par realm

Décision assumée, pas un raccourci.

**Cohérence avec le modèle d'identité.** Toute l'identité T10 est délibérément globale : un
`confUser`, un email, un `idUser` partagés entre realms — c'est le sens même de
`adminEmail()` de la classe du realm. Une personne a une langue, pas une langue par zone applicative.
Fragmenter la langue en ferait la seule chose éclatée dans un modèle construit pour ne pas l'être.

**Meilleur défaut.** Un nouveau realm sert immédiatement la langue que la personne a déjà déclarée.
En per-realm, il repartirait de son propre défaut — en jetant une information déjà connue, dans le
cas de très loin le plus fréquent : la même personne, la même langue, plusieurs realms.

**Le désaccord est déjà géré.** Si un realm ne propose pas la langue enregistrée, elle échoue
l'étape 2 de la résolution et le défaut du realm s'applique. Rien ne casse, rien n'affiche de clé
brute.

**Ce que ça coûte en échange :** choisir sa langue depuis un realm la change sur tous les autres.
C'est le prix, et il est assumé.

> Si le besoin apparaît un jour, le chemin le moins cher n'est pas une colonne `realmId` :
> `confUserSetting` est un magasin clé/valeur générique, contraint sur `(idUser, settingKey)`. Une
> clé `language:<realmId>` à côté de la clé `language` donnerait la portée par realm sans migration
> ni changement de schéma, en lisant en cascade : clé du realm, clé globale, défaut du realm.

---

## Pour l'application hôte

### Déclarer les langues d'un realm

```java
public final class MonRealm implements FullRealmDefinition {
    @Override
    public List<Locale> getAvailableLocales() {
        return List.of(Locale.FRENCH, Locale.ENGLISH);
    }

    @Override
    public Locale getDefaultLocale() {
        return Locale.FRENCH;
    }
}
```

Déclarez des locales **sans pays**, comme les fichiers. `Locale.FRENCH`, pas `Locale.FRANCE` — la
normalisation rend la distinction inoffensive, mais déclarer la même forme que les fichiers évite
le piège plutôt que de le masquer.

Déclarer une langue que rien ne traduit est sans danger : elle est filtrée hors du sélecteur.

### Fournir ses propres traductions

```java
// sur la classe du realm
@Override public Map<String, String> translationFiles() {
    return Map.of("monApp", "/opt/monapp/i18n/monApp_fr.properties");
}
```

La valeur est un chemin ou une URL vers **un** fichier ; les autres langues sont cherchées à côté,
au même endroit, selon la convention `base_langue.properties`.

> **Limite connue.** La découverte des langues d'un bundle hôte liste le répertoire sur disque.
> Pour des fichiers servis en **HTTP**, cette liste est vide : les langues proposées se limitent
> alors à celles de T10 lui-même. Les traductions distantes sont bien chargées et utilisées — c'est
> uniquement leur *découverte* pour le sélecteur qui ne fonctionne pas à distance.

### Ajouter une langue à T10

1. Créer `account_xx.properties` avec **exactement** les mêmes clés que les autres.
2. La déclarer dans `getAvailableLocales()` du realm.

`TranslationConsistencyTest` refuse toute dérive entre les fichiers, ainsi que les clés
référencées en Java qui n'existent nulle part.

---

## Pièges connus

**La langue du navigateur est ignorée.** `applyPreferredLocale` écrase à chaque navigation la
locale que Vaadin avait déduite d'`Accept-Language`. Un visiteur anonyme germanophone voit donc le
défaut du realm, même quand `de` est disponible. C'est un choix par défaut, pas une impossibilité :
honorer `Accept-Language` pour les seuls anonymes tient en quelques lignes.

**Le bundle sans suffixe est en français.** `account.properties` sert de dernier recours quand
aucune résolution n'aboutit. En pratique la résolution aboutit toujours, puisque l'étape 4 garantit
une langue disponible — mais si vous ajoutez un bundle hôte sans fichier sans suffixe, sachez que
c'est ce fichier-là qui répondra en cas de miss.

**Les caches ne sont jamais invalidés.** Bundles chargés, langues découvertes et instances
`LocaleSupport` sont mis en cache pour la durée du processus — la résolution de langue tourne à
chaque navigation. Un fichier de traduction ajouté ou modifié n'est pris en compte qu'au
redémarrage.

**`DEFAULT_LOCALE` est le français**, et n'est atteint que si un realm ne déclare **aucune** langue
utilisable. Ce n'est pas le repli normal : le repli normal est le défaut du realm.
