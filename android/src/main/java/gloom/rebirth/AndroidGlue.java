package gloom.rebirth;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;

import gloom.AudioBackend;
import gloom.KitAudio;

/**
 * Implémentation Android de {@link HostGlue}, trouvée par réflexion au démarrage de
 * {@link Rebirth} : le son du kit (AudioTrack), BitmapFactory pour les textures HD.
 */
public final class AndroidGlue implements HostGlue {

    @Override
    public AudioBackend createAudio() {
        return new KitAudio(fr.eloane.kit.audio.android.AndroidAudio.open());
    }

    @Override
    public Picture readPng(File file) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        o.inPremultiplied = false;
        Bitmap b = BitmapFactory.decodeFile(file.getAbsolutePath(), o);
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight();
        int[] argb = new int[w * h];
        b.getPixels(argb, 0, w, 0, 0, w, h);
        b.recycle();
        return new Picture(w, h, argb);
    }
}
