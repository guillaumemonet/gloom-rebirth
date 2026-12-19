package gloom.rebirth;

import fr.eloane.kit.display.Gl;
import fr.eloane.kit.display.RenderTarget;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Le dessin OpenGL de la vue 3D, sur le mode 3D du kit (desktop et Android).
 *
 * Ce que jMonkeyEngine faisait pour Rebirth, refait à la main et au plus près, avec sa correction
 * gamma (active par défaut depuis jME 3.3 : textures décodées en linéaire, éclairage et effets en
 * linéaire, image encodée en sRVB à la sortie, atténuation des lumières de sa variante SRGB) : le matériau
 * {@code Lighting.j3md} (ambiante, soleil, lumières ponctuelles à atténuation linéaire, en une
 * passe), le {@code FogFilter} (même formule, calculée par pixel au lieu d'une passe sur la
 * profondeur) et le {@code BloomFilter} en mode scène (extraction {@code pow(c, exposition)}, flou
 * à 9 points en deux passes, ajout × intensité). Les ombres du soleil ne sont pas reprises : en
 * intérieur, elles ne se voyaient guère.
 *
 * {@link Rebirth} remplit une {@link Scene} à chaque pas du jeu ; ce rendu la dessine à chaque
 * image, la caméra glissant d'un pas à l'autre.
 */
final class Renderer {

    /** Lumières ponctuelles d'une image : celles du niveau (14), la torche, le flash, les balles. */
    static final int MAX_LIGHTS = 24;

    private static final float NEAR = 0.1f, FAR = 400f;
    /** Décalage de profondeur des portes (le PolyOffset de jME) et des décals de sol. */
    private static final float DOOR_BIAS = 4e-4f, GORE_BIAS = 3e-4f;
    private static final float AMBIENT = 0.22f;
    private static final float SUN = 0.35f;
    /** Direction VERS le soleil : l'opposé de (-0.4, -0.9, -0.3), normalisé. */
    private static final float[] SUN_DIR = normalize(0.4f, 0.9f, 0.3f);
    private static final float[] BACKGROUND = {0.02f, 0.02f, 0.04f};
    private static final float[] FOG_COLOUR = {0.03f, 0.03f, 0.06f};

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

    /** Des triangles d'une même texture : x, y, z, nx, ny, nz, u, v par sommet. */
    static final class Batch {
        final Tex tex;
        final float[] v;
        final boolean cut, door, lit;
        int vbo, gen = -1;

        Batch(Tex tex, float[] v, boolean cut, boolean door, boolean lit) {
            this.tex = tex;
            this.v = v;
            this.cut = cut;
            this.door = door;
            this.lit = lit;
        }
    }

    /** Un billboard face caméra, centré en (x, y, z). */
    static final class Sprite {
        Tex tex;
        float x, y, z, w, h;
        /** {@link #NORM}, {@link #TRANS} ou {@link #INVS}, comme Render.OBJ_*. */
        int mode;
        /** Son jumeau « rayons X » de la vision thermique. */
        boolean thermo;
    }

    static final int NORM = 0, TRANS = 1, INVS = 2;

    static final class Light {
        float x, y, z, r, g, b, radius;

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
    }

    /** Une image de la vue 3D, telle que le jeu l'a laissée au dernier pas. */
    static final class Scene {
        /** Caméra au pas précédent et à ce pas : x, z, angle (radians). */
        final float[] before = new float[3], now = new float[3];
        float eyeY, fovY = 100f;
        final List<Batch> walls = new ArrayList<>(), planes = new ArrayList<>(), gore = new ArrayList<>();
        final List<Sprite> sprites = new ArrayList<>();
        /** Gouttes de sang : x, y, z, r, g, b. */
        float[] blood = new float[0];
        int bloodCount;
        float bloodHalf;
        final List<Light> lights = new ArrayList<>();
        /** Surimpression (arme, panneau, textes), ARGB du haut vers le bas, sur toute l'image. */
        int[] overlay;
        int overlayW, overlayH, overlayRev;
        /** Voile rouge (coups, mort) : son opacité. */
        float red;
        boolean fog = true, bloom = true;
        float bloomIntensity = 1.3f, bloomExposure = 2.2f, bloomDownsample = 1f;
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

