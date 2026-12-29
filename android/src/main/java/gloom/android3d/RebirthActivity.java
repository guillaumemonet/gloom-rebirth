package gloom.android3d;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import java.util.List;

import fr.eloane.kit.data.DiskSet;
import fr.eloane.kit.display.Button;
import fr.eloane.kit.display.Geometry;
import fr.eloane.kit.display.TouchKey;
import fr.eloane.kit.display.android.GameScreen;
import fr.eloane.kit.launcher.android.PortDisks;
import gloom.KitAudio;
import gloom.boot.Boot;
import gloom.rebirth.Options;
import gloom.rebirth.Rebirth;

/**
 * Hôte Android de la vue 3D : l'écran de jeu de la bibliothèque commune des portages
 * (amiga-port-kit, {@link GameScreen}) — 3D OpenGL ES à la résolution choisie, rendus, pad tactile
 * habillé, manettes, écran « Options » en jeu. Rien du moteur ni de {@link Rebirth} n'est réécrit.
 *
 * Pad tactile : la croix (ou le stick) avance, recule et tourne ; FIRE tire et valide les menus ;
 * les deux pas de côté ; MENU en haut à droite recule d'un cran (partie → menu → quitter), comme
 * Retour. Glisser sur l'image tourne la vue.
 *
 * Réglages d'essai en extras de l'intent : {@code fx} (masque des effets), {@code bench},
 * {@code bd} (sous-échantillonnage du bloom), {@code bi}/{@code be} (intensité, exposition),
 * {@code lights} (plafond des lumières du niveau).
 */
public final class RebirthActivity extends Activity {

    private static final List<TouchKey> TOUCH = List.of(
            TouchKey.action(Button.FIRE, "FIRE"),
            TouchKey.action(Button.L, "< STRAFE"),
            TouchKey.action(Button.R, "STRAFE >"),
            TouchKey.top(Button.START, "MENU", TouchKey.Place.TOP_RIGHT));

    /** Bloom calculé au quart de résolution : le flou est basse fréquence, ça ne se voit pas. */
    private static final float DEFAULT_BLOOM_DOWNSAMPLE = 4f;

    private GameScreen screen;
    private Rebirth game;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        // disquettes trouvées (ou importées / téléchargées) par le lanceur du kit ; les préférences
        // (Options) s'écrivent dans le stockage privé
        System.setProperty("user.home", getFilesDir().getAbsolutePath());
        DiskSet disks = PortDisks.get(this);
        if (disks.isEmpty()) { finishAndRemoveTask(); return; }    // ouverte sans passer par le lanceur
        Boot.use(disks);
        Rebirth.fxMask = getIntent().getIntExtra("fx", Rebirth.FX_FOG | Rebirth.FX_BLOOM | Rebirth.FX_SHADOWS | Rebirth.FX_RELIEF);
        Rebirth.bench = getIntent().getBooleanExtra("bench", false);
        Rebirth.bloomDownsample = getIntent().getFloatExtra("bd", DEFAULT_BLOOM_DOWNSAMPLE);
        Rebirth.maxLevelLights = getIntent().getIntExtra("lights", -1);
        Rebirth.bloomIntensity = getIntent().getFloatExtra("bi", Rebirth.bloomIntensity);
        Rebirth.bloomExposure = getIntent().getFloatExtra("be", Rebirth.bloomExposure);

        game = new Rebirth(Options.load(), () -> runOnUiThread(this::finishAndRemoveTask));
        game.playerName = android.os.Build.MODEL;
        // jeu à deux : le Wi-Fi ne laisse passer la recherche (multicast) que si on la tient
        game.multicast = () -> new fr.eloane.kit.net.android.MulticastHold(this);
        screen = new GameScreen(this, game, new Geometry(Rebirth.VIEW_W, Rebirth.VIEW_H, 1), TOUCH);
        screen.settings().threeD(true);
        game.settings(screen.settings());
        // glisser sur l'image : un quart de tour par demi-largeur d'écran
        game.touch(screen.mouse(), 355.0 / (getResources().getDisplayMetrics().widthPixels / 2.0));
        // clavier physique : Espace/Entrée tirent, W/S avancent/reculent, A/D font un pas de côté
        screen.input().bind(KeyEvent.KEYCODE_SPACE, Button.FIRE).bind(KeyEvent.KEYCODE_ENTER, Button.FIRE)
                .bind(KeyEvent.KEYCODE_W, Button.UP).bind(KeyEvent.KEYCODE_S, Button.DOWN)
                .bind(KeyEvent.KEYCODE_A, Button.L).bind(KeyEvent.KEYCODE_D, Button.R)
                .bind(KeyEvent.KEYCODE_ESCAPE, Button.START);
        setContentView(screen.view());
        immersive();
    }

    @Override
    protected void onPause() {
        screen.onPause();
        if (game.audio() instanceof KitAudio a) a.pause(true);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (game.audio() instanceof KitAudio a) a.pause(false);
        screen.onResume();
        immersive();
    }

    @Override
    protected void onDestroy() {
        game.close();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) immersive();
    }

    /** Retour : referme les options s'il y en a, sinon comme MENU. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (screen.onBack()) return;
        game.pressEscape();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (screen.optionsOpen()) return screen.onKey(e);
        if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        return screen.onKey(e) || super.dispatchKeyEvent(e);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        return screen.onMotion(e) || super.dispatchGenericMotionEvent(e);
    }

    /** Plein écran sans barres système (elles mangeraient la zone des commandes tactiles). */
    @SuppressWarnings("deprecation")
    private void immersive() {
        View d = getWindow().getDecorView();
        d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
