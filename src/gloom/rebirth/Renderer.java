package gloom.rebirth;

import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.RenderTarget;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Le dessin OpenGL de la vue 3D, sur le mode 3D du kit (OpenGL 2.1 sur PC, OpenGL ES 2.0 sur
 * Android).
 *
 * <p>Éclairage par pixel, en linéaire : une lumière ambiante assombrie dans les recoins (occlusion
 * tirée de la distance aux murs), puis chaque lumière ponctuelle (lampes du niveau, torche, flamme
 * du tir, balles) avec son atténuation, son ombre ({@link Shadows}), le relief des textures (normal
 * maps tirées de leur luminance) et un reflet spéculaire. Les textures lumineuses émettent leur
 * propre lumière. Ensuite le brouillard, un tone mapping filmique, puis le bloom (extraction, flou
 * à 9 points en deux passes, ajout) et la surimpression 2D (arme, panneau, textes).</p>
 *
 * <p>{@link Rebirth} remplit une {@link Scene} à chaque pas du jeu ; ce rendu la dessine à chaque
 * image, la caméra glissant d'un pas à l'autre.</p>
 */
final class Renderer {

    /** Lumières ponctuelles d'une image : lampes du niveau, torche, flamme du tir, balles. */
    static final int MAX_LIGHTS = 24;
    /** Lignes de la texture d'ombres (une par lumière qui projette une ombre). */
    static final int SHADOW_ROWS = 32;

    private static final float NEAR = 0.05f, FAR = 400f;
    private static final float GORE_BIAS = 3e-4f;
    private static final float[] BACKGROUND = {0.0f, 0.0f, 0.0f};
    private static final float[] FOG_COLOUR = {0.012f, 0.012f, 0.02f};
    private static final int STRIDE = 11 * 4;

    // ------------------------------------------------------------------ ce que le jeu remplit

    /** Pixels d'une texture, dans l'ordre d'OpenGL : la première ligne est t = 0. */
    static final class Tex {
        final int w, h;
        final ByteBuffer rgba;
        /** Filtrage lissé avec mipmaps (textures HD) ; sinon pixels nets. */
        final boolean smooth;
        /** Répétée (murs, sol) ; sinon bornée (sprites, toujours sûr en OpenGL ES 2). */
        final boolean repeat;
        int id, gen = -1;

        Tex(int w, int h, ByteBuffer rgba, boolean smooth, boolean repeat) {
            this.w = w;
            this.h = h;
            this.rgba = rgba;
            this.smooth = smooth;
            this.repeat = repeat;
        }
    }

    /** Une texture et ce qui en fait une matière : relief et reflets, lumière propre. */
    static final class Material {
        final Tex colour;
        /** Normales (RVB) et intensité du reflet (A) ; null = surface lisse. */
        final Tex normal;
        /** Les pixels clairs émettent leur propre lumière (lampes, écrans). */
        final float emissive;
        /** Ajourée : ses texels transparents sont des trous. */
        final boolean cut;

        Material(Tex colour, Tex normal, float emissive, boolean cut) {
            this.colour = colour;
            this.normal = normal;
            this.emissive = emissive;
            this.cut = cut;
        }
    }

    /** Ombrage ambiant : aucun, sol ou plafond (distance aux murs), mur (coins et arêtes). */
    static final int AO_NONE = 0, AO_FLAT = 1, AO_WALL = 2;

    /** Des triangles d'une même matière : x, y, z, normale, tangente, u, v par sommet. */
    static final class Batch {
        final Material mat;
        final float[] v;
        final int ao;
        final boolean lit;
        int vbo, gen = -1;

        Batch(Material mat, float[] v, int ao, boolean lit) {
            this.mat = mat;
            this.v = v;
            this.ao = ao;
            this.lit = lit;
        }
    }

    /** Un billboard face caméra, centré en (x, y, z). */
    static final class Sprite {
        Tex tex;
        float x, y, z, w, h;
        /** {@link #NORM}, {@link #TRANS}, {@link #INVS} ou {@link #GLOW} (balles, étincelles). */
        int mode;
        /** Son jumeau « rayons X » de la vision thermique. */
        boolean thermo;
    }

    static final int NORM = 0, TRANS = 1, INVS = 2, GLOW = 3;

    static final class Light {
        float x, y, z, r, g, b, radius;
        /** Cône (torche) : direction horizontale et cosinus du bord ; {@code cos < -1} = dans tous les sens. */
        float dx, dz, cos = -2f;
        /** Ligne de la texture d'ombres, ou −1 : pas d'ombre. */
        int shadowRow = -1;

        Light set(float x, float y, float z, float r, float g, float b, float radius) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.r = r;
            this.g = g;
            this.b = b;
            this.radius = radius;
            return this;
        }

