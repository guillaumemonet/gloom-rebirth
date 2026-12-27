package gloom.rebirth;

import gloom.engine.Door;
import gloom.engine.Palettes;
import gloom.engine.RotPoly;
import gloom.engine.TexRef;
import gloom.engine.World;
import gloom.engine.Zone;
import gloom.res.AnimSet;
import gloom.res.LevelMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ce que la 3D lit du moteur : les murs du niveau tels que le rendu 2D les dessine, et les images
 * (textures, sprites, sol, plafond) en couleurs.
 *
 * <p>Les murs suivent les règles du rendu d'origine : un polygone a huit emplacements de texture
 * qui se succèdent le long du mur, répétés selon son échelle {@code sc} ; une porte qui coulisse
 * ne montre que la partie sortie de son logement ({@code open}). Les polygones tournants s'ajoutent
 * à ceux de la grille.</p>
 *
 * <p>Repère de la 3D : X = −x Gloom (le repère de Gloom est gaucher), Z = z Gloom, Y vers le haut,
 * une unité 3D = 64 unités Gloom ; le sol est à 0 et le plafond à {@link #WALL_H}.</p>
 */
public final class LevelView {

    static final float S = 1f / 64f;
    static final float WALL_H = 256f * S;

    private LevelView() {
    }

    // ------------------------------------------------------------------ murs

    /** Un morceau de mur d'une seule texture, en coordonnées 3D, avec ses u de début et de fin. */
    record Piece(int tex, float x0, float z0, float x1, float z1, float u0, float u1) { }

    /** Les polygones à dessiner : ceux de la grille, puis ceux des polygones tournants actifs. */
    static Collection<Zone> zones() {
        Set<Zone> out = new LinkedHashSet<>();
        LevelMap m = World.map;
        for (int idx = 0; idx < 32 * 32; idx++) {
            int n = m.cell(idx, 0);
            if (n < 0) continue;
            int off = m.cell(idx, 1) & 0xffff;
            for (int k = 0; k <= n; k++) out.add(World.zones[m.polyRef(off + k)]);
        }
        for (RotPoly rp = World.rotpolys.first(); rp != null; rp = World.rotpolys.next(rp))
            for (int i = 0; i < rp.num; i++) out.add(World.zones[rp.first + i]);
        return out;
    }

    /** Les polygones qui sont des portes en mouvement (déjà ouverts ou fermés, ils n'y sont plus). */
    static Set<Zone> movingDoors() {
        Set<Zone> s = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Door d = World.doors.first(); d != null; d = World.doors.next(d)) s.add(d.zone);
        return s;
    }

    /**
     * Coupe le polygone en morceaux d'une texture. Le rendu 2D prend la fraction {@code f} du mur
     * (0 à $7fff, de l'extrémité gauche à la droite) et en tire {@code d0} : {@code sc × f} si
     * {@code sc > 0}, sinon {@code (2f) >> −sc} ; la partie entière de {@code d0} (16.16) choisit
     * l'emplacement de texture, sa partie fractionnaire la colonne. Seules les fractions
     * {@code f ≥ open} sont dessinées.
     */
    static void pieces(Zone z, List<Piece> out) {
        if (z.open < 0) return;
        double f0 = (z.open & 0xffff) / 32768.0;
        if (f0 >= 1) return;
        double lx = z.lx, lz = z.lz, rx = z.rx, rz = z.rz;
        double reps = z.sc > 0 ? z.sc * 0.5 : 1.0 / (1 << Math.min(30, -z.sc));
        double u = f0 * reps, uEnd = reps;
        while (u < uEnd - 1e-9) {
            double next = Math.min(uEnd, Math.floor(u) + 1);
            int slot = (int) Math.floor(u) & 7;
            int tex = z.t[slot] & 0xff;
            double fa = u / reps, fb = next / reps;
            float ax = (float) (-(lx + (rx - lx) * fa) * S), az = (float) ((lz + (rz - lz) * fa) * S);
            float bx = (float) (-(lx + (rx - lx) * fb) * S), bz = (float) ((lz + (rz - lz) * fb) * S);
            double base = Math.floor(u);
            out.add(new Piece(tex, ax, az, bx, bz, (float) (u - base), (float) (next - base)));
            u = next;
        }
    }

    /** Empreinte des murs : positions, ouverture, textures et images courantes des textures animées. */
    static long wallsHash() {
        long h = 1469598103934665603L;
        for (Zone z : zones()) {
            h = (h ^ z.lx) * 1099511628211L;
            h = (h ^ z.lz) * 1099511628211L;
            h = (h ^ z.rx) * 1099511628211L;
            h = (h ^ z.rz) * 1099511628211L;
            h = (h ^ z.open) * 1099511628211L;
            for (int i = 0; i < 8; i++) {
                int t = z.t[i] & 0xff;
                h = (h ^ t) * 1099511628211L;
                h = (h ^ System.identityHashCode(World.texture(t))) * 1099511628211L;
            }
        }
        return h;
    }

    // ------------------------------------------------------------------ couleurs

    /** Couleur 24 bits de l'index de palette global {@code i}, en pleine lumière. */
    static int rgb(int i) {
        int c = Palettes.NORMAL.color(0, i & 0xff) & 0x0fff;
        return ((c >> 8) & 15) * 17 << 16 | ((c >> 4) & 15) * 17 << 8 | (c & 15) * 17;
    }

    /** Une image RGBA, ligne du haut d'abord, et ce qu'on en a appris. */
    public static final class Image {
        public final int w, h;
        public final int[] argb;
        /** Au moins une colonne ajourée (texture de mur) : ses texels 0 sont des trous. */
        boolean holed;
        /** Part de pixels très clairs (lampes, écrans) et leur couleur moyenne. */
        float brightShare;
        final float[] brightColour = new float[3];

        public Image(int w, int h) {
            this.w = w;
            this.h = h;
            this.argb = new int[w * h];
        }
    }

    /** Texture de mur : 64 colonnes de 65 octets (en-tête, puis 64 texels du haut vers le bas). */
    public static Image wall(TexRef t) {
        Image img = new Image(64, 64);
        byte[] d = t.data();
        for (int col = 0; col < 64; col++) {
            int o = t.off() + col * 65;
            boolean holedCol = at(d, o) != 0;
            if (holedCol) img.holed = true;
            for (int row = 0; row < 64; row++) {
                int ti = at(d, o + 1 + row);
                if (holedCol && ti == 0) continue;
                img.argb[row * 64 + col] = 0xff000000 | rgb(ti);
            }
        }
        brightness(img);
        return img;
    }

    /** Tuile de sol ou de plafond : 128 × 128 octets, rangés par x puis z. */
    public static Image tile(byte[] tile) {
        Image img = new Image(128, 128);
        for (int x = 0; x < 128; x++)
            for (int z = 0; z < 128; z++) img.argb[z * 128 + x] = 0xff000000 | rgb(at(tile, x * 128 + z));
        return img;
    }

    /** Image de sprite (pixels en colonnes, 0 = transparent). */
    static Image sprite(AnimSet.Frame f) {
        int w = f.w & 0xffff, h = f.h & 0xffff;
        Image img = new Image(w, h);
        for (int col = 0; col < w; col++)
            for (int row = 0; row < h; row++) {
                int pi = f.px(col * h + row);
                if (pi != 0) img.argb[row * w + col] = 0xff000000 | rgb(pi);
            }
        return img;
    }

    private static void brightness(Image img) {
        long r = 0, g = 0, b = 0;
        int n = 0;
        for (int c : img.argb) {
            if (c >>> 24 == 0) continue;
            int cr = (c >> 16) & 255, cg = (c >> 8) & 255, cb = c & 255;
            if (0.30f * cr + 0.59f * cg + 0.11f * cb > 165) {
                r += cr;
                g += cg;
                b += cb;
                n++;
            }
        }
        img.brightShare = n / (float) img.argb.length;
        if (n > 0) {
            img.brightColour[0] = r / (n * 255f);
            img.brightColour[1] = g / (n * 255f);
            img.brightColour[2] = b / (n * 255f);
        }
    }

    private static int at(byte[] d, int i) {
        return i >= 0 && i < d.length ? d[i] & 0xff : 0;
    }

    // ------------------------------------------------------------------ animations

    /** Pour les textures HD : l'emplacement d'origine de chaque image d'une texture animée. */
    public static Map<TexRef, Integer> animSlots() {
        Map<TexRef, Integer> m = new IdentityHashMap<>();
        LevelMap map = World.map;
        for (int o = map.anim; ; o += 8) {
            int n = map.u16(o);
            if (n == 0) break;
            int first = map.u16(o + 2);
            for (int k = 0; k < n; k++) m.put(World.texture(first + k), first + k);
        }
        return m;
    }

    /** Les textures utilisées par les murs du niveau. */
    public static List<Integer> usedTextures() {
        Set<Integer> s = new LinkedHashSet<>();
        List<Piece> tmp = new ArrayList<>();
        for (Zone z : zones()) {
            tmp.clear();
            pieces(z, tmp);
            for (Piece p : tmp) s.add(p.tex());
        }
        return new ArrayList<>(s);
    }
}
