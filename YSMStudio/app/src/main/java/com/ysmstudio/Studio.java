package com.ysmstudio;

import java.util.*;

/** Mesin editor: pose, keyframe, IK, gizmo. Tidak bergantung pada Android (bisa dites di JVM). */
public final class Studio {
    public static final int M_ROT = 0, M_MOVE = 1, M_SCALE = 2, M_PULL = 3, M_PIVOT = 4;
    public static final double EPS = 0.012;

    public Project proj;
    public Model model;
    public final Molang.Ctx ctx = new Molang.Ctx();
    public Anim base, edit;
    public String baseLabel = "-";
    public boolean baseFollowTime = false;
    public double time, speed = 1;
    public boolean playing;
    public int sel = -1;
    public int mode = M_ROT;
    public int ikChain = 2;
    public boolean invX, invY, invZ;
    public boolean showBones = true, showGrid = true;
    public double modelAlpha = 1;

    public double[] rot = new double[0], pos = new double[0], scl = new double[0], world = new double[0];
    public int version; // naik setiap pose berubah
    private boolean batch;

    // -------- muat --------
    public synchronized void setProject(Project p) {
        proj = p;
        model = p.model;
        base = null; edit = null; baseLabel = "-";
        time = 0; playing = false; sel = -1;
        structureChanged();
    }

    public synchronized void structureChanged() {
        int n = model.bones.size();
        rot = new double[n * 3]; pos = new double[n * 3]; scl = new double[n * 3]; world = new double[n * 16];
        if (sel >= n) sel = -1;
        computePose();
    }

    public double sgnX() { return invX ? 1 : -1; }
    public double sgnY() { return invY ? 1 : -1; }
    public double sgnZ() { return invZ ? -1 : 1; }

    public double duration() {
        if (edit != null) return Math.max(0.05, edit.length);
        if (base != null) return Math.max(0.05, base.length);
        return 1;
    }

    // -------- pose --------
    public synchronized void computePose() {
        if (model == null) return;
        int n = model.bones.size();
        for (int i = 0; i < n; i++) {
            Model.Bone b = model.bones.get(i);
            rot[i * 3] = b.rot[0]; rot[i * 3 + 1] = b.rot[1]; rot[i * 3 + 2] = b.rot[2];
            pos[i * 3] = pos[i * 3 + 1] = pos[i * 3 + 2] = 0;
            scl[i * 3] = scl[i * 3 + 1] = scl[i * 3 + 2] = 1;
        }
        if (base != null) base.sampleInto(baseFollowTime ? base.effectiveTime(time) : 0, ctx, model, rot, pos, scl);
        if (edit != null) edit.sampleInto(edit.effectiveTime(time), ctx, model, rot, pos, scl);
        computeWorld();
    }

    public void computeWorld() {
        double[] L = new double[16], R = new double[9];
        for (int idx = 0; idx < model.order.length; idx++) {
            int i = model.order[idx];
            Model.Bone b = model.bones.get(i);
            Mat.eulerZYX(Math.toRadians(sgnX() * rot[i * 3]), Math.toRadians(sgnY() * rot[i * 3 + 1]), Math.toRadians(sgnZ() * rot[i * 3 + 2]), R);
            double sx = scl[i * 3], sy = scl[i * 3 + 1], sz = scl[i * 3 + 2];
            double px = -b.pivot[0], py = b.pivot[1], pz = b.pivot[2];
            // A = R * diag(s)
            L[0] = R[0] * sx; L[1] = R[3] * sx; L[2] = R[6] * sx; L[3] = 0;
            L[4] = R[1] * sy; L[5] = R[4] * sy; L[6] = R[7] * sy; L[7] = 0;
            L[8] = R[2] * sz; L[9] = R[5] * sz; L[10] = R[8] * sz; L[11] = 0;
            double tx = px - pos[i * 3], ty = py + pos[i * 3 + 1], tz = pz + pos[i * 3 + 2];
            L[12] = tx - (L[0] * px + L[4] * py + L[8] * pz);
            L[13] = ty - (L[1] * px + L[5] * py + L[9] * pz);
            L[14] = tz - (L[2] * px + L[6] * py + L[10] * pz);
            L[15] = 1;
            if (b.parent >= 0) Mat.mul(world, b.parent * 16, L, 0, world, i * 16);
            else System.arraycopy(L, 0, world, i * 16, 16);
        }
        version++;
    }

