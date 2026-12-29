package gloom.rebirth;

import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.DisplaySettings;
import fr.eloane.kit.display.Frame;
import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.GlGame;
import fr.eloane.kit.display.Mouse;
import fr.eloane.kit.display.Pad;

import gloom.Assets;
import gloom.engine.Blood;
import gloom.engine.Draw;
import gloom.engine.Fixed;
import gloom.engine.Gore;
import gloom.engine.Logic;
import gloom.engine.Messages;
import gloom.engine.Obj;
import gloom.engine.Sound;
import gloom.engine.TexRef;
import gloom.engine.World;
import gloom.engine.Zone;
import gloom.host.Anim;
import gloom.host.Font;
import gloom.host.Game;
import gloom.host.LevelScene;
import gloom.host.Screen;
import gloom.host.Splat;
import gloom.res.AnimSet;
import gloom.res.Tables;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * « Gloom Rebirth » — la vue 3D (remaster) du portage Java de Gloom, sur le mode 3D du kit.
 *
 * La SIMULATION portée ({@link LevelScene}, séquencée par {@link Game}) reste l'état autoritaire : on
 * lui envoie les contrôles, on la fait avancer d'un pas (50 par seconde, le VBL PAL), et on lit en
 * retour le joueur (→ caméra), les polygones (→ murs, portes, sol, plafond, voir {@link LevelView}),
 * et les objets (→ billboards, lumières des balles, ombres des monstres). {@link Renderer} dessine le
 * tout en OpenGL à chaque image ; les écrans en 2D (menu, histoire, options, fin) passent par
 * {@link #frame()}.
 *
 * L'image a le format 16/9 ; les écrans 2D de 320 × 240 y sont centrés. Taille de la fenêtre,
 * plein écran, résolution de la 3D et rendu sont ceux du kit (F10, F11, F12).
 */
public final class Rebirth implements GlGame {

    /** L'image du jeu : 16/9, à la hauteur des écrans 2D. */
    public static final int VIEW_W = 426, VIEW_H = 240;

    private static final float S = LevelView.S;
    private static final float WALL_H = LevelView.WALL_H;
    private static final int FB_W = 320, FB_H = 240;  // taille du framebuffer 2D de Game
    // surimpression Gloom Deluxe (panneau HUD + arme) : toute l'image, fond transparent
    private static final int OV_W = VIEW_W, OV_H = VIEW_H;
    /** Taille d'une goutte de sang, en unités gloom (le 2D n'en dessine qu'UN pixel). */
    private static final float BLOOD_UNITS = 6f;
    private static final int BULLET_LIGHTS = 6, LEVEL_LIGHTS = 16;
    private static final int KEY_ESCAPE = 256, KEY_KP_ENTER = 335;
    /** Ombrage ambiant : distance aux murs prise en compte, en unités 3D. */
    private static final float AO_RANGE = 90f * S;
    /** -Drebirth.debug=true : mesures en console. */
    private static final boolean DEBUG = Boolean.getBoolean("rebirth.debug");

    // ------------------------------------------------------------------ réglages des hôtes

    /** Effets activables séparément (masque), pour pouvoir mesurer leur coût un à un. */
    public static final int FX_FOG = 2, FX_BLOOM = 4, FX_SHADOWS = 8, FX_RELIEF = 16;
    public static int fxMask = FX_FOG | FX_BLOOM | FX_SHADOWS | FX_RELIEF;
    /** Réglages du bloom — le desktop les veut francs, un écran de téléphone beaucoup moins. */
    public static float bloomIntensity = 0.9f, bloomExposure = 2.4f, bloomDownsample = 2f;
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
     * La vérification (-Dkit.screenshot) : directement dans le niveau ; -Drebirth.menu=true garde
     * le menu titre.
     */
    private final boolean verifying = System.getProperty("kit.screenshot") != null
            && !Boolean.getBoolean("rebirth.menu");

    private LevelScene scene;
    private LevelScene lastScene;                                    // détecte le changement de niveau
    private Game game;                                               // séquenceur (script → histoire + niveaux)
    private TwoPlayers two;                                          // jeu à deux sur le réseau local (null sinon)
    /** Nom montré à l'autre joueur (jeu à deux). */
    public String playerName = System.getProperty("user.name", "GLOOM");
    /** Ce que le maître tient pendant qu'il attend l'autre joueur (Android : verrou multicast) ; null sinon. */
    public java.util.function.Supplier<AutoCloseable> multicast;
    private gloom.host.Menu menu;                                    // menu titre (NEW GAME / CONTINUE / OPTIONS / ABOUT / EXIT)
    private boolean inMenu = true;                                   // true = menu/about ; false = en jeu
    private boolean aboutMode;
    private boolean prevMenuFire, prevFireOver;
    private boolean inOptions, awaitingKey;
    private int optRow, awaitRow;
    private boolean pOptU, pOptD, pOptL, pOptR, pOptF, prevEsc;
    private File hdAltRoot;                                          // 2e racine HD (hors dépôt)
    private String hdEpisode = "";                                   // épisode courant (dossier HD : hd/<épisode>/)
    private int playerBaseMovspeed = 13;                             // vitesse du joueur d'origine
    private int frame;

    private final List<Renderer.Light> levelLights = new ArrayList<>();
    private final List<float[]> levelLightBase = new ArrayList<>();  // couleur d'origine (scintillement)
    private final Renderer.Light torch = new Renderer.Light(), muzzle = new Renderer.Light();
    private final Renderer.Light[] bulletLights = new Renderer.Light[BULLET_LIGHTS];
    private float flash;
    private boolean prevFire;
    private float redFlash;

    private final Map<TexRef, Renderer.Material> wallMats = new IdentityHashMap<>();
    private final Map<TexRef, LevelView.Image> wallImages = new IdentityHashMap<>();
    private final Map<AnimSet.Frame, Renderer.Tex> spriteCache = new IdentityHashMap<>();
    private final List<Renderer.Material> otherMats = new ArrayList<>();   // sol, plafond
    private Map<TexRef, Integer> animSlots = new IdentityHashMap<>();
    private long lastWallsHash, lastGoreHash;
    private final List<Shadows.Segment> occluders = new ArrayList<>();
    private final List<Shadows.Caster> casters = new ArrayList<>();
    private final Shadows shadows = new Shadows(Renderer.SHADOW_ROWS);
    private float minX, maxX, minZ, maxZ;                           // emprise du niveau (unités 3D)
    private Renderer.Material floorMat, roofMat;
    private final List<Renderer.Sprite> spritePool = new ArrayList<>();
    private final int[] deluxeFb = new int[OV_W * OV_H];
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
        view.shadows = shadows;
        // hd/ n'est pas versionné (dérivé d'assets non redistribuables) : il peut aussi vivre hors du
        // dépôt, dans ../rebirth-docs/gloom-rebirth/hd/ (ou là où pointe -Dgloom.hdroot).
        String hdRoot = System.getProperty("gloom.hdroot", "../rebirth-docs/gloom-rebirth");
        if (new File(hdRoot, "hd").isDirectory()) hdAltRoot = new File(hdRoot);
        if (!verifying) initAudio();                    // SFX (Paula) + musique MED

        menu = new gloom.host.Menu();
        if (verifying || bench) {                       // démarre direct dans le niveau, sans intro
            startGame(0);
            for (int i = 0; i < 60 && game.phase != Game.Phase.PLAYING; i++) { game.update(false); game.update(true); }
            if (game.scene != null) { scene = lastScene = game.scene; loadLevelGeometry(); }
            // quelques pas avant la capture, avec une commande tenue : -Drebirth.input=tourner,avancer,tir
            int warm = Integer.getInteger("rebirth.warmup", 0);
            String[] in = System.getProperty("rebirth.input", "0,0,0").split(",");
            int jx = Integer.parseInt(in[0].trim()), jy = Integer.parseInt(in[1].trim());
            boolean fireIn = Integer.parseInt(in[2].trim()) != 0;
            for (int i = 0; i < warm && scene != null; i++) {
                game.scene.setInput(jx, jy, fireIn && (i / 6) % 2 == 0 ? -1 : 0, 0);
                kFire = fireIn && (i / 6) % 2 == 0;
                game.update(false);
                if (game.scene != null) scene = game.scene;
                stepView();
            }
            kFire = false;
        } else if (TwoPlayers.AUTO != null) {         // essai à deux sans joueur (-Dgloom.net=host|join)
            two = new TwoPlayers(FB_W, FB_H, "combat".equals(System.getProperty("gloom.net.mode")), playerName, null);
            inMenu = false;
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
            Sound.load();
            audio = glue.createAudio();
            Sound.setSink(audio);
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
        if (bench || verifying) t = 1;
        float aspect = settings != null && settings.aspect() == DisplaySettings.Aspect.TV
                ? 4f / 3f : VIEW_W / (float) VIEW_H;
        view.fog = (fxMask & FX_FOG) != 0;
        view.bloom = (fxMask & FX_BLOOM) != 0;
        view.shadowsOn = (fxMask & FX_SHADOWS) != 0;
        view.relief = (fxMask & FX_RELIEF) != 0;
        view.bloomIntensity = bloomIntensity;
        view.bloomExposure = bloomExposure;
        view.bloomDownsample = bloomDownsample;
        renderer.render(gl, width, height, view, aspect, t);
    }

    /** L'écran 2D de Game ($0RGB, 320 × 240), centré dans l'image 16/9. */
    @Override
    public Frame frame() {
        int[] fb = Screen.fb;
        int left = (VIEW_W - FB_W) / 2;
        for (int y = 0; y < FB_H; y++) {
            int row = y * VIEW_W;
            for (int x = 0; x < FB_W; x++) {
                int i = y * FB_W + x;
                int c = i < fb.length ? fb[i] & 0x0fff : 0;
                storyRgb[row + left + x] = (((c >> 8) & 15) * 17 << 16) | (((c >> 4) & 15) * 17 << 8) | ((c & 15) * 17);
            }
        }
        return new Frame(storyRgb, VIEW_W, VIEW_H);
    }

    @Override
    public void close() {
        if (two != null) two.close();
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
        boolean escEdge = escNow && !prevEsc;
        if (two != null) {
            prevEsc = escNow;
            updateTwo(fire, escEdge);
            return;
        }
        if (escEdge) {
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
                    case TWO_PLAYER, COMBAT -> {
                        two = new TwoPlayers(FB_W, FB_H, menu.selectedAction == gloom.host.Menu.Action.COMBAT,
                                playerName, multicast);
                        game = null;
                        lastScene = null;
                        inMenu = false;
                        menu.selectedAction = gloom.host.Menu.Action.NONE;
                    }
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
            Obj p = scene.player;
            // DÉPLACEMENT JOUEUR plus rapide (seulement lui) : ré-imposé à chaque pas (la réapparition
            // remet la valeur d'origine). La simulation reste à vitesse fidèle.
            p.movw(Math.round(playerBaseMovspeed * opt.playerSpeed));
            // MOUSELOOK : souris droite (DX > 0) → l'angle augmente → la vue tourne à droite.
            if (mouseDX != 0f) {
                p.rot += (int) (mouseDX * opt.mouseSens * 65536f);
                mouseDX = 0f;
            }
            stepView();
        } else {
            game.render();                              // histoire / game over → framebuffer 2D
            mouseDX = 0f;
            cameraSet = false;
        }
    }

    /**
     * Une image du jeu à deux : les menus de liaison ou un pas de la partie commune. Les deux machines
     * doivent rester identiques : la souris et le toucher tournent donc comme la manette (pas
     * d'angle posé directement), et la vitesse du joueur reste celle de l'original.
     */
    private void updateTwo(boolean fire, boolean back) {
        int joyy = kFwd ? -1 : (kBack ? 1 : 0);
        int joys = (kStrafeL || kStrafeR) ? -1 : 0;
        int joyx = joys != 0 ? (kStrafeL ? -1 : 1) : (kLeft ? -1 : (kRight ? 1 : 0));
        if (joyx == 0 && Math.abs(mouseDX * opt.mouseSens) > 1e-4f) joyx = mouseDX > 0 ? 1 : -1;
        mouseDX = 0f;
        TwoPlayers.Out out = two.frame(kFwd, kBack, fire, back, joyx, joyy, fire ? -1 : 0, joys);
        game = two.game();
        switch (out) {
            case DONE -> {
                two = null;
                game = null;
                scene = lastScene = null;
                cameraSet = false;
                if (TwoPlayers.AUTO != null) { onQuit.run(); return; }
                inMenu = true;
                menu.init(FB_W, FB_H, true);
                prevMenuFire = true;
            }
            case STEPPED -> {
                if (game.scene != lastScene) {
                    scene = lastScene = game.scene;
                    loadLevelGeometry();
                }
                scene = game.scene;
                stepView();
            }
            case WAITING -> { }
            case SCREEN -> cameraSet = false;
        }
    }

    /** Après un pas du jeu : la scène 3D suit. */
    private void stepView() {
        // Le rendu 2D, comme l'original, décide si une goutte a éclaboussé l'écran ; il tourne donc
        // aussi, hors de la vue (son image n'est pas montrée).
        scene.renderer.render(scene.player);
        updateCamera();
        long wh = LevelView.wallsHash();                // ne reconstruit les murs que s'ils ont changé
        if (wh != lastWallsHash) {
            lastWallsHash = wh;
            rebuildWalls();
        }
        updateMuzzle();
        updateEnemies();
        updateBulletLights();
        long gh = goreHash();
        if (gh != lastGoreHash) { lastGoreHash = gh; renderGore(); }
        renderBlood();
        updateOverlay();
        updateDamageFx();
        flickerLevelLights();
        view.lights.clear();
        view.lights.addAll(levelLights);
        view.lights.add(torch);
        view.lights.add(muzzle);
        view.lights.addAll(Arrays.asList(bulletLights));
        computeShadows();
    }

    /** Écran « about » (dessiné dans le framebuffer 2D). */
    private void renderAbout() {
        int[] fb = Screen.fb;
        Arrays.fill(fb, 0, FB_W * FB_H, 0);
        Font.drawCenteredBig(fb, FB_W, FB_H, FB_H / 2 - 46, "GLOOM", 0xf00);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 - 14, "BLACK MAGIC SOFTWARE 1995", 0x0f0);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 - 2, "PORTAGE JAVA - REBIRTH 3D", 0x0ff);
        Font.drawCentered(fb, FB_W, FB_H, FB_H / 2 + 12, "PORTED BY GUILLAUME MONET", 0xfd9);
        Font.drawCenteredBig(fb, FB_W, FB_H, FB_H - 24, "PRESS FIRE", 0xff0);
    }

    // ----------------------------------------------------------------- menu OPTIONS
    private static final int OPT_ROWS = 14;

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
            case 4 -> { if (left || right || act) fxMask ^= FX_SHADOWS; }
            case 5 -> { if (left || right || act) fxMask ^= FX_RELIEF; }
            case 6, 7, 8, 9, 10, 11, 12 -> { if (act) { awaitingKey = true; awaitRow = row; } }   // remap touche
            case 13 -> { if (act) { opt.save(); inOptions = false; menu.init(FB_W, FB_H, true); } }  // back
        }
    }

    private static float round1(float v) { return Math.round(v * 10) / 10f; }
    private static float round2(float v) { return Math.round(v * 100) / 100f; }

    private void renderOptions() {
        int[] fb = Screen.fb;
        Arrays.fill(fb, 0, FB_W * FB_H, 0);
        Font.drawCenteredBig(fb, FB_W, FB_H, 6, "OPTIONS", 0x96f);
        String[] rows = optionRows();
        int y = 30, lh = Font.CH + 4;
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
                "SHADOWS       " + ((fxMask & FX_SHADOWS) != 0 ? "ON" : "OFF"),
                "RELIEF        " + ((fxMask & FX_RELIEF) != 0 ? "ON" : "OFF"),
                keyRow("FORWARD", opt.kForward, 6),
                keyRow("BACKWARD", opt.kBack, 7),
                keyRow("TURN LEFT", opt.kLeft, 8),
                keyRow("TURN RIGHT", opt.kRight, 9),
                keyRow("STRAFE LEFT", opt.kStrafeL, 10),
                keyRow("STRAFE RIGHT", opt.kStrafeR, 11),
                keyRow("FIRE", opt.kFire, 12),
                "[ BACK ]"
        };
    }

    private String keyRow(String label, int code, int row) {
        String val = (awaitingKey && awaitRow == row) ? "PRESS A KEY..." : Options.keyName(code);
        return (label + "              ").substring(0, 14) + val;
    }

    private void assignKey(int row, int code) {
        switch (row) {
            case 6 -> opt.kForward = code;  case 7 -> opt.kBack = code;
            case 8 -> opt.kLeft = code;     case 9 -> opt.kRight = code;
            case 10 -> opt.kStrafeL = code; case 11 -> opt.kStrafeR = code;
            case 12 -> opt.kFire = code;
        }
    }

    // ----------------------------------------------------------------- surimpression

    /**
     * L'arme (projetée avec la focale Deluxe de 160, celle d'un écran 320 × 240), le panneau
     * 320 × 16 centré en bas, ou à défaut le HUD texte ; le message du jeu ; l'éclaboussure de
     * sang sur la vue.
     */
    private void updateOverlay() {
        Obj p = scene.player;
        int[] fb = deluxeFb;
        Arrays.fill(fb, Anim.TRANSPARENT);
        if (gloom.host.Gun.available()) gloom.host.Gun.draw(fb, OV_W, OV_W, OV_H, 160.0, p);
        if (gloom.host.Panel.available()) {
            gloom.host.Panel.draw(fb, OV_W, (OV_W - 320) / 2, OV_H, p);
        } else {
            textHud(p);
            String mess = Messages.current(p);
            if (!mess.isEmpty()) Font.drawCentered(fb, OV_W, OV_H, OV_H / 4 - Font.CH, mess, 0xfff);
        }
        for (int i = 0; i < fb.length; i++) {
            int c = fb[i];
            if (c == Anim.TRANSPARENT) overlay[i] = 0;
            else if (c == Anim.SHADOW) overlay[i] = 0x80000000;
            else overlay[i] = 0xff000000 | (((c >> 8) & 15) * 17 << 16) | (((c >> 4) & 15) * 17 << 8) | ((c & 15) * 17);
        }
        splat();
        view.overlay = overlay;
        view.overlayW = OV_W;
        view.overlayH = OV_H;
        view.overlayRev++;
    }

    /** Sans panneau Deluxe : une barre de vie et une ligne de texte en haut à gauche. */
    private void textHud(Obj p) {
        int hp = Math.max(0, p.hitpoints);
        int colour = hp <= 5 ? 0xf00 : hp <= 12 ? 0xf80 : 0x0f0;
        int bar = Math.min(25, hp) * 4;
        for (int y = 6; y < 12; y++)
            for (int x = 7; x < 7 + bar; x++) deluxeFb[y * OV_W + x] = colour;
        Font.draw(deluxeFb, OV_W, OV_H, 7, 15, "HP " + hp + "  LIVES " + p.lives + "  WEAPON " + (p.weapon + 1), 0xc8f);
    }

    /**
     * L'éclaboussure : un des 4 glyphes de la fonte, tiré par {@link Splat} sur le second flux
     * aléatoire, à sa position dans la vue d'origine (320 × 240), étalée sur toute la largeur.
     */
    private void splat() {
        if (!Splat.take(scene.renderer, FB_W, scene.renderer.viewHeight())) return;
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
     * Les coups encaissés (le flash rouge de la palette d'origine) : le jeu pose un compte à rebours
     * de palette quand le joueur est touché → voile rouge ; à la mort, le rouge reste.
     */
    private void updateDamageFx() {
        Obj p = scene.player;
        if (p.paltimer > 0 && p.palette == gloom.engine.Palettes.RED) redFlash = 0.45f;
        redFlash *= 0.86f;
        view.red = p.hitpoints <= 0 ? 0.55f : (redFlash < 0.02f ? 0f : redFlash);
        view.pixel = p.pixsize;                         // téléport, sortie de niveau
        if (verifying) view.pixel = Math.max(view.pixel, Integer.getInteger("rebirth.pixel", 0));
    }

    // ----------------------------------------------------------------- caméra, lumières

    private void updateCamera() {
        Obj p = scene.player;
        // X MIROIR (-) : le repère gloom est gaucher ; sans ce miroir le sens de rotation gauche/droite
        // est inversé à l'écran. On miroir X partout (géométrie, lumières, sprites) → cohérent.
        float px = -p.xw() * S;
        float pz = p.zw() * S;
        float theta = (float) ((p.rotw() & 0xff) * Math.PI * 2 / 256);
        // hauteur de l'œil : celle du rendu d'origine, balancement de la marche compris
        int bob = Fixed.hi(Fixed.muls(Tables.rot(p.bounce & 255, 1), 20));
        float eye = -(p.yw() + p.eyey + bob) * S;
        System.arraycopy(view.now, 0, view.before, 0, 4);
        view.now[0] = px;
        view.now[1] = pz;
        view.now[2] = theta;
        view.now[3] = eye;
        float dx = view.now[0] - view.before[0], dz = view.now[1] - view.before[1];
        if (!cameraSet || dx * dx + dz * dz > 4f) {     // premier pas, ou téléportation : pas de glissé
            System.arraycopy(view.now, 0, view.before, 0, 4);
            cameraSet = true;
        }
        view.fovY = opt.fov;
        // la torche : portée à la main, un peu à droite et sous les yeux, pour que les ombres se voient
        float fx = (float) -Math.sin(theta), fz = (float) Math.cos(theta);
        float rx = -fz, rz = fx;
        torch.set(px + rx * 14f * S + fx * 6f * S, eye - 26f * S, pz + rz * 14f * S + fz * 6f * S,
                0.9f, 0.85f, 0.75f, 900f * S);
    }

    /** Flamme du tir : relance l'intensité au front montant du tir, puis décroissance rapide. */
    private void updateMuzzle() {
        if (kFire && !prevFire) flash = 1f;
        prevFire = kFire;
        flash *= 0.55f;
        float th = view.now[2];
        float k = flash * 3.2f;
        muzzle.set(view.now[0] - (float) Math.sin(th) * 40f * S, view.now[3] - 20f * S,
                view.now[1] + (float) Math.cos(th) * 40f * S, k, 0.8f * k, 0.5f * k, 1000f * S);
    }

    /**
     * Balles → lumières qui bougent. Les projectiles se reconnaissent à leurs images (celles des
     * balles) ; chaque balle prend une lumière, le surplus est éteint.
     */
    private void updateBulletLights() {
        int used = 0;
        for (Obj o = World.objects.first(); o != null && used < bulletLights.length; o = World.objects.next(o)) {
            if (o == scene.player) continue;
            float[] col = bulletColor(o.shape);
            if (col == null) continue;
            float bx = -o.xw() * S, bz = o.zw() * S;
            float by = Math.max(0.15f, -o.yw() * S);
            bulletLights[used].set(bx, by, bz, col[0] * 2.4f, col[1] * 2.4f, col[2] * 2.4f, 520f * S);
            used++;
        }
        for (int i = used; i < bulletLights.length; i++) bulletLights[i].set(0, 0, 0, 0, 0, 0, 1);
    }

    /** Couleur d'émission selon le sprite de balle (null si l'objet n'est pas un projectile). */
    private static float[] bulletColor(AnimSet shape) {
        if (shape == null) return null;
        if (shape == World.bullets[0]) return new float[]{1f, 0.6f, 0.2f};    // joueur : orangé
        if (shape == World.bullets[1]) return new float[]{0.4f, 1f, 0.45f};   // ghoul : vert
        if (shape == World.bullets[2]) return new float[]{0.45f, 0.6f, 1f};   // phantom : bleu
        if (shape == World.bullets[3]) return new float[]{1f, 0.35f, 0.2f};   // terra : rouge
        if (shape == World.bullets[4]) return new float[]{1f, 0.5f, 0.1f};    // dragon : feu
        return null;
    }

    private static boolean isSpark(AnimSet shape) {
        for (AnimSet s : World.sparks) if (s == shape) return true;
        return false;
    }

    /** Quelques lampes du niveau grésillent, chacune à son rythme. */
    private void flickerLevelLights() {
        for (int i = 0; i < levelLights.size(); i++) {
            float[] c = levelLightBase.get(i);
            float k = 1f;
            if (i % 4 == 1) {
                double t = frame * 0.11 + i * 1.7;
                k = (float) (0.88 + 0.08 * Math.sin(t) + 0.04 * Math.sin(t * 3.3 + i));
                if (((frame + i * 37) % 173) < 3) k *= 0.35f;   // une coupure brève de temps en temps
            }
            levelLights.get(i).set(c[0], c[1], c[2], c[3] * k, c[4] * k, c[5] * k, c[6]);
        }
    }

    /** Les ombres de ce pas : une ligne par lumière allumée, murs (dont les portes) et monstres. */
    private void computeShadows() {
        long t0 = DEBUG ? System.nanoTime() : 0;
        int row = 0;
        for (Renderer.Light l : view.lights) {
            l.shadowRow = -1;
            if (!l.on() || row >= Renderer.SHADOW_ROWS) continue;
            shadows.compute(row, l.x, l.z, l.radius, occluders, casters);
            l.shadowRow = row++;
        }
        for (int r = row; r < Renderer.SHADOW_ROWS; r++) shadows.clear(r);
        view.shadowRev++;
        if (DEBUG && frame % 50 == 0)
            System.out.printf("[Rebirth] ombres : %d lumières, %d murs, %d monstres, %.2f ms%n", row, occluders.size(),
                    casters.size(), (System.nanoTime() - t0) / 1e6);
    }

    // ----------------------------------------------------------------- objets (billboards)

    private void updateEnemies() {
        view.sprites.clear();
        casters.clear();
        int used = 0;
        for (Obj o = World.objects.first(); o != null; o = World.objects.next(o)) {
            if (o == scene.player) continue;
            while (used >= spritePool.size()) spritePool.add(new Renderer.Sprite());
            Renderer.Sprite sp = spritePool.get(used);
            if (placeBillboard(sp, o)) { view.sprites.add(sp); used++; }
        }
    }

    private boolean placeBillboard(Renderer.Sprite sp, Obj o) {
        if (o.shape == null || o.render == Draw.NONE) return false;
        AnimSet.Frame f = currentFrame(o);
        if (f == null) return false;
        int w = f.w & 0xffff, h = f.h & 0xffff;
        if (w <= 0 || h <= 0 || w > 256 || h > 256) return false;
        // échelle : une image = $200 fixe ; les morceaux (une image mise à l'échelle) et les 8 directions = ob_scale
        int scale = o.render == Draw.SHAPE_1 ? 0x200 : o.scale & 0xffff;
        if (scale <= 0) scale = 0x200;
        // étincelles d'impact et morceaux : quelques pixels à l'origine, illisibles en 3D → grossis (option)
        boolean particle = o.logic == Logic.SPARKS || o.logic == Logic.CHUNK;
        if (particle) scale = Math.max(1, Math.round(scale * opt.particleScale));
        // invisible : 0 = normal, < 0 = translucide, > 0 = « invisible » (on voit au travers, assombri)
        int inv = o.invisible;
        sp.mode = inv == 0 ? Renderer.NORM : (inv < 0 ? Renderer.TRANS : Renderer.INVS);
        boolean bullet = bulletColor(o.shape) != null || isSpark(o.shape);
        if (bullet && sp.mode == Renderer.NORM) sp.mode = Renderer.GLOW;
        sp.tex = spriteCache.computeIfAbsent(f, k -> Materials.colour(LevelView.sprite(k), true, false, false));
        sp.w = w * scale / 256f * S;
        sp.h = h * scale / 256f * S;
        float ox = o.xw(), oy = o.yw(), oz = o.zw();
        // ancre : le pixel (xh,yh) du sprite est posé sur (ox,oy) ; un sprite qui traverserait le sol
        // (plan réel en 3D) est remonté pour reposer dessus
        float centerY = -(oy + (h * 0.5f - f.yhandle) * scale / 256f) * S;
        if (centerY - sp.h / 2f < 0f) centerY = sp.h / 2f;
        sp.x = -ox * S;
        sp.y = centerY;
        sp.z = oz * S;
        // vision thermique : le 2D ne l'applique qu'au rendu normal
        sp.thermo = scene.player.thermo != 0 && sp.mode == Renderer.NORM;
        // les monstres (et les objets assez grands) font de l'ombre
        if (!bullet && !particle && sp.mode != Renderer.INVS && sp.h > 0.4f)
            casters.add(new Shadows.Caster(sp.x, sp.z, sp.w * 0.32f, centerY + sp.h / 2f));
        return true;
    }

    /** L'image à montrer : la direction vue de la caméra pour les objets à 8 directions. */
    private AnimSet.Frame currentFrame(Obj o) {
        int idx;
        if (o.render == Draw.SHAPE_8) {
            Obj p = scene.player;
            int ang = Tables.angle((short) (p.xw() - o.xw()), (short) (p.zw() - o.zw())) & 0xff;
            int dir = (((ang + 16) - (o.rotw() & 0xffff)) & 0xffff) >>> 5 & 7;
            idx = dir | ((o.framew() << 3) & 0xffff);
        } else {
            idx = o.framew();
        }
        AnimSet.Frame[] fr = o.shape.frame;
        return idx >= 0 && idx < fr.length ? fr[idx] : null;
    }

    /** Morceaux retombés au sol : un quad horizontal juste au-dessus du sol. */
    private void renderGore() {
        for (Renderer.Batch b : view.gore) renderer.dispose(b);
        view.gore.clear();
        Map<AnimSet.Frame, List<float[]>> byFrame = new IdentityHashMap<>();
        for (Gore g = World.gore.first(); g != null; g = World.gore.next(g)) {
            if (g.shape == null) continue;
            int w = g.shape.w & 0xffff, h = g.shape.h & 0xffff;
            if (w <= 0 || h <= 0 || w > 256 || h > 256) continue;
            float cx = -g.x * S, cz = g.z * S;
            float hx = w * S, hz = h * S;               // échelle $200 : deux fois la taille, centré
            float y = 0.02f;
            byFrame.computeIfAbsent(g.shape, k -> new ArrayList<>()).add(new float[] {
                    cx - hx, y, cz - hz, 0, 1, 0, -1, 0, 0, 0, 0,
                    cx + hx, y, cz - hz, 0, 1, 0, -1, 0, 0, 1, 0,
                    cx + hx, y, cz + hz, 0, 1, 0, -1, 0, 0, 1, 1,
                    cx - hx, y, cz - hz, 0, 1, 0, -1, 0, 0, 0, 0,
                    cx + hx, y, cz + hz, 0, 1, 0, -1, 0, 0, 1, 1,
                    cx - hx, y, cz + hz, 0, 1, 0, -1, 0, 0, 0, 1});
        }
        for (var e : byFrame.entrySet()) {
            Renderer.Tex tex = spriteCache.computeIfAbsent(e.getKey(),
                    k -> Materials.colour(LevelView.sprite(k), true, false, false));
            float[] v = new float[e.getValue().size() * 66];
            int o = 0;
            for (float[] q : e.getValue()) { System.arraycopy(q, 0, v, o, 66); o += 66; }
            view.gore.add(new Renderer.Batch(new Renderer.Material(tex, null, 0f, true), v, Renderer.AO_FLAT, true));
        }
    }

    private static long goreHash() {
        long h = 1469598103934665603L;
        for (Gore g = World.gore.first(); g != null; g = World.gore.next(g)) {
            h = (h ^ g.x) * 1099511628211L;
            h = (h ^ g.z) * 1099511628211L;
            h = (h ^ System.identityHashCode(g.shape)) * 1099511628211L;
        }
        return h;
    }

    /**
     * Gouttes de sang projetées. Leur couleur est le masque RVB 12 bits du monstre touché, appliqué
     * par le 2D sur un gris (au plus $ccc) → facteur 0,8. Une goutte de couleur 0 a déjà éclaboussé
     * l'écran. Sa hauteur est négative en vol, positive quand l'âme est aspirée → valeur absolue.
     */
    private void renderBlood() {
        if (view.blood.length < World.MAXBLOOD * 6) view.blood = new float[World.MAXBLOOD * 6];
        float[] d = view.blood;
        int n = 0;
        for (Blood b = World.blood.first(); b != null && n < World.MAXBLOOD; b = World.blood.next(b)) {
            int mask = b.color & 0x0fff;
            if (mask == 0) continue;
            d[n * 6] = -Fixed.hi(b.x) * S;
            d[n * 6 + 1] = Math.abs(Fixed.hi(b.y)) * S;
            d[n * 6 + 2] = Fixed.hi(b.z) * S;
            d[n * 6 + 3] = ((mask >> 8) & 15) / 15f * 0.8f;
            d[n * 6 + 4] = ((mask >> 4) & 15) / 15f * 0.8f;
            d[n * 6 + 5] = (mask & 15) / 15f * 0.8f;
            n++;
        }
        view.bloodCount = n;
        view.bloodHalf = BLOOD_UNITS * opt.particleScale * 0.5f * S;
    }

    // ----------------------------------------------------------------- niveau (murs/sol/plafond)

    /**
     * (Re)construit tout le niveau COURANT, à chaque changement de niveau. Purge d'abord le niveau
     * précédent : palette et textures diffèrent par niveau.
     */
    private void loadLevelGeometry() {
        hdEpisode = episodeOf(game.currentMap);
        playerBaseMovspeed = scene.player.movw();
        for (Renderer.Batch b : view.walls) renderer.dispose(b);
        for (Renderer.Batch b : view.planes) renderer.dispose(b);
        for (Renderer.Batch b : view.gore) renderer.dispose(b);
        view.walls.clear();
        view.planes.clear();
        view.gore.clear();
        view.sprites.clear();
        for (Renderer.Material m : wallMats.values()) renderer.dispose(m);
        for (Renderer.Tex t : spriteCache.values()) renderer.dispose(t);
        for (Renderer.Material m : otherMats) renderer.dispose(m);
        wallMats.clear();
        wallImages.clear();
        spriteCache.clear();
        otherMats.clear();
        levelLights.clear();
        levelLightBase.clear();
        cameraSet = false;
        animSlots = LevelView.animSlots();

        floorMat = World.floor != null ? tileMaterial(World.floor, "floor") : null;
        roofMat = World.roof != null ? tileMaterial(World.roof, "roof") : null;
        minX = maxX = minZ = maxZ = 0f;                 // l'emprise sera recalculée : sol et plafond refaits
        rebuildWalls();
        lastWallsHash = LevelView.wallsHash();
        renderGore();
        lastGoreHash = goreHash();
        placeLevelLights();
    }

    /**
     * Lampes du niveau : une devant chaque mur à texture lumineuse (panneaux, écrans), une par case
     * de 384 unités, côté pièce, au plus {@link #LEVEL_LIGHTS}.
     */
    private void placeLevelLights() {
        Set<Long> usedCells = new HashSet<>();
        int cap = maxLevelLights < 0 ? LEVEL_LIGHTS : maxLevelLights;
        List<LevelView.Piece> pieces = new ArrayList<>();
        for (Zone z : LevelView.zones()) {
            pieces.clear();
            LevelView.pieces(z, pieces);
            for (LevelView.Piece pc : pieces) {
                if (levelLights.size() >= cap) return;
                LevelView.Image img = wallImage(World.texture(pc.tex()));
                if (img.brightShare <= 0.045f) continue;
                float cx = (pc.x0() + pc.x1()) / 2, cz = (pc.z0() + pc.z1()) / 2;
                long cell = ((long) Math.round(cx / (384 * S)) << 20) ^ Math.round(cz / (384 * S));
                if (!usedCells.add(cell)) continue;
                // le côté visible du mur (celui que le rendu 2D dessine) : la lampe se met devant
                float[] n = frontNormal(z, pc);
                float lx = cx + n[0] * 28f * S, lz = cz + n[1] * 28f * S;
                float[] c = img.brightColour;
                float[] base = {lx, WALL_H * 0.55f, lz, c[0] * 2.0f, c[1] * 2.0f, c[2] * 2.0f, 560f * S};
                levelLightBase.add(base);
                levelLights.add(new Renderer.Light().set(base[0], base[1], base[2], base[3], base[4], base[5], base[6]));
            }
        }
    }

    /**
     * Normale du côté visible d'un mur, en 3D (x, z). Le rendu 2D dessine un polygone vu depuis C
     * si {@code (L − C) × (R − C) ≥ 0} dans le repère de Gloom.
     */
    private static float[] frontNormal(Zone z, LevelView.Piece pc) {
        float dx = pc.x1() - pc.x0(), dz = pc.z1() - pc.z0();
        float len = (float) Math.sqrt(dx * dx + dz * dz) + 1e-6f;
        float nx = -dz / len, nz = dx / len;
        // essai : un point devant, ramené dans le repère de Gloom (x = −X)
        float cx = (pc.x0() + pc.x1()) / 2 + nx * 0.2f, cz = (pc.z0() + pc.z1()) / 2 + nz * 0.2f;
        double gx = -cx / S, gz = cz / S;
        double ax = z.lx - gx, az = z.lz - gz, bx = z.rx - gx, bz = z.rz - gz;
        if (ax * bz - az * bx < 0) { nx = -nx; nz = -nz; }
        return new float[] {nx, nz};
    }

    /** Reconstruit les murs, les obstacles des ombres et l'ombrage ambiant depuis l'état courant. */
    private void rebuildWalls() {
        for (Renderer.Batch b : view.walls) renderer.dispose(b);
        view.walls.clear();
        occluders.clear();
        Map<TexRef, List<LevelView.Piece>> byTex = new IdentityHashMap<>();
        List<LevelView.Piece> pieces = new ArrayList<>();
        float x0 = 1e9f, x1 = -1e9f, z0 = 1e9f, z1 = -1e9f;
        for (Zone z : LevelView.zones()) {
            pieces.clear();
            LevelView.pieces(z, pieces);
            for (LevelView.Piece pc : pieces) {
                TexRef t = World.texture(pc.tex());
                byTex.computeIfAbsent(t, k -> new ArrayList<>()).add(pc);
                if (!wallImage(t).holed) occluders.add(new Shadows.Segment(pc.x0(), pc.z0(), pc.x1(), pc.z1()));
                x0 = Math.min(x0, Math.min(pc.x0(), pc.x1()));
                x1 = Math.max(x1, Math.max(pc.x0(), pc.x1()));
                z0 = Math.min(z0, Math.min(pc.z0(), pc.z1()));
                z1 = Math.max(z1, Math.max(pc.z0(), pc.z1()));
            }
        }
        for (var e : byTex.entrySet())
            view.walls.add(new Renderer.Batch(wallMaterial(e.getKey()), wallMesh(e.getValue()), Renderer.AO_WALL, true));
        if (x0 < x1 && (x0 != minX || x1 != maxX || z0 != minZ || z1 != maxZ)) {
            minX = x0;
            maxX = x1;
            minZ = z0;
            maxZ = z1;
            for (Renderer.Batch b : view.planes) renderer.dispose(b);
            view.planes.clear();
            if (floorMat != null) view.planes.add(plane(0f, floorMat, false));
            if (roofMat != null) view.planes.add(plane(WALL_H, roofMat, true));
        }
        buildAo();
    }

    /**
     * Distance aux murs vue de dessus, sur une grille d'au plus 512 cases de côté : 0 contre un mur,
     * 1 à {@link #AO_RANGE} et au-delà.
     */
    private void buildAo() {
        if (occluders.isEmpty() || minX >= maxX) return;
        float margin = AO_RANGE;
        float ox = minX - margin, oz = minZ - margin;
        float wx = maxX - minX + 2 * margin, wz = maxZ - minZ + 2 * margin;
        float cell = Math.max(6f * S, Math.max(wx, wz) / 512f);
        int w = (int) Math.ceil(wx / cell), h = (int) Math.ceil(wz / cell);
        float[] dist = new float[w * h];
        Arrays.fill(dist, AO_RANGE);
        for (Shadows.Segment s : occluders) {
            int cx0 = (int) Math.floor((Math.min(s.x0(), s.x1()) - AO_RANGE - ox) / cell);
            int cx1 = (int) Math.ceil((Math.max(s.x0(), s.x1()) + AO_RANGE - ox) / cell);
            int cz0 = (int) Math.floor((Math.min(s.z0(), s.z1()) - AO_RANGE - oz) / cell);
            int cz1 = (int) Math.ceil((Math.max(s.z0(), s.z1()) + AO_RANGE - oz) / cell);
            float ex = s.x1() - s.x0(), ez = s.z1() - s.z0();
            float len2 = Math.max(1e-9f, ex * ex + ez * ez);
            for (int j = Math.max(0, cz0); j <= Math.min(h - 1, cz1); j++) {
                float pz = oz + (j + 0.5f) * cell;
                for (int i = Math.max(0, cx0); i <= Math.min(w - 1, cx1); i++) {
                    float px = ox + (i + 0.5f) * cell;
                    float t = Math.max(0f, Math.min(1f, ((px - s.x0()) * ex + (pz - s.z0()) * ez) / len2));
                    float dx = px - (s.x0() + ex * t), dz = pz - (s.z0() + ez * t);
                    float d = (float) Math.sqrt(dx * dx + dz * dz);
                    if (d < dist[j * w + i]) dist[j * w + i] = d;
                }
            }
        }
        byte[] ao = new byte[w * h];
        for (int i = 0; i < ao.length; i++) ao[i] = (byte) Math.round(dist[i] / AO_RANGE * 255f);
        view.ao = ao;
        view.aoW = w;
        view.aoH = h;
        view.aoX = ox;
        view.aoZ = oz;
        view.aoCell = cell;
        view.aoRev++;
    }

    /** Murs : deux triangles par morceau, normale horizontale, tangente le long du mur (u croissant). */
    private static float[] wallMesh(List<LevelView.Piece> pieces) {
        float[] v = new float[pieces.size() * 6 * 11];
        int o = 0;
        for (LevelView.Piece pc : pieces) {
            float lx = pc.x0(), lz = pc.z0(), rx = pc.x1(), rz = pc.z1();
            float dx = rx - lx, dz = rz - lz, len = (float) Math.sqrt(dx * dx + dz * dz) + 1e-6f;
            float nx = -dz / len, nz = dx / len, tx = dx / len, tz = dz / len;
            float u0 = pc.u0(), u1 = pc.u1();
            float[][] c = {{lx, 0, lz, u0, 0}, {rx, 0, rz, u1, 0}, {rx, WALL_H, rz, u1, 1},
                    {lx, 0, lz, u0, 0}, {rx, WALL_H, rz, u1, 1}, {lx, WALL_H, lz, u0, 1}};
            for (float[] p : c) {
                v[o++] = p[0]; v[o++] = p[1]; v[o++] = p[2];
                v[o++] = nx; v[o++] = 0; v[o++] = nz;
                v[o++] = tx; v[o++] = 0; v[o++] = tz;
                v[o++] = p[3]; v[o++] = p[4];
            }
        }
        return v;
    }

    /** Sol ou plafond : un plan sur toute l'emprise du niveau ; tuile de 128 unités, rangée par z. */
    private Renderer.Batch plane(float gy, Renderer.Material mat, boolean roof) {
        float x0 = minX - 1f, x1 = maxX + 1f, z0 = minZ - 1f, z1 = maxZ + 1f;
        // u suit x Gloom (= −X), v suit z
        float u0 = -x0 / S / 128f, u1 = -x1 / S / 128f, v0 = z0 / S / 128f, v1 = z1 / S / 128f;
        float ny = roof ? -1 : 1;
        float[] corners = {
                x0, z0, u0, v0,  x1, z0, u1, v0,  x1, z1, u1, v1,
                x0, z0, u0, v0,  x1, z1, u1, v1,  x0, z1, u0, v1};
        float[] v = new float[6 * 11];
        int o = 0;
        for (int i = 0; i < 6; i++) {
            v[o++] = corners[i * 4]; v[o++] = gy; v[o++] = corners[i * 4 + 1];
            v[o++] = 0; v[o++] = ny; v[o++] = 0;
            v[o++] = -1; v[o++] = 0; v[o++] = 0;
            v[o++] = corners[i * 4 + 2]; v[o++] = corners[i * 4 + 3];
        }
        return new Renderer.Batch(mat, v, Renderer.AO_FLAT, true);
    }

    // ----------------------------------------------------------------- textures

    private LevelView.Image wallImage(TexRef t) {
        return wallImages.computeIfAbsent(t, LevelView::wall);
    }

    private Renderer.Material wallMaterial(TexRef t) {
        return wallMats.computeIfAbsent(t, k -> {
            LevelView.Image img = wallImage(k);
            float emissive = img.brightShare > 0.045f ? 1.4f : 0f;
            // HD indexé par l'emplacement d'origine (textures animées) ; pas de HD pour les murs ajourés
            Integer slot = animSlots.get(k);
            int number = slot != null ? slot : indexOf(k);
            LevelView.Image hd = img.holed || number < 0 ? null : loadHdEpisodic("wall_" + number + ".png");
            if (hd != null)
                return new Renderer.Material(Materials.colour(hd, true, true, true),
                        Materials.normals(hd, true, true, Materials.RELIEF_HD), emissive, false);
            return new Renderer.Material(Materials.colour(img, true, false, true),
                    Materials.normals(img, true, false, Materials.RELIEF), emissive, img.holed);
        });
    }

    private static int indexOf(TexRef t) {
        for (int i = 0; i < World.textures.length; i++) if (World.textures[i] == t) return i;
        return -1;
    }

    private Renderer.Material tileMaterial(byte[] tile, String hdName) {
        LevelView.Image hd = loadHdEpisodic(hdName + ".png");
        LevelView.Image img = hd != null ? hd : LevelView.tile(tile);
        boolean smooth = hd != null;
        Renderer.Material m = new Renderer.Material(Materials.colour(img, false, smooth, true),
                Materials.normals(img, false, smooth, smooth ? Materials.RELIEF_HD : Materials.RELIEF), 0f, false);
        otherMats.add(m);
        return m;
    }

    private static String episodeOf(String map) {
        int u = map.indexOf('_');
        return u > 0 ? map.substring(0, u) : map;
    }

    /** HD par ÉPISODE : hd/&lt;épisode&gt;/&lt;file&gt; puis hd/&lt;file&gt; ; null sinon. */
    private LevelView.Image loadHdEpisodic(String file) {
        LevelView.Image t = loadHd("hd/" + hdEpisode + "/" + file);
        return t != null ? t : loadHd("hd/" + file);
    }

    /** Texture HD optionnelle (PNG) : dans le dossier courant, sinon dans la racine HD hors dépôt. */
    private LevelView.Image loadHd(String path) {
        File f = new File(path);
        if (!f.isFile() && hdAltRoot != null) f = new File(hdAltRoot, path);
        if (!f.isFile()) return null;
        HostGlue.Picture pic = glue.readPng(f);
        if (pic == null) return null;
        LevelView.Image img = new LevelView.Image(pic.width(), pic.height());
        System.arraycopy(pic.argb(), 0, img.argb, 0, img.argb.length);
        return img;
    }
}