    // uniformes du programme éclairé
    private int uMvp, uBias, uTex, uColor, uAmbient, uLit, uCut, uSunDir, uSunCol, uLights, uEye, uFwd,
            uFogColor, uFog;
    private final int[] uLightPos = new int[MAX_LIGHTS], uLightCol = new int[MAX_LIGHTS];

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
        lit = gl.program(LIT_VS, LIT_FS, "aPos", "aNormal", "aUv");
        colour = gl.program(COLOUR_VS, COLOUR_FS, "aPos", "aColor");
        extract = gl.program(POST_VS, EXTRACT_FS, "aPos");
        blur = gl.program(POST_VS, BLUR_FS, "aPos");
        composite = gl.program(POST_VS, COMPOSITE_FS, "aPos");
        image = gl.program(POST_VS, IMAGE_FS, "aPos");
        fill = gl.program(POST_VS, FILL_FS, "aPos");
        uMvp = gl.glGetUniformLocation(lit, "uMvp");
        uBias = gl.glGetUniformLocation(lit, "uBias");
        uTex = gl.glGetUniformLocation(lit, "uTex");
        uColor = gl.glGetUniformLocation(lit, "uColor");
        uAmbient = gl.glGetUniformLocation(lit, "uAmbient");
        uLit = gl.glGetUniformLocation(lit, "uLit");
        uCut = gl.glGetUniformLocation(lit, "uCut");
        uSunDir = gl.glGetUniformLocation(lit, "uSunDir");
        uSunCol = gl.glGetUniformLocation(lit, "uSunCol");
        uLights = gl.glGetUniformLocation(lit, "uLights");
        uEye = gl.glGetUniformLocation(lit, "uEye");
        uFwd = gl.glGetUniformLocation(lit, "uFwd");
        uFogColor = gl.glGetUniformLocation(lit, "uFogColor");
        uFog = gl.glGetUniformLocation(lit, "uFog");
        for (int i = 0; i < MAX_LIGHTS; i++) {
            uLightPos[i] = gl.glGetUniformLocation(lit, "uLightPos[" + i + "]");
            uLightCol[i] = gl.glGetUniformLocation(lit, "uLightCol[" + i + "]");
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

        if (s.bloom) sceneTarget.bind(gl, w, h);
        gl.glViewport(0, 0, w, h);
        gl.glClearColor(encode(BACKGROUND[0]), encode(BACKGROUND[1]), encode(BACKGROUND[2]), 1f);
        gl.glClear(Gl.GL_COLOR_BUFFER_BIT | Gl.GL_DEPTH_BUFFER_BIT);
        drawWorld(gl, s);

        gl.glDisable(Gl.GL_DEPTH_TEST);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_BLEND);
        if (s.bloom) bloom(gl, s, w, h, kit);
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
        gl.glUseProgram(0);
    }

    /** La caméra entre deux pas : position et angle glissent (au plus court pour l'angle). */
    private void camera(Scene s, double t) {
        float[] a = s.before, b = s.now;
        float x = (float) (a[0] + (b[0] - a[0]) * t), z = (float) (a[1] + (b[1] - a[1]) * t);
        double d = b[2] - a[2];
        d = Math.IEEEremainder(d, Math.PI * 2);
        double th = a[2] + d * t;
        eye[0] = x;
        eye[1] = s.eyeY;
        eye[2] = z;
        fwd[0] = (float) -Math.sin(th);
        fwd[1] = 0f;
        fwd[2] = (float) Math.cos(th);
        // droite de l'écran = avant × haut, comme l'axe X d'un BillboardControl
        right[0] = -fwd[2];
        right[1] = 0f;
        right[2] = fwd[0];
    }

    private void drawWorld(Gl gl, Scene s) {
        gl.glEnable(Gl.GL_DEPTH_TEST);
        gl.glDepthFunc(Gl.GL_LEQUAL);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_CULL_FACE);              // tous les matériaux de Rebirth sont double face
        gl.glDisable(Gl.GL_BLEND);
        gl.glUseProgram(lit);
        gl.glUniformMatrix4fv(uMvp, mvp);
        gl.glUniform1i(uTex, 0);
        gl.glUniform3f(uSunDir, SUN_DIR[0], SUN_DIR[1], SUN_DIR[2]);
        gl.glUniform3f(uSunCol, SUN, SUN, SUN);
        gl.glUniform3f(uEye, eye[0], eye[1], eye[2]);
        gl.glUniform3f(uFwd, fwd[0], fwd[1], fwd[2]);
        gl.glUniform3f(uFogColor, FOG_COLOUR[0], FOG_COLOUR[1], FOG_COLOUR[2]);
        gl.glUniform1f(uFog, s.fog ? 1f : 0f);
        int n = 0;
        for (Light l : s.lights) {
            if (n == MAX_LIGHTS) break;
            if (l.r + l.g + l.b <= 0f) continue;    // éteinte
            gl.glUniform4f(uLightPos[n], l.x, l.y, l.z, 1f / l.radius);
            gl.glUniform3f(uLightCol[n], l.r, l.g, l.b);
            n++;
        }
        gl.glUniform1i(uLights, n);
        gl.glActiveTexture(Gl.GL_TEXTURE0);

