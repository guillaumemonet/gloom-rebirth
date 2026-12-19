package gloom.rebirth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Options du mode 3D (Rebirth) : contrôles et réglages de confort (l'affichage — taille, plein
 * écran, résolution de la 3D, rendu — est celui du kit : F10, F11, F12). Persistées dans
 * {@code ~/.gloom-java/rebirth.properties}. Les valeurs par défaut reprennent les anciennes
 * propriétés système (-Dfov / -Dmousesens / -Dplayerspeed) pour la compatibilité.
 */
public final class Options {

    // --- touches : codes GLFW (une place sur le clavier ; W est le Z d'un clavier AZERTY) ---
    public static final int KEY_SPACE = 32, KEY_ENTER = 257, KEY_TAB = 258, KEY_RIGHT = 262,
            KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265, KEY_LEFT_SHIFT = 340,
            KEY_LEFT_CONTROL = 341, KEY_LEFT_ALT = 342, KEY_RIGHT_SHIFT = 344,
            KEY_RIGHT_CONTROL = 345, KEY_RIGHT_ALT = 346;
    // --- confort ---
    public float fov = 100f;
    public float mouseSens = 0.18f;
    public float playerSpeed = 1.0f;
    /** Grossissement des particules (sang / étincelles / gibs) : minuscules à l'échelle 3D. */
    public float particleScale = 1.5f;
    // --- contrôles (codes GLFW) ---
    public int kForward = 'W';
    public int kBack = 'S';
    public int kLeft = KEY_LEFT;
    public int kRight = KEY_RIGHT;
    public int kStrafeL = 'A';
    public int kStrafeR = 'D';
    public int kFire = KEY_LEFT_CONTROL;

    private static Path file() {
        return Paths.get(System.getProperty("user.home"), ".gloom-java", "rebirth.properties");
    }

    public static Options load() {
        Options o = new Options();
        o.fov = sysFloat("fov", o.fov);                  // défauts depuis -D (compat)
        o.mouseSens = sysFloat("mousesens", o.mouseSens);
        o.playerSpeed = sysFloat("playerspeed", o.playerSpeed);
        o.particleScale = sysFloat("particlescale", o.particleScale);
        try {
            Path f = file();
            if (Files.exists(f)) {
                Properties p = new Properties();
                try (var in = Files.newInputStream(f)) { p.load(in); }
                o.fov = pFloat(p, "fov", o.fov);
                o.mouseSens = pFloat(p, "mousesens", o.mouseSens);
                o.playerSpeed = pFloat(p, "playerspeed", o.playerSpeed);
                o.particleScale = pFloat(p, "particlescale", o.particleScale);
                o.kForward = pInt(p, "key.kForward", o.kForward);
                o.kBack = pInt(p, "key.kBack", o.kBack);
                o.kLeft = pInt(p, "key.kLeft", o.kLeft);
                o.kRight = pInt(p, "key.kRight", o.kRight);
                o.kStrafeL = pInt(p, "key.kStrafeL", o.kStrafeL);
                o.kStrafeR = pInt(p, "key.kStrafeR", o.kStrafeR);
                o.kFire = pInt(p, "key.kFire", o.kFire);
            }
        } catch (IOException e) {
            System.err.println("[Options] lecture impossible : " + e);
        }
        return o;
    }

    public void save() {
        Properties p = new Properties();
        p.setProperty("fov", "" + fov);
        p.setProperty("mousesens", "" + mouseSens);
        p.setProperty("playerspeed", "" + playerSpeed);
        p.setProperty("particlescale", "" + particleScale);
        p.setProperty("key.kForward", "" + kForward);
        p.setProperty("key.kBack", "" + kBack);
        p.setProperty("key.kLeft", "" + kLeft);
        p.setProperty("key.kRight", "" + kRight);
        p.setProperty("key.kStrafeL", "" + kStrafeL);
        p.setProperty("key.kStrafeR", "" + kStrafeR);
        p.setProperty("key.kFire", "" + kFire);
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            try (var out = Files.newOutputStream(f)) { p.store(out, "Gloom Rebirth - options"); }
        } catch (IOException e) {
            System.err.println("[Options] écriture impossible : " + e);
        }
    }

    /**
     * Nom lisible d'une touche (codes GLFW, qui désignent une PLACE sur le clavier) ; la fenêtre
     * de bureau donne la lettre imprimée sur la touche selon la disposition ({@link #namer}).
     */
    public static String keyName(int code) {
        String n = namer.apply(code);
        if (n != null) return n.toUpperCase(java.util.Locale.ROOT);
        switch (code) {
            case KEY_UP: return "UP";
            case KEY_DOWN: return "DOWN";
            case KEY_LEFT: return "LEFT";
            case KEY_RIGHT: return "RIGHT";
            case KEY_SPACE: return "SPACE";
            case KEY_ENTER: return "ENTER";
            case KEY_TAB: return "TAB";
            case KEY_LEFT_SHIFT: return "LSHIFT";
            case KEY_LEFT_CONTROL: return "LCTRL";
            case KEY_LEFT_ALT: return "LALT";
            case KEY_RIGHT_SHIFT: return "RSHIFT";
            case KEY_RIGHT_CONTROL: return "RCTRL";
            case KEY_RIGHT_ALT: return "RALT";
            default:
                if (code >= 'A' && code <= 'Z' || code >= '0' && code <= '9') return "" + (char) code;
                return "KEY " + code;
        }
    }

    /** Nom d'une touche selon la disposition du clavier (null : nom par défaut). */
    public static java.util.function.IntFunction<String> namer = code -> null;

    private static float sysFloat(String k, float def) {
        try { String v = System.getProperty(k); return v != null ? Float.parseFloat(v) : def; }
        catch (NumberFormatException e) { return def; }
    }

    private static int pInt(Properties p, String k, int def) {
        try { return p.containsKey(k) ? Integer.parseInt(p.getProperty(k)) : def; }
        catch (NumberFormatException e) { return def; }
    }

    private static float pFloat(Properties p, String k, float def) {
        try { return p.containsKey(k) ? Float.parseFloat(p.getProperty(k)) : def; }
        catch (NumberFormatException e) { return def; }
    }

}
