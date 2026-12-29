# Gloom Rebirth, en Java

*[English version](README.md)*

Le jeu Amiga **Gloom** (Black Magic Software, Guildhall Leisure Services, 1995), dans son édition **Gloom Deluxe**
(1996), vu en **3D temps réel**, en Java, pour **PC et Android**, lancé **à partir des fichiers du jeu d'origine**.
Le dépôt ne contient aucune donnée du jeu. C'est un projet de fan, non officiel et sans but lucratif.

Le jeu lui-même est celui du portage fidèle [gloom-java](https://github.com/guillaumemonet/gloom-java) : même
moteur, réécrit à partir de l'assembleur d'origine, mêmes monstres, mêmes niveaux, mêmes règles, même vitesse. Ses
sources sont compilées telles quelles, pas copiées. Seule l'image change : au lieu du rasteriseur logiciel
d'origine, Rebirth dessine le monde avec la carte graphique (OpenGL 2.1 sur PC, OpenGL ES 2.0 sur Android), avec
lumières dynamiques, ombres douces, relief des textures et halos, par le mode 3D
d'[amiga-port-kit](https://github.com/guillaumemonet/amiga-port-kit).

## Captures d'écran

| | |
|:---:|:---:|
| ![Couloir](docs/screenshots/corridor.png) | ![Salle](docs/screenshots/room.png) |
| La torche et les tirs éclairent les murs | Lumières du plafond, un tir qui touche un mur |
| ![Combat](docs/screenshots/fight.png) | ![Android](docs/screenshots/android.png) |
| Ombres des murs à la lumière des tirs | Android : le pad tactile Amiga 1200, 60 images par seconde |

*Ces images sont tirées de ce projet en fonctionnement, avec les textures d'origine (sur PC, et sur un téléphone pour la dernière). Le nom, le titre, les
graphismes et tous les éléments d'origine de Gloom restent la propriété de leurs auteurs et ayants droit
respectifs.*

## Jouer

Téléchargez la dernière version depuis la page [Releases](../../releases/latest) :

- **PC (Windows)** : `GloomRebirth-<version>-windows-x64.zip`, à décompresser, puis lancer
  **`GloomRebirth\GloomRebirth.exe`**. Java est inclus, il n'y a rien à installer. Une carte graphique OpenGL 2.1
  suffit.
- **Android** (14 ou plus récent) : `GloomRebirth-<version>-android.apk`, à ouvrir sur le téléphone en autorisant
  l'installation depuis cette source. Il s'installe à côté de la version 2D.

## Les données du jeu

Les données du jeu sont les mêmes que pour [gloom-java](https://github.com/guillaumemonet/gloom-java/blob/main/README_fr.md#les-données-du-jeu) :
les deux disquettes de la **version d'origine de Gloom Deluxe**, que vous devez posséder. Le portage est développé
et testé sur les images **IPF** des disquettes d'origine non modifiées (le format de préservation de la Software
Preservation Society) ; des images ADF tirées des mêmes disquettes d'origine conviennent aussi. Les versions
modifiées ou crackées ne sont pas prises en charge.

| Disquette | Numéro SPS | Fichier IPF | Édition |
|---|---|---|---|
| Disquette programme (volume `gloomprog`) | SPS 1330 | `GloomDeluxe_PROGRAMDISK.ipf` | 1996, Guildhall Leisure Services, Gloom Deluxe |
| Disquette de données (volume `gloomdata`) | SPS 1330 | `GloomDeluxe_DATADISK.ipf` | 1996, Guildhall Leisure Services, Gloom Deluxe |

Les images peuvent aussi être fournies en `.adf`, `.adz` ou `.zip` : elles sont reconnues à leur contenu (voir
`config_adf.json`), quel que soit leur nom.

Au premier lancement, le logo d'Eloane Studio s'affiche pendant leur recherche. S'ils manquent, le programme propose
de les **importer** depuis l'ordinateur ou le téléphone ; vous pouvez aussi les copier dans le dossier de données
(`~/.amiga-ports/gloom/adf` sur PC, partagé avec gloom-java ; le dossier propre à l'application sur Android). Le
programme ne télécharge jamais le jeu. Rien n'est extrait sur le disque : les disquettes sont lues en mémoire.

## Construire et lancer

```
./gradlew run                        jouer (aussi ./gradlew rebirth) ; disquettes dans ../adf ou ~/.amiga-ports/gloom/adf
./gradlew run -Dmap=map1_3 -Dtile=1  aller directement à un niveau
./gradlew releaseZip                 la version Windows, avec son propre Java, dans build/release
./gradlew -p android assembleRelease la version Android (SDK Android)
```

Java 21 (JDK) ; le wrapper Gradle est fourni. Le moteur du jeu vient du dépôt gloom-java, qui doit se trouver à côté
de celui-ci, et amiga-port-kit deux dossiers plus haut, comme dans le dossier de travail du studio :

```bash
git clone https://github.com/guillaumemonet/amiga-port-kit.git ports/amiga-port-kit
git clone https://github.com/guillaumemonet/gloom-java.git ports/gloom-java/gloom-java
git clone https://github.com/guillaumemonet/gloom-rebirth.git ports/gloom-java/gloom-rebirth
cd ports/gloom-java/gloom-rebirth
./gradlew run          # Windows : gradlew.bat run
```

## Manuel

### Commandes

| Touche | Effet |
|---|---|
| W, S | avancer, reculer |
| gauche, droite | tourner |
| souris | tourner (le pointeur est capturé pendant la partie) |
| A, D | pas de côté |
| Ctrl, Espace, Entrée ou bouton gauche de la souris | tirer ; valider dans les menus et les écrans d'histoire |
| Échap | menu pendant la partie : options, retour au titre, quitter |
| F10 | résolution de l'image 3D (Amiga 426 × 240, basse, haute, celle de l'écran) |
| F11 ou Alt+Entrée | plein écran |
| F12 | rendu suivant de l'image : pixels nets, lissé, scanlines, écran cathodique |

Les touches de déplacement et de tir se changent dans le menu **OPTIONS**. Les manettes marchent dès qu'elles sont
branchées : croix pour marcher et tourner, gâchettes hautes pour les pas de côté, A pour tirer, Start ou Select pour
le menu. Sur Android : le pad tactile du kit (croix, FIRE, les deux pas de côté, MENU), et glisser sur l'image fait
tourner.

### Options

Le menu **OPTIONS** règle le champ de vision, la sensibilité de la souris, la vitesse du joueur (monstres et tirs
gardent la vitesse d'origine), la taille des particules (les gouttes de sang font un pixel dans l'original,
invisibles à l'échelle de la 3D), les **ombres**, le **relief** des textures et les touches. Les choix sont gardés
dans `~/.gloom-java/rebirth.properties` ; les réglages d'affichage dans
`~/.amiga-ports/gloom-rebirth/display.properties`.

Le jeu tourne à 50 pas par seconde, comme sur un Amiga PAL, quelle que soit la fréquence de l'écran.

### À deux

Sur l'Amiga, deux joueurs reliaient leurs machines par un câble série. Ici, le câble est le réseau local
(Wi-Fi de la maison ou Ethernet), sur PC et Android, et les deux sortes de parties sont là : **TWO PLAYER
GAME** (ensemble à travers les niveaux, vies mises en commun entre les niveaux) et **TWO PLAYER COMBAT** (un
duel sur les cartes de combat : séries vaisseau, tombeau gothique ou enfer, de 2 à 9 vies).

Un joueur choisit **HOST GAME - PLAYER 1** et attend ; l'autre choisit **JOIN GAME - PLAYER 2** et le trouve
tout seul. Le joueur 1 choisit alors la partie (et le niveau d'où reprendre, ou la série et les vies du
combat) ; chacun voit la partie en 3D par ses propres yeux, et l'autre joueur est dessiné comme dans
l'original. Les deux machines font tourner exactement la même partie : Rebirth peut donc jouer contre
gloom-java (2D), pourvu que les deux aient la même version du moteur. Pour que les deux machines restent
identiques, la souris et l'écran tactile tournent comme la manette pendant une partie à deux, et la vitesse
du joueur est celle de l'original. La première fois, Windows peut demander sur la machine du joueur 1 s'il
laisse Gloom Rebirth utiliser le réseau : répondre oui pour les réseaux privés. La liaison n'est pas
chiffrée : jouer sur un réseau de confiance. Échap (ou MENU / Retour sur Android) quitte la partie pour les
deux joueurs.

### Textures HD (facultatives)

Rebirth utilise des textures agrandies quand il les trouve dans `hd/<épisode>/` (`wall_<emplacement>.png`,
`floor.png`, `roof.png`), ou dans le dossier donné par `-Dgloom.hdroot=` ; sinon, il utilise les textures d'origine
en 64 × 64. Ces images sont tirées des textures du jeu, elles ne sont donc pas distribuées : elles se fabriquent en
local à partir de vos propres disquettes, avec les outils de développement, hors de ce dépôt.

## Fabrication de l'image

| Élément | En 3D |
|---|---|
| Murs, portes, murs tournants | quadrilatères texturés construits à partir des zones de la carte, refaits quand une porte ou une animation bouge |
| Sol et plafond | plans texturés, avec un assombrissement des coins calculé à partir des murs |
| Monstres, objets, débris, étincelles | les sprites d'origine, face à la caméra, avec les 8 directions de l'original, éclairés comme les murs ; les rendus translucide et « invisible » et les lunettes thermiques sont conservés |
| Lumières | jusqu'à 24 lumières ponctuelles : devant les murs lumineux du niveau (certaines vacillent), la torche portée par le joueur, l'éclair du tir, chaque projectile |
| Ombres | ombres douces des murs et des monstres pour chaque lumière, calculées sur la carte (2,5D) et envoyées à la carte graphique sous forme de texture |
| Textures | les textures d'origine en 64 × 64, dessinées en pixels nets comme sur l'Amiga ; les textures HD, si elles sont présentes, lissées avec des mipmaps |
| Relief | cartes de normales et brillance tirées des textures d'origine |
| Halos, brouillard | les textures lumineuses et les tirs rayonnent (bloom) ; brouillard avec la distance ; rendu des tons de type cinéma |
| Effets de l'original | voile rouge quand on est touché, effet de pixels des téléporteurs et de la sortie de niveau, panneau et arme de Gloom Deluxe par-dessus l'image |
| Menus, écrans d'histoire | les écrans 2D de gloom-java, centrés dans l'image |
| Résolution et rendu | la 3D est dessinée à la résolution choisie (F10), puis passe par le rendu du studio (F12) : pixels nets, lissé, scanlines sur les lignes Amiga, écran cathodique bombé |

Le rasteriseur 2D de gloom-java tourne aussi à chaque pas, hors écran, parce que certains effets du jeu (le sang
projeté sur la vue) y tirent leurs nombres aléatoires : le jeu reste exactement le même que dans la version 2D.

## Organisation du code

| Classe | Contenu |
|---|---|
| `Rebirth` | le jeu en 3D : caméra, lumières, ombres, sprites, menus, options |
| `Renderer` | le rendu OpenGL : shaders, éclairage, ombres, bloom, brouillard |
| `LevelView` | lecture du monde du moteur : murs, portes, textures, sprites |
| `Shadows` | les cartes d'ombre des lumières |
| `Materials` | textures de couleur et de relief |
| `Options`, `Main`, `DesktopGlue`, `HostGlue` | réglages et démarrage sur PC |
| `android/` | l'activité Android (`RebirthActivity`) |

## Différences connues

- la vue est en 3D avec un champ de vision libre : ce que l'on voit au coin des murs diffère de l'original ;
- la taille des particules peut être agrandie (×1,5 par défaut) ;
- la vitesse du joueur peut être augmentée dans les options ;
- les différences de gloom-java avec le jeu d'origine s'appliquent aussi : à deux, on joue par le réseau local
  au lieu du câble série (pas d'appel par modem, pas de messagerie, pas d'écran partagé sur une seule machine),
  pas de mini-jeu Defender.

## Origine des sources

Le code source de *Gloom* (assembleur 68020 et Blitz Basic 2, écrit par Mark Sibly chez Black Magic Software) a été
publié en **mai 2017** dans le dépôt [earok/GloomAmiga](https://github.com/earok/GloomAmiga), sous une licence qui
place « les fichiers `.s` et `.bb2` inclus (le code source) » dans le domaine public et ne couvre aucun autre
élément. Le moteur de gloom-java en a été écrit ; la vue 3D est du code nouveau. Le code source d'origine n'est pas
inclus dans ce dépôt.

## Mentions légales et données du jeu

### Implémentation indépendante du moteur

Ce projet est une réimplémentation indépendante du moteur de *Gloom*, conçue pour reproduire le comportement du jeu
d'origine sur les plateformes modernes, avec une nouvelle vue 3D.

Le moteur a été écrit à partir du code source d'origine placé dans le domaine public (voir
[Origine des sources](#origine-des-sources)). Il n'inclut ni ne redistribue les exécutables du jeu d'origine, ni
aucun émulateur.

### Ayants droit

Une recherche des titulaires des droits a été menée en décembre 2026, à partir de sources publiques seulement (ce
n'est pas un avis juridique) :

- *Gloom* a été développé par **Black Magic Software** (Auckland, Nouvelle-Zélande) : Mark Sibly (programmation),
  Kurt et Hans Butler (graphismes), Kev Stannard (musique). Il a été édité en 1995 par **Guildhall Leisure
  Services**, et *Gloom Deluxe* en 1996. Les termes du contrat d'édition ne sont pas publics.
- Le code source a été placé dans le domaine public en 2017 ; aucune déclaration écrite de Mark Sibly sur cette
  publication n'a été trouvée. Mark Sibly est décédé en décembre 2024.
- Les graphismes, la musique, les cartes et le nom Gloom ne sont pas couverts par cette publication. Ils
  appartiennent très probablement aux membres de Black Magic ou à leurs ayants droit, avec peut-être une part pour
  l'éditeur ; aucune trace d'une cession ultérieure des droits n'a été trouvée.

Si vous détenez les droits, ou savez qui les détient, ouvrez une *issue* ou contactez l'auteur : nous demanderons
volontiers votre autorisation, vous créditerons comme vous le souhaitez, ou retirerons le projet à votre demande.
D'ici là, toute demande de retrait sera suivie sans discussion.

### Fichiers du jeu d'origine

Ce projet nécessite des fichiers du jeu d'origine pour fonctionner.

**Les fichiers du jeu d'origine ne sont pas inclus dans ce projet.**

Chaque utilisateur doit se procurer et fournir ses propres fichiers de jeu auprès d'une source légalement
autorisée. Avant de télécharger ou d'utiliser ce moteur, l'utilisateur doit confirmer qu'il possède une copie du jeu
d'origine obtenue légalement.

Le portage est développé et testé uniquement sur des images de préservation de la version d'origine non modifiée
(images IPF de la Software Preservation Society, avec leur numéro SPS officiel). Il ne repose sur aucune version
crackée ou modifiée du jeu, et ne les prend pas en charge.

Ni le dépôt, ni le paquet PC, ni l'APK ne contiennent de données du jeu, et le programme ne les télécharge jamais.
Les textures HD, tirées de celles du jeu, ne sont pas distribuées non plus.

Eloane Studio n'héberge, ne distribue ni ne fournit de copies non autorisées de données de jeu protégées par le
droit d'auteur.

### Captures d'écran

Les captures d'écran de ce README sont tirées de ce projet en fonctionnement, seulement pour l'illustrer. Le nom, le
titre, les graphismes et tous les éléments d'origine du jeu qui y figurent restent la propriété de leurs auteurs et
ayants droit respectifs.

### Droits d'auteur et marques

Les noms, marques, graphismes, musiques, niveaux et autres éléments propriétaires de *Gloom* restent la propriété de
leurs titulaires respectifs.

Ce projet est une implémentation indépendante et non officielle ; il n'est ni affilié, ni approuvé, ni soutenu par
les développeurs ou les éditeurs du jeu d'origine.

Ce projet est strictement non commercial. Si un ayant droit souhaite son retrait, il suffit d'ouvrir une *issue* ou
de contacter l'auteur.

### Licence

Le code de ce dépôt est sous [licence MIT](LICENSE). Elle ne couvre ni les données du jeu, que ce dépôt ne contient
pas, ni le nom et le logo d'Eloane Studio : voir
[branding/LICENSE.md](https://github.com/guillaumemonet/amiga-port-kit/blob/main/branding/LICENSE.md) dans
amiga-port-kit.

### Préservation

Ce projet a pour but de préserver le comportement technique et l'expérience de jeu des jeux vidéo classiques, tout
en les rendant accessibles sur les systèmes modernes.

Le moteur est fourni à des fins de compatibilité, de préservation et d'éducation.

## Crédits

Jeu d'origine : **Black Magic Software** (Mark Sibly, Kurt et Hans Butler, Kev Stannard), édité par **Guildhall
Leisure Services** (1995). Version Java et vue 3D : **[Guillaume Monet](https://github.com/guillaumemonet)**,
[Eloane Studio](https://studio.eloane.fr/). Écran de démarrage, lecture des disquettes, affichage et son :
[amiga-port-kit](https://github.com/guillaumemonet/amiga-port-kit).
