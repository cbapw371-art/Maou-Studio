package com.ysmstudio;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Paket YSM (ZIP) di memori. */
public final class Project {
    public static final class AnimFile {
        public String path;
        public Map<String, Object> root;
        public boolean dirty;
        public Map<String, Object> anims() {
            Map<String, Object> a = Json.map(root.get("animations"));
            if (a == null) { a = new LinkedHashMap<>(); root.put("animations", a); }
            return a;
        }
    }

    public final LinkedHashMap<String, byte[]> files = new LinkedHashMap<>();
    public Map<String, Object> ysm;
    public Model model;
    public String modelPath = "models/main.json";
    public String texPath = "textures/texture.png";
    public final LinkedHashMap<String, AnimFile> animFiles = new LinkedHashMap<>();
    public String extraPath = "animations/extra.animation.json";
    public boolean modelDirty, ysmDirty;
    public String name = "model";

    static final String TEMPLATE = "{\"spec\":2,\"metadata\":{\"name\":\"model\",\"tips\":\"\",\"license\":{\"type\":\"\",\"desc\":\"\"},\"authors\":[{\"name\":\"\",\"role\":\"model\"}]},"
            + "\"properties\":{\"width_scale\":0.7,\"height_scale\":0.7,\"extra_animation\":{}},"
            + "\"files\":{\"player\":{\"model\":{\"main\":\"models/main.json\"},\"animation\":{\"extra\":\"animations/extra.animation.json\"},\"texture\":[{\"uv\":\"textures/texture.png\"}]}}}";

    public static Project empty(Model m, byte[] png) {
        Project p = new Project();
        p.ysm = Json.map(Json.parse(TEMPLATE));
        p.model = m;
        p.modelDirty = true;
        p.ysmDirty = true;
        if (png != null) p.files.put(p.texPath, png);
        p.ensureExtraFile();
        return p;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(1 << 16);
        byte[] buf = new byte[1 << 15];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toByteArray();
    }

