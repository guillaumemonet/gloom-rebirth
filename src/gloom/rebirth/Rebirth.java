package gloom.rebirth;

import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.DisplaySettings;
import fr.eloane.kit.display.Frame;
import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.GlGame;
import fr.eloane.kit.display.Mouse;
import fr.eloane.kit.display.Pad;

import gloom.Assets;
import gloom.Defs;
import gloom.Mem;
import gloom.Objects;
import gloom.Sfx;
import gloom.Vars;
import gloom.data.ObjInfo;
import gloom.data.Tables;
import gloom.host.Font;
import gloom.host.Game;
import gloom.host.LevelScene;
import gloom.host.Splat;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * « Gloom Rebirth » — la vue 3D (remaster) du portage Java de Gloom, sur le mode 3D du kit.
 *
 * La SIMULATION 2D portée ({@link LevelScene}, séquencée par {@link Game}) reste l'état
 * autoritaire : on lui envoie les contrôles, on la fait avancer d'un pas (50 par seconde, le VBL
 * PAL), et on lit en retour le joueur (→ caméra), la carte (→ murs, portes animées, sol, plafond)
 * et les objets (→ billboards face caméra, sprites Gloom, lumières des balles). {@link Renderer}
 * dessine le tout en OpenGL à chaque image ; les écrans en 2D (menu, histoire, options, fin)
 * passent par {@link #frame()}.
 *
 * L'image a le format 16/9 ; les écrans 2D de 320 × 240 y sont centrés. Taille de la fenêtre,
 * plein écran, résolution de la 3D et rendu sont ceux du kit (F10, F11, F12).
 */
public final class Rebirth implements GlGame {

    /** L'image du jeu : 16/9, à la hauteur des écrans 2D. */
    public static final int VIEW_W = 426, VIEW_H = 240;

    private static final float S = 1f / 64f;          // échelle gloom → monde 3D
    private static final float WALL_H = 256f * S;
    private static final int FB_W = 320, FB_H = 240;  // taille du framebuffer 2D de Game
    // surimpression Gloom Deluxe (panneau HUD + arme) : toute l'image, fond transparent
    private static final int OV_W = VIEW_W, OV_H = VIEW_H;
    /** Taille d'une goutte de sang, en unités gloom (le 2D n'en dessine qu'UN pixel). */
    private static final float BLOOD_UNITS = 6f;
    private static final int BULLET_LIGHTS = 6;
    private static final int KEY_ESCAPE = 256, KEY_KP_ENTER = 335;

    // ------------------------------------------------------------------ réglages des hôtes

    /** Effets activables séparément (masque), pour pouvoir mesurer leur coût un à un. */
    public static final int FX_FOG = 2, FX_BLOOM = 4;
    public static int fxMask = FX_FOG | FX_BLOOM;
    /** Réglages du bloom — le desktop les veut francs, un écran de téléphone beaucoup moins. */
    public static float bloomIntensity = 1.3f, bloomExposure = 2.2f, bloomDownsample = 1f;
    /**
     * Mode BANC D'ESSAI : démarre directement dans le niveau (sans intro ni menu) et GÈLE la
     * simulation, pour comparer des réglages de rendu sur une scène identique.
     */
    public static boolean bench;
    /** Banc d'essai : plafond des lumières émissives du niveau (-1 = toutes). */
    public static int maxLevelLights = -1;

    // ------------------------------------------------------------------ état

    private final Options opt;
    private final Runnable onQuit;
    private final HostGlue glue = HostGlue.detect();
    private final Renderer renderer = new Renderer();
    private final Renderer.Scene view = new Renderer.Scene();
    /**
     * La vérification (-Dkit.screenshot) : directement dans le niveau, avec un ennemi devant ;
     * -Drebirth.menu=true garde le menu titre.
     */
    private final boolean verifying = System.getProperty("kit.screenshot") != null
            && !Boolean.getBoolean("rebirth.menu");

    private LevelScene scene;
    private LevelScene lastScene;                                    // détecte le changement de niveau
    private Game game;                                               // séquenceur (script → histoire + niveaux)
    private gloom.host.Menu menu;                                    // menu titre (NEW GAME / CONTINUE / OPTIONS / ABOUT / EXIT)
    private boolean inMenu = true;                                   // true = menu/about ; false = en jeu
    private boolean aboutMode;
    private boolean prevMenuFire, prevFireOver;
    private boolean inOptions, awaitingKey;
    private int optRow, awaitRow;
    private boolean pOptU, pOptD, pOptL, pOptR, pOptF, prevEsc;
    private File hdAltRoot;                                          // 2e racine HD (hors dépôt)
    private String hdEpisode = "";                                   // épisode courant (dossier HD : hd/<épisode>/)
    private int playerBaseMovspeed = 13;                             // ob_movspeed par défaut du joueur
    private int frame;

    private final List<Renderer.Light> levelLights = new ArrayList<>();
    private final Renderer.Light torch = new Renderer.Light(), muzzle = new Renderer.Light();
    private final Renderer.Light[] bulletLights = new Renderer.Light[BULLET_LIGHTS];
    private float flash;
    private boolean prevFire;
    private float redFlash;

    private final Set<Integer> doorZones = new HashSet<>();          // zones-portes (mobiles) → décalage de profondeur
    private final Map<Integer, Renderer.Tex> wallTexCache = new HashMap<>();
    private final Map<Integer, Renderer.Tex> spriteCache = new HashMap<>();
    private final List<Renderer.Tex> otherTex = new ArrayList<>();   // sol, plafond
    private final Map<Integer, float[]> texLight = new HashMap<>();  // texNum → {r,g,b} si texture émissive
    private final Set<Integer> seeThroughTex = new HashSet<>();      // textures à colonnes ajourées
    private final Map<Integer, Integer> wallTexBase = new HashMap<>();   // texNum → pointeur pixels au build
    private final Map<Integer, Integer> slotOfBase = new HashMap<>();    // pointeur initial → slot d'anim (HD)
    private long lastWallsHash, lastGoreHash;
    private final List<Renderer.Sprite> spritePool = new ArrayList<>();
    private int deluxeFb;
    private final int[] overlay = new int[OV_W * OV_H];
    private final int[] storyRgb = new int[VIEW_W * VIEW_H];

    // contrôles : clavier (codes GLFW tenus), souris, manette ou pad tactile
    private final Set<Integer> keys = new HashSet<>();
    private boolean kFwd, kBack, kLeft, kRight, kStrafeL, kStrafeR, kFire, kEsc;
    private float mouseDX;
    private Mouse mouse;
    private double touchScale;
    private Consumer<Boolean> grab = on -> { };
    private boolean grabbed;
    private DisplaySettings settings;
    private volatile boolean escRequested;

    private gloom.AudioBackend audio;
    private double stepsPerSecond = gloom.host.Clock.HZ;
    private long lastStep = System.nanoTime();
    private boolean cameraSet;

    /**
     * @param onQuit ferme la fenêtre (EXIT, ou Échap au menu titre)
     */
    public Rebirth(Options opt, Runnable onQuit) {
        this.opt = opt;
        this.onQuit = onQuit;
        for (int i = 0; i < BULLET_LIGHTS; i++) bulletLights[i] = new Renderer.Light();
        // hd/ n'est pas versionné (dérivé d'assets non redistribuables) : il peut aussi vivre hors du
        // dépôt, dans ../rebirth-docs/gloom-rebirth/hd/ (ou là où pointe -Dgloom.hdroot).
        String hdRoot = System.getProperty("gloom.hdroot", "../rebirth-docs/gloom-rebirth");
        if (new File(hdRoot, "hd").isDirectory()) hdAltRoot = new File(hdRoot);
        view.eyeY = 110f * S;
        if (!verifying) initAudio();                    // SFX (Paula → OpenAL) + musique MED
        if (gloom.host.Panel.available() || gloom.host.Gun.available()) deluxeFb = Mem.alloc(OV_W * OV_H * 2);

        menu = new gloom.host.Menu();
        if (verifying || bench) {                       // démarre direct dans le niveau, sans intro
            startGame(0);
            for (int i = 0; i < 60 && game.phase != Game.Phase.PLAYING; i++) { game.update(false); game.update(true); }
            if (game.scene != null) { scene = lastScene = game.scene; loadLevelGeometry(); }
            if (verifying && scene != null) spawnDemoEnemy();
        } else {
            menu.init(FB_W, FB_H, true);               // avec l'entrée OPTIONS (mode 3D)
        }
    }

    /** Les réglages d'affichage du kit : la forme de l'image (carrée ou télé) règle l'objectif. */
    public void settings(DisplaySettings s) {
        settings = s;
    }

    /**
     * La souris (bureau) : capturée en jeu, elle tourne la vue ; le bouton gauche tire.
     *
     * @param grabber capture ou relâche le pointeur
     */
    public void mouse(Mouse m, Consumer<Boolean> grabber) {
        mouse = m;
        grab = grabber;
    }

    /**
     * Le toucher (Android) : glisser sur l'image tourne la vue.
     *
     * @param scale unités de mouvement de souris par pixel glissé
     */
    public void touch(Mouse m, double scale) {
        mouse = m;
        touchScale = scale;
    }

    /** Une touche du clavier (code GLFW, une place sur le clavier). */
    public void key(int code, boolean pressed) {
        if (awaitingKey) {
            if (pressed && code != KEY_ESCAPE) {
                assignKey(awaitRow, code);
                awaitingKey = false;
                pOptF = true;                           // la touche ne valide pas aussitôt la ligne
            }
            if (code != KEY_ESCAPE) return;
        }
        if (pressed) keys.add(code);
        else keys.remove(code);
    }

    /** Le bouton MENU (tactile) ou Retour : même effet qu'Échap (partie → menu → quitter). */
    public void pressEscape() {
        escRequested = true;
    }

    private void startGame(int skip) {
        game = new Game();
        game.boot(FB_W, FB_H, skip);
        lastScene = null;                              // force loadLevelGeometry au 1er niveau
        inMenu = false;
    }

    private void initAudio() {
        try {
            Sfx.loadSamples();
            audio = glue.createAudio();
            Sfx.setSink(audio);
            if (audio != null) audio.playMusic(loadModule("sfxs/med1"));
        } catch (Throwable t) {
            System.err.println("[Rebirth] audio indisponible : " + t);
            audio = null;
        }
    }

    /** Le son (pour que l'hôte Android le taise en arrière-plan) ; null s'il n'y en a pas. */
    public gloom.AudioBackend audio() {
        return audio;
    }

    private static byte[] loadModule(String name) {
        try { return Assets.read(name); } catch (Exception e) { return null; }
    }

    // ------------------------------------------------------------------ le kit

    @Override
    public void pace(double steps) {
        stepsPerSecond = steps;
    }

    @Override
    public void glInit(Gl gl) {
        renderer.glInit(gl);
    }

    @Override
    public boolean scene() {
        return !inMenu && !inOptions && game != null && game.phase == Game.Phase.PLAYING && game.scene != null
                && scene != null;
    }

    @Override
    public void render(Gl gl, int width, int height, DisplaySettings.Render3D mode) {
        double t = Math.min(1, Math.max(0, (System.nanoTime() - lastStep) / 1e9 * stepsPerSecond));
        float aspect = settings != null && settings.aspect() == DisplaySettings.Aspect.TV
                ? 4f / 3f : VIEW_W / (float) VIEW_H;
        view.fog = (fxMask & FX_FOG) != 0;
        view.bloom = (fxMask & FX_BLOOM) != 0;
        view.bloomIntensity = bloomIntensity;
        view.bloomExposure = bloomExposure;
        view.bloomDownsample = bloomDownsample;
        renderer.render(gl, width, height, view, aspect, t);
    }

    /** L'écran 2D de Game ($0RGB, 320 × 240), centré dans l'image 16/9. */
    @Override
    public Frame frame() {
        int fb = Mem.l(Vars.cop);
        int left = (VIEW_W - FB_W) / 2;
        for (int y = 0; y < FB_H; y++) {
            int row = y * VIEW_W;
            for (int x = 0; x < FB_W; x++) {
                int c = Mem.uw(fb + (y * FB_W + x) * 2) & 0x0fff;
                storyRgb[row + left + x] = (((c >> 8) & 15) * 17 << 16) | (((c >> 4) & 15) * 17 << 8) | ((c & 15) * 17);
            }
        }
        return new Frame(storyRgb, VIEW_W, VIEW_H);
    }

    @Override
    public void close() {
        if (audio != null) audio.shutdown();
    }

    // ------------------------------------------------------------------ un pas

    @Override
    public void step(Pad pad) {
        lastStep = System.nanoTime();
        frame++;
        readControls(pad);
        update();
        boolean want = !verifying && mouse != null && touchScale == 0 && scene();
        if (want != grabbed) {
            grabbed = want;
            grab.accept(want);
        }
        if (audio != null) audio.updateMusic();         // pompe le streaming MED
    }

    private void readControls(Pad pad) {
        boolean padHeld = pad != null;
        kFwd = held(opt.kForward) || held(Options.KEY_UP) || padHeld && pad.held(Button.UP);
        kBack = held(opt.kBack) || held(Options.KEY_DOWN) || padHeld && pad.held(Button.DOWN);
        kLeft = held(opt.kLeft) || padHeld && pad.held(Button.LEFT);
        kRight = held(opt.kRight) || padHeld && pad.held(Button.RIGHT);
        kStrafeL = held(opt.kStrafeL) || padHeld && pad.held(Button.L);
        kStrafeR = held(opt.kStrafeR) || padHeld && pad.held(Button.R);
        kFire = held(opt.kFire) || held(Options.KEY_SPACE) || held(Options.KEY_ENTER) || held(KEY_KP_ENTER)
                || padHeld && pad.held(Button.FIRE);
        kEsc = held(KEY_ESCAPE) || padHeld && (pad.held(Button.START) || pad.held(Button.SELECT));
        if (mouse != null) {
            double[] d = mouse.takeMotion();
            if (touchScale != 0) {
                // le toucher : glisser sur l'image tourne la vue ; dans les écrans 2D, toucher valide
                mouseDX += (float) (d[0] * touchScale);
                if (!scene()) kFire |= mouse.held(Mouse.LEFT);
            } else {
                if (mouse.captured()) mouseDX += (float) d[0];
                kFire |= mouse.held(Mouse.LEFT);
            }
        }
    }

    private boolean held(int code) {
        return keys.contains(code);
    }

    private void update() {
        boolean fire = kFire;

        // ----- ÉCHAP contextuel -----
        boolean escNow = kEsc || escRequested;
        escRequested = false;
        if (escNow && !prevEsc) {
            if (awaitingKey) awaitingKey = false;                       // annule un remap en cours
            else if (inOptions) { opt.save(); inOptions = false; menu.init(FB_W, FB_H, true); }
            else if (inMenu) onQuit.run();                              // menu → quitter
            else { inMenu = true; menu.init(FB_W, FB_H, true); }        // en jeu → retour menu
        }
        prevEsc = escNow;

        // ----- MENU OPTIONS (écran 2D) -----
        if (inOptions) {
            updateOptions(fire);
            renderOptions();
            mouseDX = 0f;
            return;
        }

        // ----- MENU TITRE / ABOUT (écran 2D) -----
        if (inMenu) {
            if (aboutMode) {
                renderAbout();
                if (fire && !prevMenuFire) { aboutMode = false; menu.init(FB_W, FB_H, true); }
            } else {
                menu.update(kFwd, kBack, fire);
                switch (menu.selectedAction) {
                    case NEW_GAME -> startGame(0);
                    case CONTINUE -> startGame(menu.selectedCheckpoint);
                    case OPTIONS -> { inOptions = true; optRow = 0; pOptU = pOptD = pOptL = pOptR = pOptF = true;
                                      menu.selectedAction = gloom.host.Menu.Action.NONE; }
                    case ABOUT -> { aboutMode = true; menu.selectedAction = gloom.host.Menu.Action.NONE; }
                    case EXIT -> onQuit.run();
                    case NONE -> menu.render();
                }
            }
            prevMenuFire = fire;
            mouseDX = 0f;
            return;
        }

        boolean playing = game.phase == Game.Phase.PLAYING && game.scene != null;
        if (playing) {
            int joyy = kFwd ? -1 : (kBack ? 1 : 0);
            int joys = (kStrafeL || kStrafeR) ? -1 : 0;
            int joyx = joys != 0 ? (kStrafeL ? -1 : 1) : (kLeft ? -1 : (kRight ? 1 : 0));
            game.scene.setInput(joyx, joyy, fire ? -1 : 0, joys);
        }
        // écran de fin : feu → retour au menu titre
        if (game.phase == Game.Phase.OVER) {
            if (fire && !prevFireOver) { inMenu = true; menu.init(FB_W, FB_H, true); prevMenuFire = true; }
            prevFireOver = fire;
            if (inMenu) return;
        }

        // un pas de la simulation (50 par seconde, comme l'Amiga PAL) ; gelée au banc d'essai
        if (!bench) game.update(fire);

        // changement de niveau → (re)construit la géométrie 3D
        if (game.phase == Game.Phase.PLAYING && game.scene != null && game.scene != lastScene) {
            scene = lastScene = game.scene;
            loadLevelGeometry();
        }

        playing = game.phase == Game.Phase.PLAYING && game.scene != null;
        if (playing) {
            scene = game.scene;
            // DÉPLACEMENT JOUEUR plus rapide (seulement lui) : ré-imposé à chaque pas (le respawn
            // restaure la valeur d'objinfo). La simulation reste à vitesse fidèle.
            Mem.ww(scene.player + Defs.ob_movspeed, Math.round(playerBaseMovspeed * opt.playerSpeed));
            // MOUSELOOK : souris droite (DX > 0) → ob_rot augmente → vue tourne à droite.
            if (mouseDX != 0f) {
                Mem.wl(scene.player + Defs.ob_rot, Mem.l(scene.player + Defs.ob_rot)
                        + (int) (mouseDX * opt.mouseSens * 65536f));
                mouseDX = 0f;
            }
            Mem.wl(Vars.memat, Mem.l(Vars.memory));
            Objects.calcscene(scene.player);            // vars caméra (sélection de frame 8-dir)
            updateCamera();
            long wh = wallsHash();                      // ne reconstruit les murs que si la géométrie/anim change
            if (wh != lastWallsHash) { lastWallsHash = wh; rebuildWalls(); }
            updateMuzzle();
            updateEnemies();
            updateBulletLights();
            long gh = goreHash();
            if (gh != lastGoreHash) { lastGoreHash = gh; renderGore(); }
            renderBlood();
            updateOverlay();
            updateDamageFx();
            view.lights.clear();
            view.lights.addAll(levelLights);
            view.lights.add(torch);
            view.lights.add(muzzle);
            for (Renderer.Light l : bulletLights) view.lights.add(l);
        } else {
            game.render();                              // histoire / game over → framebuffer 2D
            mouseDX = 0f;
            cameraSet = false;
        }
    }

    /** Écran « about » (dessiné dans le framebuffer 2D). */
    private void renderAbout() {
        int fb = Mem.l(Vars.cop);
        for (int i = 0; i < FB_W * FB_H; i++) Mem.ww(fb + i * 2, 0);
        Font.drawCenteredBig(fb, FB_W, FB_H, FB_H / 2 - 46, "GLOOM", 0xf00);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 - 14, "BLACK MAGIC SOFTWARE 1995", 0x0f0);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 - 2, "PORTAGE JAVA - REBIRTH 3D", 0x0ff);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 + 12, "PORTED BY GUILLAUME MONET", 0xfd9);
        Font.drawCenteredBig(fb, FB_W, FB_H, FB_H - 24, "PRESS FIRE", 0xff0);
    }

    // ----------------------------------------------------------------- menu OPTIONS
    private static final int OPT_ROWS = 12;

    private void updateOptions(boolean fire) {
        boolean u = kFwd, d = kBack, l = kLeft, r = kRight;
        if (!awaitingKey) {
            if (u && !pOptU) optRow = (optRow + OPT_ROWS - 1) % OPT_ROWS;
            if (d && !pOptD) optRow = (optRow + 1) % OPT_ROWS;
            editRow(optRow, l && !pOptL, r && !pOptR, fire && !pOptF);
        }
        pOptU = u; pOptD = d; pOptL = l; pOptR = r; pOptF = fire;
    }

    /** Édite la ligne sélectionnée : ←/→ change la valeur, feu active (remap / back). */
    private void editRow(int row, boolean left, boolean right, boolean act) {
        switch (row) {
            case 0 -> { if (left) opt.fov = Math.max(70, opt.fov - 5); if (right) opt.fov = Math.min(130, opt.fov + 5); }
            case 1 -> { if (left) opt.mouseSens = Math.max(0.04f, round2(opt.mouseSens - 0.02f));
                        if (right) opt.mouseSens = Math.min(0.50f, round2(opt.mouseSens + 0.02f)); }
            case 2 -> { if (left) opt.playerSpeed = Math.max(1.0f, round1(opt.playerSpeed - 0.1f));
                        if (right) opt.playerSpeed = Math.min(2.5f, round1(opt.playerSpeed + 0.1f)); }
            case 3 -> { if (left) opt.particleScale = Math.max(0.5f, round2(opt.particleScale - 0.25f));
                        if (right) opt.particleScale = Math.min(4.0f, round2(opt.particleScale + 0.25f)); }
            case 4, 5, 6, 7, 8, 9, 10 -> { if (act) { awaitingKey = true; awaitRow = row; } }   // remap touche
            case 11 -> { if (act) { opt.save(); inOptions = false; menu.init(FB_W, FB_H, true); } }  // back
        }
    }

    private static float round1(float v) { return Math.round(v * 10) / 10f; }
    private static float round2(float v) { return Math.round(v * 100) / 100f; }

    private void renderOptions() {
        int fb = Mem.l(Vars.cop);
        for (int i = 0; i < FB_W * FB_H; i++) Mem.ww(fb + i * 2, 0);
        Font.drawCenteredBig(fb, FB_W, FB_H, 6, "OPTIONS", 0x96f);
        String[] rows = optionRows();
        int y = 34, lh = Font.CH + 5;
        for (int i = 0; i < rows.length; i++) {
            Font.draw(fb, FB_W, FB_H, 22, y, (i == optRow ? ">" : " ") + rows[i], i == optRow ? 0xfff : 0x9bd);
            y += lh;
        }
        Font.drawCentered(fb, FB_W, FB_H, FB_H - 22, "F10 3D  F11 FULL SCREEN  F12 DISPLAY", 0x0ff);
        Font.drawCentered(fb, FB_W, FB_H, FB_H - 11, "ESC = BACK", 0x0ff);
    }

    private String[] optionRows() {
        return new String[]{
                "FOV           " + (int) opt.fov,
                "MOUSE SENS    " + String.format(java.util.Locale.US, "%.2f", opt.mouseSens),
                "PLAYER SPEED  " + String.format(java.util.Locale.US, "%.1f", opt.playerSpeed),
                "PARTICLES     X" + String.format(java.util.Locale.US, "%.2f", opt.particleScale),
                keyRow("FORWARD", opt.kForward, 4),
                keyRow("BACKWARD", opt.kBack, 5),
                keyRow("TURN LEFT", opt.kLeft, 6),
                keyRow("TURN RIGHT", opt.kRight, 7),
                keyRow("STRAFE LEFT", opt.kStrafeL, 8),
                keyRow("STRAFE RIGHT", opt.kStrafeR, 9),
                keyRow("FIRE", opt.kFire, 10),
                "[ BACK ]"
        };
    }

    private String keyRow(String label, int code, int row) {
        String val = (awaitingKey && awaitRow == row) ? "PRESS A KEY..." : Options.keyName(code);
        return (label + "              ").substring(0, 14) + val;
    }

    private void assignKey(int row, int code) {
        switch (row) {
            case 4 -> opt.kForward = code;  case 5 -> opt.kBack = code;
            case 6 -> opt.kLeft = code;     case 7 -> opt.kRight = code;
            case 8 -> opt.kStrafeL = code;  case 9 -> opt.kStrafeR = code;
            case 10 -> opt.kFire = code;
        }
    }

    // ----------------------------------------------------------------- surimpression

    /** true si la surimpression Deluxe remplace le HUD texte (panneau trouvé sur les disquettes). */
    private boolean deluxeHud() {
        return gloom.host.Panel.available();
    }

    /**
     * L'arme (projetée avec la focale Deluxe de 160, celle d'un écran 320 × 240), le panneau
     * 320 × 16 centré en bas, ou à défaut le HUD texte ; le message du jeu ; l'éclaboussure de
     * sang sur la vue (une image, comme dans l'original où la vue est redessinée à chaque tour).
     */
    private void updateOverlay() {
        int p = scene.player;
        if (deluxeFb == 0) deluxeFb = Mem.alloc(OV_W * OV_H * 2);
        int n = OV_W * OV_H;
        for (int i = 0; i < n; i++) Mem.ww(deluxeFb + i * 2, gloom.host.Anim.TRANSPARENT);
        if (gloom.host.Gun.available()) gloom.host.Gun.draw(deluxeFb, OV_W, OV_W, OV_H, 160.0, p);
        if (deluxeHud()) {
            gloom.host.Panel.draw(deluxeFb, OV_W, (OV_W - 320) / 2, OV_H, p);
        } else {
            textHud(p);
            String mess = gloom.Mess.current(p);
            if (!mess.isEmpty()) Font.drawCentered(deluxeFb, OV_W, OV_H, OV_H / 4 - Font.CH, mess, 0xfff);
        }
        for (int i = 0; i < n; i++) {
            int c = Mem.uw(deluxeFb + i * 2);
            if (c == gloom.host.Anim.TRANSPARENT) overlay[i] = 0;
            else if (c == gloom.host.Anim.SHADOW) overlay[i] = 0x80000000;
            else overlay[i] = 0xff000000 | (((c >> 8) & 15) * 17 << 16) | (((c >> 4) & 15) * 17 << 8) | ((c & 15) * 17);
        }
        splat();
        view.overlay = overlay;
        view.overlayW = OV_W;
        view.overlayH = OV_H;
        view.overlayRev++;
    }

    /** Sans panneau Deluxe : une barre de vie et une ligne de texte en haut à gauche. */
    private void textHud(int p) {
        int hp = Math.max(0, Mem.w(p + Defs.ob_hitpoints));
        int lives = Mem.w(p + Defs.ob_lives);
        int weapon = Mem.w(p + Defs.ob_weapon) + 1;
        int colour = hp <= 5 ? 0xf00 : hp <= 12 ? 0xf80 : 0x0f0;
        int bar = Math.min(25, hp) * 4;
        for (int y = 6; y < 12; y++)
            for (int x = 7; x < 7 + bar; x++) Mem.ww(deluxeFb + (y * OV_W + x) * 2, colour);
        Font.draw(deluxeFb, OV_W, OV_H, 7, 15, "HP " + hp + "  LIVES " + lives + "  WEAPON " + weapon, 0xc8f);
    }

    /**
     * L'éclaboussure : un des 4 glyphes de la fonte, tiré par {@link Splat} sur le second flux RNG,
     * à sa position dans la vue LOGIQUE (320 × 240), étalée sur toute la largeur et grossie deux fois.
     */
    private void splat() {
        if (!Splat.take(FB_W, FB_H)) return;
        byte[] rgba = Font.glyphRGBA(Splat.idx, 0xf00);
        float k = OV_W / (float) FB_W;
        int x0 = Math.round(Splat.x * k), y0 = Math.round(Splat.y * k);
        int gw = Math.round(Font.CW * 2 * k), gh = Math.round(Font.CH * 2 * k);
        for (int y = 0; y < gh; y++)
            for (int x = 0; x < gw; x++) {
                int ox = x0 + x, oy = y0 + y;
                if (ox < 0 || oy < 0 || ox >= OV_W || oy >= OV_H) continue;
                int src = ((y * Font.CH / gh) * Font.CW + x * Font.CW / gw) * 4;
                if ((rgba[src + 3] & 0xff) < 128) continue;
                overlay[oy * OV_W + ox] = 0xff000000 | (rgba[src] & 0xff) << 16 | (rgba[src + 1] & 0xff) << 8
                        | (rgba[src + 2] & 0xff);
            }
    }

    /**
     * Feedback de dégâts (équivalent de redpal, gloom.s:4618) : la simu pose ob_paltimer=2 quand le
     * joueur encaisse un coup → flash rouge ; à la mort (PV ≤ 0) le rouge reste soutenu.
     */
    private void updateDamageFx() {
        int p = scene.player;
        if (Mem.w(p + Defs.ob_paltimer) > 0) redFlash = 0.45f;
        redFlash *= 0.86f;
        view.red = (Mem.w(p + Defs.ob_hitpoints) <= 0) ? 0.55f : (redFlash < 0.02f ? 0f : redFlash);
    }

    // ----------------------------------------------------------------- caméra, lumières

    private void updateCamera() {
        int p = scene.player;
        // X MIROIR (-) : le repère gloom est gaucher ; sans ce miroir le sens de rotation gauche/droite
        // est inversé à l'écran. On miroir X partout (géométrie, lumières, sprites) → cohérent.
        float px = -(Mem.l(p + Defs.ob_x) >> 16) * S;
        float pz = (Mem.l(p + Defs.ob_z) >> 16) * S;
        float theta = (float) (((Mem.l(p + Defs.ob_rot) >> 16) & 0xff) * Math.PI * 2 / 256);
        System.arraycopy(view.now, 0, view.before, 0, 3);
        view.now[0] = px;
        view.now[1] = pz;
        view.now[2] = theta;
        float dx = view.now[0] - view.before[0], dz = view.now[1] - view.before[1];
        if (!cameraSet || dx * dx + dz * dz > 4f) {     // premier pas, ou téléportation : pas de glissé
            System.arraycopy(view.now, 0, view.before, 0, 3);
            cameraSet = true;
        }
        view.fovY = opt.fov;
        torch.set(px, view.eyeY, pz, 1.6f, 1.6f, 1.6f, 1100f * S);   // la torche suit le joueur
    }

    /** Flash de bouche : relance l'intensité au front montant du tir, puis décroissance rapide. */
    private void updateMuzzle() {
        if (kFire && !prevFire) flash = 1f;
        prevFire = kFire;
        flash *= 0.55f;
        float th = view.now[2];
        float k = flash * 2.4f;
        muzzle.set(view.now[0] - (float) Math.sin(th) * 40f * S, view.eyeY, view.now[1] + (float) Math.cos(th) * 40f * S,
                k, 0.85f * k, 0.55f * k, 900f * S);
    }

    /**
     * Balles → lumières dynamiques. Les projectiles sont reconnus par leur ob_shape (= Tables.bulletN) ;
     * chaque balle proche prend une lumière du pool, le surplus est éteint.
     */
    private void updateBulletLights() {
        int used = 0;
        int o = Mem.l(Vars.objects);
        while (Mem.l(o) != 0 && used < bulletLights.length) {
            if (o != scene.player) {
                float[] col = bulletColor(Mem.l(o + Defs.ob_shape));
                if (col != null) {
                    float bx = -(short) Mem.w(o + Defs.ob_x) * S;   // X miroir, comme la géométrie
                    float bz = (short) Mem.w(o + Defs.ob_z) * S;
                    float by = Math.max(0.15f, -(short) Mem.w(o + Defs.ob_y) * S);
                    bulletLights[used].set(bx, by, bz, col[0] * 2.2f, col[1] * 2.2f, col[2] * 2.2f, 460f * S);
                    used++;
                }
            }
            o = Mem.l(o);
        }
        for (int i = used; i < bulletLights.length; i++) bulletLights[i].set(0, 0, 0, 0, 0, 0, 1);
    }

    /** Couleur d'émission selon le sprite de balle (null si l'objet n'est pas un projectile). */
    private float[] bulletColor(int shape) {
        if (shape == Tables.bullet1) return new float[]{1f, 0.6f, 0.2f};    // joueur : orangé
        if (shape == Tables.bullet2) return new float[]{0.4f, 1f, 0.45f};   // ghoul : vert
        if (shape == Tables.bullet3) return new float[]{0.45f, 0.6f, 1f};   // phantom : bleu
        if (shape == Tables.bullet4) return new float[]{1f, 0.35f, 0.2f};   // terra : rouge
        if (shape == Tables.bullet5) return new float[]{1f, 0.5f, 0.1f};    // dragon : feu
        return null;
    }

    // ----------------------------------------------------------------- objets (billboards)

    private void updateEnemies() {
        view.sprites.clear();
        int used = 0;
        int o = Mem.l(Vars.objects);
        while (Mem.l(o) != 0) {
            if (o != scene.player) {
                while (used >= spritePool.size()) spritePool.add(new Renderer.Sprite());
                Renderer.Sprite sp = spritePool.get(used);
                if (placeBillboard(sp, o)) { view.sprites.add(sp); used++; }
            }
            o = Mem.l(o);
        }
    }

    private boolean placeBillboard(Renderer.Sprite sp, int obj) {
        int shape = Mem.l(obj + Defs.ob_shape);
        if (shape == 0) return false;
        int fb = shape + currentFrame(obj, shape);
        int yh = (short) Mem.w(fb + 2);
        int w = Mem.uw(fb + 4), h = Mem.uw(fb + 6);
        if (w <= 0 || h <= 0 || w > 256 || h > 256) return false;
        // échelle : drawshape_1 = $200 FIXE ; drawshape_1sc (gibs) ET drawshape_8 = ob_scale
        int render = Mem.l(obj + Defs.ob_render);
        int scale = (render == Objects.R_DRAWSHAPE_1) ? 0x200 : Mem.uw(obj + Defs.ob_scale);
        if (scale <= 0) scale = 0x200;
        // étincelles d'impact et gibs : quelques pixels à l'origine, illisibles en 3D → grossis (option)
        int logic = Mem.l(obj + Defs.ob_logic);
        if (logic == Objects.L_SPARKS || logic == Objects.L_CHUNK)
            scale = Math.max(1, Math.round(scale * opt.particleScale));
        // ob_invisible → shaperender : 0 = normal, < 0 = translucide, > 0 = « invisible »
        int inv = (short) Mem.w(obj + Defs.ob_invisible);
        sp.mode = inv == 0 ? Renderer.NORM : (inv < 0 ? Renderer.TRANS : Renderer.INVS);
        sp.tex = spriteCache.computeIfAbsent(fb, k -> spriteTexture(fb));
        sp.w = w * scale / 256f * S;
        sp.h = h * scale / 256f * S;
        float ox = (short) Mem.w(obj + Defs.ob_x), oy = (short) Mem.w(obj + Defs.ob_y), oz = (short) Mem.w(obj + Defs.ob_z);
        // ancre : le pixel (xh,yh) du sprite est posé sur (ox,oy) ; un sprite qui traverserait le sol
        // (plan réel en 3D) est remonté pour reposer dessus
        float centerY = -(oy + (h * 0.5f - yh) * scale / 256f) * S;
        if (centerY - sp.h / 2f < 0f) centerY = sp.h / 2f;
        sp.x = -ox * S;
        sp.y = centerY;
        sp.z = oz * S;
        // VISION THERMIQUE : le 2D ne l'applique qu'au rendu NORMAL (drawobjnorm)
        sp.thermo = (short) Mem.w(Vars.thermo) != 0 && sp.mode == Renderer.NORM;
        return true;
    }

    /** Réplique la sélection de frame (drawshape_8 : 8 directions + anim ; sinon 1 frame). */
    private int currentFrame(int obj, int shape) {
        int idx;
        if (Mem.l(obj + Defs.ob_render) == Objects.R_DRAWSHAPE_8) {
            int ang = Objects.calcangle2(obj);
            int dir = (((ang + 16) - (Mem.uw(obj + Defs.ob_rot) & 0xffff)) & 0xffff) >>> 5 & 7;
            idx = dir | ((Mem.uw(obj + Defs.ob_frame) << 3) & 0xffff);
        } else {
            idx = Mem.w(obj + Defs.ob_frame);
        }
        return Mem.l(shape + 12 + idx * 4);
    }

    /**
     * Décals de gore au sol (liste Vars.gore) : un gib retombé est retiré des objets et déposé ici ;
     * un quad HORIZONTAL juste au-dessus du sol.
     */
    private void renderGore() {
        for (Renderer.Batch b : view.gore) renderer.dispose(b);
        view.gore.clear();
        int g = Vars.gore;
        while (true) {
            g = Mem.l(g);
            if (Mem.l(g) == 0) break;
            int shape = Mem.l(g + Defs.go_shape);
            if (shape == 0) continue;
            int w = Mem.uw(shape + 4), h = Mem.uw(shape + 6);
            if (w <= 0 || h <= 0 || w > 256 || h > 256) continue;
            float cx = -(short) Mem.w(g + Defs.go_x) * S, cz = (short) Mem.w(g + Defs.go_z) * S;
            float hx = w * S, hz = h * S;               // échelle 0x200 : w × 2 de large, centré
            float y = 0.02f;
            float[] v = {
                    cx - hx, y, cz - hz, 0, 1, 0, 0, 0,
                    cx + hx, y, cz - hz, 0, 1, 0, 1, 0,
                    cx + hx, y, cz + hz, 0, 1, 0, 1, 1,
                    cx - hx, y, cz - hz, 0, 1, 0, 0, 0,
                    cx + hx, y, cz + hz, 0, 1, 0, 1, 1,
                    cx - hx, y, cz + hz, 0, 1, 0, 0, 1};
            Renderer.Tex tex = spriteCache.computeIfAbsent(shape, k -> spriteTexture(shape));
            view.gore.add(new Renderer.Batch(tex, v, true, false, false));
        }
    }

    /**
     * Gouttes de sang projetées (liste {@code Vars.blood}). {@code bl_color} est le masque RVB 12 bits
     * du monstre touché, appliqué par le 2D sur un gris (max $ccc) → facteur 0.8. Une goutte à
     * {@code bl_color == 0} a déjà éclaboussé l'écran. {@code bl_y} est négatif en vol, positif quand
     * l'âme est aspirée → valeur absolue.
     */
    private void renderBlood() {
        if (view.blood.length < Vars.maxblood * 6) view.blood = new float[Vars.maxblood * 6];
        float[] d = view.blood;
        int n = 0, b = Vars.blood;
        while (n < Vars.maxblood) {
            b = Mem.l(b);
            if (Mem.l(b) == 0) break;
            int mask = Mem.w(b + Defs.bl_color) & 0x0fff;
            if (mask == 0) continue;
            d[n * 6] = -(short) Mem.w(b + Defs.bl_x) * S;
            d[n * 6 + 1] = Math.abs((short) Mem.w(b + Defs.bl_y)) * S;
            d[n * 6 + 2] = (short) Mem.w(b + Defs.bl_z) * S;
            d[n * 6 + 3] = ((mask >> 8) & 15) / 15f * 0.8f;
            d[n * 6 + 4] = ((mask >> 4) & 15) / 15f * 0.8f;
            d[n * 6 + 5] = (mask & 15) / 15f * 0.8f;
            n++;
        }
        view.bloodCount = n;
        view.bloodHalf = BLOOD_UNITS * opt.particleScale * 0.5f * S;
    }

    /** Sprite Gloom (colonnes : pixel(col,row)=base+col*h+row) → texture RGBA (index 0 = transparent). */
    private Renderer.Tex spriteTexture(int fb) {
        int w = Mem.uw(fb + 4), h = Mem.uw(fb + 6), base = fb + 8;
        int rgbs = Mem.l(Vars.map_rgbs);
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4);
        for (int row = 0; row < h; row++) {
            for (int col = 0; col < w; col++) {
                int pi = Mem.ub(base + col * h + row);
                int p = ((h - 1 - row) * w + col) * 4;             // ligne 0 = bas du sprite (t = 0)
                if (pi == 0) continue;                              // transparent
                int rgb = colorOf(rgbs, pi);
                buf.put(p, (byte) (rgb >> 16)).put(p + 1, (byte) (rgb >> 8))
                   .put(p + 2, (byte) rgb).put(p + 3, (byte) 0xff);
            }
        }
        return new Renderer.Tex(w, h, buf, false, false);
    }

    // ----------------------------------------------------------------- niveau (murs/sol/plafond)

    /**
     * (Re)construit toute la géométrie du niveau COURANT, à chaque changement de niveau. Purge
     * d'abord le niveau précédent : palette et textures diffèrent par niveau.
     */
    private void loadLevelGeometry() {
        hdEpisode = episodeOf(game.currentMap);
        playerBaseMovspeed = Mem.w(scene.player + Defs.ob_movspeed);
        doorZones.clear();
        for (Renderer.Batch b : view.walls) renderer.dispose(b);
        for (Renderer.Batch b : view.planes) renderer.dispose(b);
        for (Renderer.Batch b : view.gore) renderer.dispose(b);
        view.walls.clear();
        view.planes.clear();
        view.gore.clear();
        view.sprites.clear();
        for (Renderer.Tex t : wallTexCache.values()) renderer.dispose(t);
        for (Renderer.Tex t : spriteCache.values()) renderer.dispose(t);
        for (Renderer.Tex t : otherTex) renderer.dispose(t);
        wallTexCache.clear(); spriteCache.clear(); otherTex.clear();
        seeThroughTex.clear(); texLight.clear(); wallTexBase.clear(); slotOfBase.clear();
        levelLights.clear();
        cameraSet = false;

        captureAnimFrames();
        Map<Integer, List<float[]>> byTex = collectWalls();
        float minX = 1e9f, maxX = -1e9f, minZ = 1e9f, maxZ = -1e9f;
        for (var list : byTex.values())
            for (float[] w : list) {
                minX = Math.min(minX, Math.min(w[0], w[2])); maxX = Math.max(maxX, Math.max(w[0], w[2]));
                minZ = Math.min(minZ, Math.min(w[1], w[3])); maxZ = Math.max(maxZ, Math.max(w[1], w[3]));
            }
        for (Integer t : byTex.keySet()) wallTexture(t);            // précharge (remplit seeThroughTex/texLight)
        rebuildWalls();
        lastWallsHash = wallsHash();
        renderGore();
        lastGoreHash = goreHash();

        if (Mem.l(Vars.floor) != 0) view.planes.add(plane(minX, maxX, minZ, maxZ, 0, tileTexture(Mem.l(Vars.floor), "floor")));
        if (Mem.l(Vars.roof) != 0) view.planes.add(plane(minX, maxX, minZ, maxZ, WALL_H, tileTexture(Mem.l(Vars.roof), "roof")));

        // lumières sur les murs à texture ÉMISSIVE (panneaux/écrans lumineux), une par zone de la
        // grille, plafonnées
        Set<Long> usedCells = new HashSet<>();
        int cap = maxLevelLights < 0 ? 14 : maxLevelLights;
        for (var e : byTex.entrySet()) {
            float[] col = texLight.get(e.getKey());
            if (col == null) continue;
            for (float[] w : e.getValue()) {
                if (levelLights.size() >= cap) break;
                float cx = (w[0] + w[2]) / 2, cz = (w[1] + w[3]) / 2;
                long cell = ((long) Math.round(cx / 384) << 20) ^ Math.round(cz / 384);
                if (!usedCells.add(cell)) continue;
                levelLights.add(new Renderer.Light().set(-cx * S, WALL_H * 0.45f, cz * S,
                        col[0] * 2.2f, col[1] * 2.2f, col[2] * 2.2f, 520f * S));
            }
        }
    }

    /** Énumère les zones (segments de mur) via la grille et lit leurs coordonnées COURANTES, groupées
     *  par texture. Comme dodoors/dorots modifient zo_lx..zo_rz, les relire anime la géométrie. */
    private Map<Integer, List<float[]>> collectWalls() {
        int grid = Mem.l(Vars.map_grid), ppnt = Mem.l(Vars.map_ppnt), poly = Mem.l(Vars.map_poly);
        Set<Integer> zones = new HashSet<>();
        for (int cell = 0; cell < 32 * 32; cell++) {
            int a0 = grid + cell * 8;
            int num = Mem.w(a0);
            if (num < 0) continue;
            int pp = ppnt + Mem.uw(a0 + 2) * 2;
            for (int i = 0; i <= num; i++) { zones.add(Mem.uw(pp)); pp += 2; }
        }
        // ACCUMULE les zones-portes : une porte ouverte peut quitter Vars.doors une fois ouverte ; en
        // la mémorisant pour tout le niveau, son mur reste décalé (sinon le z-fighting revient).
        for (int d = Mem.l(Vars.doors); Mem.l(d) != 0; d = Mem.l(d)) doorZones.add(Mem.l(d + Defs.do_poly));

        Map<Integer, List<float[]>> byTex = new HashMap<>();
        for (int z : zones) {
            int zb = poly + z * Defs.zo_size;
            float lx = (short) Mem.w(zb + Defs.zo_lx), lz = (short) Mem.w(zb + Defs.zo_lz);
            float rx = (short) Mem.w(zb + Defs.zo_rx), rz = (short) Mem.w(zb + Defs.zo_rz);
            float door = doorZones.contains(zb) ? 1f : 0f;
            byTex.computeIfAbsent(Mem.ub(zb + Defs.zo_t), k -> new ArrayList<>()).add(new float[]{lx, lz, rx, rz, door});
        }
        return byTex;
    }

    /** Empreinte LÉGÈRE de la géométrie des murs : coords des zones, n° de texture, frame d'anim. */
    private long wallsHash() {
        int grid = Mem.l(Vars.map_grid), ppnt = Mem.l(Vars.map_ppnt), poly = Mem.l(Vars.map_poly), tex = Vars.textures;
        long h = 1469598103934665603L;
        for (int cell = 0; cell < 32 * 32; cell++) {
            int a0 = grid + cell * 8;
            int num = Mem.w(a0);
            if (num < 0) continue;
            int pp = ppnt + Mem.uw(a0 + 2) * 2;
            for (int i = 0; i <= num; i++) {
                int zb = poly + Mem.uw(pp) * Defs.zo_size; pp += 2;
                h = (h ^ Mem.uw(zb + Defs.zo_lx)) * 1099511628211L;
                h = (h ^ Mem.uw(zb + Defs.zo_lz)) * 1099511628211L;
                h = (h ^ Mem.uw(zb + Defs.zo_rx)) * 1099511628211L;
                h = (h ^ Mem.uw(zb + Defs.zo_rz)) * 1099511628211L;
                int t = Mem.ub(zb + Defs.zo_t);
                h = (h ^ t) * 1099511628211L;
                h = (h ^ Mem.l(tex + t * 4)) * 1099511628211L;
            }
        }
        return h;
    }

    private long goreHash() {
        long h = 1469598103934665603L;
        int g = Vars.gore;
        while (true) {
            g = Mem.l(g);
            if (Mem.l(g) == 0) break;
            h = (h ^ Mem.w(g + Defs.go_x)) * 1099511628211L;
            h = (h ^ Mem.w(g + Defs.go_z)) * 1099511628211L;
            h = (h ^ Mem.l(g + Defs.go_shape)) * 1099511628211L;
        }
        return h;
    }

    /** Reconstruit les murs depuis l'état COURANT des zones (sur changement seulement). */
    private void rebuildWalls() {
        for (Renderer.Batch b : view.walls) renderer.dispose(b);
        view.walls.clear();
        Map<Integer, List<float[]>> byTex = collectWalls();
        refreshAnimatedTextures(byTex.keySet());
        for (var e : byTex.entrySet()) {
            int tex = e.getKey();
            List<float[]> stat = new ArrayList<>(), door = new ArrayList<>();
            for (float[] w : e.getValue()) (w[4] != 0f ? door : stat).add(w);
            Renderer.Tex t = wallTexture(tex);
            boolean cut = seeThroughTex.contains(tex);
            if (!stat.isEmpty()) view.walls.add(new Renderer.Batch(t, wallMesh(stat), cut, false, true));
            if (!door.isEmpty()) view.walls.add(new Renderer.Batch(t, wallMesh(door), cut, true, true));
        }
    }

    /**
     * Textures animées : doanims (gloom.s:1942) fait tourner les POINTEURS de la table `textures` ;
     * un pointeur changé → la texture est reconstruite avec les nouveaux pixels.
     */
    private void refreshAnimatedTextures(Set<Integer> usedTex) {
        for (Integer n : usedTex) {
            Integer built = wallTexBase.get(n);
            if (built != null && built != Mem.l(Vars.textures + n * 4)) {
                renderer.dispose(wallTexCache.remove(n));
                wallTexBase.remove(n);
            }
        }
    }

    private static float[] wallMesh(List<float[]> walls) {
        float[] v = new float[walls.size() * 6 * 8];
        int o = 0;
        for (float[] w : walls) {
            float lx = -w[0] * S, lz = w[1] * S, rx = -w[2] * S, rz = w[3] * S;   // X miroir
            float dx = rx - lx, dz = rz - lz, len = (float) Math.sqrt(dx * dx + dz * dz) + 1e-6f;
            float nx = -dz / len, nz = dx / len, tile = len / WALL_H;
            float[][] c = {{lx, 0, lz, 0, 0}, {rx, 0, rz, tile, 0}, {rx, WALL_H, rz, tile, 1},
                    {lx, 0, lz, 0, 0}, {rx, WALL_H, rz, tile, 1}, {lx, WALL_H, lz, 0, 1}};
            for (float[] p : c) {
                v[o++] = p[0]; v[o++] = p[1]; v[o++] = p[2];
                v[o++] = nx; v[o++] = 0; v[o++] = nz;
                v[o++] = p[3]; v[o++] = p[4];
            }
        }
        return v;
    }

    private static Renderer.Batch plane(float minX, float maxX, float minZ, float maxZ, float gy, Renderer.Tex tex) {
        float x0 = -minX * S, x1 = -maxX * S, z0 = minZ * S, z1 = maxZ * S;   // X miroir
        float u0 = minX / 128f, u1 = maxX / 128f, v0 = minZ / 128f, v1 = maxZ / 128f;
        float[] v = {
                x0, gy, z0, 0, 1, 0, u0, v0,
                x1, gy, z0, 0, 1, 0, u1, v0,
                x1, gy, z1, 0, 1, 0, u1, v1,
                x0, gy, z0, 0, 1, 0, u0, v0,
                x1, gy, z1, 0, 1, 0, u1, v1,
                x0, gy, z1, 0, 1, 0, u0, v1};
        return new Renderer.Batch(tex, v, false, false, true);
    }

    // ----------------------------------------------------------------- textures

    private static int colorOf(int rgbs, int idx) {
        int c = Mem.uw(rgbs + idx * 2) & 0x0fff;
        return (((c >> 8) & 15) * 17 << 16) | (((c >> 4) & 15) * 17 << 8) | ((c & 15) * 17);
    }

    private Renderer.Tex wallTexture(int n) {
        return wallTexCache.computeIfAbsent(n, k -> {
            int base = Mem.l(Vars.textures + k * 4), rgbs = Mem.l(Vars.map_rgbs);
            ByteBuffer buf = ByteBuffer.allocateDirect(64 * 64 * 4);
            long br = 0, bg = 0, bb = 0; int bright = 0;   // stats des pixels lumineux (→ émissivité)
            boolean holed = false;                          // au moins une colonne ajourée → see-through
            for (int col = 0; col < 64; col++) {
                // octet d'en-tête de colonne (cf. Render.fillColumn) : != 0 → colonne ajourée, ses
                // texels d'index 0 sont des TROUS
                int hdr = base == 0 ? 0 : Mem.ub(base + col * 65);
                boolean colHoled = hdr != 0;
                if (colHoled) holed = true;
                int cb = base + col * 65 + 1;
                for (int row = 0; row < 64; row++) {
                    int ti = base == 0 ? 1 : Mem.ub(cb + row);
                    int p = ((63 - row) * 64 + col) * 4;
                    if (colHoled && ti == 0) continue;     // trou → transparent
                    int rgb = base == 0 ? 0x808080 : colorOf(rgbs, ti);
                    int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
                    if (0.30f * r + 0.59f * g + 0.11f * b > 165) { br += r; bg += g; bb += b; bright++; }
                    buf.put(p, (byte) r).put(p + 1, (byte) g).put(p + 2, (byte) b).put(p + 3, (byte) 0xff);
                }
            }
            if (holed) seeThroughTex.add(k);
            if (bright > 64 * 64 * 0.045f)                 // > 4,5 % de pixels brillants → texture émissive
                texLight.put(k, new float[]{br / (bright * 255f), bg / (bright * 255f), bb / (bright * 255f)});
            wallTexBase.put(k, base);
            // HD indexé par la FRAME courante (slot d'anim) ; pas de HD pour les murs ajourés (un PNG
            // opaque perdrait les trous)
            Renderer.Tex hd = holed ? null : loadHdEpisodic("wall_" + hdNumberFor(k) + ".png");
            return hd != null ? hd : new Renderer.Tex(64, 64, buf, false, true);
        });
    }

    /** Identité des frames d'animation : pointeur INITIAL de chaque slot → son numéro (HD). */
    private void captureAnimFrames() {
        int a0 = Mem.l(Vars.map_anim);
        if (a0 == 0) return;
        while (true) {
            int frames = Mem.uw(a0); a0 += 2;
            if (frames == 0) break;
            int first = Mem.uw(a0); a0 += 6;            // [premier(2)][delai(2)][compteur(2)]
            for (int k = 0; k < frames; k++) {
                int slot = first + k;
                slotOfBase.put(Mem.l(Vars.textures + slot * 4), slot);
            }
        }
    }

    private int hdNumberFor(int n) {
        Integer slot = slotOfBase.get(Mem.l(Vars.textures + n * 4));
        return slot != null ? slot : n;
    }

    private static String episodeOf(String map) {
        int u = map.indexOf('_');
        return u > 0 ? map.substring(0, u) : map;
    }

    /** HD par ÉPISODE : hd/&lt;épisode&gt;/&lt;file&gt; puis hd/&lt;file&gt; ; null sinon. */
    private Renderer.Tex loadHdEpisodic(String file) {
        Renderer.Tex t = loadHd("hd/" + hdEpisode + "/" + file);
        return t != null ? t : loadHd("hd/" + file);
    }

    /**
     * Texture HD optionnelle (PNG) : dans le dossier courant, sinon dans la racine HD hors dépôt ;
     * null si absente. Lissée, avec mipmaps ; envoyée bas en premier (t = 0 en bas), comme le
     * {@code loadTexture} de jME qui la retournait.
     */
    private Renderer.Tex loadHd(String path) {
        File f = new File(path);
        if (!f.isFile() && hdAltRoot != null) f = new File(hdAltRoot, path);
        if (!f.isFile()) return null;
        HostGlue.Picture pic = glue.readPng(f);
        if (pic == null) return null;
        int w = pic.width(), h = pic.height();
        ByteBuffer buf = ByteBuffer.allocateDirect(w * h * 4);
        for (int y = h - 1; y >= 0; y--)
            for (int x = 0; x < w; x++) {
                int c = pic.argb()[y * w + x];
                buf.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
            }
        buf.flip();
        return new Renderer.Tex(w, h, buf, true, true);
    }

    private Renderer.Tex tileTexture(int base, String hdName) {
        Renderer.Tex hd = loadHdEpisodic(hdName + ".png");
        if (hd != null) { otherTex.add(hd); return hd; }
        int rgbs = Mem.l(Vars.map_rgbs);
        ByteBuffer buf = ByteBuffer.allocateDirect(128 * 128 * 4);
        for (int x = 0; x < 128; x++)
            for (int z = 0; z < 128; z++) {
                int rgb = colorOf(rgbs, Mem.ub(base + x * 128 + z));
                int p = (x * 128 + z) * 4;
                buf.put(p, (byte) (rgb >> 16)).put(p + 1, (byte) (rgb >> 8)).put(p + 2, (byte) rgb).put(p + 3, (byte) 0xff);
            }
        Renderer.Tex t = new Renderer.Tex(128, 128, buf, false, true);
        otherTex.add(t);
        return t;
    }

    // ----------------------------------------------------------------- vérification

    /** Spawne un ennemi (marine) devant le joueur — pour voir les billboards sur la capture. */
    private void spawnDemoEnemy() {
        int p = scene.player;
        int px = Mem.l(p + Defs.ob_x) >> 16, pz = Mem.l(p + Defs.ob_z) >> 16;
        double theta = ((Mem.l(p + Defs.ob_rot) >> 16) & 0xff) * Math.PI * 2 / 256;
        int mx = px + (int) (Math.sin(theta) * 380), mz = pz + (int) (Math.cos(theta) * 380);
        Objects.loadanobj(10);
        Mem.wl(ObjInfo.dummy, 0);
        int ev = Mem.alloc(12);
        Mem.ww(ev, 10);
        Mem.ww(ev + 2, mx); Mem.ww(ev + 4, 0); Mem.ww(ev + 6, mz); Mem.ww(ev + 8, 0);
        Objects.exec_addobj(ev);
        for (int t = 0; t < 4; t++) scene.tick();       // quelques pas : le marine se tourne vers nous
    }
}
