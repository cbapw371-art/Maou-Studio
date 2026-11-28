package com.ysmstudio;

import java.util.*;

/** Model geometri Bedrock (cube + poly_mesh). Ruang tampilan = ruang file dengan X dibalik (seperti Blockbench). */
public final class Model {
    public static final class Bone {
        public String name, parentName;
        public int parent = -1;
        public double[] pivot = new double[3];   // ruang file
        public double[] rot = new double[3];     // rotasi diam (ruang file)
        public Map<String, Object> raw;
        public final ArrayList<Integer> children = new ArrayList<>();
        public int vboStart, vboCount;
        public boolean hasGeo;
        public double[] bbMin = {1e9, 1e9, 1e9}, bbMax = {-1e9, -1e9, -1e9}; // ruang tampilan
        public double[] tip = new double[3];     // ruang tampilan (untuk IK)
        public boolean visible = true;
        public double[] pivotD() { return new double[]{-pivot[0], pivot[1], pivot[2]}; }
    }

    public Map<String, Object> root;
    public Map<String, Object> geo;
    public int texW = 64, texH = 64;
    public final ArrayList<Bone> bones = new ArrayList<>();
    public final HashMap<String, Integer> index = new HashMap<>();
    public int[] order = new int[0];
    /** Data vertex interleaved (pos3 nrm3 uv2); diambil renderer lalu di-null-kan. */
    public float[] vertexData;
    public int vertexCount;
    public int geomVersion = 0;

    // ---------------- parse ----------------
    @SuppressWarnings("unchecked")
    public static Model parse(String json) {
        Map<String, Object> root = Json.map(Json.parse(json));
        if (root == null) throw new RuntimeException("JSON model kosong");
        return fromMap(root);
    }

    @SuppressWarnings("unchecked")
    public static Model fromMap(Map<String, Object> root) {
        Model m = new Model();
        m.root = root;
        Object g = root.get("minecraft:geometry");
        if (g instanceof List && !((List<Object>) g).isEmpty()) {
            m.geo = Json.map(((List<Object>) g).get(0));
            Map<String, Object> d = Json.map(m.geo.get("description"));
            if (d != null) {
                m.texW = (int) Json.num(d.get("texture_width"), 64);
                m.texH = (int) Json.num(d.get("texture_height"), 64);
            }
        } else {
            for (Map.Entry<String, Object> e : root.entrySet()) {
                if (e.getKey().startsWith("geometry.") && e.getValue() instanceof Map) {
                    m.geo = (Map<String, Object>) e.getValue();
                    m.texW = (int) Json.num(m.geo.get("texturewidth"), 64);
                    m.texH = (int) Json.num(m.geo.get("textureheight"), 64);
                    break;
                }
            }
        }
        if (m.geo == null) throw new RuntimeException("Geometri tidak ditemukan di model");
        List<Object> bl = Json.list(m.geo.get("bones"));
        if (bl == null) { bl = new ArrayList<>(); m.geo.put("bones", bl); }
        for (Object o : bl) {
            Map<String, Object> bm = Json.map(o);
            if (bm == null) continue;
            Bone b = new Bone();
            b.raw = bm;
            b.name = String.valueOf(bm.get("name"));
            b.parentName = bm.get("parent") instanceof String ? (String) bm.get("parent") : null;
            b.pivot = Json.vec(bm.get("pivot"), 3, 0);
            b.rot = Json.vec(bm.get("rotation"), 3, 0);
            m.bones.add(b);
        }
        m.refresh();
        m.buildGeometry();
        return m;
    }