        boolean on() {
            return r + g + b > 0f;
        }
    }

    /** Une image de la vue 3D, telle que le jeu l'a laissée au dernier pas. */
    static final class Scene {
        /** Caméra au pas précédent et à ce pas : x, z, angle (radians), hauteur de l'œil. */
        final float[] before = new float[4], now = new float[4];
        float fovY = 100f;
        final List<Batch> walls = new ArrayList<>(), planes = new ArrayList<>(), gore = new ArrayList<>();
        final List<Sprite> sprites = new ArrayList<>();
        /** Gouttes de sang : x, y, z, r, g, b. */
        float[] blood = new float[0];
        int bloodCount;
        float bloodHalf;
        final List<Light> lights = new ArrayList<>();
        float ambient = 0.16f;
        /** Ombres : une ligne de {@link Shadows#BINS} texels par lumière ; {@code shadowRev} change à chaque calcul. */
        Shadows shadows;
        int shadowRev;
        /** Distance aux murs vue de dessus (octets, 0 = contre un mur), pour l'ombrage ambiant. */
        byte[] ao;
        int aoW, aoH, aoRev;
        /** Origine (coin) et taille d'un texel de {@link #ao}, en unités 3D. */
        float aoX, aoZ, aoCell;
        /** Surimpression (arme, panneau, textes), ARGB du haut vers le bas, sur toute l'image. */
        int[] overlay;
        int overlayW, overlayH, overlayRev;
        /** Voile rouge (coups, mort) : son opacité. */
        float red;
        /** Téléport, sortie : taille des blocs de pixels de l'original (pixels d'un écran de 240 lignes), 0 = aucun. */
        int pixel;
        boolean fog = true, bloom = true, shadowsOn = true, relief = true;
        float exposure = 1.1f;
        float bloomIntensity = 0.9f, bloomExposure = 2.4f, bloomDownsample = 2f;
    }

    // ------------------------------------------------------------------ état OpenGL

    private int gen;
    private int lit, colour, extract, blur, composite, image, fill;
    private int quad, stream, bloodStream;
    private FloatBuffer streamData = floats(4096), bloodData = floats(4096);
    private final List<Integer> deadTextures = new ArrayList<>(), deadBuffers = new ArrayList<>();
    private final RenderTarget sceneTarget = new RenderTarget(), bloomA = new RenderTarget(),
            bloomB = new RenderTarget();
    private Tex overlayTex;
    private int overlayRev = -1;
    private ByteBuffer overlayBytes;
    private int shadowTex, shadowRev = -1, aoTex, aoRev = -1, aoTexW, aoTexH;
    private ByteBuffer aoBytes;
    private final Tex flatNormal = solid(0x8080ff00), white = solid(0xffffffff);

    // uniformes du programme éclairé
    private int uMvp, uBias, uTex, uNormalMap, uShadow, uAo, uColor, uAmbient, uLit, uCut, uEmissive, uRelief,
            uAoMode, uAoMap, uLights, uEye, uFwd, uFogColor, uFog, uExposure, uShadowsOn, uWallH, uTopRange;
    private final int[] uLightPos = new int[MAX_LIGHTS], uLightCol = new int[MAX_LIGHTS],
            uLightSpot = new int[MAX_LIGHTS];

    private final float[] mvp = new float[16];
    private final float[] eye = new float[3], fwd = new float[3], right = new float[3];

    /** Le contexte est neuf : tout ce qui avait un identifiant le reperd. */
    void glInit(Gl gl) {
        gen++;
        deadTextures.clear();
        deadBuffers.clear();
        sceneTarget.forget();
        bloomA.forget();
        bloomB.forget();
        overlayTex = null;
        overlayRev = -1;
        shadowTex = 0;
        shadowRev = -1;
        aoTex = 0;
        aoRev = -1;
        lit = gl.program(LIT_VS, LIT_FS, "aPos", "aNormal", "aTangent", "aUv");
        colour = gl.program(COLOUR_VS, COLOUR_FS, "aPos", "aColor");
        extract = gl.program(POST_VS, EXTRACT_FS, "aPos");
        blur = gl.program(POST_VS, BLUR_FS, "aPos");
        composite = gl.program(POST_VS, COMPOSITE_FS, "aPos");
        image = gl.program(POST_VS, IMAGE_FS, "aPos");
        fill = gl.program(POST_VS, FILL_FS, "aPos");
        uMvp = gl.glGetUniformLocation(lit, "uMvp");
        uBias = gl.glGetUniformLocation(lit, "uBias");
        uTex = gl.glGetUniformLocation(lit, "uTex");
        uNormalMap = gl.glGetUniformLocation(lit, "uNormalMap");
        uShadow = gl.glGetUniformLocation(lit, "uShadow");
        uAo = gl.glGetUniformLocation(lit, "uAo");
        uColor = gl.glGetUniformLocation(lit, "uColor");
        uAmbient = gl.glGetUniformLocation(lit, "uAmbient");
        uLit = gl.glGetUniformLocation(lit, "uLit");
        uCut = gl.glGetUniformLocation(lit, "uCut");
        uEmissive = gl.glGetUniformLocation(lit, "uEmissive");
        uRelief = gl.glGetUniformLocation(lit, "uRelief");
        uAoMode = gl.glGetUniformLocation(lit, "uAoMode");
        uAoMap = gl.glGetUniformLocation(lit, "uAoMap");
        uLights = gl.glGetUniformLocation(lit, "uLights");
        uEye = gl.glGetUniformLocation(lit, "uEye");
        uFwd = gl.glGetUniformLocation(lit, "uFwd");
        uFogColor = gl.glGetUniformLocation(lit, "uFogColor");
        uFog = gl.glGetUniformLocation(lit, "uFog");
        uExposure = gl.glGetUniformLocation(lit, "uExposure");
        uShadowsOn = gl.glGetUniformLocation(lit, "uShadowsOn");
        uWallH = gl.glGetUniformLocation(lit, "uWallH");
        uTopRange = gl.glGetUniformLocation(lit, "uTopRange");
        for (int i = 0; i < MAX_LIGHTS; i++) {
            uLightPos[i] = gl.glGetUniformLocation(lit, "uLightPos[" + i + "]");
            uLightCol[i] = gl.glGetUniformLocation(lit, "uLightCol[" + i + "]");
            uLightSpot[i] = gl.glGetUniformLocation(lit, "uLightSpot[" + i + "]");
        }
        quad = gl.glGenBuffer();
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, quad);
        FloatBuffer q = floats(8);
        q.put(new float[] {-1, -1, 1, -1, -1, 1, 1, 1}).flip();
        gl.glBufferData(Gl.GL_ARRAY_BUFFER, q, Gl.GL_STATIC_DRAW);
        stream = gl.glGenBuffer();
        bloodStream = gl.glGenBuffer();
    }

    /** Une texture qui ne servira plus : libérée à la prochaine image. */
    void dispose(Tex t) {
        if (t != null && t.gen == gen && t.id != 0) deadTextures.add(t.id);
        if (t != null) t.gen = -1;
    }

    void dispose(Material m) {
        if (m == null) return;
        dispose(m.colour);
        dispose(m.normal);
    }

    void dispose(Batch b) {
        if (b != null && b.gen == gen && b.vbo != 0) deadBuffers.add(b.vbo);
        if (b != null) b.gen = -1;
    }

    // ------------------------------------------------------------------ une image

    /**
     * @param t      où en est l'image entre le pas précédent (0) et le dernier (1)
     * @param aspect largeur / hauteur de l'image à l'écran
     */
    void render(Gl gl, int w, int h, Scene s, float aspect, double t) {
        for (int id : deadTextures) gl.glDeleteTexture(id);
        for (int id : deadBuffers) gl.glDeleteBuffer(id);
        deadTextures.clear();
        deadBuffers.clear();
        int kit = gl.glGetInteger(Gl.GL_FRAMEBUFFER_BINDING);

        camera(s, t);
        float[] proj = perspective(s.fovY, aspect, NEAR, FAR);
        float[] view = lookAt(eye[0], eye[1], eye[2], eye[0] + fwd[0], eye[1], eye[2] + fwd[2]);
        multiply(proj, view, mvp);

        boolean post = s.bloom || s.pixel >= 2;
        if (post) sceneTarget.bind(gl, w, h);
        gl.glViewport(0, 0, w, h);
        gl.glClearColor(BACKGROUND[0], BACKGROUND[1], BACKGROUND[2], 1f);
        gl.glClear(Gl.GL_COLOR_BUFFER_BIT | Gl.GL_DEPTH_BUFFER_BIT);
        drawWorld(gl, s);

        gl.glDisable(Gl.GL_DEPTH_TEST);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_BLEND);
        if (post) bloom(gl, s, w, h, kit);
        drawOverlay(gl, s);
        if (s.red > 0f) {
            gl.glEnable(Gl.GL_BLEND);
            gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
            gl.glUseProgram(fill);
            gl.glUniform4f(gl.glGetUniformLocation(fill, "uColor"), 0.75f, 0f, 0f, s.red);
            drawQuad(gl);
            gl.glDisable(Gl.GL_BLEND);
        }
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, 0);
        gl.glActiveTexture(Gl.GL_TEXTURE0);
        gl.glUseProgram(0);
    }

    /** La caméra entre deux pas : position, hauteur et angle glissent (au plus court pour l'angle). */
    private void camera(Scene s, double t) {
        float[] a = s.before, b = s.now;
        float x = (float) (a[0] + (b[0] - a[0]) * t), z = (float) (a[1] + (b[1] - a[1]) * t);
        double d = Math.IEEEremainder(b[2] - a[2], Math.PI * 2);
        double th = a[2] + d * t;
        eye[0] = x;
        eye[1] = (float) (a[3] + (b[3] - a[3]) * t);
        eye[2] = z;
        fwd[0] = (float) -Math.sin(th);
        fwd[1] = 0f;
        fwd[2] = (float) Math.cos(th);
        // droite de l'écran = avant × haut
        right[0] = -fwd[2];
        right[1] = 0f;
        right[2] = fwd[0];
    }

    private void drawWorld(Gl gl, Scene s) {
        gl.glEnable(Gl.GL_DEPTH_TEST);
        gl.glDepthFunc(Gl.GL_LEQUAL);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_CULL_FACE);              // les murs se voient des deux côtés
        gl.glDisable(Gl.GL_BLEND);
        gl.glUseProgram(lit);
        gl.glUniformMatrix4fv(uMvp, mvp);
        gl.glUniform1i(uTex, 0);
        gl.glUniform1i(uNormalMap, 1);
        gl.glUniform1i(uShadow, 2);
        gl.glUniform1i(uAo, 3);
        gl.glUniform3f(uEye, eye[0], eye[1], eye[2]);
        gl.glUniform3f(uFwd, fwd[0], fwd[1], fwd[2]);
        gl.glUniform3f(uFogColor, FOG_COLOUR[0], FOG_COLOUR[1], FOG_COLOUR[2]);
        gl.glUniform1f(uFog, s.fog ? 1f : 0f);
        gl.glUniform1f(uExposure, s.exposure);
        gl.glUniform1f(uWallH, LevelView.WALL_H);
        gl.glUniform1f(uTopRange, Shadows.TOP_RANGE);
        boolean shadows = s.shadowsOn && s.shadows != null;
        gl.glUniform1f(uShadowsOn, shadows ? 1f : 0f);
        int n = 0;
        for (Light l : s.lights) {
            if (n == MAX_LIGHTS) break;
            if (!l.on()) continue;
            float row = shadows && l.shadowRow >= 0 ? (l.shadowRow + 0.5f) / SHADOW_ROWS : -1f;
            gl.glUniform4f(uLightPos[n], l.x, l.y, l.z, l.radius);
            gl.glUniform4f(uLightCol[n], l.r, l.g, l.b, row);
            gl.glUniform4f(uLightSpot[n], l.dx, 0f, l.dz, l.cos);
            n++;
        }
        gl.glUniform1i(uLights, n);

        gl.glActiveTexture(Gl.GL_TEXTURE2);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, shadowTexture(gl, s));
        gl.glActiveTexture(Gl.GL_TEXTURE0 + 3);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, aoTexture(gl, s));
        gl.glUniform4f(uAoMap, s.aoX, s.aoZ, s.aoW > 0 ? 1f / (s.aoW * s.aoCell) : 0f,
                s.aoH > 0 ? 1f / (s.aoH * s.aoCell) : 0f);
        gl.glUniform1f(uRelief, s.relief ? 1f : 0f);

        for (Batch b : s.walls) drawBatch(gl, s, b, 0f);
        for (Batch b : s.planes) drawBatch(gl, s, b, 0f);
        for (Batch b : s.gore) drawBatch(gl, s, b, GORE_BIAS);
        gl.glUniform1f(uBias, 0f);
        gl.glUniform1f(uAoMode, AO_NONE);

        // les sprites : quatre coins face caméra, rangés à la suite dans le buffer de flux
        List<Sprite> sprites = s.sprites;
        FloatBuffer f = stream(sprites.size() * 6 * 11);
        for (Sprite sp : sprites) {
            float hw = sp.w / 2f, hh = sp.h / 2f;
            float nx = -fwd[0], nz = -fwd[2];
            float x0 = sp.x - right[0] * hw, z0 = sp.z - right[2] * hw;
            float x1 = sp.x + right[0] * hw, z1 = sp.z + right[2] * hw;
            float y0 = sp.y - hh, y1 = sp.y + hh;
            vertex(f, x0, y0, z0, nx, nz, 0, 0);
            vertex(f, x1, y0, z1, nx, nz, 1, 0);
            vertex(f, x1, y1, z1, nx, nz, 1, 1);
            vertex(f, x0, y0, z0, nx, nz, 0, 0);
            vertex(f, x1, y1, z1, nx, nz, 1, 1);
            vertex(f, x0, y1, z0, nx, nz, 0, 1);
        }
        f.flip();
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, stream);
        gl.glBufferData(Gl.GL_ARRAY_BUFFER, f, Gl.GL_STREAM_DRAW);
        litAttributes(gl);
        normalMap(gl, null);
        // opaques d'abord
        for (int i = 0; i < sprites.size(); i++) {
            Sprite sp = sprites.get(i);
            if (sp.mode != NORM) continue;
            material(gl, sp.tex, 1f, 1f, 1f, 1f, true, s.ambient * 1.6f, 0.5f, 0f);
            gl.glDrawArrays(Gl.GL_TRIANGLES, i * 6, 6);
        }

        drawBlood(gl, s);

        // transparents et lumineux : du plus loin au plus près, sans écrire la profondeur
        List<int[]> order = new ArrayList<>();
        for (int i = 0; i < sprites.size(); i++) {
            Sprite sp = sprites.get(i);
            float dx = sp.x - eye[0], dz = sp.z - eye[2];
            int dist = (int) ((dx * dx + dz * dz) * 1000f);
            if (sp.mode != NORM) order.add(new int[] {dist, i, 0});
            if (sp.thermo) order.add(new int[] {dist, i, 1});
        }
        if (order.isEmpty()) return;
        order.sort((a, b) -> Integer.compare(b[0], a[0]));
        gl.glUseProgram(lit);
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, stream);
        litAttributes(gl);
        gl.glDepthMask(false);
        for (int[] o : order) {
            Sprite sp = sprites.get(o[1]);
            if (o[2] == 1) {
                // vision thermique : seulement là où le sprite est caché, en n'en gardant que le bleu
                gl.glDisable(Gl.GL_BLEND);
                gl.glDepthFunc(Gl.GL_GREATER);
                material(gl, sp.tex, 0f, 0f, 1f, 1f, false, 0f, 0.5f, 0f);
            } else {
                gl.glEnable(Gl.GL_BLEND);
                gl.glDepthFunc(Gl.GL_LEQUAL);
                switch (sp.mode) {
                    case TRANS -> {
                        gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
                        material(gl, sp.tex, 1f, 1f, 1f, 0.5f, true, s.ambient * 1.6f, 0.05f, 0f);
                    }
                    case GLOW -> {
                        gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE);   // s'ajoute : de la lumière
                        material(gl, sp.tex, 2.2f, 2.2f, 2.2f, 1f, false, 0f, 0.05f, 0f);
                    }
                    default -> {
                        gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
                        material(gl, sp.tex, 0f, 0f, 0f, 0.5f, false, 0f, 0.05f, 0f);   // fond / 2
                    }
                }
            }
            gl.glDrawArrays(Gl.GL_TRIANGLES, o[1] * 6, 6);
        }
        gl.glDepthFunc(Gl.GL_LEQUAL);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_BLEND);
    }

    private void drawBatch(Gl gl, Scene s, Batch b, float bias) {
        if (b.v.length == 0) return;
        if (b.gen != gen) {
            b.vbo = gl.glGenBuffer();
            gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, b.vbo);
            FloatBuffer data = floats(b.v.length);
            data.put(b.v).flip();
            gl.glBufferData(Gl.GL_ARRAY_BUFFER, data, Gl.GL_STATIC_DRAW);
            b.gen = gen;
        }
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, b.vbo);
        litAttributes(gl);
        gl.glUniform1f(uBias, bias);
        gl.glUniform1f(uAoMode, s.ao != null ? b.ao : AO_NONE);
        normalMap(gl, b.mat.normal);
        material(gl, b.mat.colour, 1f, 1f, 1f, 1f, b.lit, s.ambient, b.mat.cut ? 0.5f : 0f, b.mat.emissive);
        gl.glDrawArrays(Gl.GL_TRIANGLES, 0, b.v.length / 11);
    }

    private void normalMap(Gl gl, Tex n) {
        gl.glActiveTexture(Gl.GL_TEXTURE1);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture(gl, n != null ? n : flatNormal));
        gl.glActiveTexture(Gl.GL_TEXTURE0);
    }

    private void material(Gl gl, Tex tex, float r, float g, float b, float a, boolean lighted, float ambient,
            float cut, float emissive) {
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture(gl, tex != null ? tex : white));
        gl.glUniform4f(uColor, r, g, b, a);
        gl.glUniform1f(uLit, lighted ? 1f : 0f);
        gl.glUniform1f(uAmbient, ambient);
        gl.glUniform1f(uCut, cut);
        gl.glUniform1f(uEmissive, emissive);
    }

    private void litAttributes(Gl gl) {
        for (int i = 0; i < 4; i++) gl.glEnableVertexAttribArray(i);
        gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, STRIDE, 0);
        gl.glVertexAttribPointer(1, 3, Gl.GL_FLOAT, false, STRIDE, 12);
        gl.glVertexAttribPointer(2, 3, Gl.GL_FLOAT, false, STRIDE, 24);
        gl.glVertexAttribPointer(3, 2, Gl.GL_FLOAT, false, STRIDE, 36);
    }

    /** La texture d'ombres, renvoyée quand le jeu l'a recalculée. */
    private int shadowTexture(Gl gl, Scene s) {
        if (shadowTex == 0) {
            shadowTex = gl.glGenTexture();
            gl.glBindTexture(Gl.GL_TEXTURE_2D, shadowTex);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_S, Gl.GL_REPEAT);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_T, Gl.GL_CLAMP_TO_EDGE);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_NEAREST);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_NEAREST);
            gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, 1);
            gl.glTexImage2D(Gl.GL_TEXTURE_2D, 0, Gl.GL_RGBA, Shadows.BINS, SHADOW_ROWS, 0, Gl.GL_RGBA,
                    Gl.GL_UNSIGNED_BYTE, null);
        }
        gl.glBindTexture(Gl.GL_TEXTURE_2D, shadowTex);
        if (s.shadows != null && s.shadowRev != shadowRev) {
            shadowRev = s.shadowRev;
            gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, 1);
            s.shadows.pixels.rewind();
            gl.glTexSubImage2D(Gl.GL_TEXTURE_2D, 0, 0, 0, Shadows.BINS, SHADOW_ROWS, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE,
                    s.shadows.pixels);
        }
        return shadowTex;
    }

    /** La distance aux murs (vue de dessus), lissée : elle donne l'ombrage des recoins. */
    private int aoTexture(Gl gl, Scene s) {
        if (s.ao == null) return texture(gl, white);
        if (aoTex == 0 || aoTexW != s.aoW || aoTexH != s.aoH) {
            if (aoTex != 0) gl.glDeleteTexture(aoTex);
            aoTex = gl.glGenTexture();
            aoTexW = s.aoW;
            aoTexH = s.aoH;
            aoRev = -1;
            gl.glBindTexture(Gl.GL_TEXTURE_2D, aoTex);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_S, Gl.GL_CLAMP_TO_EDGE);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_T, Gl.GL_CLAMP_TO_EDGE);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_LINEAR);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_LINEAR);
            aoBytes = ByteBuffer.allocateDirect(s.aoW * s.aoH * 4);
        }
        gl.glBindTexture(Gl.GL_TEXTURE_2D, aoTex);
        if (aoRev != s.aoRev) {
            aoRev = s.aoRev;
            ByteBuffer b = aoBytes;
            b.clear();
            for (byte v : s.ao) b.put(v).put(v).put(v).put((byte) 255);
            b.flip();
            gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, 1);
            gl.glTexImage2D(Gl.GL_TEXTURE_2D, 0, Gl.GL_RGBA, s.aoW, s.aoH, 0, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, b);
        }
        return aoTex;
    }

    /** Les gouttes de sang : un carré face caméra chacune, coloré, sans texture. */
    private void drawBlood(Gl gl, Scene s) {
        if (s.bloodCount == 0) return;
        int need = s.bloodCount * 6 * 7;
        if (bloodData.capacity() < need) bloodData = floats(need);
        FloatBuffer f = bloodData;
        f.clear();
        float hx = right[0] * s.bloodHalf, hz = right[2] * s.bloodHalf, hy = s.bloodHalf;
        for (int i = 0; i < s.bloodCount; i++) {
            float[] d = s.blood;
            float x = d[i * 6], y = d[i * 6 + 1], z = d[i * 6 + 2];
            float r = d[i * 6 + 3], g = d[i * 6 + 4], b = d[i * 6 + 5];
            float[][] c = {{x - hx, y - hy, z - hz}, {x + hx, y - hy, z + hz}, {x + hx, y + hy, z + hz},
                    {x - hx, y - hy, z - hz}, {x + hx, y + hy, z + hz}, {x - hx, y + hy, z - hz}};
            for (float[] p : c) f.put(p[0]).put(p[1]).put(p[2]).put(r).put(g).put(b).put(1f);
        }
        f.flip();
        gl.glUseProgram(colour);
        gl.glUniformMatrix4fv(gl.glGetUniformLocation(colour, "uMvp"), mvp);
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, bloodStream);
        gl.glBufferData(Gl.GL_ARRAY_BUFFER, f, Gl.GL_STREAM_DRAW);
        gl.glDisableVertexAttribArray(2);
        gl.glDisableVertexAttribArray(3);
        gl.glEnableVertexAttribArray(0);
        gl.glEnableVertexAttribArray(1);
        gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, 28, 0);
        gl.glVertexAttribPointer(1, 4, Gl.GL_FLOAT, false, 28, 12);
        gl.glDrawArrays(Gl.GL_TRIANGLES, 0, s.bloodCount * 6);
        gl.glUseProgram(lit);
    }

    /** Bloom : extraction des parties claires, flou horizontal, flou vertical, ajout. */
    private void bloom(Gl gl, Scene s, int w, int h, int kit) {
        int bw = Math.max(1, Math.round(w / s.bloomDownsample)), bh = Math.max(1, Math.round(h / s.bloomDownsample));
        bloomA.bind(gl, bw, bh);
        gl.glUseProgram(extract);
        gl.glUniform1f(gl.glGetUniformLocation(extract, "uPower"), s.bloomExposure);
        texturePass(gl, extract, sceneTarget.texture());
        for (int pass = 0; pass < 2; pass++) {
            float step = 1.5f + pass * 1.5f;
            bloomB.bind(gl, bw, bh);
            gl.glUseProgram(blur);
            gl.glUniform2f(gl.glGetUniformLocation(blur, "uStep"), step / bw, 0f);
            texturePass(gl, blur, bloomA.texture());
            bloomA.bind(gl, bw, bh);
            gl.glUseProgram(blur);
            gl.glUniform2f(gl.glGetUniformLocation(blur, "uStep"), 0f, step / bh);
            texturePass(gl, blur, bloomB.texture());
        }
        gl.glBindFramebuffer(Gl.GL_FRAMEBUFFER, kit);
        gl.glViewport(0, 0, w, h);
        gl.glUseProgram(composite);
        gl.glUniform1f(gl.glGetUniformLocation(composite, "uIntensity"), s.bloom ? s.bloomIntensity : 0f);
        // blocs de l'effet pixel, en uv
        float block = s.pixel >= 2 ? s.pixel * h / 240f : 0f;
        gl.glUniform2f(gl.glGetUniformLocation(composite, "uPixel"), block / w, block / h);
        gl.glActiveTexture(Gl.GL_TEXTURE1);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, bloomA.texture());
        gl.glUniform1i(gl.glGetUniformLocation(composite, "uBloom"), 1);
        gl.glActiveTexture(Gl.GL_TEXTURE0);
        texturePass(gl, composite, sceneTarget.texture());
    }

    private void texturePass(Gl gl, int program, int texture) {
        gl.glActiveTexture(Gl.GL_TEXTURE0);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture);
        gl.glUniform1i(gl.glGetUniformLocation(program, "uTex"), 0);
        drawQuad(gl);
    }

    private void drawQuad(Gl gl) {
        gl.glBindBuffer(Gl.GL_ARRAY_BUFFER, quad);
        for (int i = 1; i < 4; i++) gl.glDisableVertexAttribArray(i);
        gl.glEnableVertexAttribArray(0);
        gl.glVertexAttribPointer(0, 2, Gl.GL_FLOAT, false, 8, 0);
        gl.glDrawArrays(Gl.GL_TRIANGLE_STRIP, 0, 4);
    }

    /** L'arme, le panneau et les textes, par-dessus tout, pixels nets. */
    private void drawOverlay(Gl gl, Scene s) {
        if (s.overlay == null) return;
        if (overlayTex == null || overlayTex.w != s.overlayW || overlayTex.h != s.overlayH) {
            dispose(overlayTex);
            overlayBytes = ByteBuffer.allocateDirect(s.overlayW * s.overlayH * 4);
            overlayTex = new Tex(s.overlayW, s.overlayH, overlayBytes, false, false);
            overlayRev = -1;
        }
        int id = texture(gl, overlayTex);
        gl.glBindTexture(Gl.GL_TEXTURE_2D, id);
        if (overlayRev != s.overlayRev) {
            overlayRev = s.overlayRev;
            int[] px = s.overlay;
            ByteBuffer b = overlayBytes;
            b.clear();
            for (int c : px) b.put((byte) (c >> 16)).put((byte) (c >> 8)).put((byte) c).put((byte) (c >>> 24));
            b.flip();
            gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, 1);
            gl.glTexSubImage2D(Gl.GL_TEXTURE_2D, 0, 0, 0, overlayTex.w, overlayTex.h, Gl.GL_RGBA,
                    Gl.GL_UNSIGNED_BYTE, b);
        }
        gl.glEnable(Gl.GL_BLEND);
        gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
        gl.glUseProgram(image);
        texturePass(gl, image, id);
        gl.glDisable(Gl.GL_BLEND);
    }

    /** L'identifiant OpenGL d'une texture, envoyée au premier usage dans ce contexte. */
    private int texture(Gl gl, Tex t) {
        if (t.gen == gen) return t.id;
        int id = gl.glGenTexture();
        gl.glBindTexture(Gl.GL_TEXTURE_2D, id);
        gl.glPixelStorei(Gl.GL_UNPACK_ALIGNMENT, 1);
        t.rgba.rewind();
        gl.glTexImage2D(Gl.GL_TEXTURE_2D, 0, Gl.GL_RGBA, t.w, t.h, 0, Gl.GL_RGBA, Gl.GL_UNSIGNED_BYTE, t.rgba);
        boolean pot = (t.w & (t.w - 1)) == 0 && (t.h & (t.h - 1)) == 0;
        // OpenGL ES 2 ne répète ni ne mipmappe une texture dont les côtés ne sont pas des puissances de 2
        boolean repeat = t.repeat && (pot || !gl.es());
        int wrap = repeat ? Gl.GL_REPEAT : Gl.GL_CLAMP_TO_EDGE;
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_S, wrap);
        gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_WRAP_T, wrap);
        if (t.smooth) {
            boolean mip = pot || !gl.es();
            if (mip) gl.glGenerateMipmap(Gl.GL_TEXTURE_2D);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, mip ? Gl.GL_LINEAR_MIPMAP_LINEAR : Gl.GL_LINEAR);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_LINEAR);
        } else {
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MIN_FILTER, Gl.GL_NEAREST);
            gl.glTexParameteri(Gl.GL_TEXTURE_2D, Gl.GL_TEXTURE_MAG_FILTER, Gl.GL_NEAREST);
        }
        t.id = id;
        t.gen = gen;
        return id;
    }

    // ------------------------------------------------------------------ outils

    private static Tex solid(int rgba) {
        ByteBuffer b = ByteBuffer.allocateDirect(4);
        b.put((byte) (rgba >>> 24)).put((byte) (rgba >> 16)).put((byte) (rgba >> 8)).put((byte) rgba).flip();
        return new Tex(1, 1, b, false, true);
    }

    private FloatBuffer stream(int n) {
        if (streamData.capacity() < n) streamData = floats(Math.max(n, streamData.capacity() * 2));
        streamData.clear();
        return streamData;
    }

    /** Un sommet de sprite : sa tangente est la droite de l'écran. */
    private void vertex(FloatBuffer f, float x, float y, float z, float nx, float nz, float u, float v) {
        f.put(x).put(y).put(z).put(nx).put(0f).put(nz).put(right[0]).put(0f).put(right[2]).put(u).put(v);
    }

    static FloatBuffer floats(int n) {
        return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    private static float[] normalize(float x, float y, float z) {
        float l = (float) Math.sqrt(x * x + y * y + z * z);
        return new float[] {x / l, y / l, z / l};
    }

    private static float[] perspective(float fovY, float aspect, float near, float far) {
        float f = (float) (1.0 / Math.tan(Math.toRadians(fovY) / 2));
        float[] m = new float[16];
        m[0] = f / aspect;
        m[5] = f;
        m[10] = (far + near) / (near - far);
        m[11] = -1f;
        m[14] = 2f * far * near / (near - far);
        return m;
    }

    private static float[] lookAt(float ex, float ey, float ez, float cx, float cy, float cz) {
        float[] f = normalize(cx - ex, cy - ey, cz - ez);
        float[] s = normalize(-f[2], 0f, f[0]);
        float ux = s[1] * f[2] - s[2] * f[1], uy = s[2] * f[0] - s[0] * f[2], uz = s[0] * f[1] - s[1] * f[0];
        float[] m = new float[16];
        m[0] = s[0];
        m[4] = s[1];
        m[8] = s[2];
        m[1] = ux;
        m[5] = uy;
        m[9] = uz;
        m[2] = -f[0];
        m[6] = -f[1];
        m[10] = -f[2];
        m[12] = -(s[0] * ex + s[1] * ey + s[2] * ez);
        m[13] = -(ux * ex + uy * ey + uz * ez);
        m[14] = f[0] * ex + f[1] * ey + f[2] * ez;
        m[15] = 1f;
        return m;
    }

    private static void multiply(float[] a, float[] b, float[] out) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                float v = 0f;
                for (int k = 0; k < 4; k++) v += a[k * 4 + r] * b[c * 4 + k];
                out[c * 4 + r] = v;
            }
        }
    }

    // ------------------------------------------------------------------ shaders

    private static final String LIT_VS = """
            attribute vec3 aPos;
            attribute vec3 aNormal;
            attribute vec3 aTangent;
            attribute vec2 aUv;
            uniform mat4 uMvp;
            uniform float uBias;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec3 vTangent;
            varying vec2 vUv;
            void main() {
                vPos = aPos;
                vNormal = aNormal;
                vTangent = aTangent;
                vUv = aUv;
                vec4 p = uMvp * vec4(aPos, 1.0);
                p.z -= uBias * p.w;
                gl_Position = p;
            }
            """;

    /**
     * Éclairage en linéaire. Pour chaque lumière : atténuation douce {@code (1 − (d/r)²)²}, cône
     * éventuel, ombre (trois directions voisines de sa ligne d'ombres, pour des bords doux), diffus
     * selon la normale en relief, reflet de Blinn. L'ambiante est assombrie près des murs (sol,
     * plafond) et dans les coins et en bas et haut des murs. Puis brouillard exponentiel, tone mapping
     * filmique (approximation ACES) et retour en sRVB.
     */
    private static final String LIT_FS = """
            uniform sampler2D uTex;
            uniform sampler2D uNormalMap;
            uniform sampler2D uShadow;
            uniform sampler2D uAo;
            uniform vec4 uColor;
            uniform float uAmbient;
            uniform float uLit;
            uniform float uCut;
            uniform float uEmissive;
            uniform float uRelief;
            uniform float uAoMode;
            uniform vec4 uAoMap;
            uniform int uLights;
            uniform vec4 uLightPos[24];
            uniform vec4 uLightCol[24];
            uniform vec4 uLightSpot[24];
            uniform vec3 uEye;
            uniform vec3 uFwd;
            uniform vec3 uFogColor;
            uniform float uFog;
            uniform float uExposure;
            uniform float uShadowsOn;
            uniform float uWallH;
            uniform float uTopRange;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec3 vTangent;
            varying vec2 vUv;

            float lightShadow(float row, vec3 lp, float radius) {
                vec2 v = vPos.xz - lp.xz;
                float dp = length(v);
                float u = atan(v.y, v.x) * 0.15915494 + 0.5;
                float bias = 0.03 + dp * 0.015;
                float lit = 0.0;
                for (int k = -1; k <= 1; k++) {
                    vec4 s = texture2D(uShadow, vec2(u + float(k) * 0.00195313, row));
                    float wd = (s.r * 65280.0 + s.g * 255.0) / 65535.0 * radius;
                    float l = clamp((wd + bias - dp) / 0.04 + 0.5, 0.0, 1.0);
                    float sd = s.b * radius;
                    if (s.b < 0.995 && sd < dp - 0.12) {
                        float y = lp.y + (vPos.y - lp.y) * sd / dp;
                        float top = s.a * uTopRange;
                        l *= clamp((y - top) / 0.06 + 0.5, 0.0, 1.0);
                    }
                    lit += l * (k == 0 ? 0.5 : 0.25);
                }
                return lit;
            }

            float ambientOcclusion(vec3 n) {
                if (uAoMode < 0.5) return 1.0;
                vec2 at = vPos.xz;
                if (uAoMode > 1.5) at += n.xz * 0.35;
                float d = texture2D(uAo, (at - uAoMap.xy) * uAoMap.zw).r;
                float ao = mix(0.32, 1.0, smoothstep(0.0, 1.0, d));
                if (uAoMode > 1.5) {
                    float edge = min(vPos.y, uWallH - vPos.y);
                    ao *= mix(0.5, 1.0, smoothstep(0.0, 0.9, edge));
                }
                return ao;
            }

            void main() {
                vec4 t = texture2D(uTex, vUv);
                float a = t.a * uColor.a;
                if (a < uCut) discard;
                vec3 albedo = pow(t.rgb, vec3(2.2));
                vec3 rgb;
                if (uLit > 0.5) {
                    vec3 n0 = normalize(vNormal);
                    vec3 tg = normalize(vTangent);
                    vec3 bt = cross(n0, tg);
                    vec4 nm = texture2D(uNormalMap, vUv);
                    vec3 tn = mix(vec3(0.0, 0.0, 1.0), nm.xyz * 2.0 - 1.0, uRelief);
                    vec3 n = normalize(tg * tn.x + bt * tn.y + n0 * tn.z);
                    vec3 viewDir = normalize(uEye - vPos);
                    if (dot(n0, viewDir) < 0.0) { n = -n; n0 = -n0; }   // mur vu de dos
                    float specMask = nm.a * uRelief;
                    vec3 diffuse = vec3(0.0), spec = vec3(0.0);
                    for (int i = 0; i < 24; i++) {
                        if (i >= uLights) break;
                        vec3 d = uLightPos[i].xyz - vPos;
                        float dist = length(d);
                        float radius = uLightPos[i].w;
                        if (dist >= radius) continue;
                        vec3 l = d / max(dist, 0.0001);
                        float q = dist / radius;
                        float att = (1.0 - q * q);
                        att *= att;
                        vec4 spot = uLightSpot[i];
                        if (spot.w > -1.5) {
                            float c = dot(-l, normalize(vec3(spot.x, 0.0, spot.z) + vec3(0.0, -0.15, 0.0)));
                            att *= smoothstep(spot.w, spot.w + 0.25, c);
                        }
                        float ndl = dot(n, l);
                        // une face tournée à l'opposé ne reçoit rien ; le relief n'éclaire pas l'envers
                        ndl = max(ndl, 0.0) * step(0.0, dot(n0, l) + 0.05);
                        if (ndl * att <= 0.0) continue;
                        float sh = 1.0;
                        if (uShadowsOn > 0.5 && uLightCol[i].w >= 0.0) sh = lightShadow(uLightCol[i].w, uLightPos[i].xyz, radius);
                        vec3 c = uLightCol[i].rgb * att * sh;
                        diffuse += c * ndl;
                        vec3 h = normalize(l + viewDir);
                        spec += c * pow(max(dot(n, h), 0.0), 28.0) * specMask;
                    }
                    float ao = ambientOcclusion(n0);
                    rgb = albedo * (uAmbient * ao + uColor.rgb * diffuse * mix(1.0, ao, 0.4)) + spec;
                } else {
                    rgb = albedo * uColor.rgb;
                }
                if (uEmissive > 0.0) {
                    float lum = dot(t.rgb, vec3(0.3, 0.59, 0.11));
                    rgb += albedo * smoothstep(0.55, 0.85, lum) * uEmissive;
                }
                if (uFog > 0.5) {
                    float z = max(dot(vPos - uEye, uFwd), 0.0);
                    rgb = mix(uFogColor, rgb, exp2(-z * z * 0.0009));
                }
                vec3 x = rgb * uExposure;
                x = clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
                gl_FragColor = vec4(pow(x, vec3(1.0 / 2.2)), a);
            }
            """;

    private static final String COLOUR_VS = """
            attribute vec3 aPos;
            attribute vec4 aColor;
            uniform mat4 uMvp;
            varying vec4 vColor;
            void main() {
                vColor = aColor;
                gl_Position = uMvp * vec4(aPos, 1.0);
            }
            """;

    private static final String COLOUR_FS = """
            varying vec4 vColor;
            void main() {
                gl_FragColor = vec4(pow(vColor.rgb, vec3(1.0 / 2.2)), vColor.a);
            }
            """;

    private static final String POST_VS = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                vUv = aPos * 0.5 + 0.5;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
            """;

    private static final String EXTRACT_FS = """
            uniform sampler2D uTex;
            uniform float uPower;
            varying vec2 vUv;
            void main() {
                gl_FragColor = pow(pow(texture2D(uTex, vUv), vec4(2.2)), vec4(uPower));
            }
            """;

    /** Flou à neuf points. */
    private static final String BLUR_FS = """
            uniform sampler2D uTex;
            uniform vec2 uStep;
            varying vec2 vUv;
            void main() {
                vec4 sum = texture2D(uTex, vUv - 4.0 * uStep) * 0.06;
                sum += texture2D(uTex, vUv - 3.0 * uStep) * 0.09;
                sum += texture2D(uTex, vUv - 2.0 * uStep) * 0.12;
                sum += texture2D(uTex, vUv - uStep) * 0.15;
                sum += texture2D(uTex, vUv) * 0.16;
                sum += texture2D(uTex, vUv + uStep) * 0.15;
                sum += texture2D(uTex, vUv + 2.0 * uStep) * 0.12;
                sum += texture2D(uTex, vUv + 3.0 * uStep) * 0.09;
                sum += texture2D(uTex, vUv + 4.0 * uStep) * 0.06;
                gl_FragColor = sum;
            }
            """;

    private static final String COMPOSITE_FS = """
            uniform sampler2D uTex;
            uniform sampler2D uBloom;
            uniform float uIntensity;
            uniform vec2 uPixel;
            varying vec2 vUv;
            void main() {
                vec2 uv = vUv;
                if (uPixel.x > 0.0) {
                    // blocs de l'original : un demi-bloc au bord, puis des blocs entiers ; la couleur du coin
                    vec2 k = floor((uv - 0.5 * uPixel) / uPixel);
                    uv = max(0.5 * uPixel + k * uPixel, vec2(0.0)) + vec2(0.0005);
                }
                vec3 c = pow(texture2D(uTex, uv).rgb, vec3(2.2)) + texture2D(uBloom, uv).rgb * uIntensity;
                gl_FragColor = vec4(pow(c, vec3(1.0 / 2.2)), 1.0);
            }
            """;

    /** Une image envoyée ligne du haut d'abord : retournée. */
    private static final String IMAGE_FS = """
            uniform sampler2D uTex;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTex, vec2(vUv.x, 1.0 - vUv.y));
            }
            """;

    private static final String FILL_FS = """
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
            """;
}
