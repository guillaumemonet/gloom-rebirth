package gloom.rebirth;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Les ombres des lumières ponctuelles, « en 2,5D ».
 *
 * <p>Les niveaux de Gloom n'ont que des murs verticaux qui vont du sol au plafond, entre deux plans
 * horizontaux. Qu'un point soit éclairé par une lampe ne dépend donc, pour les murs, que de la vue
 * de dessus : le segment lampe → point coupe-t-il un mur ? Pour chaque lumière on range, par
 * direction (vue de dessus), la distance du premier mur : une ligne de {@link #BINS} texels. Le
 * shader compare la distance du point à cette valeur.</p>
 *
 * <p>Les monstres ont une hauteur : pour eux on range aussi, par direction, la distance du plus proche
 * et le haut de sa silhouette. Le shader calcule à quelle hauteur le rayon lampe → point passe à
 * cette distance ; en dessous du haut du monstre, le point est dans son ombre.</p>
 *
 * <p>Une ligne par lumière : R, V = distance du mur sur 16 bits, B = distance du monstre, A = haut
 * du monstre, le tout relatif au rayon de la lumière (et à {@link #TOP_RANGE} pour la hauteur).
 * Rien que de l'OpenGL ES 2 : une texture RGBA8 en {@code NEAREST}, remplie sur le CPU.</p>
 */
final class Shadows {

    /** Directions par lumière. */
    static final int BINS = 512;
    /** Hauteur maximale d'un monstre rangée dans le canal A (unités 3D). */
    static final float TOP_RANGE = LevelView.WALL_H * 1.5f;

    private static final double TWO_PI = Math.PI * 2;

    /** Un obstacle vertical sans épaisseur, de {@code (x0,z0)} à {@code (x1,z1)}. */
    record Segment(float x0, float z0, float x1, float z1) { }

    /** Un monstre : centre, demi-largeur, haut de la silhouette. */
    record Caster(float x, float z, float half, float top) { }

    final int rows;
    final ByteBuffer pixels;
    private final float[] wall = new float[BINS], caster = new float[BINS], top = new float[BINS];

    Shadows(int rows) {
        this.rows = rows;
        this.pixels = ByteBuffer.allocateDirect(BINS * rows * 4);
    }

    /** Calcule la ligne {@code row} pour une lumière en {@code (lx, lz)} de rayon {@code radius}. */
    void compute(int row, float lx, float lz, float radius, List<Segment> walls, List<Caster> casters) {
        java.util.Arrays.fill(wall, radius);
        java.util.Arrays.fill(caster, radius);
        java.util.Arrays.fill(top, 0f);
        for (Segment s : walls) segment(lx, lz, radius, s);
        for (Caster c : casters) caster(lx, lz, radius, c);
        int p = row * BINS * 4;
        for (int b = 0; b < BINS; b++) {
            int w = Math.min(65535, Math.round(wall[b] / radius * 65535f));
            pixels.put(p, (byte) (w >> 8));
            pixels.put(p + 1, (byte) w);
            pixels.put(p + 2, (byte) Math.min(255, Math.round(caster[b] / radius * 255f)));
            pixels.put(p + 3, (byte) Math.min(255, Math.round(top[b] / TOP_RANGE * 255f)));
            p += 4;
        }
    }

    /** Une ligne vide : rien ne fait d'ombre. */
    void clear(int row) {
        int p = row * BINS * 4;
        for (int b = 0; b < BINS; b++) {
            pixels.put(p, (byte) 255).put(p + 1, (byte) 255).put(p + 2, (byte) 255).put(p + 3, (byte) 0);
            p += 4;
        }
    }

    /** Direction du texel {@code b} : l'angle {@code atan2(dz, dx)}, de −π à π. */
    private static double angle(int b) {
        return (b + 0.5) / BINS * TWO_PI - Math.PI;
    }

    private static int bin(double a) {
        int b = (int) Math.floor((a + Math.PI) / TWO_PI * BINS);
        return Math.floorMod(b, BINS);
    }

    /** Range un mur dans les directions qu'il couvre, vu de la lumière. */
    private void segment(float lx, float lz, float radius, Segment s) {
        float ax = s.x0() - lx, az = s.z0() - lz, bx = s.x1() - lx, bz = s.z1() - lz;
        // trop loin : la distance du segment à la lumière dépasse le rayon
        float ex = bx - ax, ez = bz - az;
        float len2 = ex * ex + ez * ez;
        if (len2 < 1e-12f) return;
        float t = Math.max(0f, Math.min(1f, -(ax * ex + az * ez) / len2));
        float cx = ax + ex * t, cz = az + ez * t;
        if (cx * cx + cz * cz >= radius * radius) return;
        double a0 = Math.atan2(az, ax), a1 = Math.atan2(bz, bx);
        double span = a1 - a0;
        if (span > Math.PI) span -= TWO_PI;
        if (span < -Math.PI) span += TWO_PI;
        if (span < 0) {
            a0 = a1;
            span = -span;
        }
        int first = bin(a0), count = (int) Math.ceil(span / TWO_PI * BINS) + 1;
        for (int k = 0; k <= count; k++) {
            int b = (first + k) % BINS;
            double a = angle(b);
            float dx = (float) Math.cos(a), dz = (float) Math.sin(a);
            // rayon (dx, dz)·r = A + E·u : r = (A × E) / (D × E)
            float den = dx * ez - dz * ex;
            if (Math.abs(den) < 1e-9f) continue;
            float r = (ax * ez - az * ex) / den;
            float u = (ax * dz - az * dx) / den;
            if (r <= 0f || u < -0.001f || u > 1.001f) continue;
            if (r < wall[b]) wall[b] = r;
        }
    }

    /** Range un monstre : un disque vu de la lumière, au rayon de sa demi-largeur. */
    private void caster(float lx, float lz, float radius, Caster c) {
        float dx = c.x() - lx, dz = c.z() - lz;
        float d = (float) Math.sqrt(dx * dx + dz * dz);
        if (d <= c.half() * 0.5f || d - c.half() >= radius) return;    // lumière dans le monstre, ou trop loin
        double a = Math.atan2(dz, dx), half = Math.asin(Math.min(1f, c.half() / d));
        int first = bin(a - half), count = (int) Math.ceil(2 * half / TWO_PI * BINS);
        float near = Math.max(0.01f, d - c.half() * 0.5f);
        for (int k = 0; k <= count; k++) {
            int b = (first + k) % BINS;
            if (near < caster[b]) {
                caster[b] = near;
                top[b] = c.top();
            }
        }
    }
}