    // -------- waktu --------
    public synchronized void setTime(double t) {
        time = Math.max(0, t);
        computePose();
    }

    public synchronized void advance(double dt) {
        if (edit == null && base == null) return;
        double len = duration();
        time += dt * speed;
        boolean loop = edit != null ? Boolean.TRUE.equals(edit.loop) : base != null && Boolean.TRUE.equals(base.loop);
        if (time >= len) {
            if (loop) time = time % len; else { time = len; playing = false; }
        }
        computePose();
    }

    // -------- animasi --------
    public synchronized Anim newAnim(String name, double len) {
        Anim a = new Anim();
        a.name = name; a.length = len; a.loop = Boolean.FALSE;
        edit = a;
        time = 0;
        computePose();
        return a;
    }

    public synchronized void setEdit(Anim a) { edit = a; time = 0; computePose(); }
    public synchronized void setBase(Anim a, String label) { base = a; baseLabel = label; computePose(); }

    private Anim ensureEdit() {
        if (edit == null) { edit = new Anim(); edit.name = "extra_baru"; edit.length = 1.0; }
        return edit;
    }

    private double keyTime() {
        Anim a = ensureEdit();
        double t = Math.rint(a.effectiveTime(time) * 60) / 60.0;
        return t;
    }

    /** Terapkan nilai (ruang file; rot = total termasuk diam) ke keyframe pada waktu sekarang. */
    public synchronized void setChannel(int bone, int ch, double[] v) {
        if (bone < 0 || bone >= model.bones.size()) return;
        Model.Bone b = model.bones.get(bone);
        Anim a = ensureEdit();
        double[] kv = v.clone();
        if (ch == 0) for (int k = 0; k < 3; k++) kv[k] = v[k] - b.rot[k];
        Anim.Track tr = a.track(b.name);
        tr.ch(ch).setConst(keyTime(), kv, EPS);
        double t = keyTime();
        if (t > a.length) a.length = t;
        // paksa nilai agar slider langsung terlihat
        double[] arr = ch == 0 ? rot : ch == 1 ? pos : scl;
        arr[bone * 3] = v[0]; arr[bone * 3 + 1] = v[1]; arr[bone * 3 + 2] = v[2];
        if (!batch) computeWorld();
    }

    public double[] get(int bone, int ch) {
        double[] arr = ch == 0 ? rot : ch == 1 ? pos : scl;
        return new double[]{arr[bone * 3], arr[bone * 3 + 1], arr[bone * 3 + 2]};
    }

    /** Key semua channel bone terpilih dengan nilai saat ini. */
    public synchronized void keyBone(int bone, boolean force) {
        if (bone < 0) return;
        Model.Bone b = model.bones.get(bone);
        Anim a = ensureEdit();
        Anim.Track tr = a.bones.get(b.name);
        double[] r = get(bone, 0), p = get(bone, 1), s = get(bone, 2);
        setChannel(bone, 0, r);
        boolean pd = p[0] != 0 || p[1] != 0 || p[2] != 0 || (tr != null && !tr.pos.keys.isEmpty());
        boolean sd = s[0] != 1 || s[1] != 1 || s[2] != 1 || (tr != null && !tr.scl.keys.isEmpty());
        if (pd || force) setChannel(bone, 1, p);
        if (sd || force) setChannel(bone, 2, s);
    }

    public synchronized void keyAll() {
        Anim a = ensureEdit();
        batch = true;
        try { keyAllInner(a); } finally { batch = false; computeWorld(); }
    }

    private void keyAllInner(Anim a) {
        for (int i = 0; i < model.bones.size(); i++) {
            Model.Bone b = model.bones.get(i);
            boolean changed = a.bones.containsKey(b.name);
            for (int k = 0; k < 3 && !changed; k++) {
                if (Math.abs(rot[i * 3 + k] - b.rot[k]) > 1e-6 || Math.abs(pos[i * 3 + k]) > 1e-6 || Math.abs(scl[i * 3 + k] - 1) > 1e-6) changed = true;
            }
            if (changed) keyBone(i, false);
        }
    }

