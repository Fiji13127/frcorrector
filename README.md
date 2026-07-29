# Correcteur FR — mod Fabric

Correcteur d'orthographe français dans le chat Minecraft. Tu tapes ton message,
une petite popup apparaît au-dessus du champ avec la version corrigée (les mots
changés en vert), tu appuies sur **Tab** pour l'appliquer.

Rien n'est jamais corrigé automatiquement : tu valides toujours.

---

## Build en une commande

1. Installe le **JDK 21** : https://adoptium.net/temurin/releases/?version=21
   (coche « Set JAVA_HOME variable » pendant l'installation)
2. Clic droit sur le dossier du projet → **Ouvrir dans le Terminal**
3. Tape :

```powershell
.\build.ps1
```

Si Windows refuse d'exécuter le script :

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

Le script télécharge Gradle la première fois, compile, et copie le `.jar`
directement dans `%APPDATA%\.minecraft\mods`.

Il te faut aussi **Fabric API** dans le dossier mods : https://modrinth.com/mod/fabric-api

---

## Changer de version de Minecraft

Tout est dans `gradle.properties`. Va sur https://fabricmc.net/develop/,
choisis ta version, et recopie les 4 valeurs :

```properties
minecraft_version=1.21.8
yarn_mappings=1.21.8+build.1
loader_version=0.16.14
fabric_version=0.136.1+1.21.8
```

Par défaut c'est réglé sur **1.21.8** (avec Loom 1.11 et Gradle 8.14, requis
depuis 1.21.6). Le code n'utilise que `DrawContext.fill` / `drawTextWithShadow`
et `TextFieldWidget.setText()`, qui ont survécu au refonte du pipeline de rendu
de 1.21.6 — donc ça compile tel quel sur 1.21.6, 1.21.7 et 1.21.8.

Pour redescendre en 1.21.1 : remets Loom `1.7-SNAPSHOT`, Gradle `8.8`, et les
versions correspondantes depuis fabricmc.net/develop.

