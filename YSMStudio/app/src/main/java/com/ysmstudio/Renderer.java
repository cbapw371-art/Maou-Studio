package com.ysmstudio;

import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** Renderer OpenGL ES 2.0 native: model, grid, rangka, gizmo, referensi latar. */
public final class Renderer implements GLSurfaceView.Renderer {
    public interface TexSource { Bitmap decodeTexture(); }
    public interface PickCb { void onPick(int bone); }

    private static final String TAG = "YSMStudio";

    final Studio st;
    public final Camera camGL = new Camera();
    public final Camera camUI = new Camera();
    public TexSource texSource;
    public PickCb pickCb;
    public GLSurfaceView view;
    public float density = 2;
    public boolean lowPower = true;

    private int progModel, progPick, progLine, progBg;
    private int vbo, tex, bgTex;
    private Model uploadedModel;
    private int uploadedVer = -1;
    private volatile boolean texDirty = true;
    private volatile Bitmap bgBitmap;
    private volatile boolean bgDirty;
    public volatile boolean hasBg;
    private int bgW = 1, bgH = 1;
    public volatile float refAlpha = 0.6f, refZoom = 1f, refX = 0f, refY = 0f;
    public volatile boolean showRefOnTop = false;
    private int vw = 1, vh = 1;
    private long lastNano;
    private volatile int pickX = -1, pickY = -1;
    private int maxTex = 2048;