    public synchronized void deleteKey(int bone) {
        if (edit == null || bone < 0) return;
        Anim.Track tr = edit.bones.get(model.bones.get(bone).name);
        if (tr == null) return;
        double t = keyTime();
        for (int i = 0; i < 3; i++) tr.ch(i).remove(t, EPS);
        if (tr.empty()) edit.bones.remove(model.bones.get(bone).name);
        computePose();
    }

    public synchronized void deleteAllKeysAtTime() {
        if (edit == null) return;
        double t = keyTime();
        ArrayList<String> rm = new ArrayList<>();
        for (Map.Entry<String, Anim.Track> e : edit.bones.entrySet()) {
            for (int i = 0; i < 3; i++) e.getValue().ch(i).remove(t, EPS);
            if (e.getValue().empty()) rm.add(e.getKey());
        }
        for (String r : rm) edit.bones.remove(r);
        computePose();
    }

    public synchronized void resetBone(int bone) {
        if (bone < 0 || edit == null) return;
        Model.Bone b = model.bones.get(bone);
        Anim.Track tr = edit.bones.get(b.name);
        double t = keyTime();
        if (tr != null) {
            setChannel(bone, 0, b.rot.clone());
            if (!tr.pos.keys.isEmpty()) setChannel(bone, 1, new double[]{0, 0, 0});
            if (!tr.scl.keys.isEmpty()) setChannel(bone, 2, new double[]{1, 1, 1});
        } else {
            // tidak ada track di edit: timpa nilai base dengan pose diam
            setChannel(bone, 0, b.rot.clone());
        }
    }

    public synchronized void resetPoseAtTime() {
        for (int i = 0; i < model.bones.size(); i++) {
            Model.Bone b = model.bones.get(i);
            if (edit != null && edit.bones.containsKey(b.name)) resetBone(i);
        }
        computePose();
    }

    /** Waktu keyframe sebelumnya/berikutnya (semua bone bila sel<0, kalau tidak bone terpilih). */
    public double stepKey(int dir) {
        if (edit == null) return time;
        TreeSet<Double> ts = new TreeSet<>();
        for (Map.Entry<String, Anim.Track> e : edit.bones.entrySet()) {
            if (sel >= 0 && !e.getKey().equals(model.bones.get(sel).name)) continue;
            for (int i = 0; i < 3; i++) for (Anim.Key k : e.getValue().ch(i).keys) ts.add(k.t);
        }
        double cur = edit.effectiveTime(time);
        Double r = dir > 0 ? ts.higher(cur + EPS) : ts.lower(cur - EPS);
        return r == null ? cur : r;
    }

    public double[] keyTimes(int bone, int ch) {
        if (edit == null || bone < 0 || bone >= model.bones.size()) return new double[0];
        Anim.Track tr = edit.bones.get(model.bones.get(bone).name);
        if (tr == null) return new double[0];
        ArrayList<Anim.Key> ks = tr.ch(ch).keys;
        double[] r = new double[ks.size()];
        for (int i = 0; i < r.length; i++) r[i] = ks.get(i).t;
        return r;
    }

    // -------- salin / tempel / mirror --------
    public double[][] clip;

    public synchronized void copyPose() {
        clip = new double[][]{rot.clone(), pos.clone(), scl.clone()};
    }

    public synchronized void pastePose() {
        if (clip == null || clip[0].length != rot.length) return;
        applyPoseArrays(clip[0], clip[1], clip[2]);
    }

    private void applyPoseArrays(double[] r, double[] p, double[] s) {
        batch = true;
        try { applyInner(r, p, s); } finally { batch = false; computeWorld(); }
    }

    private void applyInner(double[] r, double[] p, double[] s) {
        for (int i = 0; i < model.bones.size(); i++) {
            Model.Bone b = model.bones.get(i);
            boolean diff = false;
            for (int k = 0; k < 3; k++) {
                if (Math.abs(r[i * 3 + k] - rot[i * 3 + k]) > 1e-6 || Math.abs(p[i * 3 + k] - pos[i * 3 + k]) > 1e-6 || Math.abs(s[i * 3 + k] - scl[i * 3 + k]) > 1e-6) diff = true;
            }
            if (!diff) continue;
            setChannel(i, 0, new double[]{r[i * 3], r[i * 3 + 1], r[i * 3 + 2]});
            setChannel(i, 1, new double[]{p[i * 3], p[i * 3 + 1], p[i * 3 + 2]});
            setChannel(i, 2, new double[]{s[i * 3], s[i * 3 + 1], s[i * 3 + 2]});
        }
    }

