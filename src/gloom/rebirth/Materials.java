package gloom.rebirth;

import java.nio.ByteBuffer;

/**
 * Des images du jeu ({@link LevelView.Image}) aux textures OpenGL : la couleur, et une normal map
 * tirée de la luminance (le clair est en saillie), avec dans son canal A l'intensité du reflet
 * (le clair et le métal brillent plus que le sombre).
 *
 * <p>Les textures sont rangées dans l'ordre d'OpenGL (première ligne : t = 0). Murs et sprites ont
 * t = 0 en bas : leurs lignes sont retournées ({@code flip}). Sol et plafond sont rangés par z, sans
 * retournement. Dans tous les cas la normal map est calculée sur l'ordre d'OpenGL : son axe Y suit
 * les t croissants, que la géométrie fait correspondre à sa bitangente.</p>
 */
final class Materials {

    /** Relief des textures d'origine (64 × 64) ; les textures HD, plus fines, en demandent moins. */
    static final float RELIEF = 2.2f, RELIEF_HD = 1.2f;

    private Materials() {
    }

    /** Les pixels dans l'ordre d'OpenGL. */
    private static int[] glOrder(LevelView.Image img, boolean flip) {
        if (!flip) return img.argb;
        int[] out = new int[img.argb.length];
        for (int row = 0; row < img.h; row++)
            System.arraycopy(img.argb, row * img.w, out, (img.h - 1 - row) * img.w, img.w);
        return out;
    }

    static Renderer.Tex colour(LevelView.Image img, boolean flip, boolean smooth, boolean repeat) {
        int[] px = glOrder(img, flip);
        ByteBuffer b = ByteBuffer.allocateDirect(px.length * 4);
        for (int c : px) b.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
        b.flip();
        return new Renderer.Tex(img.w, img.h, b, smooth, repeat);
    }

    static Renderer.Tex normals(LevelView.Image img, boolean flip, boolean smooth, float strength) {
        int[] px = glOrder(img, flip);
        int w = img.w, h = img.h;
        float[] height = new float[w * h];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            height[i] = c >>> 24 == 0 ? 0f : lum(c);
        }
        ByteBuffer b = ByteBuffer.allocateDirect(w * h * 4);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                float du = height[y * w + (x + 1) % w] - height[y * w + (x + w - 1) % w];
                float dv = height[((y + 1) % h) * w + x] - height[((y + h - 1) % h) * w + x];
                float nx = -du * strength, ny = -dv * strength, nz = 1f;
                float l = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
                float lum = height[y * w + x];
                float spec = Math.min(1f, 0.12f + 0.85f * lum * lum);
                b.put(unit(nx / l)).put(unit(ny / l)).put(unit(nz / l)).put((byte) Math.round(spec * 255f));
            }
        }
        b.flip();
        return new Renderer.Tex(w, h, b, smooth, true);
    }

    private static float lum(int c) {
        return (0.30f * ((c >> 16) & 255) + 0.59f * ((c >> 8) & 255) + 0.11f * (c & 255)) / 255f;
    }

    private static byte unit(float v) {
        return (byte) Math.round((v * 0.5f + 0.5f) * 255f);
    }
}
