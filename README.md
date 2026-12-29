# Gloom Rebirth, in Java

*[Version française](README_fr.md)*

The Amiga game **Gloom** (Black Magic Software, Guildhall Leisure Services, 1995), in its **Gloom Deluxe** release
(1996), seen in **real-time 3D**, in Java, for **PC and Android**, running **from the original game files**. The
repository contains no game data. This is an unofficial, non-profit fan project.

The game itself is the one of the faithful port [gloom-java](https://github.com/guillaumemonet/gloom-java): same
engine, rewritten from the original assembly, same monsters, same levels, same rules, same speed. Its sources are
compiled as they are, not copied. Only the picture changes: instead of the original software rasteriser, Rebirth
draws the world with the graphics card (OpenGL 2.1 on PC, OpenGL ES 2.0 on Android), with dynamic lights, soft
shadows, relief on the textures and glow, through the 3D mode of
[amiga-port-kit](https://github.com/guillaumemonet/amiga-port-kit).

## Screenshots

| | |
|:---:|:---:|
| ![Corridor](docs/screenshots/corridor.png) | ![Room](docs/screenshots/room.png) |
| The torch and the shots light the walls | Ceiling lights, a shot hitting a wall |
| ![Fight](docs/screenshots/fight.png) | ![Android](docs/screenshots/android.png) |
| Shadows of the walls in the light of the shots | Android: the Amiga 1200 touch pad, 60 pictures a second |

*These pictures are taken from this project running, with the original textures (on PC, and on a phone for the last one). The Gloom name, title, graphics
and all original assets remain the property of their respective authors and rights holders.*

## Playing

Download the latest version from the [Releases](../../releases/latest) page:

- **PC (Windows)**: `GloomRebirth-<version>-windows-x64.zip`, unzip it and run **`GloomRebirth\GloomRebirth.exe`**.
  Java is included, there is nothing to install. A graphics card with OpenGL 2.1 is enough.
- **Android** (14 or newer): `GloomRebirth-<version>-android.apk`, open it on the phone and allow installation from
  that source. It installs next to the 2D version.

## The game data

The game data are the same as for [gloom-java](https://github.com/guillaumemonet/gloom-java#the-game-data): the two
disks of the **original release of Gloom Deluxe**, which you must own. The port is developed and tested on the
**IPF** images of the original, unmodified disks (the preservation format of the Software Preservation Society);
ADF images made from the same original disks work too. Modified or cracked versions are not supported.

| Disk | SPS number | IPF file | Release |
|---|---|---|---|
| Program disk (volume `gloomprog`) | SPS 1330 | `GloomDeluxe_PROGRAMDISK.ipf` | 1996, Guildhall Leisure Services, Gloom Deluxe |
| Data disk (volume `gloomdata`) | SPS 1330 | `GloomDeluxe_DATADISK.ipf` | 1996, Guildhall Leisure Services, Gloom Deluxe |

You can also give the disk images in `.adf`, `.adz` or `.zip` form: they are recognised by their content (see
`config_adf.json`), whatever their names.

On first launch, the Eloane Studio logo is shown while the program looks for them. If they are missing, it offers
to **import** them from your computer or phone, or you can copy them into the data folder
(`~/.amiga-ports/gloom/adf` on PC, shared with gloom-java; the application's own folder on Android). The program
never downloads the game. Nothing is extracted to disk: the disks are read in memory.

## Build and run

```
./gradlew run                        play (also ./gradlew rebirth); disks in ../adf or ~/.amiga-ports/gloom/adf
./gradlew run -Dmap=map1_3 -Dtile=1  go straight to one level
./gradlew releaseZip                 the Windows version, with its own Java, in build/release
./gradlew -p android assembleRelease the Android version (Android SDK)
```

Java 21 (JDK); the Gradle wrapper is provided. The game's engine comes from the gloom-java repository, which must sit
next to this one, and amiga-port-kit two folders up, as in the studio's working folder:

```bash
git clone https://github.com/guillaumemonet/amiga-port-kit.git ports/amiga-port-kit
git clone https://github.com/guillaumemonet/gloom-java.git ports/gloom-java/gloom-java
git clone https://github.com/guillaumemonet/gloom-rebirth.git ports/gloom-java/gloom-rebirth
cd ports/gloom-java/gloom-rebirth
./gradlew run          # Windows: gradlew.bat run
```

## Manual

### Controls

| Key | Effect |
|---|---|
| W, S | forward, back |
| left, right | turn |
| mouse | turn (the cursor is captured during play) |
| A, D | strafe |
| Ctrl, Space, Enter or left mouse button | fire; confirm in the menus and story screens |
| Escape | menu during play: options, back to the title, quit |
| F10 | resolution of the 3D picture (Amiga 426 × 240, low, high, the screen's own) |
| F11 or Alt+Enter | full screen |
| F12 | next rendering of the picture: sharp pixels, smooth, scanlines, CRT screen |

The movement and fire keys can be changed in the **OPTIONS** menu. Gamepads work as they are plugged in: D-pad to
walk and turn, shoulder buttons to strafe, A to fire, Start or Select for the menu. On Android: the kit's touch pad
(D-pad, FIRE, the two strafe buttons, MENU), and dragging on the picture turns.

### Options

The **OPTIONS** menu sets the field of view, the mouse sensitivity, the player's speed (monsters and shots keep the
original speed), the size of the particles (blood drops are one pixel in the original, invisible at 3D scale), the
**shadows**, the **relief** of the textures, and the keys. The choices are kept in
`~/.gloom-java/rebirth.properties`; the display settings in `~/.amiga-ports/gloom-rebirth/display.properties`.

The game runs at 50 steps a second, as on a PAL Amiga, whatever the rate of the screen.

### Two players

On the Amiga, two players linked their machines with a serial cable. Here the cable is the local network
(home Wi-Fi or Ethernet), on PC and Android, and the two kinds of game are there: **TWO PLAYER GAME**
(together through the levels, lives shared between levels) and **TWO PLAYER COMBAT** (a duel on the combat
maps: space hulk, gothic tomb or hell series, from 2 to 9 lives).

One player chooses **HOST GAME - PLAYER 1** and waits; the other chooses **JOIN GAME - PLAYER 2** and finds
them by themselves. Player 1 then chooses the game (and the level to continue from, or the combat series and
lives); each player sees the game in 3D through their own eyes, and the other player is drawn as in the
original. Both machines run exactly the same game, so Rebirth can play against gloom-java (2D), as long as
both have the same engine version. To keep the two machines identical, the mouse and the touch screen turn
like the joystick during a two-player game, and the player's speed is the original one. The first time,
Windows may ask on player 1's machine whether to let Gloom Rebirth use the network: say yes for private
networks. The link is not encrypted: play on a network you trust. Escape (or MENU / Back on Android) leaves
the game for both players.

### HD textures (optional)

Rebirth uses upscaled textures when it finds them in `hd/<episode>/` (`wall_<slot>.png`, `floor.png`, `roof.png`),
or in the folder given by `-Dgloom.hdroot=`; otherwise it uses the original 64 × 64 textures. These pictures are
derived from the game's textures, so they are not distributed: they are made locally from your own disks, with the
development tools, outside this repository.

## How the picture is made

| Element | In 3D |
|---|---|
| Walls, doors, rotating walls | textured quads built from the zones of the map, rebuilt when a door or an animation moves |
| Floor and ceiling | textured planes, with a shading of the corners computed from the walls |
| Monsters, objects, gibs, sparks | the original sprites, facing the camera, with the 8 directions of the original, lit like the walls; the translucent and "invisible" renderings and the thermal goggles are kept |
| Lights | up to 24 point lights: in front of the luminous walls of the level (some flicker), the torch carried by the player, the muzzle flash, each shot |
| Shadows | soft shadows of the walls and the monsters for each light, computed on the map (2.5D) and sent to the graphics card as a texture |
| Textures | the original 64 × 64 textures drawn as sharp pixels, like the Amiga; HD textures, when present, smoothed with mipmaps |
| Relief | normal maps and shininess derived from the original textures |
| Glow, fog | luminous textures and shots glow (bloom); fog with the distance; filmic tone mapping |
| Effects of the original | red veil when hit, pixel effect of the teleporters and the level exit, the Gloom Deluxe panel and gun over the picture |
| Menus, story screens | the 2D screens of gloom-java, centred in the picture |
| Resolution and rendering | the 3D is drawn at the chosen resolution (F10), then goes through the studio's rendering (F12): sharp pixels, smooth, scanlines on the Amiga lines, curved CRT screen |

The 2D rasteriser of gloom-java also runs at every step, off screen, because some effects of the game (the blood
splashed on the view) draw their random numbers there: the game stays exactly the same as in the 2D version.

## How the code is organised

| Class | Contents |
|---|---|
| `Rebirth` | the 3D game: camera, lights, shadows, sprites, menus, options |
| `Renderer` | the OpenGL renderer: shaders, lighting, shadows, bloom, fog |
| `LevelView` | reading the world of the engine: walls, doors, textures, sprites |
| `Shadows` | the shadow maps of the lights |
| `Materials` | colour and relief textures |
| `Options`, `Main`, `DesktopGlue`, `HostGlue` | settings and start-up on PC |
| `android/` | the Android activity (`RebirthActivity`) |

## Known differences

- the view is in 3D with a free field of view, so what is seen around corners differs from the original;
- the size of the particles can be enlarged (×1.5 by default);
- the player's speed can be raised in the options;
- the differences of gloom-java with the original game apply too: two players play over the local network
  instead of the serial cable (no modem dialling, no chat, no split screen on one machine), no Defender mini-game.

## Origin of the sources

The source code of *Gloom* (68020 assembly and Blitz Basic 2, written by Mark Sibly at Black Magic Software) was
published in **May 2017** in the [earok/GloomAmiga](https://github.com/earok/GloomAmiga) repository, under a
licence that places "the included `.s` files and `.bb2` files (the source code)" in the public domain and does not
cover any other asset. The engine of gloom-java was written from it; the 3D view is new code. The original source
code is not included in this repository.

## Legal Notice & Game Assets

### Independent Engine Implementation

This project is an independent reimplementation of the *Gloom* engine, designed to reproduce the original game's
behaviour on modern platforms, with a new 3D view.

The engine was written from the original source code released into the public domain (see
[Origin of the sources](#origin-of-the-sources)). It does not include or redistribute the original game's
executables, and no emulator.

### Rights holders

The holders of the rights were researched in December 2026, from public sources only (this is not legal advice):

- *Gloom* was developed by **Black Magic Software** (Auckland, New Zealand): Mark Sibly (programming), Kurt and Hans
  Butler (graphics), Kev Stannard (music). It was published in 1995 by **Guildhall Leisure Services**, and *Gloom
  Deluxe* in 1996. The terms of the publishing contract are not public.
- The source code was released into the public domain in 2017; no written statement by Mark Sibly about that
  release was found. Mark Sibly passed away in December 2024.
- The graphics, music, maps and the Gloom name are not covered by that release. They most likely belong to the
  members of Black Magic or their heirs, perhaps with a share for the publisher; no trace of a later sale of the
  rights was found.

If you hold the rights, or know who does, please open an issue or contact the author: we will gladly ask for your
permission, credit you as you wish, or take the project down at your request. Until then, any request for removal
will be honoured without argument.

### Original Game Files

This project requires original game files to run.

**Original game files are not included in this project.**

Users must obtain and provide their own game files from a legally authorized source. Before downloading or using
this engine, users are required to confirm that they possess a legally obtained copy of the original game.

The port is developed and tested only on preservation images of the original, unmodified release (IPF images of
the Software Preservation Society, with their official SPS numbers). It does not rely on, and does not support,
cracked or otherwise modified versions of the game.

Neither the repository, the PC package nor the APK contains the game data, and the program never downloads it. The
HD textures, derived from the game's, are not distributed either.

Eloane Studio does not host, distribute, or provide unauthorized copies of copyrighted game assets.

### Screenshots

The screenshots in this README are taken from this project running, only to illustrate it. The game's name, title,
graphics and all original assets shown remain the property of their respective authors and rights holders.

### Copyright & Trademarks

All original game names, trademarks, graphics, music, levels and other proprietary assets of *Gloom* remain the
property of their respective copyright holders.

This project is an independent, unofficial implementation and is not affiliated with, endorsed by, or sponsored
by the original game's developers or publishers.

This project is strictly non-commercial; if a rights holder wishes it to be taken down, just open an issue or
contact the author.

### License

The code of this repository is under the [MIT license](LICENSE). It covers neither the game data, which this
repository does not contain, nor the Eloane Studio name and logo: see
[branding/LICENSE.md](https://github.com/guillaumemonet/amiga-port-kit/blob/main/branding/LICENSE.md) in
amiga-port-kit.

### Preservation

The purpose of this project is to preserve the technical behavior and gameplay experience of classic video games
while making them accessible on modern systems.

The engine is provided for compatibility, preservation, and educational purposes.

## Credits

Original game: **Black Magic Software** (Mark Sibly, Kurt and Hans Butler, Kev Stannard), published by **Guildhall
Leisure Services** (1995). Java version and 3D view: **[Guillaume Monet](https://github.com/guillaumemonet)**,
[Eloane Studio](https://studio.eloane.fr/en/). Start-up screen, disk reading, display and sound:
[amiga-port-kit](https://github.com/guillaumemonet/amiga-port-kit).