    public static String mirrorName(String n) {
        String[][] pairs = {{"Left", "Right"}, {"left", "right"}, {"LEFT", "RIGHT"}, {"Right", "Left"}, {"right", "left"}, {"RIGHT", "LEFT"}};
        for (String[] p : pairs) {
            int i = n.indexOf(p[0]);
            if (i >= 0) return n.substring(0, i) + p[1] + n.substring(i + p[0].length());
        }
        if (n.endsWith("_L")) return n.substring(0, n.length() - 2) + "_R";
        if (n.endsWith("_R")) return n.substring(0, n.length() - 2) + "_L";
        if (n.startsWith("L_")) return "R_" + n.substring(2);
        if (n.startsWith("R_")) return "L_" + n.substring(2);
        return n;
    }

    public synchronized void mirrorPose() {
        int n = model.bones.size();
        double[] r = new double[n * 3], p = new double[n * 3], s = new double[n * 3];
        for (int i = 0; i < n; i++) {
            String mn = mirrorName(model.bones.get(i).name);
            Integer j = model.index.get(mn);
            int src = j == null ? i : j;
            Model.Bone bs = model.bones.get(src), bd = model.bones.get(i);
            // rotasi relatif terhadap diam, y & z dibalik; posisi x dibalik
            r[i * 3] = bd.rot[0] + (rot[src * 3] - bs.rot[0]);
            r[i * 3 + 1] = bd.rot[1] - (rot[src * 3 + 1] - bs.rot[1]);
            r[i * 3 + 2] = bd.rot[2] - (rot[src * 3 + 2] - bs.rot[2]);
            p[i * 3] = -pos[src * 3]; p[i * 3 + 1] = pos[src * 3 + 1]; p[i * 3 + 2] = pos[src * 3 + 2];
            s[i * 3] = scl[src * 3]; s[i * 3 + 1] = scl[src * 3 + 1]; s[i * 3 + 2] = scl[src * 3 + 2];
        }
        applyPoseArrays(r, p, s);
    }

    // -------- gizmo --------
    public void boneWorldPivot(int i, double[] out) {
        double[] pd = model.bones.get(i).pivotD();
        Mat.xform(world, i * 16, pd[0], pd[1], pd[2], out);
    }

    /** Sumbu gizmo (kerangka induk) -> axes[3][3]. */
    public void gizmoAxes(int i, double[][] axes) {
        Model.Bone b = model.bones.get(i);
        if (mode == M_PIVOT || b.parent < 0) {
            for (int a = 0; a < 3; a++) for (int k = 0; k < 3; k++) axes[a][k] = a == k ? 1 : 0;
            return;
        }
        double[] R = new double[9];
        Mat.rot3(world, b.parent * 16, R);
        for (int a = 0; a < 3; a++) { axes[a][0] = R[a]; axes[a][1] = R[3 + a]; axes[a][2] = R[6 + a]; }
    }

    /** Seret handle sumbu 'axis'. amount: derajat (rot), unit tampilan (move), log-faktor (scale). */
    public synchronized void dragAxis(int bone, int axis, double amount) {
        if (bone < 0) return;
        Model.Bone b = model.bones.get(bone);
        if (mode == M_ROT) {
            double[] r = get(bone, 0);
            double s = axis == 0 ? sgnX() : axis == 1 ? sgnY() : sgnZ();
            r[axis] += amount * s;
            setChannel(bone, 0, r);
        } else if (mode == M_MOVE) {
            double[] p = get(bone, 1);
            p[axis] += axis == 0 ? -amount : amount;
            setChannel(bone, 1, p);
        } else if (mode == M_SCALE) {
            double[] s = get(bone, 2);
            s[axis] = Math.max(0.001, s[axis] * Math.exp(amount));
            setChannel(bone, 2, s);
        } else if (mode == M_PIVOT) {
            if (axis == 0) b.pivot[0] -= amount; else b.pivot[axis] += amount;
            if (proj != null) proj.modelDirty = true;
            model.computeTips();
            computeWorld();
        }
    }

    public synchronized void dragUniformScale(int bone, double logf) {
        double[] s = get(bone, 2);
        for (int k = 0; k < 3; k++) s[k] = Math.max(0.001, s[k] * Math.exp(logf));
        setChannel(bone, 2, s);
    }

