package gloom.rebirth;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Implémentation desktop de {@link HostGlue} : le son du kit (OpenAL), Swing pour demander les
 * disquettes, ImageIO pour les PNG. Ce fichier est EXCLU du build Android.
 */
public final class DesktopGlue implements HostGlue {

    @Override
    public gloom.AudioBackend createAudio() {
        return new gloom.KitAudio(fr.eloane.kit.audio.desktop.DesktopAudio.open());
    }

    @Override
    public gloom.boot.DiskFetch.Ask diskAsk() {
        return gloom.host.DesktopAsk.INSTANCE;
    }

    @Override
    public Picture readPng(File file) {
        try {
            BufferedImage img = ImageIO.read(file);
            if (img == null) return null;
            int w = img.getWidth(), h = img.getHeight();
            return new Picture(w, h, img.getRGB(0, 0, w, h, null, 0, w));
        } catch (Exception e) {
            System.err.println("[Rebirth] PNG illisible : " + file + " (" + e + ")");
            return null;
        }
    }
}
