# Gloom Rebirth — vue 3D

*[English version](README.md)*

Vue 3D temps réel (OpenGL, sur le mode 3D de la bibliothèque commune du studio [amiga-port-kit](https://github.com/guillaumemonet/amiga-port-kit)) du portage Java de *Gloom* (Black Magic Software, Amiga, 1995).
Elle rejoue **le même jeu porté** que `../gloom-java/` : la simulation reste celle de l'assembleur
(`Objects`, `Player`, `Events`, `Map`, `host.Game`, `Sfx`/`MedPlayer` — mêmes `Mem.RAM`, mêmes
listes, même IA) ; seuls l'**affichage et l'entrée** sont remplacés. Le rasteriseur `Render` n'est
pas appelé : Rebirth lit directement l'état du monde en RAM 68k et le dessine en OpenGL (`Renderer`).

> Porté par **Guillaume Monet**, avec l'assistance de Claude.

![Gloom Rebirth](docs/img/rebirth-3d.png)

*Vue 3D avec le panneau de statut et l'arme de Gloom Deluxe en surimpression, pixels nets.*

## Télécharger

Les binaires sont dans les [releases](https://github.com/guillaumemonet/gloom-rebirth/releases) :
`GloomRebirth-<version>-windows-x64.zip` (JRE embarqué : décompresser, lancer `GloomRebirth.exe`) et
l'APK Android. **Aucune donnée du jeu n'est incluse** : au premier lancement, si les disquettes de
Gloom Deluxe sont introuvables, le jeu propose de les télécharger depuis
[Amiga Museum](https://amigamuseum.emu-france.info) — rien sans un oui.

---

## 1. Séparation d'avec gloom-java

Ce projet ne contient **que le code propre à la 3D**. Le moteur fidèle n'est pas copié : ses sources
sont compilées **telles quelles** depuis le projet voisin (sourceSet Gradle), donc toute correction
de la simulation profite aux deux.

```
Gloom/
├── adf/                 ← les deux disquettes Gloom Deluxe (.adf), lues directement
├── gloom-java/          ← portage fidèle 2D (dépôt gloom-java) : moteur partagé (src/)
├── rebirth-docs/        ← HORS git : docs de travail, captures, textures HD
│   └── gloom-rebirth/hd/<épisode>/wall_<slot>.png, floor.png, roof.png  (+ hd_src/ = textures de base)
└── gloom-rebirth/       ← CE projet
    ├── build.gradle     ← srcDirs = src + ../gloom-java/src (sans tools/, host/Main, DisplayTest)
    ├── src/gloom/rebirth/        ← Rebirth, Options, HostGlue, DesktopGlue
    ├── src/gloom/rebirth/tools/  ← TextureDump
    ├── scripts/upscale-textures.py
    ├── docs/img/        ← capture du README
    └── android/         ← APK 3D séparé (RebirthActivity, Touch3d, AndroidGlue ; démarrage : lanceur du kit)
```

Ce qui est pris dans `gloom-java` : tout `gloom.*`, `gloom.data.*` et la pile hôte réutilisée
(`host.Audio`, `Font`, `Game`, `LevelScene`, `Splat`, `GpuCheck`…). Sur Android, on prend aussi
`gloom.android.AndroidAudio` et `AssetSetup` dans `gloom-java/android`.

---

## 2. Compilation & exécution

### Mise en place

Les deux dépôts doivent être **côte à côte** (le build lit `../gloom-java/src`) :

```bash
mkdir Gloom && cd Gloom
git clone https://github.com/guillaumemonet/gloom-java      # moteur fidèle partagé
git clone https://github.com/guillaumemonet/gloom-rebirth   # ce dépôt
git clone https://github.com/guillaumemonet/amiga-port-kit ../amiga-port-kit   # bibliothèque commune, compilée avec le jeu
```

Les données du jeu sont lues **dans les deux disquettes de Gloom Deluxe** (`.adf`), trouvées par
la bibliothèque commune des portages (amiga-port-kit, `config_adf.json`) exactement comme pour
gloom-java, et partagées avec lui (`~/.amiga-ports/gloom/adf`) : `-Dport.adf.dir=<dossier>`,
`~/.amiga-ports/gloom/adf`, `../adf` (`Gloom/adf`), puis `-Dgloom.adf=<dossier>` et
`~/.gloom-java/adf`. Si elles manquent, le lanceur **propose** de les importer ou de les télécharger
depuis [Amiga Museum](https://amigamuseum.emu-france.info) — rien sans un oui. L'APK fait de même au
premier lancement.

Les textures HD ne sont **pas versionnées** : elles dérivent des textures de Gloom, donc non
redistribuables. Rebirth les cherche dans `gloom-rebirth/hd/` puis dans
`../rebirth-docs/gloom-rebirth/hd/` (ou la racine donnée par `-Dgloom.hdroot=`). On les régénère en
local (cf. « Textures HD » ci-dessous) ; sans elles, Rebirth utilise les textures 64×64 d'origine.

### Commandes

Depuis `gloom-rebirth/` :

```bash
gradle run                        # vue 3D (= gradle rebirth)
gradle rebirth -Dkit.screenshot=rebirth.png   # capture de la 3D (300e image), puis quitte
gradle releaseZip                 # app native (JRE embarqué) zippée → build/release/
gradle dumpTextures -Dmap=map1_1  # extrait les textures du niveau → ../rebirth-docs/gloom-rebirth/hd_src/map1/
cd android && gradle assembleDebug   # APK « Gloom Rebirth » (applicationId gloom.rebirth)
```

JDK 21, Gradle 9.x, Windows x64 (natives LWJGL). Le répertoire d'exécution est `gloom-rebirth/` :
les données viennent des disquettes (voir ci-dessus), les textures HD dans `./hd/` ou `../rebirth-docs/gloom-rebirth/hd/`. Les options sont persistées
dans `~/.gloom-java/rebirth.properties` (chemin inchangé, pour garder les réglages existants).

**Carte graphique** : au démarrage, le nom du rendu (`GL_RENDERER`) est affiché dans la console.

**Contrôles** : `W`/`S` avancer/reculer, `A`/`D` pas de côté, `←`/`→` tourner, **souris** mouselook
(curseur capturé en jeu), `Ctrl`/`Espace`/`Entrée`/clic gauche tirer, `Échap` = menu contextuel (options → menu → quitter).
Les touches de déplacement et de tir sont **remappables** dans le menu `OPTIONS`. Manette : la croix avance et
tourne, les gâchettes hautes font des pas de côté, A tire, START/SELECT = `Échap`. Android : le pad tactile du kit
(croix, FIRE, les deux pas de côté, MENU), et glisser sur l'image tourne la vue.

**Affichage** : la fenêtre du kit — `F10` résolution de la 3D (Amiga 426 × 240, basse, haute, ou celle de l'écran),
`F11` ou `Alt`+`Entrée` plein écran, `F12` réglages du rendu (shader, lignes de balayage, forme de l'image). L'image
est en 16/9, les écrans 2D y sont centrés. Réglages gardés dans `~/.amiga-ports/gloom-rebirth/display.properties`.

### Ce que fait le rendu 3D

| Élément | Traduction 3D |
|---|---|
| Murs (zones de la map) | quads extrudés sur `WALL_H`, groupés par texture ; **reconstruits** quand une porte/anim bouge (`wallsHash`) — les portes sont décalées en profondeur (anti z-fighting) |
| Sol / plafond | vrais plans texturés (plus de perspective logicielle) |
| Monstres, items, gibs, étincelles | **billboards** face-caméra avec les sprites d'origine, sélection de frame 8 directions conservée (`drawshape_8`), matériau éclairé |
| `ob_invisible` | les 3 rendus de l'original : normal, **translucide** 50 % (`drawobjtrans` — le ghoul) et **« invisible »** qui n'assombrit que le fond sans montrer sa couleur (`drawobjinvs` — powerup) |
| Vision thermique (`ob_thermo`) | second quad au même endroit, test de profondeur **inversé** (`depthFunc Greater`) → silhouette **bleue** visible uniquement là où le sprite est occulté, l'équivalent pixel du `thermostrip` colonne par colonne |
| Gore au sol (liste `gore`) | quads horizontaux posés sur le sol (décals) |
| Sang (liste `blood`) | **un seul mesh** de quads face-caméra, colorés par sommet depuis `bl_color` |
| Balles | sprite + **point light** dynamique (couleur par type d'arme : joueur orangé, ghoul vert, phantom bleu…) |
| Ambiance | torche portée par le joueur, flash de bouche au tir, textures émissives → point lights, bloom + brouillard (les ombres du soleil de la version jMonkeyEngine ont disparu : en intérieur, elles ne se voyaient guère) |
| Dégâts / mort | voile rouge plein écran (flash décroissant) |
| Écrans d'histoire, menus, game over | le framebuffer 2D de `host.Game`, montré par le kit comme une image 2D (même UI que le portage 2D) |

La simulation tourne à **pas de temps fixe** de 1/50 s — le balayage PAL de l'Amiga, logique un pas
sur deux, au rythme que donne la fenêtre du kit : le gameplay reste à la vitesse de l'original quel que soit le
framerate d'affichage (60, 144 Hz…). La **vitesse du joueur** seule peut être poussée (`PLAYER SPEED`,
×1.0 par défaut) — les monstres et les balles gardent leur vitesse d'origine.

### Textures HD (optionnel)

Rebirth cherche des PNG dans `hd/<épisode>/` (ex. `hd/map1/wall_7.png`, `floor.png`, `roof.png`) et
retombe sur les textures 64×64 d'origine si le fichier manque. Chaîne de production :

```bash
gradle dumpTextures -Dmap=map1_1          # → ../rebirth-docs/gloom-rebirth/hd_src/map1/*.png
python scripts/upscale-textures.py --src ../rebirth-docs/gloom-rebirth/hd_src --out ../rebirth-docs/gloom-rebirth/hd
```

`upscale-textures.py` parcourt `hd_src/` récursivement (l'arborescence par épisode est conservée) et
prend Real-ESRGAN ncnn s'il est sur le `PATH` (`realesrgan-ncnn-vulkan`, modèle `x4plus-anime`, le
meilleur sur du pixel-art), sinon repli Pillow/LANCZOS sans IA. Ses défauts `--src hd_src --out hd`
supposent qu'on le lance depuis la racine des assets, d'où les chemins explicites ci-dessus.

### Menu OPTIONS

Persisté dans `~/.gloom-java/rebirth.properties` : FOV, sensibilité souris, vitesse du joueur, **taille des
particules** (`PARTICLES`, grossit sang/étincelles/gibs — voir ci-dessous) et remappage des 7 touches.

> **Note de fidélité** — les gouttes de sang font **un pixel** dans le moteur d'origine et les
> étincelles/gibs quelques pixels : à l'échelle 3D elles disparaissent purement et simplement.
> D'où le réglage `PARTICLES` (×0.5 → ×4, défaut ×1.5) qui les grossit sans toucher aux monstres
> ni aux items.

---

## 3. Avancement

| # | Sous-système | Statut |
|---|---|---|
| R1 | Rebirth : géométrie du niveau (murs, sol/plafond, portes animées) | ✅ `gloom.rebirth.Rebirth` — `gradle rebirth` |
| R2 | Rebirth : billboards (monstres/items/gibs/étincelles) + décals de gore + sang | ✅ `gloom.rebirth.Rebirth` — `gradle rebirth -Dkit.screenshot=rebirth.png` |
| R3 | Rebirth : éclairage dynamique + post-effets + mouselook + HUD | ✅ `gloom.rebirth.Rebirth` |
| R4 | Rebirth : textures HD par épisode (`hd/<épisode>/`) + extraction/upscale | ✅ `gradle dumpTextures` + `scripts/upscale-textures.py` |
| R6 | Rebirth : panneau HUD + arme à l'écran de Gloom Deluxe (surimpression, pixels nets) | ✅ `gloom.host.Panel`/`Gun` (gloom-java) — `Rebirth.updateDeluxeOverlay` |
| R5 | Rebirth : menu OPTIONS persisté (contrôles remappables, confort, particules) | ✅ `gloom.rebirth.Options` — `~/.gloom-java/rebirth.properties` |

---

## 4. Mentions légales et données du jeu

### Implémentation indépendante du moteur

Ce projet est une réimplémentation indépendante du moteur de *Gloom*, conçue pour reproduire le comportement du jeu d'origine sur les plateformes modernes.

Le moteur a été développé à partir du code source d'origine (`.s`/`.bb2`), placé dans le domaine public ([earok/GloomAmiga](https://github.com/earok/GloomAmiga)), par analyse technique et tests de compatibilité. Ce code source n'est pas inclus dans ce dépôt ; la vue 3D compile la simulation du portage gloom-java.

### Fichiers du jeu d'origine

Ce projet nécessite des fichiers du jeu d'origine, comme les images de disquettes Amiga (ADF), pour fonctionner.

**Les fichiers du jeu d'origine ne sont pas inclus dans ce projet.**

Chaque utilisateur doit se procurer et fournir ses propres fichiers de jeu auprès d'une source légalement autorisée. Avant de télécharger ou d'utiliser ce moteur, l'utilisateur doit confirmer qu'il possède une copie du jeu d'origine obtenue légalement.

Le jeu lit les deux disquettes de **Gloom Deluxe** et propose de les télécharger depuis [Amiga Museum](https://amigamuseum.emu-france.info) au premier lancement, sans rien faire sans l'accord de l'utilisateur. Les textures HD, dérivées de celles du jeu, ne sont pas versionnées.

Eloane Studio n'héberge, ne distribue ni ne fournit de copies non autorisées de données de jeu protégées par le droit d'auteur.

### Droits d'auteur et marques

Les noms, marques, graphismes, musiques et autres éléments propriétaires de *Gloom* restent la propriété de leurs titulaires respectifs (Black Magic Software).

Ce projet est une implémentation indépendante et non officielle ; il n'est ni affilié, ni approuvé, ni soutenu par les développeurs ou les éditeurs du jeu d'origine.

### Préservation

Ce projet a pour but de préserver le comportement technique et l'expérience de jeu des jeux vidéo classiques, tout en les rendant accessibles sur les systèmes modernes.

Le moteur est fourni à des fins de compatibilité, de préservation et d'éducation.

### Crédits

Moteur d'origine : **Black Magic Software** (1995). Portage et vue 3D : **Guillaume Monet**.