    // -------- IK CCD --------
    private static double nearest(double v, double ref) {
        while (v - ref > 180) v -= 360;
        while (v - ref < -180) v += 360;
        return v;
    }

    /** Tarik ujung (tip) bone terpilih ke target (ruang tampilan). */
    public synchronized void pull(int bone, double[] target, int chain) {
        if (bone < 0) return;
        ArrayList<Integer> ch = new ArrayList<>();
        int c = bone;
        for (int k = 0; k < chain && c >= 0; k++) { ch.add(c); c = model.bones.get(c).parent; }
        double[] pj = new double[3], tp = new double[3], R = new double[9], Rl = new double[9], P = new double[9], Rw = new double[9], eu = new double[3];
        double[] tipD = model.bones.get(bone).tip;
        for (int iter = 0; iter < 8; iter++) {
            for (int j : ch) {
                boneWorldPivot(j, pj);
                Mat.xform(world, bone * 16, tipD[0], tipD[1], tipD[2], tp);
                double ax = tp[0] - pj[0], ay = tp[1] - pj[1], az = tp[2] - pj[2];
                double bx = target[0] - pj[0], by = target[1] - pj[1], bz = target[2] - pj[2];
                double al = Math.sqrt(ax * ax + ay * ay + az * az), bl = Math.sqrt(bx * bx + by * by + bz * bz);
                if (al < 1e-6 || bl < 1e-6) continue;
                double cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
                double cl = Math.sqrt(cx * cx + cy * cy + cz * cz);
                if (cl < 1e-9) continue;
                double ang = Math.atan2(cl, ax * bx + ay * by + az * bz);
                ang = Math.min(ang, Math.toRadians(35));
                Mat.axisAngle(cx / cl, cy / cl, cz / cl, ang, Rw);
                Model.Bone mb = model.bones.get(j);
                if (mb.parent >= 0) Mat.rot3(world, mb.parent * 16, P); else { Arrays.fill(P, 0); P[0] = P[4] = P[8] = 1; }
                Mat.eulerZYX(Math.toRadians(sgnX() * rot[j * 3]), Math.toRadians(sgnY() * rot[j * 3 + 1]), Math.toRadians(sgnZ() * rot[j * 3 + 2]), Rl);
                double[] Pt = new double[9];
                Mat.transpose3(P, Pt);
                double[] M = new double[9];
                Mat.mul3(Rw, P, M);
                Mat.mul3(Pt, M, M);
                Mat.mul3(M, Rl, M);
                Mat.toEulerZYX(M, eu);
                double rx = nearest(Math.toDegrees(eu[0]) * sgnX(), rot[j * 3]);
                double ry = nearest(Math.toDegrees(eu[1]) * sgnY(), rot[j * 3 + 1]);
                double rz = nearest(Math.toDegrees(eu[2]) * sgnZ(), rot[j * 3 + 2]);
                rot[j * 3] = rx; rot[j * 3 + 1] = ry; rot[j * 3 + 2] = rz;
                computeWorld();
            }
        }
        for (int j : ch) setChannel(j, 0, new double[]{rot[j * 3], rot[j * 3 + 1], rot[j * 3 + 2]});
    }

    // -------- ekspor / simpan --------
    public synchronized void commitEdit(String display) {
        if (edit == null || proj == null) return;
        proj.commitExtra(edit, display);
    }

    public static final class AnimRef {
        public String file, name;
        @Override public String toString() { return file.replace("animations/", "").replace(".animation.json", "") + " : " + name; }
    }

    public List<AnimRef> listAnims() {
        ArrayList<AnimRef> r = new ArrayList<>();
        if (proj == null) return r;
        for (Project.AnimFile f : proj.animFiles.values()) {
            if (f.root == null) continue;
            Map<String, Object> am = Json.map(f.root.get("animations"));
            if (am == null) continue;
            for (String n : am.keySet()) {
                AnimRef a = new AnimRef();
                a.file = f.path; a.name = n;
                r.add(a);
            }
        }
        return r;
    }

    public Anim loadAnim(AnimRef r) {
        Project.AnimFile f = proj.animFiles.get(r.file);
        if (f == null || f.root == null) return null;
        Map<String, Object> m = Json.map(f.anims().get(r.name));
        return m == null ? null : Anim.fromMap(r.name, m);
    }
}