**Si la compilation échoue sur `chatField`** : c'est que le nom du champ a changé
dans les mappings. Ouvre `ChatScreenMixin`, et remplace le `@Shadow` par le bon
nom (cherche `ChatScreen` sur https://linkie.shedaniel.dev pour le trouver).

---

## Commandes en jeu

| Touche | Effet |
|---|---|
| **Tab** | applique la correction proposée |
| **Ctrl+Espace** | force une analyse tout de suite |
| **Ctrl+Z** | annule la dernière correction appliquée |
| **Échap** | ferme la suggestion sans l'appliquer |
| **F6** | active / désactive le correcteur (configurable dans Options → Commandes) |

---

## Fichiers de config

Créés automatiquement dans `.minecraft/config/frcorrector/` :

- **`config.properties`** — délai avant analyse, majuscule automatique, longueur minimale
- **`mots.txt`** — tes corrections perso, format `fautif=correct`, une par ligne.
  Chargé **en plus** du dictionnaire interne, donc pas besoin de recompiler.
- **`ignorer.txt`** — un mot par ligne, jamais corrigé. Mets-y les pseudos et
  les noms d'items maison.

---

## Comment ça marche

**`engine/Tokenizer`** découpe la phrase en mots et séparateurs, en gardant les
positions. Les élisions restent collées (`qu'ils`, `s'est`, `l'event` = un seul
token), ce qui simplifie les règles.

**`engine/Lexicon`** charge deux dictionnaires embarqués (`mots.txt` pour les
accents / apostrophes / typos, `verbes.txt` pour les infinitifs en -er) plus les
fichiers perso du joueur.

**`engine/RuleEngine`** fait trois passes :

1. **dictionnaire** — remplacements mot à mot (`etait` → `était`, `quils` → `qu'ils`, `ect` → `etc.`)
2. **contexte** — les vraies fautes de français, celles où les deux orthographes
   sont des mots valides :

   | Règle | Exemple |
   |---|---|
   | `sa` / `ça` | *comme sa* → **comme ça** |
   | `ont` / `on` | *ont va* → **on va**, *ils on fait* → **ils ont fait** |
   | `a` / `à` | *a faire* → **à faire**, *a l'arrache* → **à l'arrache** |
   | `s'est` / `c'est` | *s'est pas grave* → **c'est pas grave** |
   | `ce` / `se` | *se n'est pas* → **ce n'est pas** |
   | `et` / `est` | *il et content* → **il est content** |
   | `est` / `et` | *enchante ton épée est achète* → **et achète** (voir ci-dessous) |
   | `la` / `là` | *la bas* → **là-bas**, *ce débat la* → **ce débat-là** |
   | `mes` / `mais`, `ou` / `où`, `son` / `sont` | |
   | infinitif / participe | *j'ai manger* → **j'ai mangé**, *de reparé* → **de réparer** |
   | participe après *être* | *il est casse* → **il est cassé** |
   | accord du sujet | *qu'ils ne fasse* → **qu'ils ne fassent**, *je peut* → **je peux** |
   | accord du participe | *elle est venu* → **venue**, *les joueurs sont banni* → **bannis** |
   | accord du pluriel | *les joueur* → **les joueurs**, *les journal* → **les journaux**, *deux minute* → **deux minutes** |

3. **orthographe pure** — tout mot absent du dictionnaire français est suspect
   (voir ci-dessous)
4. **ponctuation** — espace avant la virgule, espace manquant après, majuscule initiale

### Le lexique étiqueté

**`engine/Speller`** embarque 448 000 formes fléchies du français, générées à
partir du dictionnaire de **Dicollecte / Grammalecte** (licence MPL-2.0). Il
sert à deux choses.

**1. L'orthographe.** Tout mot absent du lexique est suspect, et on lui cherche
le voisin le plus proche par distance d'édition. C'est ce qui attrape
`normalment` → *normalement* ou `beacoup` → *beaucoup*, sans qu'aucune règle
n'ait prévu la faute.

**2. La grammaire.** Chaque forme porte ses catégories : `devrait` est
`VER|3SG`, `mangé` est `PPAS`, `manger` est `INF`, `joueurs` est `NOM|MAS|PL`.
Les règles s'appuient dessus au lieu de listes écrites à la main. Concrètement,
`sa devrait marcher` → `ça devrait marcher` fonctionne parce que le lexique sait
que *devrait* est un verbe — et non parce que quelqu'un a pensé à écrire
« devrait » dans un fichier.

Le fichier est produit par `outils-expand-dicollecte.py`, qui déplie les règles
d'affixes de Hunspell en propageant les étiquettes morphologiques. Relance-le si
tu veux régénérer le lexique depuis une version plus récente de Dicollecte.

**Le cas `est` / `et`** mérite un mot, parce qu'il illustre bien la limite.
`enchante ton épée est achète des flèches` : pour savoir que `est` est faux, il
faut comprendre que la phrase enchaîne deux ordres. Le lexique de Dicollecte
étiquette l'impératif (`po:impe`), ce qui permet de le détecter — mais la seule
présence d'un impératif après `est` ne suffit pas, puisque *casse* ou *monte*
sont aussi des impératifs et que `mon épée est casse` doit rester intact. La
règle exige donc **un second impératif avant, sans sujet devant lui**, dans la
même proposition. C'est ce qui distingue `enchante ton épée est achète…` (ordre
suivi d'un ordre) de `mon épée est cassé` (groupe nominal sujet).

**Le piège des mots à double catégorie.** `table` et `marche` sont à la fois des
noms et des verbes. Si on appliquait bêtement « *sa* + verbe → *ça* », `sa table`
deviendrait `ça table`. Le moteur n'utilise donc l'étiquette verbale que si le
mot n'est *pas* aussi un nom ou un adjectif — les cas ambigus restent traités par
la petite liste manuelle, qui elle est choisie au cas par cas.

**Le départage des suggestions** est l'autre point délicat. `heurs` est à
distance 1 de *heur*, *heure*, *heurt*, *heures*, *heurts*. L'ordre :

1. **les accents déjà tapés sont fiables** — `reparé` vient de *réparé*, jamais
   de *répare* ; tout candidat qui efface un accent est éliminé
2. les graphies équivalentes sont fusionnées (*événement* / *évènement*)
3. la dernière lettre est conservée — une faute de frappe la change rarement
4. priorité aux mots courants de `frequents.txt`
5. plus long préfixe commun
6. **si égalité malgré tout, on ne propose rien**

Les mots de moins de 5 lettres ne passent jamais par cette étape : trop
d'homonymes, trop de bruit.

**Coût** : 1,4 Mo dans le jar, ~600 ms de chargement (en tâche de fond au
lancement), ~50 Mo de RAM, ~10 ms par phrase.

**`jargon.txt`** protège le vocabulaire que le français ignore : Minecraft
(*spawn*, *loot*, *netherite*, *worldguard*), gaming (*gg*, *nerf*, *tryhard*),
informatique (*plugin*, *crash*, *config*).

### Les commandes de chat

Un message privé reste une phrase française : `/msg Mydien setait pas pour toi`
mérite d'être corrigé. Le moteur distingue donc deux familles de commandes,
listées dans `Lexicon` :

- **`CMD_AVEC_CIBLE`** (`/msg`, `/tell`, `/w`, `/mp`…) — on saute le nom de la
  commande **et** le pseudo du destinataire, on corrige la suite.
- **`CMD_TEXTE`** (`/r`, `/me`, `/g`, `/party`…) — on saute juste la commande.

Toute autre commande (`/give`, `/tp`, `/gamemode`) est laissée strictement
intacte : ses arguments sont des identifiants techniques, pas du français. La
majuscule automatique est également désactivée dans une commande, pour ne pas
transformer `/me part farm` en `/me Part farm`.

Sont protégés d'office : les commandes techniques, les mots contenant des
chiffres, les mots avec une majuscule en milieu de phrase (= pseudos), le
contenu de `jargon.txt`, et tout ce qui est dans `ignorer.txt`.

**`ChatCorrector`** gère le debounce (350 ms après la dernière frappe) et lance
l'analyse dans un thread daemon. Le thread de rendu ne fait que lire un champ
`volatile` — aucun risque de micro-freeze quand tu tapes vite.

**`mixin/ChatScreenMixin`** dessine la popup en fin de `render` et intercepte les
touches en tête de `keyPressed` (avant `ChatInputSuggestor`, sinon il avalerait
le Tab).

---

## Pour aller plus loin

L'interface est faite pour qu'on puisse brancher un vrai moteur derrière :
`RuleEngine.analyse(texte, majuscule)` renvoie un `Result` avec le texte corrigé
et les intervalles modifiés. Si un jour tu veux passer à LanguageTool, il suffit
de fournir un autre producteur de `Result` — tout le reste (popup, raccourcis,
debounce) ne bouge pas.

---

## Licence

**MPL-2.0.** Le lexique vient de Dicollecte / Grammalecte (Olivier R.), publié
sous Mozilla Public License 2.0. C'est une licence « par fichier » : le lexique
reste sous MPL, mais le reste du code est libre de toute contrainte. Tu peux
publier le mod sans souci, il faut juste conserver la mention. Voir `LICENSE`.