    private FloatBuffer lineBuf = ByteBuffer.allocateDirect(4 * 3 * 4096).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private FloatBuffer gridBuf;
    private int gridVerts;
    private final FloatBuffer quadBuf = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final FloatBuffer quadUV = ByteBuffer.allocateDirect(4 * 2 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();

    public Renderer(Studio st) {
        this.st = st;
        quadBuf.put(new float[]{-1, -1, 1, -1, -1, 1, 1, 1}).position(0);
        quadUV.put(new float[]{0, 1, 1, 1, 0, 0, 1, 0}).position(0);
        buildGrid();
    }

    public void markTextureDirty() { texDirty = true; if (view != null) view.requestRender(); }

    public void setBackground(Bitmap b) {
        bgBitmap = b;
        bgDirty = true;
        hasBg = b != null;
        if (b != null) { bgW = b.getWidth(); bgH = b.getHeight(); }
        if (view != null) view.requestRender();
    }

    public void requestPick(int x, int y) {
        pickX = x; pickY = y;
        if (view != null) view.requestRender();
    }

    private void buildGrid() {
        int half = 8;
        float step = 4f;
        int lines = (half * 2 + 1) * 2;
        gridBuf = ByteBuffer.allocateDirect(lines * 2 * 3 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        float ext = half * step;
        for (int i = -half; i <= half; i++) {
            gridBuf.put(new float[]{i * step, 0, -ext, i * step, 0, ext});
            gridBuf.put(new float[]{-ext, 0, i * step, ext, 0, i * step});
        }
        gridBuf.position(0);
        gridVerts = lines * 2;
    }

    // ---------------- GL setup ----------------
    private static int compile(int type, String src) {
        int s = GLES20.glCreateShader(type);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        int[] ok = new int[1];
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "shader: " + GLES20.glGetShaderInfoLog(s));
        return s;
    }

    private static int program(String vs, String fs) {
        int p = GLES20.glCreateProgram();
        GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vs));
        GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fs));
        GLES20.glLinkProgram(p);
        int[] ok = new int[1];
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) Log.e(TAG, "link: " + GLES20.glGetProgramInfoLog(p));
        return p;
    }

    private static final String VS_MODEL =
        "uniform mat4 uMVP; uniform mat3 uNM; attribute vec3 aPos; attribute vec3 aNrm; attribute vec2 aUV;\n" +
        "varying vec2 vUV; varying float vL;\n" +
        "void main(){ vec3 n = normalize(uNM * aNrm); vL = 0.55 + 0.45 * abs(dot(n, normalize(vec3(0.4,0.8,-0.5))));\n" +
        " vUV = aUV; gl_Position = uMVP * vec4(aPos,1.0); }";
    private static final String FS_MODEL =
        "precision mediump float; uniform sampler2D uTex; uniform float uAlpha; uniform vec3 uTint; varying vec2 vUV; varying float vL;\n" +
        "void main(){ vec4 c = texture2D(uTex, vUV); if (c.a < 0.1) discard; gl_FragColor = vec4(c.rgb * vL * uTint, uAlpha); }";
    private static final String FS_PICK =
        "precision mediump float; uniform sampler2D uTex; uniform vec4 uId; varying vec2 vUV; varying float vL;\n" +
        "void main(){ vec4 c = texture2D(uTex, vUV); if (c.a < 0.1) discard; gl_FragColor = uId; }";
    private static final String VS_LINE =
        "uniform mat4 uMVP; uniform float uSize; attribute vec3 aPos;\n" +
        "void main(){ gl_Position = uMVP * vec4(aPos,1.0); gl_PointSize = uSize; }";
    private static final String FS_LINE =
        "precision mediump float; uniform vec4 uColor; uniform float uRound;\n" +
        "void main(){ if (uRound > 0.5) { vec2 d = gl_PointCoord - vec2(0.5); if (dot(d,d) > 0.25) discard; } gl_FragColor = uColor; }";
    private static final String VS_BG =
        "uniform vec2 uScale; uniform vec2 uOff; attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV;\n" +
        "void main(){ vUV = aUV; gl_Position = vec4(aPos * uScale + uOff, 0.0, 1.0); }";
    private static final String FS_BG =
        "precision mediump float; uniform sampler2D uTex; uniform float uAlpha; varying vec2 vUV;\n" +
        "void main(){ vec4 c = texture2D(uTex, vUV); gl_FragColor = vec4(c.rgb, uAlpha); }";

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        progModel = program(VS_MODEL, FS_MODEL);
        progPick = program(VS_MODEL, FS_PICK);
        progLine = program(VS_LINE, FS_LINE);
        progBg = program(VS_BG, FS_BG);
        int[] mt = new int[1];
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, mt, 0);
        maxTex = Math.max(512, mt[0]);
        vbo = 0; tex = 0; bgTex = 0;
        uploadedVer = -1; uploadedModel = null;
        texDirty = true; bgDirty = bgBitmap != null;
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDepthFunc(GLES20.GL_LEQUAL);
        lastNano = System.nanoTime();
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        vw = Math.max(1, width); vh = Math.max(1, height);
        GLES20.glViewport(0, 0, vw, vh);
    }

    private static boolean pot(int v) { return v > 0 && (v & (v - 1)) == 0; }

    private int uploadBitmap(int oldTex, Bitmap b, boolean mip) {
        if (b == null) return oldTex;
        int[] id = new int[1];
        if (oldTex != 0) { id[0] = oldTex; GLES20.glDeleteTextures(1, id, 0); }
        GLES20.glGenTextures(1, id, 0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0]);
        boolean useMip = mip && pot(b.getWidth()) && pot(b.getHeight());
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, useMip ? GLES20.GL_LINEAR_MIPMAP_LINEAR : GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, pot(b.getWidth()) ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, pot(b.getHeight()) ? GLES20.GL_REPEAT : GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        if (useMip) GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D);
        return id[0];
    }

    private void uploadPending(Model m) {
        if (m != uploadedModel || m.geomVersion != uploadedVer) {
            if (m.vertexData != null && m.vertexData.length > 0) {
                int[] id = new int[1];
                if (vbo != 0) { id[0] = vbo; GLES20.glDeleteBuffers(1, id, 0); }
                GLES20.glGenBuffers(1, id, 0);
                vbo = id[0];
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
                FloatBuffer fb = ByteBuffer.allocateDirect(m.vertexData.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                fb.put(m.vertexData).position(0);
                GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, m.vertexData.length * 4, fb, GLES20.GL_STATIC_DRAW);
                GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
            }
            uploadedModel = m; uploadedVer = m.geomVersion;
        }
        if (texDirty && texSource != null) {
            texDirty = false;
            Bitmap b = null;
            try { b = texSource.decodeTexture(); } catch (Throwable t) { Log.e(TAG, "tex", t); }
            if (b != null) {
                if (b.getWidth() > maxTex || b.getHeight() > maxTex) {
                    float f = (float) maxTex / Math.max(b.getWidth(), b.getHeight());
                    Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, (int) (b.getWidth() * f)), Math.max(1, (int) (b.getHeight() * f)), true);
                    b.recycle(); b = s;
                }
                tex = uploadBitmap(tex, b, true);
                b.recycle();
            }
        }
        if (bgDirty) {
            bgDirty = false;
            Bitmap b = bgBitmap;
            if (b != null && !b.isRecycled()) bgTex = uploadBitmap(bgTex, b, false);
        }
    }

    // ---------------- gizmo (dipakai UI juga) ----------------
    public double gizmoLen(Camera c) { return c.dist * 0.17; }

    /** Isi origin & sumbu gizmo (ruang tampilan). false jika tidak ada pilihan. */
    public boolean gizmoFrame(double[] o, double[][] ax) {
        synchronized (st) {
            if (st.model == null || st.sel < 0 || st.sel >= st.model.bones.size()) return false;
            st.boneWorldPivot(st.sel, o);
            st.gizmoAxes(st.sel, ax);
            return true;
        }
    }

    public boolean tipWorld(double[] out) {
        synchronized (st) {
            if (st.model == null || st.sel < 0 || st.sel >= st.model.bones.size()) return false;
            double[] t = st.model.bones.get(st.sel).tip;
            Mat.xform(st.world, st.sel * 16, t[0], t[1], t[2], out);
            return true;
        }
    }

    // ---------------- frame ----------------
    private final float[] fm = new float[16], fn = new float[9];
    private final double[] tmp = new double[16];

    @Override
    public void onDrawFrame(GL10 gl) {
        long now = System.nanoTime();
        double dt = Math.min(0.1, (now - lastNano) / 1e9);
        lastNano = now;
        Model m;
        double[] w;
        int sel, mode;
        boolean showBones, showGrid;
        float alpha;
        synchronized (st) {
            if (st.playing) st.advance(dt);
            m = st.model;
            if (m == null) { GLES20.glClearColor(0.08f, 0.09f, 0.11f, 1); GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT); return; }
            w = st.world.clone();
            sel = st.sel; mode = st.mode; showBones = st.showBones; showGrid = st.showGrid; alpha = (float) st.modelAlpha;
        }
        uploadPending(m);
        camGL.copyFrom(camUI);
        camGL.update(vw, vh);
        int n = m.bones.size();
        if (w.length < n * 16) return;

        if (pickX >= 0) { doPick(m, w, n); pickX = -1; }

        GLES20.glViewport(0, 0, vw, vh);
        GLES20.glClearColor(0.08f, 0.09f, 0.11f, 1);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        if (hasBg && bgTex != 0) drawBg();
        if (showGrid) drawGrid();
        drawModel(m, w, n, sel, alpha);
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        if (showBones) drawSkeleton(m, w, n, sel);
        drawGizmo(m, w, sel, mode);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);

        if (lowPower && st.playing) {
            long el = (System.nanoTime() - now) / 1000000;
            if (el < 30) { try { Thread.sleep(30 - el); } catch (InterruptedException ignored) { } }
        }
    }

    private void drawBg() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glEnable(GLES20.GL_BLEND);
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA);
        GLES20.glUseProgram(progBg);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        float ia = (float) bgW / bgH, va = (float) vw / vh;
        float sx, sy;
        if (ia > va) { sx = 1; sy = va / ia; } else { sy = 1; sx = ia / va; }
        sx *= refZoom; sy *= refZoom;
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progBg, "uScale"), sx, sy);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(progBg, "uOff"), refX, refY);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progBg, "uAlpha"), refAlpha);
        int aPos = GLES20.glGetAttribLocation(progBg, "aPos"), aUV = GLES20.glGetAttribLocation(progBg, "aUV");
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aUV);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, quadBuf);
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 0, quadUV);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progBg, "uTex"), 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aUV);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
    }

    private void setMVP(int loc, double[] world, int o) {
        Mat.mul(camGL.vp, 0, world, o, tmp, 0);
        for (int i = 0; i < 16; i++) fm[i] = (float) tmp[i];
        GLES20.glUniformMatrix4fv(loc, 1, false, fm, 0);
    }

    private void setIdentityMVP(int loc) {
        for (int i = 0; i < 16; i++) fm[i] = (float) camGL.vp[i];
        GLES20.glUniformMatrix4fv(loc, 1, false, fm, 0);
    }

    private void drawGrid() {
        GLES20.glUseProgram(progLine);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        setIdentityMVP(GLES20.glGetUniformLocation(progLine, "uMVP"));
        GLES20.glUniform4f(GLES20.glGetUniformLocation(progLine, "uColor"), 0.35f, 0.38f, 0.45f, 1f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progLine, "uRound"), 0f);
        int aPos = GLES20.glGetAttribLocation(progLine, "aPos");
        GLES20.glEnableVertexAttribArray(aPos);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, gridBuf);
        GLES20.glLineWidth(1f);
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, gridVerts);
        GLES20.glDisableVertexAttribArray(aPos);
    }

    private boolean degenerate(double[] w, int o) {
        for (int c = 0; c < 3; c++) {
            double x = w[o + c * 4], y = w[o + c * 4 + 1], z = w[o + c * 4 + 2];
            if (x * x + y * y + z * z < 1e-10) return true;
            if (Double.isNaN(x)) return true;
        }
        return false;
    }

    private void drawModel(Model m, double[] w, int n, int sel, float alpha) {
        if (vbo == 0 || tex == 0) return;
        GLES20.glUseProgram(progModel);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        int aPos = GLES20.glGetAttribLocation(progModel, "aPos"), aNrm = GLES20.glGetAttribLocation(progModel, "aNrm"), aUV = GLES20.glGetAttribLocation(progModel, "aUV");
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aNrm); GLES20.glEnableVertexAttribArray(aUV);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, 0);
        GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, 32, 12);
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 32, 24);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progModel, "uTex"), 0);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(progModel, "uAlpha"), alpha);
        int uMVP = GLES20.glGetUniformLocation(progModel, "uMVP"), uNM = GLES20.glGetUniformLocation(progModel, "uNM"), uTint = GLES20.glGetUniformLocation(progModel, "uTint");
        if (alpha < 0.99f) { GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); }
        else GLES20.glDisable(GLES20.GL_BLEND);
        boolean tintSel = false;
        GLES20.glUniform3f(uTint, 1f, 1f, 1f);
        for (int i = 0; i < n; i++) {
            Model.Bone b = m.bones.get(i);
            if (!b.visible || b.vboCount == 0) continue;
            int o = i * 16;
            if (degenerate(w, o)) continue;
            setMVP(uMVP, w, o);
            for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) fn[c * 3 + r] = (float) w[o + c * 4 + r];
            GLES20.glUniformMatrix3fv(uNM, 1, false, fn, 0);
            boolean isSel = i == sel;
            if (isSel != tintSel) { GLES20.glUniform3f(uTint, isSel ? 1.25f : 1f, isSel ? 1.1f : 1f, isSel ? 0.55f : 1f); tintSel = isSel; }
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, b.vboStart, b.vboCount);
        }
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aNrm); GLES20.glDisableVertexAttribArray(aUV);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        GLES20.glDisable(GLES20.GL_BLEND);
    }

    private void doPick(Model m, double[] w, int n) {
        if (vbo == 0 || tex == 0) { final PickCb cb = pickCb; if (cb != null) cb.onPick(-1); return; }
        GLES20.glViewport(0, 0, vw, vh);
        GLES20.glClearColor(0, 0, 0, 0);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        GLES20.glDisable(GLES20.GL_BLEND);
        GLES20.glUseProgram(progPick);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo);
        int aPos = GLES20.glGetAttribLocation(progPick, "aPos"), aNrm = GLES20.glGetAttribLocation(progPick, "aNrm"), aUV = GLES20.glGetAttribLocation(progPick, "aUV");
        GLES20.glEnableVertexAttribArray(aPos); GLES20.glEnableVertexAttribArray(aNrm); GLES20.glEnableVertexAttribArray(aUV);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 32, 0);
        GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, 32, 12);
        GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, 32, 24);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(progPick, "uTex"), 0);
        int uMVP = GLES20.glGetUniformLocation(progPick, "uMVP"), uNM = GLES20.glGetUniformLocation(progPick, "uNM"), uId = GLES20.glGetUniformLocation(progPick, "uId");
        for (int i = 0; i < n; i++) {
            Model.Bone b = m.bones.get(i);
            if (!b.visible || b.vboCount == 0) continue;
            int o = i * 16;
            if (degenerate(w, o)) continue;
            setMVP(uMVP, w, o);
            for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) fn[c * 3 + r] = (float) w[o + c * 4 + r];
            GLES20.glUniformMatrix3fv(uNM, 1, false, fn, 0);
            int id = i + 1;
            GLES20.glUniform4f(uId, (id & 255) / 255f, ((id >> 8) & 255) / 255f, ((id >> 16) & 255) / 255f, 1f);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, b.vboStart, b.vboCount);
        }
        GLES20.glDisableVertexAttribArray(aPos); GLES20.glDisableVertexAttribArray(aNrm); GLES20.glDisableVertexAttribArray(aUV);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        int R = 9, S = 2 * R + 1;
        int x0 = Math.max(0, Math.min(vw - S, pickX - R)), y0 = Math.max(0, Math.min(vh - S, (vh - pickY) - R));
        ByteBuffer bb = ByteBuffer.allocateDirect(S * S * 4).order(ByteOrder.nativeOrder());
        GLES20.glReadPixels(x0, y0, S, S, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bb);
        int cx = pickX - x0, cy = (vh - pickY) - y0;
        int best = -1; double bd = 1e18;
        for (int yy = 0; yy < S; yy++) {
            for (int xx = 0; xx < S; xx++) {
                int p = (yy * S + xx) * 4;
                int id = (bb.get(p) & 255) | ((bb.get(p + 1) & 255) << 8) | ((bb.get(p + 2) & 255) << 16);
                if (id <= 0 || bb.get(p + 3) == 0) continue;
                double d = (xx - cx) * (xx - cx) + (yy - cy) * (yy - cy);
                if (d < bd) { bd = d; best = id - 1; }
            }
        }
        final PickCb cb = pickCb;
        final int result = best;
        if (cb != null) cb.onPick(result);
    }

    private void putLine(double[] w, int i, double[] p) {
        lineBuf.put((float) p[0]).put((float) p[1]).put((float) p[2]);
    }

    private void ensureLineBuf(int floats) {
        if (lineBuf.capacity() < floats) {
            lineBuf = ByteBuffer.allocateDirect(floats * 4 * 2).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        lineBuf.clear();
    }

    private void drawSkeleton(Model m, double[] w, int n, int sel) {
        GLES20.glUseProgram(progLine);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        setIdentityMVP(GLES20.glGetUniformLocation(progLine, "uMVP"));
        int uColor = GLES20.glGetUniformLocation(progLine, "uColor"), uSize = GLES20.glGetUniformLocation(progLine, "uSize"), uRound = GLES20.glGetUniformLocation(progLine, "uRound");
        int aPos = GLES20.glGetAttribLocation(progLine, "aPos");
        GLES20.glEnableVertexAttribArray(aPos);
        ensureLineBuf(n * 12);
        double[] a = new double[3], b = new double[3];
        int lines = 0;
        for (int i = 0; i < n; i++) {
            Model.Bone bo = m.bones.get(i);
            if (!bo.visible || bo.parent < 0 || !bo.visible) continue;
            double[] pd = bo.pivotD(), qd = m.bones.get(bo.parent).pivotD();
            Mat.xform(w, i * 16, pd[0], pd[1], pd[2], a);
            Mat.xform(w, bo.parent * 16, qd[0], qd[1], qd[2], b);
            // pakai pivot posisi akhir bone sendiri; garis dari parent ke anak
            lineBuf.put((float) b[0]).put((float) b[1]).put((float) b[2]).put((float) a[0]).put((float) a[1]).put((float) a[2]);
            lines++;
        }
        lineBuf.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
        GLES20.glUniform4f(uColor, 0.35f, 0.75f, 1f, 0.9f);
        GLES20.glUniform1f(uRound, 0f);
        GLES20.glLineWidth(Math.max(1f, density));
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, lines * 2);
        // sendi
        ensureLineBuf(n * 3);
        int pts = 0;
        for (int i = 0; i < n; i++) {
            Model.Bone bo = m.bones.get(i);
            if (!bo.visible) continue;
            double[] pd = bo.pivotD();
            Mat.xform(w, i * 16, pd[0], pd[1], pd[2], a);
            lineBuf.put((float) a[0]).put((float) a[1]).put((float) a[2]);
            pts++;
        }
        lineBuf.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
        GLES20.glUniform4f(uColor, 0.9f, 0.95f, 1f, 0.85f);
        GLES20.glUniform1f(uRound, 1f);
        GLES20.glUniform1f(uSize, 5f * density);
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, pts);
        if (sel >= 0 && sel < n) {
            double[] pd = m.bones.get(sel).pivotD();
            Mat.xform(w, sel * 16, pd[0], pd[1], pd[2], a);
            ensureLineBuf(3);
            lineBuf.put((float) a[0]).put((float) a[1]).put((float) a[2]).position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
            GLES20.glUniform4f(uColor, 1f, 0.85f, 0.2f, 1f);
            GLES20.glUniform1f(uSize, 12f * density);
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1);
        }
        GLES20.glDisableVertexAttribArray(aPos);
    }

    private void drawGizmo(Model m, double[] w, int sel, int mode) {
        if (sel < 0 || sel >= m.bones.size()) return;
        double[] o = new double[3];
        double[][] ax = new double[3][3];
        double[] pd = m.bones.get(sel).pivotD();
        Mat.xform(w, sel * 16, pd[0], pd[1], pd[2], o);
        GLES20.glUseProgram(progLine);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0);
        setIdentityMVP(GLES20.glGetUniformLocation(progLine, "uMVP"));
        int uColor = GLES20.glGetUniformLocation(progLine, "uColor"), uSize = GLES20.glGetUniformLocation(progLine, "uSize"), uRound = GLES20.glGetUniformLocation(progLine, "uRound");
        int aPos = GLES20.glGetAttribLocation(progLine, "aPos");
        GLES20.glEnableVertexAttribArray(aPos);
        if (mode == Studio.M_PULL) {
            double[] t = m.bones.get(sel).tip, tw = new double[3];
            Mat.xform(w, sel * 16, t[0], t[1], t[2], tw);
            ensureLineBuf(6);
            lineBuf.put((float) o[0]).put((float) o[1]).put((float) o[2]).put((float) tw[0]).put((float) tw[1]).put((float) tw[2]).position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
            GLES20.glUniform4f(uColor, 1f, 0.4f, 0.9f, 1f);
            GLES20.glUniform1f(uRound, 0f);
            GLES20.glLineWidth(3f * density);
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, 2);
            lineBuf.position(3);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
            GLES20.glUniform1f(uRound, 1f);
            GLES20.glUniform1f(uSize, 22f * density);
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1);
            GLES20.glDisableVertexAttribArray(aPos);
            return;
        }
        synchronized (st) { st.gizmoAxes(sel, ax); }
        double L = gizmoLen(camGL);
        float[][] colors = {{1f, 0.25f, 0.25f, 1f}, {0.3f, 1f, 0.3f, 1f}, {0.35f, 0.5f, 1f, 1f}};
        for (int k = 0; k < 3; k++) {
            ensureLineBuf(6);
            lineBuf.put((float) o[0]).put((float) o[1]).put((float) o[2])
                .put((float) (o[0] + ax[k][0] * L)).put((float) (o[1] + ax[k][1] * L)).put((float) (o[2] + ax[k][2] * L)).position(0);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
            GLES20.glUniform4f(uColor, colors[k][0], colors[k][1], colors[k][2], 1f);
            GLES20.glUniform1f(uRound, 0f);
            GLES20.glLineWidth(3f * density);
            GLES20.glDrawArrays(GLES20.GL_LINES, 0, 2);
            lineBuf.position(3);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
            GLES20.glUniform1f(uRound, 1f);
            GLES20.glUniform1f(uSize, 22f * density);
            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1);
        }
        ensureLineBuf(3);
        lineBuf.put((float) o[0]).put((float) o[1]).put((float) o[2]).position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, lineBuf);
        GLES20.glUniform4f(uColor, 1f, 1f, 1f, 1f);
        GLES20.glUniform1f(uSize, 12f * density);
        GLES20.glDrawArrays(GLES20.GL_POINTS, 0, 1);
        GLES20.glDisableVertexAttribArray(aPos);
    }
}