    public static LinkedHashMap<String, byte[]> readZip(InputStream in) throws IOException {
        LinkedHashMap<String, byte[]> raw = new LinkedHashMap<>();
        ZipInputStream zin = new ZipInputStream(new BufferedInputStream(in));
        ZipEntry e;
        while ((e = zin.getNextEntry()) != null) {
            if (e.isDirectory()) continue;
            String n = e.getName().replace('\\', '/');
            while (n.startsWith("/")) n = n.substring(1);
            if (n.startsWith("__MACOSX/") || n.endsWith(".DS_Store")) continue;
            raw.put(n, readAll(zin));
        }
        // buang folder pembungkus (prefix) jika ysm.json ada di dalam subfolder
        String best = null;
        for (String n : raw.keySet()) {
            if (n.equals("ysm.json") || n.endsWith("/ysm.json")) {
                if (best == null || n.length() < best.length()) best = n;
            }
        }
        String prefix = best == null ? "" : best.substring(0, best.length() - "ysm.json".length());
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> e2 : raw.entrySet()) {
            String n = e2.getKey();
            if (prefix.isEmpty()) out.put(n, e2.getValue());
            else if (n.startsWith(prefix)) out.put(n.substring(prefix.length()), e2.getValue());
        }
        return out;
    }

    static String str(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    public static Project load(InputStream in, String displayName) throws IOException {
        Project p = new Project();
        p.name = displayName == null ? "model" : displayName;
        p.files.putAll(readZip(in));
        byte[] y = p.files.get("ysm.json");
        p.ysm = y == null ? Json.map(Json.parse(TEMPLATE)) : Json.map(Json.parse(str(y)));
        if (p.ysm == null) p.ysm = Json.map(Json.parse(TEMPLATE));
        Map<String, Object> player = Json.path(p.ysm, "files", "player");
        // model
        String mp = null;
        if (player != null) {
            Map<String, Object> mm = Json.map(player.get("model"));
            if (mm != null && mm.get("main") instanceof String) mp = (String) mm.get("main");
        }
        if (mp == null || !p.files.containsKey(mp)) mp = p.files.containsKey("models/main.json") ? "models/main.json" : null;
        if (mp == null) {
            for (String n : p.files.keySet()) if (n.startsWith("models/") && n.endsWith(".json") && !n.contains("arrow") && !n.contains("arm")) { mp = n; break; }
        }
        if (mp == null) throw new IOException("models/main.json tidak ada di ZIP");
        p.modelPath = mp;
        p.model = Model.parse(str(p.files.get(mp)));
        // tekstur
        String tp = null;
        if (player != null && player.get("texture") instanceof List) {
            List<Object> tl = Json.list(player.get("texture"));
            if (!tl.isEmpty()) {
                Object t0 = tl.get(0);
                if (t0 instanceof String) tp = (String) t0;
                else if (t0 instanceof Map && ((Map<?, ?>) t0).get("uv") instanceof String) tp = (String) ((Map<?, ?>) t0).get("uv");
            }
        }
        if (tp == null || !p.files.containsKey(tp)) {
            tp = null;
            for (String n : p.files.keySet()) {
                String l = n.toLowerCase(Locale.ROOT);
                if (l.startsWith("textures/") && l.endsWith(".png") && !l.contains("arrow") && !l.contains("gui")) { tp = n; break; }
            }
        }
        if (tp != null) p.texPath = tp;
        // animasi
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        if (player != null) {
            Map<String, Object> am = Json.map(player.get("animation"));
            if (am != null) for (Object v : am.values()) if (v instanceof String) paths.add((String) v);
        }
        for (String n : p.files.keySet()) if (n.startsWith("animations/") && n.endsWith(".json")) paths.add(n);
        for (String ap : paths) {
            if (p.files.containsKey(ap)) { AnimFile f = new AnimFile(); f.path = ap; p.animFiles.put(ap, f); }
        }
        if (player != null) {
            Map<String, Object> am = Json.map(player.get("animation"));
            if (am != null && am.get("extra") instanceof String) p.extraPath = (String) am.get("extra");
        }
        return p;
    }

    /** Parse animasi (lazy) – panggil dari thread latar. */
    public void parseAnimFiles() {
        for (AnimFile f : animFiles.values()) {
            if (f.root != null) continue;
            try {
                byte[] b = files.get(f.path);
                f.root = b == null ? null : Json.map(Json.parse(str(b)));
            } catch (RuntimeException ex) { f.root = null; }
            if (f.root == null) { f.root = new LinkedHashMap<>(); }
        }
    }

    public AnimFile ensureExtraFile() {
        AnimFile f = animFiles.get(extraPath);
        if (f == null) {
            f = new AnimFile();
            f.path = extraPath;
            f.root = new LinkedHashMap<>();
            f.root.put("format_version", "1.8.0");
            f.root.put("animations", new LinkedHashMap<String, Object>());
            animFiles.put(extraPath, f);
            f.dirty = true;
            Map<String, Object> am = Json.ensure(ysm, "files", "player", "animation");
            if (!(am.get("extra") instanceof String)) am.put("extra", extraPath);
            ysmDirty = true;
        }
        if (f.root == null) parseAnimFiles();
        return f;
    }

    /** Simpan animasi hasil edit ke file extra + daftar extra_animation. */
    public void commitExtra(Anim a, String display) {
        AnimFile f = ensureExtraFile();
        f.anims().put(a.name, a.toMap());
        f.dirty = true;
        Map<String, Object> prop = Json.ensure(ysm, "properties");
        Map<String, Object> ea = Json.map(prop.get("extra_animation"));
        if (ea == null) { ea = new LinkedHashMap<>(); prop.put("extra_animation", ea); }
        if (!ea.containsKey(a.name) || display != null) ea.put(a.name, display == null || display.isEmpty() ? a.name : display);
        ysmDirty = true;
    }

    public void removeExtra(String name) {
        AnimFile f = animFiles.get(extraPath);
        if (f != null && f.root != null) { f.anims().remove(name); f.dirty = true; }
        Map<String, Object> ea = Json.path(ysm, "properties", "extra_animation");
        if (ea != null) ea.remove(name);
        ysmDirty = true;
    }

    public void setTexture(byte[] png) {
        files.put(texPath, png);
    }

    /** Gabungkan animasi/controller/function dari paket lain (nama bone harus cocok). */
    public int importAnimationsFrom(Project o) {
        int n = 0;
        o.parseAnimFiles();
        for (Map.Entry<String, byte[]> e : o.files.entrySet()) {
            String k = e.getKey();
            if (k.startsWith("animations/") || k.startsWith("controller/") || k.startsWith("functions/")) {
                if (!files.containsKey(k)) { files.put(k, e.getValue()); n++; }
            }
        }
        for (String ap : o.animFiles.keySet()) {
            if (!animFiles.containsKey(ap) && files.containsKey(ap)) { AnimFile f = new AnimFile(); f.path = ap; animFiles.put(ap, f); }
        }
        Map<String, Object> mine = Json.ensure(ysm, "files", "player");
        Map<String, Object> theirs = Json.path(o.ysm, "files", "player");
        if (theirs != null) {
            Map<String, Object> ta = Json.map(theirs.get("animation"));
            Map<String, Object> ma = Json.ensure(mine, "animation");
            if (ta != null) for (Map.Entry<String, Object> e : ta.entrySet()) if (!ma.containsKey(e.getKey())) ma.put(e.getKey(), e.getValue());
            if (theirs.get("animation_controllers") != null && mine.get("animation_controllers") == null) mine.put("animation_controllers", theirs.get("animation_controllers"));
        }
        Map<String, Object> tp = Json.path(o.ysm, "properties");
        if (tp != null) {
            Map<String, Object> mp = Json.ensure(ysm, "properties");
            for (Map.Entry<String, Object> e : tp.entrySet()) {
                if (e.getKey().equals("width_scale") || e.getKey().equals("height_scale")) continue;
                if (!mp.containsKey(e.getKey())) mp.put(e.getKey(), e.getValue());
                else if (e.getKey().equals("extra_animation") && mp.get(e.getKey()) instanceof Map && e.getValue() instanceof Map) {
                    Map<String, Object> a = Json.map(mp.get(e.getKey())), b = Json.map(e.getValue());
                    for (Map.Entry<String, Object> x : b.entrySet()) if (!a.containsKey(x.getKey())) a.put(x.getKey(), x.getValue());
                }
            }
        }
        ysmDirty = true;
        return n;
    }

    public void save(OutputStream os) throws IOException {
        ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(os, 1 << 16));
        z.setLevel(6);
        LinkedHashMap<String, byte[]> out = new LinkedHashMap<>(files);
        if (model != null && (modelDirty || !out.containsKey(modelPath))) out.put(modelPath, model.toJson().getBytes(StandardCharsets.UTF_8));
        for (AnimFile f : animFiles.values()) if (f.dirty && f.root != null) out.put(f.path, Json.write(f.root).getBytes(StandardCharsets.UTF_8));
        if (ysmDirty || !out.containsKey("ysm.json")) {
            Map<String, Object> m = Json.ensure(ysm, "files", "player", "model");
            m.put("main", modelPath);
            out.put("ysm.json", Json.write(ysm).getBytes(StandardCharsets.UTF_8));
        }
        for (Map.Entry<String, byte[]> e : out.entrySet()) {
            z.putNextEntry(new ZipEntry(e.getKey()));
            z.write(e.getValue());
            z.closeEntry();
        }
        z.finish();
        z.flush();
    }
}