    /** Hitung ulang index/parent/anak/urutan. */
    public void refresh() {
        index.clear();
        for (int i = 0; i < bones.size(); i++) index.put(bones.get(i).name, i);
        for (Bone b : bones) b.children.clear();
        for (int i = 0; i < bones.size(); i++) {
            Bone b = bones.get(i);
            Integer p = b.parentName == null ? null : index.get(b.parentName);
            b.parent = (p == null || p == i) ? -1 : p;
        }
        // putus siklus
        for (int i = 0; i < bones.size(); i++) {
            int steps = 0, c = i;
            while (c >= 0 && steps++ < bones.size() + 1) c = bones.get(c).parent;
            if (c >= 0) { bones.get(i).parent = -1; bones.get(i).parentName = null; }
        }
        for (int i = 0; i < bones.size(); i++) {
            Bone b = bones.get(i);
            if (b.parent >= 0) bones.get(b.parent).children.add(i);
        }
        // urutan topologis
        int n = bones.size();
        order = new int[n];
        boolean[] done = new boolean[n];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (bones.get(i).parent < 0) k = dfs(i, k, done);
        }
        if (k < n) { int[] o2 = Arrays.copyOf(order, k); order = o2; }
        computeTips();
    }

    private int dfs(int i, int k, boolean[] done) {
        // iteratif agar aman untuk rantai panjang
        ArrayDeque<Integer> st = new ArrayDeque<>();
        st.push(i);
        while (!st.isEmpty()) {
            int c = st.pop();
            if (done[c]) continue;
            done[c] = true;
            order[k++] = c;
            ArrayList<Integer> ch = bones.get(c).children;
            for (int j = ch.size() - 1; j >= 0; j--) st.push(ch.get(j));
        }
        return k;
    }

    public void computeTips() {
        for (Bone b : bones) {
            double[] pd = b.pivotD();
            double[] tip = null;
            double best = 0.05;
            for (int ci : b.children) {
                Bone c = bones.get(ci);
                double[] cp = c.pivotD();
                double d = dist(pd, cp);
                if (d > best) { best = d; tip = cp; break; }
            }
            if (tip == null && b.hasGeo) {
                double bd = 0;
                for (int i = 0; i < 8; i++) {
                    double x = (i & 1) == 0 ? b.bbMin[0] : b.bbMax[0];
                    double y = (i & 2) == 0 ? b.bbMin[1] : b.bbMax[1];
                    double z = (i & 4) == 0 ? b.bbMin[2] : b.bbMax[2];
                    double d = dist(pd, new double[]{x, y, z});
                    if (d > bd) { bd = d; tip = new double[]{x, y, z}; }
                }
            }
            if (tip == null) tip = new double[]{pd[0], pd[1] - 3, pd[2]};
            b.tip = tip;
        }
    }

    static double dist(double[] a, double[] b) {
        double x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
        return Math.sqrt(x * x + y * y + z * z);
    }

    // ---------------- geometri ----------------
    static final class FloatList {
        float[] a = new float[1 << 16];
        int n;
        void add(double v) { if (n == a.length) a = Arrays.copyOf(a, n * 2); a[n++] = (float) v; }
    }

    private static final String[] FACES = {"north", "east", "south", "west", "up", "down"};

    public void buildGeometry() {
        FloatList out = new FloatList();
        for (Bone b : bones) {
            b.vboStart = out.n / 8;
            b.bbMin = new double[]{1e9, 1e9, 1e9};
            b.bbMax = new double[]{-1e9, -1e9, -1e9};
            boolean bm = Boolean.TRUE.equals(b.raw.get("mirror"));
            List<Object> cubes = Json.list(b.raw.get("cubes"));
            if (cubes != null) {
                for (Object co : cubes) {
                    Map<String, Object> c = Json.map(co);
                    if (c != null) {
                        try { addCube(out, c, bm, b); } catch (RuntimeException ignored) { }
                    }
                }
            }
            Map<String, Object> pm = Json.map(b.raw.get("poly_mesh"));
            if (pm != null) {
                try { addPoly(out, pm, b); } catch (RuntimeException ignored) { }
            }
            b.vboCount = out.n / 8 - b.vboStart;
            b.hasGeo = b.vboCount > 0;
        }
        vertexData = Arrays.copyOf(out.a, out.n);
        vertexCount = out.n / 8;
        geomVersion++;
        computeTips();
    }

    private static void ext(Bone b, double x, double y, double z) {
        if (x < b.bbMin[0]) b.bbMin[0] = x; if (x > b.bbMax[0]) b.bbMax[0] = x;
        if (y < b.bbMin[1]) b.bbMin[1] = y; if (y > b.bbMax[1]) b.bbMax[1] = y;
        if (z < b.bbMin[2]) b.bbMin[2] = z; if (z > b.bbMax[2]) b.bbMax[2] = z;
    }

    private static void vert(FloatList o, Bone b, double x, double y, double z, double nx, double ny, double nz, double u, double v) {
        o.add(x); o.add(y); o.add(z); o.add(nx); o.add(ny); o.add(nz); o.add(u); o.add(v);
        ext(b, x, y, z);
    }

    private void addCube(FloatList out, Map<String, Object> c, boolean boneMirror, Bone bone) {
        double[] o = Json.vec(c.get("origin"), 3, 0), s = Json.vec(c.get("size"), 3, 0);
        double inf = Json.num(c.get("inflate"), 0);
        double[] rot = Json.vec(c.get("rotation"), 3, 0);
        boolean hasRot = rot[0] != 0 || rot[1] != 0 || rot[2] != 0;
        double[] pv = Json.vec(c.get("pivot"), 3, 0);
        boolean mirror = c.containsKey("mirror") ? Boolean.TRUE.equals(c.get("mirror")) : boneMirror;
        double x0 = o[0] - inf, y0 = o[1] - inf, z0 = o[2] - inf, x1 = o[0] + s[0] + inf, y1 = o[1] + s[1] + inf, z1 = o[2] + s[2] + inf;

        double[][] rect = new double[6][];
        Object uvo = c.get("uv");
        if (uvo instanceof double[] && ((double[]) uvo).length >= 2) {
            double u = ((double[]) uvo)[0], v = ((double[]) uvo)[1], w = Math.floor(s[0]), h = Math.floor(s[1]), d = Math.floor(s[2]);
            rect[0] = new double[]{u + d, v + d, w, h};
            rect[1] = new double[]{u, v + d, d, h};
            rect[2] = new double[]{u + d + w + d, v + d, w, h};
            rect[3] = new double[]{u + d + w, v + d, d, h};
            rect[4] = new double[]{u + d, v, w, d};
            rect[5] = new double[]{u + d + w, v + d, w, -d};
            if (mirror) {
                double[] t = rect[1]; rect[1] = rect[3]; rect[3] = t;
                for (int i = 0; i < 6; i++) { rect[i] = new double[]{rect[i][0] + rect[i][2], rect[i][1], -rect[i][2], rect[i][3]}; }
            }
        } else if (uvo instanceof Map) {
            Map<String, Object> um = Json.map(uvo);
            for (int i = 0; i < 6; i++) {
                Map<String, Object> f = Json.map(um.get(FACES[i]));
                if (f == null) continue;
                double[] uv = Json.vec(f.get("uv"), 2, 0), sz = Json.vec(f.get("uv_size"), 2, 0);
                rect[i] = new double[]{uv[0], uv[1], sz[0], sz[1]};
            }
        } else return;

        double[][][] corner = {
            {{x1, y1, z0}, {x0, y1, z0}, {x0, y0, z0}, {x1, y0, z0}}, // north
            {{x1, y1, z1}, {x1, y1, z0}, {x1, y0, z0}, {x1, y0, z1}}, // east
            {{x0, y1, z1}, {x1, y1, z1}, {x1, y0, z1}, {x0, y0, z1}}, // south
            {{x0, y1, z0}, {x0, y1, z1}, {x0, y0, z1}, {x0, y0, z0}}, // west
            {{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}}, // up
            {{x0, y0, z0}, {x1, y0, z0}, {x1, y0, z1}, {x0, y0, z1}}  // down
        };
        double[][] nrm = {{0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}};
        double[] R = new double[9];
        double[] pd = {-pv[0], pv[1], pv[2]};
        if (hasRot) Mat.eulerZYX(Math.toRadians(-rot[0]), Math.toRadians(-rot[1]), Math.toRadians(rot[2]), R);
        for (int f = 0; f < 6; f++) {
            double[] r = rect[f];
            if (r == null) continue;
            double[][] uvc = {
                {r[0], r[1]}, {r[0] + r[2], r[1]}, {r[0] + r[2], r[1] + r[3]}, {r[0], r[1] + r[3]}
            };
            double[][] P = new double[4][3];
            double[] N = {-nrm[f][0], nrm[f][1], nrm[f][2]};
            for (int k = 0; k < 4; k++) {
                double[] cp = corner[f][k];
                double px = -cp[0], py = cp[1], pz = cp[2];
                if (hasRot) {
                    double dx = px - pd[0], dy = py - pd[1], dz = pz - pd[2];
                    px = pd[0] + R[0] * dx + R[1] * dy + R[2] * dz;
                    py = pd[1] + R[3] * dx + R[4] * dy + R[5] * dz;
                    pz = pd[2] + R[6] * dx + R[7] * dy + R[8] * dz;
                }
                P[k][0] = px; P[k][1] = py; P[k][2] = pz;
            }
            if (hasRot) {
                double nx = R[0] * N[0] + R[1] * N[1] + R[2] * N[2];
                double ny = R[3] * N[0] + R[4] * N[1] + R[5] * N[2];
                double nz = R[6] * N[0] + R[7] * N[1] + R[8] * N[2];
                N = new double[]{nx, ny, nz};
            }
            int[] tri = {0, 3, 2, 0, 2, 1};
            for (int t : tri)
                vert(out, bone, P[t][0], P[t][1], P[t][2], N[0], N[1], N[2], uvc[t][0] / texW, uvc[t][1] / texH);
        }
    }

    private void addPoly(FloatList out, Map<String, Object> pm, Bone bone) {
        List<Object> pos = Json.list(pm.get("positions")), nor = Json.list(pm.get("normals")), uvs = Json.list(pm.get("uvs")), polys = Json.list(pm.get("polys"));
        if (pos == null || polys == null) return;
        boolean normalized = !Boolean.FALSE.equals(pm.get("normalized_uvs"));
        for (Object po : polys) {
            List<Object> poly = Json.list(po);
            if (poly == null || poly.size() < 3) continue;
            int cnt = poly.size();
            double[][] v = new double[cnt][8];
            for (int i = 0; i < cnt; i++) {
                double[] idx = Json.vec(poly.get(i), 3, 0);
                double[] pp = Json.vec(pos.get(clamp((int) idx[0], pos.size())), 3, 0);
                double[] nn = nor == null || nor.isEmpty() ? new double[]{0, 1, 0} : Json.vec(nor.get(clamp((int) idx[1], nor.size())), 3, 0);
                double[] uu = uvs == null || uvs.isEmpty() ? new double[]{0, 0} : Json.vec(uvs.get(clamp((int) idx[2], uvs.size())), 2, 0);
                v[i][0] = -pp[0]; v[i][1] = pp[1]; v[i][2] = pp[2];
                v[i][3] = -nn[0]; v[i][4] = nn[1]; v[i][5] = nn[2];
                v[i][6] = normalized ? uu[0] : uu[0] / texW;
                v[i][7] = normalized ? uu[1] : uu[1] / texH;
            }
            for (int i = 1; i + 1 < cnt; i++) {
                int[] t = {0, i, i + 1};
                for (int k : t) vert(out, bone, v[k][0], v[k][1], v[k][2], v[k][3], v[k][4], v[k][5], v[k][6], v[k][7]);
            }
        }
    }

    private static int clamp(int i, int n) { return Math.max(0, Math.min(n - 1, i)); }

    // ---------------- edit rangka ----------------
    public Bone addBone(String name, int parent, double[] pivotFile) {
        Bone b = new Bone();
        b.name = uniqueName(name);
        b.parentName = parent >= 0 ? bones.get(parent).name : null;
        b.pivot = pivotFile.clone();
        b.raw = new LinkedHashMap<>();
        bones.add(b);
        refresh();
        return b;
    }

    public String uniqueName(String base) {
        String n = base;
        int i = 2;
        while (index.containsKey(n)) n = base + "_" + (i++);
        return n;
    }

    public void removeBone(int i) {
        Bone b = bones.get(i);
        for (Bone c : bones) if (b.name.equals(c.parentName)) c.parentName = b.parentName;
        bones.remove(i);
        refresh();
    }

    public void renameBone(int i, String nn) {
        Bone b = bones.get(i);
        if (nn.equals(b.name) || nn.isEmpty() || index.containsKey(nn)) return;
        for (Bone c : bones) if (b.name.equals(c.parentName)) c.parentName = nn;
        b.name = nn;
        refresh();
    }

    public void setParent(int i, int p) {
        Bone b = bones.get(i);
        if (p == i) return;
        // cegah siklus
        int c = p;
        while (c >= 0) { if (c == i) return; c = bones.get(c).parent; }
        b.parentName = p >= 0 ? bones.get(p).name : null;
        refresh();
    }

    public void centerPivot(int i) {
        Bone b = bones.get(i);
        if (!b.hasGeo) return;
        b.pivot = new double[]{-(b.bbMin[0] + b.bbMax[0]) / 2, (b.bbMin[1] + b.bbMax[1]) / 2, (b.bbMin[2] + b.bbMax[2]) / 2};
        computeTips();
    }

    /** Tulis perubahan rangka ke map mentah dan kembalikan JSON string. */
    public String toJson() {
        ArrayList<Object> list = new ArrayList<>();
        for (Bone b : bones) {
            Map<String, Object> m = b.raw;
            LinkedHashMap<String, Object> nm = new LinkedHashMap<>();
            nm.put("name", b.name);
            if (b.parentName != null) nm.put("parent", b.parentName);
            nm.put("pivot", b.pivot);
            if (b.rot[0] != 0 || b.rot[1] != 0 || b.rot[2] != 0) nm.put("rotation", b.rot);
            for (Map.Entry<String, Object> e : m.entrySet()) {
                String k = e.getKey();
                if (k.equals("name") || k.equals("parent") || k.equals("pivot") || k.equals("rotation")) continue;
                nm.put(k, e.getValue());
            }
            b.raw = nm;
            list.add(nm);
        }
        geo.put("bones", list);
        return Json.write(root);
    }
}
