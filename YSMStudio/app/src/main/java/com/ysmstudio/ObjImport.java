package com.ysmstudio;

import java.io.*;
import java.util.*;

/** Impor OBJ -> model Bedrock poly_mesh dengan rangka (per grup atau auto-rig humanoid). */
public final class ObjImport {
    static final class FloatBuf {
        float[] a = new float[3000];
        int n;
        void add(float v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = v; }
    }

    public static final class Opts {
        public boolean flipX = true;   // OBJ Roblox/Blender (depan -Z): true
        public boolean flipZ = false;  // OBJ depan +Z: flipZ=true, flipX=false
        public double targetHeight = 30;
        public boolean autoRig = true;
        public double torsoHalf = 0.20, neckY = 0.80, hipY = 0.47;
        public String rootName = "girl";
    }

    final FloatBuf v = new FloatBuf(), vt = new FloatBuf(), vn = new FloatBuf();
    final ArrayList<int[]> faces = new ArrayList<>();  // [v,vt,vn]*k
    final ArrayList<Integer> faceGroup = new ArrayList<>();
    final ArrayList<String> groups = new ArrayList<>();
    public int faceCount() { return faces.size(); }
    public int groupCount() { return groups.size(); }

    public static ObjImport parse(InputStream in) throws IOException {
        ObjImport o = new ObjImport();
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 1 << 16);
        String line;
        int cur = -1;
        HashMap<String, Integer> gi = new HashMap<>();
        while ((line = r.readLine()) != null) {
            if (line.length() < 2) continue;
            char c = line.charAt(0);
            if (c == 'v') {
                char c1 = line.charAt(1);
                if (c1 == ' ') { float[] f = floats(line, 2, 3); o.v.add(f[0]); o.v.add(f[1]); o.v.add(f[2]); }
                else if (c1 == 't') { float[] f = floats(line, 3, 2); o.vt.add(f[0]); o.vt.add(f[1]); }
                else if (c1 == 'n') { float[] f = floats(line, 3, 3); o.vn.add(f[0]); o.vn.add(f[1]); o.vn.add(f[2]); }
            } else if (c == 'f' && line.charAt(1) == ' ') {
                String[] t = line.substring(2).trim().split("\\s+");
                int[] f = new int[t.length * 3];
                for (int i = 0; i < t.length; i++) {
                    String[] p = t[i].split("/", -1);
                    f[i * 3] = idx(p.length > 0 ? p[0] : "", o.v.n / 3);
                    f[i * 3 + 1] = idx(p.length > 1 ? p[1] : "", o.vt.n / 2);
                    f[i * 3 + 2] = idx(p.length > 2 ? p[2] : "", o.vn.n / 3);
                }
                if (cur < 0) { cur = 0; gi.put("mesh", 0); o.groups.add("mesh"); }
                o.faces.add(f);
                o.faceGroup.add(cur);
            } else if (c == 'o' || c == 'g') {
                String name = line.substring(1).trim();
                if (name.isEmpty()) name = "grup" + o.groups.size();
                Integer g = gi.get(name);
                if (g == null) { g = o.groups.size(); gi.put(name, g); o.groups.add(name); }
                cur = g;
            }
        }
        if (o.faces.isEmpty()) throw new IOException("OBJ tidak punya face");
        return o;
    }

    static int idx(String s, int count) {
        if (s.isEmpty()) return -1;
        int i = Integer.parseInt(s);
        return i > 0 ? i - 1 : count + i;
    }

    static float[] floats(String line, int from, int n) {
        float[] r = new float[n];
        int p = from, len = line.length();
        for (int k = 0; k < n; k++) {
            while (p < len && line.charAt(p) <= ' ') p++;
            int st = p;
            while (p < len && line.charAt(p) > ' ') p++;
            if (st < p) { try { r[k] = Float.parseFloat(line.substring(st, p)); } catch (NumberFormatException e) { r[k] = 0; } }
        }
        return r;
    }

    // ---- bangun model ----
    static final class Spec {
        String name, parent;
        double[] pivot = new double[3];
        ArrayList<Integer> faces = new ArrayList<>();
    }

    public Model build(Opts op) {
        int nv = v.n / 3;
        double[] px = new double[nv], py = new double[nv], pz = new double[nv];
        double mnx = 1e18, mny = 1e18, mnz = 1e18, mxx = -1e18, mxy = -1e18, mxz = -1e18;
        for (int i = 0; i < nv; i++) {
            double x = v.a[i * 3], y = v.a[i * 3 + 1], z = v.a[i * 3 + 2];
            if (op.flipX) x = -x;
            if (op.flipZ) z = -z;
            px[i] = x; py[i] = y; pz[i] = z;
            mnx = Math.min(mnx, x); mxx = Math.max(mxx, x);
            mny = Math.min(mny, y); mxy = Math.max(mxy, y);
            mnz = Math.min(mnz, z); mxz = Math.max(mxz, z);
        }
        double sc = op.targetHeight / Math.max(1e-9, mxy - mny);
        double cx = (mnx + mxx) / 2, cz = (mnz + mxz) / 2;
        for (int i = 0; i < nv; i++) {
            px[i] = (px[i] - cx) * sc; py[i] = (py[i] - mny) * sc; pz[i] = (pz[i] - cz) * sc;
        }
        double H = op.targetHeight;
        ArrayList<Spec> specs = op.autoRig ? humanoid(px, py, pz, H, op) : byGroup(px, py, pz, op);

        ArrayList<Object> bones = new ArrayList<>();
        for (Spec s : specs) {
            LinkedHashMap<String, Object> b = new LinkedHashMap<>();
            b.put("name", s.name);
            if (s.parent != null) b.put("parent", s.parent);
            b.put("pivot", s.pivot);
            if (!s.faces.isEmpty()) b.put("poly_mesh", polyMesh(s.faces, px, py, pz, sc, op));
            bones.add(b);
        }
        LinkedHashMap<String, Object> desc = new LinkedHashMap<>();
        desc.put("identifier", "geometry.unknown");
        desc.put("texture_width", 1024.0);
        desc.put("texture_height", 1024.0);
        desc.put("visible_bounds_width", 4.0);
        desc.put("visible_bounds_height", 4.0);
        desc.put("visible_bounds_offset", new double[]{0, 1, 0});
        LinkedHashMap<String, Object> geo = new LinkedHashMap<>();
        geo.put("description", desc);
        geo.put("bones", bones);
        LinkedHashMap<String, Object> root = new LinkedHashMap<>();
        root.put("format_version", "1.12.0");
        root.put("minecraft:geometry", new ArrayList<Object>(Collections.singletonList(geo)));
        return Model.fromMap(root);
    }

    ArrayList<Spec> byGroup(double[] px, double[] py, double[] pz, Opts op) {
        ArrayList<Spec> out = new ArrayList<>();
        Spec root = new Spec(); root.name = op.rootName; out.add(root);
        Spec[] gs = new Spec[groups.size()];
        for (int g = 0; g < gs.length; g++) {
            Spec s = new Spec();
            s.name = groups.get(g).replaceAll("[^A-Za-z0-9_\\-]", "_");
            s.parent = root.name;
            gs[g] = s;
        }
        for (int f = 0; f < faces.size(); f++) gs[faceGroup.get(f)].faces.add(f);
        for (Spec s : gs) {
            if (s.faces.isEmpty()) continue;
            double mx = 0, mn = 1e18, mz = 0; int c = 0;
            for (int f : s.faces) {
                int[] fa = faces.get(f);
                for (int k = 0; k < fa.length; k += 3) { int vi = fa[k]; mx += px[vi]; mz += pz[vi]; mn = Math.min(mn, py[vi]); c++; }
            }
            s.pivot = new double[]{mx / c, mn, mz / c};
            out.add(s);
        }
        return out;
    }

    ArrayList<Spec> humanoid(double[] px, double[] py, double[] pz, double H, Opts op) {
        double neckY = op.neckY * H, hipY = op.hipY * H, torsoHalf = op.torsoHalf * H;
        double shoulderY = neckY - 0.03 * H, wristY = hipY, elbowY = (shoulderY + wristY) / 2, kneeY = hipY * 0.5, ankleY = 0.08 * H;
        String[] names = {"girl", "Root", "AllBody", "DownBody", "UpBody", "ubody", "UpperBody", "Arm", "AllHead", "Head",
            "RightArm", "RightForeArm", "RightHand", "LeftArm", "LeftForeArm", "LeftHand",
            "RightLeg", "RightLowerLeg", "RightFoot", "LeftLeg", "LeftLowerLeg", "LeftFoot"};
        String[] parents = {null, "girl", "Root", "AllBody", "AllBody", "UpBody", "ubody", "UpperBody", "UpperBody", "AllHead",
            "Arm", "RightArm", "RightForeArm", "Arm", "LeftArm", "LeftForeArm",
            "DownBody", "RightLeg", "RightLowerLeg", "DownBody", "LeftLeg", "LeftLowerLeg"};
        HashMap<String, Spec> sm = new HashMap<>();
        ArrayList<Spec> out = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            Spec s = new Spec(); s.name = names[i]; s.parent = parents[i]; sm.put(names[i], s); out.add(s);
        }
        double[][] sum = new double[names.length][4]; // x, z, minx, maxx accum
        for (int f = 0; f < faces.size(); f++) {
            int[] fa = faces.get(f);
            double x = 0, y = 0, z = 0; int c = fa.length / 3;
            for (int k = 0; k < fa.length; k += 3) { int vi = fa[k]; x += px[vi]; y += py[vi]; z += pz[vi]; }
            x /= c; y /= c; z /= c;
            String n;
            boolean right = x < 0; // file: karakter kanan = -X
            if (y > neckY) n = "Head";
            else if (Math.abs(x) > torsoHalf && y > hipY * 0.9) {
                String side = right ? "Right" : "Left";
                if (y > elbowY) n = side + "Arm"; else if (y > wristY) n = side + "ForeArm"; else n = side + "Hand";
            } else if (y > hipY) n = "UpBody";
            else {
                String side = right ? "Right" : "Left";
                if (y > kneeY) n = side + "Leg"; else if (y > ankleY) n = side + "LowerLeg"; else n = side + "Foot";
            }
            sm.get(n).faces.add(f);
        }
        // pivot dari geometri
        for (Spec s : out) {
            if (s.faces.isEmpty()) continue;
            double mnx = 1e18, mxx = -1e18, mz = 0; int c = 0;
            for (int f : s.faces) {
                int[] fa = faces.get(f);
                for (int k = 0; k < fa.length; k += 3) { int vi = fa[k]; mnx = Math.min(mnx, px[vi]); mxx = Math.max(mxx, px[vi]); mz += pz[vi]; c++; }
            }
            s.pivot = new double[]{(mnx + mxx) / 2, 0, mz / c};
        }
        double headZ = sm.get("Head").pivot[2], bodyZ = sm.get("UpBody").faces.isEmpty() ? 0 : sm.get("UpBody").pivot[2];
        setPivot(sm, "girl", 0, 0, 0);
        setPivot(sm, "Root", 0, 0, 0);
        setPivot(sm, "AllBody", 0, hipY, bodyZ);
        setPivot(sm, "DownBody", 0, hipY, bodyZ);
        setPivot(sm, "UpBody", 0, hipY, bodyZ);
        setPivot(sm, "ubody", 0, (hipY + shoulderY) / 2, bodyZ);
        setPivot(sm, "UpperBody", 0, shoulderY, bodyZ);
        setPivot(sm, "Arm", 0, shoulderY, bodyZ);
        setPivot(sm, "AllHead", 0, neckY, headZ);
        setPivot(sm, "Head", 0, neckY, headZ);
        for (String side : new String[]{"Right", "Left"}) {
            double sgn = side.equals("Right") ? -1 : 1;
            Spec a = sm.get(side + "Arm");
            double ax = a.faces.isEmpty() ? sgn * (torsoHalf + 0.05 * H) : a.pivot[0];
            double az = a.faces.isEmpty() ? bodyZ : a.pivot[2];
            setPivot(sm, side + "Arm", ax, shoulderY, az);
            setPivot(sm, side + "ForeArm", ax, elbowY, az);
            setPivot(sm, side + "Hand", ax, wristY, az);
            Spec l = sm.get(side + "Leg");
            double lx = l.faces.isEmpty() ? sgn * torsoHalf * 0.5 : l.pivot[0];
            double lz = l.faces.isEmpty() ? bodyZ : l.pivot[2];
            setPivot(sm, side + "Leg", lx, hipY, lz);
            setPivot(sm, side + "LowerLeg", lx, kneeY, lz);
            setPivot(sm, side + "Foot", lx, ankleY, lz);
        }
        return out;
    }

    static void setPivot(HashMap<String, Spec> sm, String n, double x, double y, double z) {
        sm.get(n).pivot = new double[]{x, y, z};
    }

    Map<String, Object> polyMesh(List<Integer> fl, double[] px, double[] py, double[] pz, double sc, Opts op) {
        HashMap<Integer, Integer> pm = new HashMap<>(), nm = new HashMap<>(), um = new HashMap<>();
        ArrayList<Object> pos = new ArrayList<>(), nor = new ArrayList<>(), uvs = new ArrayList<>(), polys = new ArrayList<>();
        for (int f : fl) {
            int[] fa = faces.get(f);
            int cnt = fa.length / 3;
            if (cnt < 3) continue;
            // normal geometri sebagai cadangan
            double[] gn = null;
            ArrayList<Object> poly = new ArrayList<>(cnt);
            for (int k = 0; k < cnt; k++) {
                int vi = fa[k * 3], ti = fa[k * 3 + 1], ni = fa[k * 3 + 2];
                Integer a = pm.get(vi);
                if (a == null) { a = pos.size(); pm.put(vi, a); pos.add(new double[]{r4(px[vi]), r4(py[vi]), r4(pz[vi])}); }
                Integer b;
                if (ni >= 0) {
                    b = nm.get(ni);
                    if (b == null) {
                        double nx = vn.a[ni * 3], ny = vn.a[ni * 3 + 1], nz = vn.a[ni * 3 + 2];
                        if (op.flipX) nx = -nx;
                        if (op.flipZ) nz = -nz;
                        b = nor.size(); nm.put(ni, b); nor.add(new double[]{r4(nx), r4(ny), r4(nz)});
                    }
                } else {
                    if (gn == null) gn = faceNormal(fa, px, py, pz);
                    int key = -1 - f;
                    b = nm.get(key);
                    if (b == null) { b = nor.size(); nm.put(key, b); nor.add(new double[]{r4(gn[0]), r4(gn[1]), r4(gn[2])}); }
                }
                Integer c;
                if (ti >= 0) {
                    c = um.get(ti);
                    if (c == null) { c = uvs.size(); um.put(ti, c); uvs.add(new double[]{r5(vt.a[ti * 2]), r5(1 - vt.a[ti * 2 + 1])}); }
                } else {
                    c = um.get(-1);
                    if (c == null) { c = uvs.size(); um.put(-1, c); uvs.add(new double[]{0, 0}); }
                }
                poly.add(new double[]{a, b, c});
            }
            polys.add(poly);
        }
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        m.put("normalized_uvs", Boolean.TRUE);
        m.put("positions", pos);
        m.put("normals", nor);
        m.put("uvs", uvs);
        m.put("polys", polys);
        return m;
    }

    static double r4(double d) { return Math.rint(d * 10000) / 10000; }
    static double r5(double d) { return Math.rint(d * 100000) / 100000; }

    double[] faceNormal(int[] fa, double[] px, double[] py, double[] pz) {
        int a = fa[0], b = fa[3], c = fa[6];
        double ux = px[b] - px[a], uy = py[b] - py[a], uz = pz[b] - pz[a], vx = px[c] - px[a], vy = py[c] - py[a], vz = pz[c] - pz[a];
        double nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        double l = Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (l < 1e-12) return new double[]{0, 1, 0};
        return new double[]{nx / l, ny / l, nz / l};
    }
}
