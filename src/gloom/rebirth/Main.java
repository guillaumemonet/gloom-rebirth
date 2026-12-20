package gloom.rebirth;

import fr.eloane.kit.display.Geometry;
import fr.eloane.kit.display.desktop.KitWindow;

import static org.lwjgl.glfw.GLFW.*;

/**
 * Point d'entrée desktop de Gloom Rebirth : les disquettes Gloom Deluxe (lanceur du kit : logo,
 * import, téléchargement), puis la fenêtre du kit (amiga-port-kit) en mode 3D : F10 résolution de la 3D,
 * F11 ou Alt+Entrée plein écran, F12 rendu, manettes.
 *
 * Clavier : W/S ou ↑/↓ avancer/reculer, ←/→ tourner, A/D pas de côté, Ctrl/Espace/Entrée tirer,
 * Échap recule d'un cran (partie → menu → quitter) ; les touches de déplacement et de tir se
 * changent dans OPTIONS. Souris (capturée en jeu) : tourner, bouton gauche tirer.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        gloom.host.DesktopBoot.launch();     // disquettes Gloom Deluxe : lanceur du kit (logo, import, téléchargement)
        Options opt = Options.load();        // contrôles et confort (~/.gloom-java/rebirth.properties)
        Options.namer = code -> code >= GLFW_KEY_A && code <= GLFW_KEY_Z || code >= GLFW_KEY_0 && code <= GLFW_KEY_9
                ? glfwGetKeyName(code, 0) : null;

        KitWindow window = KitWindow.open("Gloom Rebirth", "gloom-rebirth",
                new Geometry(Rebirth.VIEW_W, Rebirth.VIEW_H, 1));
        // le clavier passe par le jeu (touches configurables) ; le pad reste aux manettes
        window.unbind(GLFW_KEY_LEFT).unbind(GLFW_KEY_RIGHT).unbind(GLFW_KEY_UP).unbind(GLFW_KEY_DOWN)
                .unbind(GLFW_KEY_LEFT_CONTROL).unbind(GLFW_KEY_RIGHT_CONTROL);
        window.settings().threeD(true);
        Rebirth game = new Rebirth(opt, window::close);
        game.settings(window.settings());
        game.mouse(window.mouse(), window::grabMouse);
        window.onKey((key, scancode, pressed, mods) -> game.key(key, pressed));
        window.run(game);
        game.close();
        System.exit(0);
    }
}