        for (Batch b : s.walls) drawBatch(gl, b, b.door ? DOOR_BIAS : 0f, AMBIENT);
        for (Batch b : s.planes) drawBatch(gl, b, 0f, AMBIENT);
        for (Batch b : s.gore) drawBatch(gl, b, GORE_BIAS, AMBIENT);
        gl.glUniform1f(uBias, 0f);

        // les sprites : quatre coins face caméra, rangés à la suite dans le buffer de flux
        List<Sprite> sprites = s.sprites;
        FloatBuffer f = stream(sprites.size() * 6 * 8);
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
        // opaques d'abord (matériau éclairé, ambiante 0.9 : lumineux par défaut)
        for (int i = 0; i < sprites.size(); i++) {
            Sprite sp = sprites.get(i);
            if (sp.mode != NORM) continue;
            material(gl, sp.tex, 1f, 1f, 1f, 1f, true, 0.9f * AMBIENT, 0.5f);
            gl.glDrawArrays(Gl.GL_TRIANGLES, i * 6, 6);
        }

        drawBlood(gl, s);

        // le seau transparent de jME : du plus loin au plus près, sans écrire la profondeur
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
                material(gl, sp.tex, 0f, 0f, 1f, 1f, false, 0f, 0.5f);
            } else {
                gl.glEnable(Gl.GL_BLEND);
                gl.glBlendFunc(Gl.GL_SRC_ALPHA, Gl.GL_ONE_MINUS_SRC_ALPHA);
                gl.glDepthFunc(Gl.GL_LEQUAL);
                if (sp.mode == TRANS) material(gl, sp.tex, 1f, 1f, 1f, 0.5f, true, 0.9f * AMBIENT, 0.05f);
                else material(gl, sp.tex, 0f, 0f, 0f, 0.5f, false, 0f, 0.05f);   // fond / 2
            }
            gl.glDrawArrays(Gl.GL_TRIANGLES, o[1] * 6, 6);
        }
        gl.glDepthFunc(Gl.GL_LEQUAL);
        gl.glDepthMask(true);
        gl.glDisable(Gl.GL_BLEND);
    }

    private void drawBatch(Gl gl, Batch b, float bias, float ambient) {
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
        material(gl, b.tex, 1f, 1f, 1f, 1f, b.lit, ambient, b.cut ? 0.5f : 0f);
        gl.glDrawArrays(Gl.GL_TRIANGLES, 0, b.v.length / 8);
    }

    private void material(Gl gl, Tex tex, float r, float g, float b, float a, boolean lighted, float ambient,
            float cut) {
        gl.glBindTexture(Gl.GL_TEXTURE_2D, texture(gl, tex));
        gl.glUniform4f(uColor, r, g, b, a);
        gl.glUniform1f(uLit, lighted ? 1f : 0f);
        gl.glUniform3f(uAmbient, ambient, ambient, ambient);
        gl.glUniform1f(uCut, cut);
    }

    private void litAttributes(Gl gl) {
        gl.glEnableVertexAttribArray(0);
        gl.glEnableVertexAttribArray(1);
        gl.glEnableVertexAttribArray(2);
        gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, 32, 0);
        gl.glVertexAttribPointer(1, 3, Gl.GL_FLOAT, false, 32, 12);
        gl.glVertexAttribPointer(2, 2, Gl.GL_FLOAT, false, 32, 24);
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
        gl.glEnableVertexAttribArray(0);
        gl.glEnableVertexAttribArray(1);
        gl.glVertexAttribPointer(0, 3, Gl.GL_FLOAT, false, 28, 0);
        gl.glVertexAttribPointer(1, 4, Gl.GL_FLOAT, false, 28, 12);
        gl.glDrawArrays(Gl.GL_TRIANGLES, 0, s.bloodCount * 6);
        gl.glUseProgram(lit);
    }

    /** BloomFilter, mode scène : extraction, flou horizontal, flou vertical, ajout. */
    private void bloom(Gl gl, Scene s, int w, int h, int kit) {
        int bw = Math.max(1, Math.round(w / s.bloomDownsample)), bh = Math.max(1, Math.round(h / s.bloomDownsample));
        bloomA.bind(gl, bw, bh);
        gl.glUseProgram(extract);
        gl.glUniform1f(gl.glGetUniformLocation(extract, "uPower"), s.bloomExposure);
        texturePass(gl, extract, sceneTarget.texture());
        bloomB.bind(gl, bw, bh);
        gl.glUseProgram(blur);
        gl.glUniform2f(gl.glGetUniformLocation(blur, "uStep"), 1.5f / bw, 0f);
        texturePass(gl, blur, bloomA.texture());
        bloomA.bind(gl, bw, bh);
        gl.glUseProgram(blur);
        gl.glUniform2f(gl.glGetUniformLocation(blur, "uStep"), 0f, 1.5f / bh);
        texturePass(gl, blur, bloomB.texture());
        gl.glBindFramebuffer(Gl.GL_FRAMEBUFFER, kit);
        gl.glViewport(0, 0, w, h);
        gl.glUseProgram(composite);
        gl.glUniform1f(gl.glGetUniformLocation(composite, "uIntensity"), s.bloomIntensity);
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

    private FloatBuffer stream(int n) {
        if (streamData.capacity() < n) streamData = floats(Math.max(n, streamData.capacity() * 2));
        streamData.clear();
        return streamData;
    }

    private static void vertex(FloatBuffer f, float x, float y, float z, float nx, float nz, float u, float v) {
        f.put(x).put(y).put(z).put(nx).put(0f).put(nz).put(u).put(v);
    }

    static FloatBuffer floats(int n) {
        return ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    /** Linéaire → sRVB, l'écriture dans un framebuffer sRVB de jME. */
    private static float encode(float v) {
        return (float) Math.pow(v, 1 / 2.2);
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
        // s = f × haut, u = s × f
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
            attribute vec2 aUv;
            uniform mat4 uMvp;
            uniform float uBias;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec2 vUv;
            void main() {
                vPos = aPos;
                vNormal = aNormal;
                vUv = aUv;
                vec4 p = uMvp * vec4(aPos, 1.0);
                p.z -= uBias * p.w;
                gl_Position = p;
            }
            """;

    /**
     * Lighting.j3md en une passe : ambiante × texture + Σ diffuse × texture, chaque lumière
     * ponctuelle atténuée par (1 − d / r) / (1 + d² / r) (la variante SRGB de jME), en linéaire. Puis le FogFilter : la profondeur qu'il
     * reconstruit (proche 0,1, distance de brouillard 120) vaut z / (0,85 z + 60) en unités du
     * monde, et le facteur est exp2(−densité² × profondeur² × log2 e), densité 0,5.
     */
    private static final String LIT_FS = """
            uniform sampler2D uTex;
            uniform vec4 uColor;
            uniform vec3 uAmbient;
            uniform float uLit;
            uniform float uCut;
            uniform vec3 uSunDir;
            uniform vec3 uSunCol;
            uniform int uLights;
            uniform vec4 uLightPos[24];
            uniform vec3 uLightCol[24];
            uniform vec3 uEye;
            uniform vec3 uFwd;
            uniform vec3 uFogColor;
            uniform float uFog;
            varying vec3 vPos;
            varying vec3 vNormal;
            varying vec2 vUv;
            void main() {
                vec4 t = texture2D(uTex, vUv);
                float a = t.a * uColor.a;
                if (a < uCut) discard;
                t.rgb = pow(t.rgb, vec3(2.2));
                vec3 rgb;
                if (uLit > 0.5) {
                    vec3 n = normalize(vNormal);
                    vec3 diffuse = uSunCol * max(dot(n, uSunDir), 0.0);
                    for (int i = 0; i < 24; i++) {
                        if (i >= uLights) break;
                        vec3 d = uLightPos[i].xyz - vPos;
                        float dist = length(d);
                        float inv = uLightPos[i].w;
                        float att = clamp((1.0 - inv * dist) / (1.0 + inv * dist * dist), 0.0, 1.0);
                        diffuse += uLightCol[i] * max(dot(n, d / max(dist, 0.0001)), 0.0) * att;
                    }
                    rgb = t.rgb * (uAmbient + uColor.rgb * diffuse);
                } else {
                    rgb = t.rgb * uColor.rgb;
                }
                if (uFog > 0.5) {
                    float z = max(dot(vPos - uEye, uFwd), 0.0);
                    float depth = z / (0.85 * z + 60.0);
                    rgb = mix(uFogColor, rgb, clamp(exp2(-0.25 * depth * depth * 1.442695), 0.0, 1.0));
                }
                gl_FragColor = vec4(pow(rgb, vec3(1.0 / 2.2)), a);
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

    /** Les poids du flou de jME (hGlow / vGlow), neuf points espacés de 1,5 texel. */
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
            varying vec2 vUv;
            void main() {
                vec3 c = pow(texture2D(uTex, vUv).rgb, vec3(2.2)) + texture2D(uBloom, vUv).rgb * uIntensity;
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
