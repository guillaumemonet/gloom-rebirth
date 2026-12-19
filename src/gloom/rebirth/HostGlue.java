package gloom.rebirth;

import java.io.File;

/**
 * Le peu de {@link Rebirth} qui dépend réellement de la plateforme : le son (OpenAL sur desktop,
 * AudioTrack sur Android), la façon de demander les disquettes, et la lecture des textures HD
 * (PNG) optionnelles. L'affichage, lui, est celui du kit sur les deux plateformes.
 *
 * Toutes les méthodes ont un comportement neutre par défaut ; l'implémentation de la plateforme
 * est trouvée par réflexion ({@code DesktopGlue}, absente de l'APK, ou {@code AndroidGlue}).
 */
public interface HostGlue {

    /** Une image lue : {@code argb} ligne par ligne, du haut vers le bas. */
    record Picture(int width, int height, int[] argb) { }

    /** Backend audio de la plateforme. */
    default gloom.AudioBackend createAudio() {
        return null;
    }

    /** Comment demander les disquettes à l'utilisateur (boîte de dialogue desktop ; muet ailleurs). */
    default gloom.boot.DiskFetch.Ask diskAsk() {
        return gloom.boot.DiskFetch.SILENT;
    }

    /** Lit un PNG ; null s'il est illisible. */
    default Picture readPng(File file) {
        return null;
    }

    /** Implémentation de la plateforme si elle est présente, sinon un jeu de no-ops. */
    static HostGlue detect() {
        try {
            return load("gloom.rebirth.DesktopGlue");
        } catch (Throwable desktopAbsent) {
            try {
                return load("gloom.rebirth.AndroidGlue");
            } catch (Throwable androidAbsent) {
                return new HostGlue() { };
            }
        }
    }

    private static HostGlue load(String cls) throws Exception {
        return (HostGlue) Class.forName(cls).getDeclaredConstructor().newInstance();
    }
}
