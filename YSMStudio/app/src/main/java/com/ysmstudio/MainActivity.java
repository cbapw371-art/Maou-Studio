package com.ysmstudio;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    static final int RQ_OPEN_ZIP = 1, RQ_SAVE_ZIP = 2, RQ_OPEN_OBJ = 3, RQ_OPEN_IMG = 4, RQ_OPEN_VIDEO = 5, RQ_OPEN_TEX = 6,
            RQ_SAVE_ANIM = 7, RQ_SAVE_MODEL = 8, RQ_IMPORT_ZIP = 9;

    final Studio st = new Studio();
    Renderer rd;
    GLSurfaceView gl;
    TimelineView timeline;
    TextView status, timeLabel, boneLabel;
    final Handler ui = new Handler(Looper.getMainLooper());
    float dp;
    boolean updating;
    boolean lowMem;

    // panel
    FrameLayout panelHost;
    final ArrayList<View> tabs = new ArrayList<>();
    final ArrayList<Button> tabBtns = new ArrayList<>();
    final Button[] modeBtns = new Button[5];
    Button playBtn, ikBtn;

    // pose sliders
    SeekBar[] sbRot = new SeekBar[3], sbPos = new SeekBar[3], sbScl = new SeekBar[3];
    TextView[] tvRot = new TextView[3], tvPos = new TextView[3], tvScl = new TextView[3];

    // bone list
    ListView boneList;
    EditText boneFilter;
    ArrayAdapter<String> boneAdapter;
    final ArrayList<Integer> shownBones = new ArrayList<>();

    // ref
    Uri videoUri;
    MediaMetadataRetriever mmr;
    long videoDurMs = 0;
    boolean videoSync;
    double videoOffset = 0, videoRate = 1;
    volatile boolean frameBusy;
    volatile long framePending = -1;
    SeekBar sbVideo;
    TextView tvVideo;

    // pending ops
    ObjImport pendingObj;
    Project pendingImport;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dp = getResources().getDisplayMetrics().density;
        ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        lowMem = am.isLowRamDevice() || am.getMemoryClass() <= 128;
        buildUi();
        // model kosong awal: bikin proyek kosong supaya renderer tidak null
        toast("Buka ZIP model YSM, atau impor OBJ lewat tab Model");
        setStatus("Belum ada model. Tap [Buka ZIP].");
        ui.postDelayed(tick, 100);
    }

    // ------------------------------------------------------------------ UI
    int px(int v) { return (int) (v * dp + 0.5f); }

    Button btn(String t, View.OnClickListener l) {
        Button x = new Button(this);
        x.setText(t);
        x.setTextSize(11);
        x.setAllCaps(false);
        x.setTextColor(0xFFE8ECF4);
        x.setBackgroundColor(0xFF2E3544);
        x.setMinWidth(0); x.setMinimumWidth(0); x.setMinHeight(0); x.setMinimumHeight(0);
        x.setPadding(px(9), px(7), px(9), px(7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(px(2), px(2), px(2), px(2));
        x.setLayoutParams(lp);
        x.setOnClickListener(l);
        return x;
    }

    TextView label(String t) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(0xFFB9C1D3);
        v.setTextSize(12);
        v.setPadding(px(4), px(4), px(4), px(2));
        return v;
    }

    HorizontalScrollView hrow(View... vs) {
        HorizontalScrollView sv = new HorizontalScrollView(this);
        sv.setHorizontalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : vs) l.addView(v);
        sv.addView(l);
        return sv;
    }

    LinearLayout vbox() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(px(6), px(4), px(6), px(4));
        return l;
    }

    LinearLayout wrapRow(View... vs) {
        // baris yang membungkus (pakai beberapa HorizontalScroll)
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : vs) l.addView(v);
        return l;
    }

    void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF12141A);

        // bar atas
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF1B1E25);
        top.addView(btn("Buka ZIP", v -> pickFile(RQ_OPEN_ZIP, "*/*")));
        top.addView(btn("Simpan ZIP", v -> saveZip()));
        top.addView(btn("Ekspor JSON", v -> exportMenu()));
        status = new TextView(this);
        status.setTextColor(0xFF9AA3B5);
        status.setTextSize(11);
        status.setSingleLine(true);
        status.setPadding(px(6), 0, px(4), 0);
        top.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(top);

        // viewport
        FrameLayout vp = new FrameLayout(this);
        gl = new GLSurfaceView(this);
        gl.setEGLContextClientVersion(2);
        gl.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        gl.setPreserveEGLContextOnPause(true);
        rd = new Renderer(st);
        rd.view = gl;
        rd.density = dp;
        rd.texSource = this::decodeTexture;
        rd.pickCb = bone -> ui.post(() -> onPicked(bone));
        gl.setRenderer(rd);
        gl.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        gl.setOnTouchListener(this::onViewportTouch);
        vp.addView(gl, new FrameLayout.LayoutParams(-1, -1));
        boneLabel = new TextView(this);
        boneLabel.setTextColor(0xFFFFD866);
        boneLabel.setTextSize(12);
        boneLabel.setShadowLayer(3, 0, 0, Color.BLACK);
        boneLabel.setPadding(px(8), px(4), px(8), px(4));
        vp.addView(boneLabel, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        LinearLayout zoom = new LinearLayout(this);
        zoom.setOrientation(LinearLayout.VERTICAL);
        zoom.addView(btn("+", v -> zoomBy(0.8)));
        zoom.addView(btn("−", v -> zoomBy(1.25)));
        zoom.addView(btn("⟲", v -> resetCamera()));
        FrameLayout.LayoutParams zl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        vp.addView(zoom, zl);
        root.addView(vp, new LinearLayout.LayoutParams(-1, 0, 1.0f));

        // mode
        String[] mn = {"Putar", "Geser", "Skala", "Tarik (IK)", "Pivot"};
        LinearLayout mrow = new LinearLayout(this);
        for (int i = 0; i < 5; i++) {
            final int m = i;
            Button bt = btn(mn[i], v -> setMode(m));
            modeBtns[i] = bt;
            mrow.addView(bt);
        }
        ikBtn = btn("Rantai:2", v -> { st.ikChain = st.ikChain % 4 + 1; ikBtn.setText("Rantai:" + st.ikChain); });
        mrow.addView(ikBtn);
        mrow.addView(btn("Fokus", v -> focusSel()));
        root.addView(hrow(mrow.getChildCount() == 0 ? new View(this) : detach(mrow)));
        setMode(Studio.M_ROT);

        // timeline kontrol
        playBtn = btn("▶", v -> togglePlay());
        LinearLayout tl = new LinearLayout(this);
        tl.addView(btn("⏮", v -> jumpKey(-1)));
        tl.addView(playBtn);
        tl.addView(btn("⏭", v -> jumpKey(1)));
        tl.addView(btn("+Key", v -> { if (st.sel >= 0) { st.keyBone(st.sel, false); afterEdit(); } else toast("Pilih tulang dulu"); }));
        tl.addView(btn("Key semua", v -> { st.keyAll(); afterEdit(); }));
        tl.addView(btn("Hapus key", v -> { st.deleteKey(st.sel); afterEdit(); }));
        tl.addView(btn("Salin pose", v -> { st.copyPose(); toast("Pose disalin"); }));
        tl.addView(btn("Tempel", v -> { st.pastePose(); afterEdit(); }));
        tl.addView(btn("Mirror L/R", v -> { st.mirrorPose(); afterEdit(); }));
        tl.addView(btn("Reset pose", v -> { st.resetPoseAtTime(); afterEdit(); }));
        root.addView(hrow(detach(tl)));
        timeLabel = label("0.00 / 1.00 s");
        root.addView(timeLabel);
        timeline = new TimelineView(this, st);
        timeline.scrub = t -> { synchronized (st) { st.playing = false; } setPlayingUi(false); st.setTime(t); afterTime(); };
        root.addView(timeline, new LinearLayout.LayoutParams(-1, px(48)));

        // tab
        LinearLayout tabRow = new LinearLayout(this);
        String[] tn = {"Pose", "Tulang", "Animasi", "Referensi", "Model", "Setelan"};
        for (int i = 0; i < tn.length; i++) {
            final int k = i;
            Button t = btn(tn[i], v -> showTab(k));
            tabBtns.add(t);
            tabRow.addView(t);
        }
        root.addView(hrow(detach(tabRow)));
        panelHost = new FrameLayout(this);
        tabs.add(buildPoseTab());
        tabs.add(buildBoneTab());
        tabs.add(buildAnimTab());
        tabs.add(buildRefTab());
        tabs.add(buildModelTab());
        tabs.add(buildSettingsTab());
        for (View v : tabs) panelHost.addView(v, new FrameLayout.LayoutParams(-1, -1));
        root.addView(panelHost, new LinearLayout.LayoutParams(-1, px(190)));
        showTab(0);
        setContentView(root);
    }

    View detach(LinearLayout l) { return l; }

    void showTab(int k) {
        for (int i = 0; i < tabs.size(); i++) {
            tabs.get(i).setVisibility(i == k ? View.VISIBLE : View.GONE);
            tabBtns.get(i).setBackgroundColor(i == k ? 0xFF4A6CF7 : 0xFF2E3544);
        }
    }

    ScrollView scroll(View inner) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(0xFF171A21);
        sv.addView(inner);
        return sv;
    }

    // ---- sliders
    interface SbCb { void on(double value); }

    SeekBar addSlider(LinearLayout parent, String name, final double min, final double max, final double step, final TextView[] tvOut, final int idx, final SbCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView n = label(name);
        n.setMinWidth(px(52));
        row.addView(n);
        SeekBar sb = new SeekBar(this);
        sb.setMax((int) Math.round((max - min) / step));
        row.addView(sb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView tv = label("0");
        tv.setMinWidth(px(50));
        tv.setGravity(Gravity.END);
        row.addView(tv);
        if (tvOut != null) tvOut[idx] = tv;
        sb.setTag(new double[]{min, step});
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                double v = min + p * step;
                tv.setText(fmt(v));
                if (fromUser && !updating) cb.on(v);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        parent.addView(row);
        return sb;
    }

    static String fmt(double v) { return String.format(java.util.Locale.US, "%.2f", v); }

    void setSb(SeekBar sb, TextView tv, double v) {
        double[] mm = (double[]) sb.getTag();
        int p = (int) Math.round((v - mm[0]) / mm[1]);
        p = Math.max(0, Math.min(sb.getMax(), p));
        sb.setProgress(p);
        tv.setText(fmt(v));
    }

    View buildPoseTab() {
        LinearLayout l = vbox();
        l.addView(label("Rotasi (derajat) · Posisi (px) · Skala — otomatis jadi keyframe di waktu sekarang"));
        String[] ax = {"X", "Y", "Z"};
        for (int i = 0; i < 3; i++) {
            final int a = i;
            sbRot[i] = addSlider(l, "Rot " + ax[i], -180, 180, 0.5, tvRot, i, v -> editVec(0, a, v));
        }
        for (int i = 0; i < 3; i++) {
            final int a = i;
            sbPos[i] = addSlider(l, "Pos " + ax[i], -60, 60, 0.25, tvPos, i, v -> editVec(1, a, v));
        }
        for (int i = 0; i < 3; i++) {
            final int a = i;
            sbScl[i] = addSlider(l, "Skala " + ax[i], 0, 4, 0.01, tvScl, i, v -> editVec(2, a, v));
        }
        l.addView(hrow(btn("Reset tulang ini", v -> { st.resetBone(st.sel); afterEdit(); }),
            btn("Skala seragam 1", v -> { if (st.sel >= 0) { st.setChannel(st.sel, 2, new double[]{1, 1, 1}); afterEdit(); } })));
        return scroll(l);
    }

    void editVec(int ch, int axis, double v) {
        if (st.sel < 0) return;
        synchronized (st) {
            double[] cur = st.get(st.sel, ch);
            cur[axis] = v;
            st.setChannel(st.sel, ch, cur);
        }
        gl.requestRender();
        timeline.invalidate();
    }

    void refreshSliders() {
        updating = true;
        try {
            boolean has = st.model != null && st.sel >= 0 && st.sel < st.model.bones.size();
            for (int a = 0; a < 3; a++) {
                double r = has ? st.get(st.sel, 0)[a] : 0, p = has ? st.get(st.sel, 1)[a] : 0, s = has ? st.get(st.sel, 2)[a] : 1;
                setSb(sbRot[a], tvRot[a], r); setSb(sbPos[a], tvPos[a], p); setSb(sbScl[a], tvScl[a], s);
            }
            boneLabel.setText(has ? "Tulang: " + st.model.bones.get(st.sel).name : "Tap model untuk memilih tulang");
        } finally { updating = false; }
    }

    // ---- bone tab
    View buildBoneTab() {
        LinearLayout l = vbox();
        l.setBackgroundColor(0xFF171A21);
        boneFilter = new EditText(this);
        boneFilter.setHint("cari tulang…");
        boneFilter.setTextColor(0xFFFFFFFF);
        boneFilter.setHintTextColor(0xFF6B7385);
        boneFilter.setTextSize(13);
        boneFilter.setSingleLine(true);
        boneFilter.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { rebuildBoneList(); }
            public void afterTextChanged(android.text.Editable e) { }
        });
        l.addView(boneFilter);
        l.addView(hrow(btn("Sembunyi/tampil", v -> { if (ok() && st.sel >= 0) { Model.Bone b = st.model.bones.get(st.sel); b.visible = !b.visible; rebuildBoneList(); gl.requestRender(); } }),
            btn("Solo (+anak)", v -> soloSel()),
            btn("Tampil semua", v -> { if (ok()) { for (Model.Bone b : st.model.bones) b.visible = true; rebuildBoneList(); gl.requestRender(); } }),
            btn("Sembunyi non-geometri", v -> { if (ok()) { rebuildBoneList(); toast("Hanya bone berbentuk yang digambar; rangka tetap tampil"); } })));
        boneList = new ListView(this);
        boneAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, new ArrayList<String>()) {
            @Override public View getView(int pos, View cv, ViewGroup parent) {
                TextView t = (TextView) super.getView(pos, cv, parent);
                t.setTextColor(pos < shownBones.size() && shownBones.get(pos) == st.sel ? 0xFFFFD866 : 0xFFE8ECF4);
                t.setTextSize(12);
                t.setPadding(px(6), px(5), px(6), px(5));
                t.setMinHeight(0);
                return t;
            }
        };
        boneList.setAdapter(boneAdapter);
        boneList.setOnItemClickListener((p, v, pos, id) -> { if (pos < shownBones.size()) selectBone(shownBones.get(pos)); });
        l.addView(boneList, new LinearLayout.LayoutParams(-1, 0, 1));
        return l;
    }

    boolean ok() { return st.model != null; }

    void soloSel() {
        if (!ok() || st.sel < 0) return;
        boolean[] keep = new boolean[st.model.bones.size()];
        markSub(st.sel, keep);
        for (int i = 0; i < keep.length; i++) st.model.bones.get(i).visible = keep[i];
        rebuildBoneList();
        gl.requestRender();
    }

    void markSub(int i, boolean[] k) {
        k[i] = true;
        for (int c : st.model.bones.get(i).children) markSub(c, k);
    }

    int depth(int i) {
        int d = 0;
        while (st.model.bones.get(i).parent >= 0 && d < 40) { i = st.model.bones.get(i).parent; d++; }
        return d;
    }

    void rebuildBoneList() {
        if (boneAdapter == null) return;
        boneAdapter.clear();
        shownBones.clear();
        if (st.model == null) { boneAdapter.notifyDataSetChanged(); return; }
        String f = boneFilter.getText().toString().trim().toLowerCase();
        int cnt = 0;
        for (int k = 0; k < st.model.order.length && cnt < 1500; k++) {
            int i = st.model.order[k];
            Model.Bone b = st.model.bones.get(i);
            if (!f.isEmpty() && !b.name.toLowerCase().contains(f)) continue;
            StringBuilder sb = new StringBuilder();
            int d = f.isEmpty() ? Math.min(depth(i), 8) : 0;
            for (int j = 0; j < d; j++) sb.append("  ");
            sb.append(b.visible ? "● " : "○ ").append(b.name);
            if (b.hasGeo) sb.append("  ▪");
            boneAdapter.add(sb.toString());
            shownBones.add(i);
            cnt++;
        }
        boneAdapter.notifyDataSetChanged();
    }

    void selectBone(int i) {
        synchronized (st) { st.sel = i; }
        refreshSliders();
        rebuildBoneList();
        timeline.invalidate();
        gl.requestRender();
    }

    void onPicked(int bone) {
        if (bone >= 0) selectBone(bone);
        else toast("Tidak kena model — pilih lewat tab Tulang");
    }

    // ---- animasi tab
    View buildAnimTab() {
        LinearLayout l = vbox();
        l.addView(label("Animasi dasar (pose acuan) & animasi yang diedit"));
        l.addView(hrow(btn("Pilih animasi dasar", v -> chooseBase()),
            btn("Dasar ikut waktu", v -> { st.baseFollowTime = !st.baseFollowTime; st.computePose(); gl.requestRender(); toast("Dasar ikut waktu: " + st.baseFollowTime); }),
            btn("Tanpa dasar", v -> { st.setBase(null, "-"); gl.requestRender(); })));
        l.addView(hrow(btn("Animasi baru", v -> newAnimDialog()),
            btn("Edit / duplikat…", v -> chooseEdit()),
            btn("Simpan ke paket", v -> commitDialog()),
            btn("Hapus dari paket", v -> removeExtraDialog())));
        l.addView(hrow(btn("Durasi", v -> promptNum("Durasi (detik)", st.edit == null ? 1 : st.edit.length, x -> { if (st.edit != null) { st.edit.retime(Math.max(0.1, x)); afterEdit(); } })),
            btn("Loop: ganti", v -> cycleLoop()),
            btn("Kecepatan", v -> promptNum("Kecepatan putar (1=normal)", st.speed, x -> st.speed = Math.max(0.05, x))),
            btn("Loop mulus", v -> { if (st.edit != null) { st.edit.makeLoopClosed(); afterEdit(); toast("Frame awal disalin ke akhir, loop aktif"); } }),
            btn("Ping-pong", v -> { if (st.edit != null) { st.edit.pingPong(); afterEdit(); } }),
            btn("Balik", v -> { if (st.edit != null) { st.edit.reverse(); st.computePose(); afterEdit(); } })));
        l.addView(hrow(btn("Gerakan sinus (goyang)", v -> sineDialog()),
            btn("Variabel Molang", v -> molangDialog()),
            btn("Hapus semua key di waktu ini", v -> { st.deleteAllKeysAtTime(); afterEdit(); })));
        return scroll(l);
    }

    void chooseBase() {
        if (st.proj == null) return;
        final List<Studio.AnimRef> l = st.listAnims();
        showList("Animasi dasar", names(l), i -> { Anim a = st.loadAnim(l.get(i)); st.setBase(a, l.get(i).toString()); gl.requestRender(); setStatus("Dasar: " + l.get(i)); });
    }

    void chooseEdit() {
        if (st.proj == null) return;
        final List<Studio.AnimRef> l = st.listAnims();
        showList("Pilih animasi untuk diedit", names(l), i -> {
            Studio.AnimRef r = l.get(i);
            Anim a = st.loadAnim(r);
            if (a == null) return;
            if (!r.file.equals(st.proj.extraPath)) a.name = "extra_" + r.name.replaceAll("[^A-Za-z0-9_]", "_");
            st.setEdit(a);
            afterEdit();
            setStatus("Mengedit: " + a.name);
        });
    }

    List<String> names(List<Studio.AnimRef> l) {
        ArrayList<String> r = new ArrayList<>();
        for (Studio.AnimRef a : l) r.add(a.toString());
        return r;
    }

    interface IntCb { void on(int i); }

    void showList(String title, List<String> items, final IntCb cb) {
        new AlertDialog.Builder(this).setTitle(title)
            .setItems(items.toArray(new String[0]), (d, w) -> cb.on(w)).setNegativeButton("Batal", null).show();
    }

    interface StrCb { void on(String s); }
    interface NumCb { void on(double v); }

    void prompt(String title, String def, final StrCb cb) {
        final EditText e = new EditText(this);
        e.setText(def);
        e.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle(title).setView(e)
            .setPositiveButton("OK", (d, w) -> cb.on(e.getText().toString().trim())).setNegativeButton("Batal", null).show();
    }

    void promptNum(String title, double def, final NumCb cb) {
        final EditText e = new EditText(this);
        e.setText(fmt(def));
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        new AlertDialog.Builder(this).setTitle(title).setView(e).setPositiveButton("OK", (d, w) -> {
            try { cb.on(Double.parseDouble(e.getText().toString().trim())); } catch (NumberFormatException ex) { toast("Angka tidak valid"); }
        }).setNegativeButton("Batal", null).show();
    }

    void newAnimDialog() {
        if (st.model == null) { toast("Muat model dulu"); return; }
        prompt("Nama animasi (id, tanpa spasi)", "extra_baru", s -> {
            String n = s.replaceAll("[^A-Za-z0-9_]", "_");
            if (n.isEmpty()) n = "extra_baru";
            st.newAnim(n, 2.0);
            afterEdit();
            setStatus("Animasi baru: " + n + " (2 detik)");
        });
    }

    void commitDialog() {
        if (st.edit == null) { toast("Belum ada animasi yang diedit"); return; }
        prompt("Nama tampil di roda emote YSM", st.edit.name, s -> {
            st.commitEdit(s);
            toast("Tersimpan di paket. Tap Simpan ZIP untuk menulis file.");
        });
    }

    void removeExtraDialog() {
        if (st.edit == null || st.proj == null) return;
        st.proj.removeExtra(st.edit.name);
        toast("Dihapus dari paket: " + st.edit.name);
    }

    void cycleLoop() {
        if (st.edit == null) return;
        Object lp = st.edit.loop;
        if (Boolean.TRUE.equals(lp)) st.edit.loop = "hold_on_last_frame";
        else if ("hold_on_last_frame".equals(lp)) st.edit.loop = Boolean.FALSE;
        else st.edit.loop = Boolean.TRUE;
        toast("Loop: " + st.edit.loop);
    }

    void sineDialog() {
        if (st.edit == null) newAnimDialogThen(); else sineDialog2();
    }

    void newAnimDialogThen() {
        st.newAnim("extra_goyang", 2.0);
        sineDialog2();
    }

    void sineDialog2() {
        if (st.sel < 0) { toast("Pilih tulang dulu"); return; }
        final LinearLayout l = vbox();
        final EditText amp = numField("15"), cyc = numField("2"), ph = numField("0"), axis = numField("0");
        l.addView(label("Amplitudo (derajat)")); l.addView(amp);
        l.addView(label("Jumlah siklus dalam durasi")); l.addView(cyc);
        l.addView(label("Fase awal (derajat)")); l.addView(ph);
        l.addView(label("Sumbu rotasi: 0=X 1=Y 2=Z")); l.addView(axis);
        new AlertDialog.Builder(this).setTitle("Gerakan sinus pada " + st.model.bones.get(st.sel).name).setView(l)
            .setPositiveButton("Buat", (d, w) -> {
                try {
                    Model.Bone b = st.model.bones.get(st.sel);
                    int ax = Math.max(0, Math.min(2, (int) Double.parseDouble(axis.getText().toString())));
                    synchronized (st) {
                        st.edit.bakeSine(b.name, 0, ax, Double.parseDouble(amp.getText().toString()), Double.parseDouble(cyc.getText().toString()), Double.parseDouble(ph.getText().toString()), 0);
                        st.edit.loop = Boolean.TRUE;
                        st.computePose();
                    }
                    afterEdit();
                } catch (Exception ex) { toast("Input tidak valid"); }
            }).setNegativeButton("Batal", null).show();
    }

    EditText numField(String def) {
        EditText e = new EditText(this);
        e.setText(def);
        e.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        return e;
    }

    void molangDialog() {
        if (Molang.SEEN_VARS.isEmpty()) { toast("Tidak ada variabel v.* terdeteksi (pilih animasi dasar dulu)"); return; }
        final LinearLayout l = vbox();
        final LinkedHashMap<String, EditText> fields = new LinkedHashMap<>();
        int c = 0;
        for (String k : Molang.SEEN_VARS) {
            if (c++ > 80) break;
            Double cur = st.ctx.vars.get(k);
            EditText e = numField(cur == null ? "0" : fmt(cur));
            fields.put(k, e);
            l.addView(label(k)); l.addView(e);
        }
        new AlertDialog.Builder(this).setTitle("Variabel Molang (toggle bagian model)").setView(scroll(l))
            .setPositiveButton("Terapkan", (d, w) -> {
                for (Map.Entry<String, EditText> e : fields.entrySet()) {
                    try { st.ctx.vars.put(e.getKey(), Double.parseDouble(e.getValue().getText().toString())); } catch (Exception ignored) { }
                }
                st.computePose();
                gl.requestRender();
            }).setNegativeButton("Batal", null).show();
    }

    // ---- referensi tab
    View buildRefTab() {
        LinearLayout l = vbox();
        l.addView(hrow(btn("Foto referensi", v -> pickFile(RQ_OPEN_IMG, "image/*")), btn("Video referensi", v -> pickFile(RQ_OPEN_VIDEO, "video/*")),
            btn("Hapus ref", v -> { rd.setBackground(null); releaseVideo(); })));
        addSlider(l, "Opasitas ref", 0, 1, 0.01, null, 0, v -> { rd.refAlpha = (float) v; gl.requestRender(); }).setProgress(60);
        addSlider(l, "Opasitas model", 0.1, 1, 0.01, null, 0, v -> { st.modelAlpha = v; gl.requestRender(); }).setProgress(90);
        addSlider(l, "Zoom ref", 0.3, 3, 0.01, null, 0, v -> { rd.refZoom = (float) v; gl.requestRender(); }).setProgress(70);
        addSlider(l, "Geser X ref", -1, 1, 0.01, null, 0, v -> { rd.refX = (float) v; gl.requestRender(); }).setProgress(100);
        addSlider(l, "Geser Y ref", -1, 1, 0.01, null, 0, v -> { rd.refY = (float) v; gl.requestRender(); }).setProgress(100);
        l.addView(label("Video: geser untuk pilih frame, lalu pose model mengikuti (jiplak)"));
        tvVideo = label("video: -");
        l.addView(tvVideo);
        sbVideo = new SeekBar(this);
        sbVideo.setMax(1000);
        sbVideo.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                if (fromUser && videoDurMs > 0) requestFrame(videoDurMs * p / 1000);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        l.addView(sbVideo);
        CheckBox cb = new CheckBox(this);
        cb.setText("Sinkron video dengan timeline");
        cb.setTextColor(0xFFE8ECF4);
        cb.setOnCheckedChangeListener((v, c) -> { videoSync = c; if (c) syncVideo(); });
        l.addView(cb);
        l.addView(hrow(btn("Offset video (detik)", v -> promptNum("Waktu video saat timeline = 0", videoOffset, x -> { videoOffset = x; syncVideo(); })),
            btn("Laju video", v -> promptNum("Detik video per detik timeline", videoRate, x -> { videoRate = x; syncVideo(); }))));
        return scroll(l);
    }

    // ---- model tab
    View buildModelTab() {
        LinearLayout l = vbox();
        l.addView(label("Buat/rapikan model & rangka"));
        l.addView(hrow(btn("Impor OBJ → rangka", v -> pickFile(RQ_OPEN_OBJ, "*/*")),
            btn("Ganti tekstur (PNG)", v -> pickFile(RQ_OPEN_TEX, "image/*")),
            btn("Impor animasi dari ZIP lain", v -> pickFile(RQ_IMPORT_ZIP, "*/*"))));
        l.addView(hrow(btn("Tambah tulang", v -> addBone()),
            btn("Hapus tulang", v -> delBone()),
            btn("Ganti nama", v -> renameBone()),
            btn("Ganti induk", v -> reparent()),
            btn("Pivot ke tengah", v -> { if (ok() && st.sel >= 0) { st.model.centerPivot(st.sel); st.proj.modelDirty = true; st.computePose(); gl.requestRender(); } })));
        l.addView(label("Atur pivot: mode Pivot lalu tarik panah. Lakukan saat pose diam (Reset pose)."));
        l.addView(label("OBJ: grup/objek jadi tulang, atau Auto-rig humanoid (nama tulang ala YSM: Head, RightArm, LeftLeg…)"));
        return scroll(l);
    }

    void addBone() {
        if (!ok()) return;
        prompt("Nama tulang baru", "bone_baru", s -> {
            if (s.isEmpty()) return;
            double[] pv = new double[]{0, 0, 0};
            if (st.sel >= 0) pv = st.model.bones.get(st.sel).pivot.clone();
            Model.Bone b = st.model.addBone(s, st.sel, pv);
            st.proj.modelDirty = true;
            st.structureChanged();
            selectBone(st.model.index.get(b.name));
            gl.requestRender();
        });
    }

    void delBone() {
        if (!ok() || st.sel < 0) return;
        final String n = st.model.bones.get(st.sel).name;
        new AlertDialog.Builder(this).setTitle("Hapus tulang " + n + "?").setMessage("Anak tulang dipindah ke induknya. Geometri tulang ini ikut hilang.")
            .setPositiveButton("Hapus", (d, w) -> {
                st.model.removeBone(st.sel);
                st.model.buildGeometry();
                st.proj.modelDirty = true;
                st.sel = -1;
                st.structureChanged();
                rebuildBoneList();
                refreshSliders();
                gl.requestRender();
            }).setNegativeButton("Batal", null).show();
    }

    void renameBone() {
        if (!ok() || st.sel < 0) return;
        prompt("Nama baru", st.model.bones.get(st.sel).name, s -> {
            st.model.renameBone(st.sel, s);
            st.proj.modelDirty = true;
            st.structureChanged();
            rebuildBoneList();
            refreshSliders();
            toast("Catatan: animasi yang memakai nama lama tidak akan cocok lagi");
        });
    }

    void reparent() {
        if (!ok() || st.sel < 0) return;
        final ArrayList<String> n = new ArrayList<>();
        n.add("(tanpa induk)");
        for (Model.Bone b : st.model.bones) n.add(b.name);
        showList("Induk baru untuk " + st.model.bones.get(st.sel).name, n, i -> {
            st.model.setParent(st.sel, i - 1);
            st.proj.modelDirty = true;
            st.structureChanged();
            rebuildBoneList();
            gl.requestRender();
        });
    }

    // ---- setelan
    View buildSettingsTab() {
        LinearLayout l = vbox();
        l.addView(check("Tampilkan rangka (tulang & sendi)", true, c -> { st.showBones = c; gl.requestRender(); }));
        l.addView(check("Tampilkan grid lantai", true, c -> { st.showGrid = c; gl.requestRender(); }));
        l.addView(check("Hemat daya (30 FPS saat play)", true, c -> rd.lowPower = c));
        l.addView(label("Jika arah putaran terbalik dibanding game, balik sumbunya:"));
        l.addView(check("Balik rotasi X", false, c -> { st.invX = c; st.computePose(); gl.requestRender(); }));
        l.addView(check("Balik rotasi Y", false, c -> { st.invY = c; st.computePose(); gl.requestRender(); }));
        l.addView(check("Balik rotasi Z", false, c -> { st.invZ = c; st.computePose(); gl.requestRender(); }));
        l.addView(label("Kontrol: 1 jari = putar kamera, 2 jari = zoom (cubit) + geser, tap model = pilih tulang."));
        return scroll(l);
    }

    interface BoolCb { void on(boolean b); }

    CheckBox check(String t, boolean def, final BoolCb cb) {
        CheckBox c = new CheckBox(this);
        c.setText(t);
        c.setTextColor(0xFFE8ECF4);
        c.setChecked(def);
        c.setOnCheckedChangeListener((v, b) -> cb.on(b));
        return c;
    }

    // ------------------------------------------------------------------ kontrol
    void setMode(int m) {
        st.mode = m;
        for (int i = 0; i < 5; i++) if (modeBtns[i] != null) modeBtns[i].setBackgroundColor(i == m ? 0xFF4A6CF7 : 0xFF2E3544);
        gl.requestRender();
    }

    void setPlayingUi(boolean p) {
        playBtn.setText(p ? "⏸" : "▶");
        gl.setRenderMode(p ? GLSurfaceView.RENDERMODE_CONTINUOUSLY : GLSurfaceView.RENDERMODE_WHEN_DIRTY);
    }

    void togglePlay() {
        if (!ok()) return;
        synchronized (st) {
            st.playing = !st.playing;
            if (st.playing && st.time >= st.duration() - 1e-3) st.time = 0;
        }
        setPlayingUi(st.playing);
    }

    void jumpKey(int dir) {
        synchronized (st) { st.playing = false; }
        setPlayingUi(false);
        st.setTime(st.stepKey(dir));
        afterTime();
    }

    void afterTime() {
        refreshSliders();
        timeline.invalidate();
        updateTimeLabel();
        syncVideo();
        gl.requestRender();
    }

    void afterEdit() {
        refreshSliders();
        timeline.invalidate();
        updateTimeLabel();
        gl.requestRender();
    }

    void updateTimeLabel() {
        double t = st.edit != null ? st.edit.effectiveTime(st.time) : Math.min(st.time, st.duration());
        String nm = st.edit != null ? st.edit.name : (st.base != null ? "(dasar) " + st.baseLabel : "-");
        timeLabel.setText(String.format(java.util.Locale.US, "%s   %.2f / %.2f s", nm, t, st.duration()));
    }

    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (st.model != null) {
                if (st.playing) { timeline.invalidate(); updateTimeLabel(); syncVideo(); }
                else if (!st.playing && playBtn.getText().toString().equals("⏸")) setPlayingUi(false);
            }
            ui.postDelayed(this, 100);
        }
    };

    void zoomBy(double f) {
        rd.camUI.dist = Math.max(3, Math.min(2000, rd.camUI.dist * f));
        gl.requestRender();
    }

    void resetCamera() { frameModel(); }

    void frameModel() {
        if (!ok()) return;
        double[] mn = {1e9, 1e9, 1e9}, mx = {-1e9, -1e9, -1e9};
        for (Model.Bone b : st.model.bones) if (b.hasGeo) for (int k = 0; k < 3; k++) { mn[k] = Math.min(mn[k], b.bbMin[k]); mx[k] = Math.max(mx[k], b.bbMax[k]); }
        if (mn[0] > mx[0]) { mn = new double[]{-10, 0, -10}; mx = new double[]{10, 30, 10}; }
        Camera c = rd.camUI;
        c.tx = (mn[0] + mx[0]) / 2; c.ty = (mn[1] + mx[1]) / 2; c.tz = (mn[2] + mx[2]) / 2;
        double ext = Math.max(mx[1] - mn[1], Math.max(mx[0] - mn[0], mx[2] - mn[2]));
        c.dist = Math.max(10, ext * 1.9);
        c.yaw = 0; c.pitch = 8;
        gl.requestRender();
    }

    void focusSel() {
        if (!ok() || st.sel < 0) return;
        double[] o = new double[3];
        synchronized (st) { st.boneWorldPivot(st.sel, o); }
        rd.camUI.tx = o[0]; rd.camUI.ty = o[1]; rd.camUI.tz = o[2];
        rd.camUI.dist = Math.max(8, rd.camUI.dist * 0.6);
        gl.requestRender();
    }

    // ---- sentuhan viewport
    static final int T_NONE = 0, T_ORBIT = 1, T_GIZMO = 2, T_PULL = 3, T_MULTI = 4;
    int touch = T_NONE, gAxis = -1;
    float lx, ly, downX, downY, lastDist, lastMx, lastMy;
    boolean moved;
    double gizL;
    final double[] go = new double[3];
    final double[][] gax = new double[3][3];
    final double[] sc0 = new double[3], sc1 = new double[3];

    boolean onViewportTouch(View v, MotionEvent e) {
        int w = v.getWidth(), h = v.getHeight();
        Camera c = rd.camUI;
        c.update(w, h);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                lx = downX = e.getX(); ly = downY = e.getY();
                moved = false;
                touch = T_ORBIT;
                gAxis = -1;
                if (ok() && st.sel >= 0) {
                    if (st.mode == Studio.M_PULL) {
                        double[] tw = new double[3];
                        if (rd.tipWorld(tw) && c.project(tw[0], tw[1], tw[2], sc0)) {
                            if (Math.hypot(sc0[0] - lx, sc0[1] - ly) < 60 * dp) touch = T_PULL;
                        }
                    } else {
                        gAxis = hitGizmo(c, lx, ly);
                        if (gAxis >= 0) touch = T_GIZMO;
                    }
                }
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: {
                if (e.getPointerCount() == 2) {
                    touch = T_MULTI;
                    lastDist = dist2(e);
                    lastMx = (e.getX(0) + e.getX(1)) / 2; lastMy = (e.getY(0) + e.getY(1)) / 2;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (touch == T_MULTI && e.getPointerCount() >= 2) {
                    float d = dist2(e);
                    if (lastDist > 1 && d > 1) c.dist = Math.max(3, Math.min(2000, c.dist * lastDist / d));
                    lastDist = d;
                    float mx = (e.getX(0) + e.getX(1)) / 2, my = (e.getY(0) + e.getY(1)) / 2;
                    c.pan(mx - lastMx, my - lastMy);
                    lastMx = mx; lastMy = my;
                    gl.requestRender();
                    break;
                }
                float x = e.getX(), y = e.getY(), dx = x - lx, dy = y - ly;
                if (Math.hypot(x - downX, y - downY) > 8 * dp) moved = true;
                if (touch == T_ORBIT) {
                    c.yaw -= dx * 0.4;
                    c.pitch = Math.max(-89, Math.min(89, c.pitch + dy * 0.4));
                    gl.requestRender();
                } else if (touch == T_GIZMO) {
                    dragGizmo(c, dx, dy);
                } else if (touch == T_PULL) {
                    double[] tw = new double[3], target = new double[3];
                    if (rd.tipWorld(tw)) {
                        c.planePoint(x, y, tw[0], tw[1], tw[2], target);
                        st.pull(st.sel, target, st.ikChain);
                        refreshSliders();
                        timeline.invalidate();
                        gl.requestRender();
                    }
                }
                lx = x; ly = y;
                break;
            }
            case MotionEvent.ACTION_UP: {
                if (touch == T_ORBIT && !moved) rd.requestPick((int) e.getX(), (int) e.getY());
                touch = T_NONE;
                break;
            }
            case MotionEvent.ACTION_POINTER_UP: {
                if (touch == T_MULTI) { touch = T_NONE; }
                break;
            }
            default: break;
        }
        return true;
    }

    float dist2(MotionEvent e) {
        float dx = e.getX(0) - e.getX(1), dy = e.getY(0) - e.getY(1);
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    double segDist(double px, double py, double ax, double ay, double bx, double by) {
        double vx = bx - ax, vy = by - ay, wx = px - ax, wy = py - ay;
        double l2 = vx * vx + vy * vy;
        double t = l2 < 1e-9 ? 0 : Math.max(0, Math.min(1, (wx * vx + wy * vy) / l2));
        return Math.hypot(px - (ax + t * vx), py - (ay + t * vy));
    }

    int hitGizmo(Camera c, float x, float y) {
        if (!rd.gizmoFrame(go, gax)) return -1;
        gizL = rd.gizmoLen(c);
        if (!c.project(go[0], go[1], go[2], sc0)) return -1;
        int best = -1;
        double bd = 1e9;
        for (int k = 0; k < 3; k++) {
            if (!c.project(go[0] + gax[k][0] * gizL, go[1] + gax[k][1] * gizL, go[2] + gax[k][2] * gizL, sc1)) continue;
            double dTip = Math.hypot(sc1[0] - x, sc1[1] - y);
            double dSeg = segDist(x, y, sc0[0], sc0[1], sc1[0], sc1[1]);
            double d = Math.min(dTip - 12 * dp, dSeg);
            if (d < 22 * dp && d < bd) { bd = d; best = k; }
        }
        if (best < 0 && st.mode == Studio.M_SCALE && Math.hypot(sc0[0] - x, sc0[1] - y) < 26 * dp) best = 3;
        return best;
    }

    void dragGizmo(Camera c, float dx, float dy) {
        if (!rd.gizmoFrame(go, gax)) return;
        double L = rd.gizmoLen(c);
        if (gAxis == 3) {
            st.dragUniformScale(st.sel, -dy * 0.01);
        } else {
            if (!c.project(go[0], go[1], go[2], sc0) || !c.project(go[0] + gax[gAxis][0] * L, go[1] + gax[gAxis][1] * L, go[2] + gax[gAxis][2] * L, sc1)) return;
            double ux = sc1[0] - sc0[0], uy = sc1[1] - sc0[1];
            double len = Math.hypot(ux, uy);
            double amount;
            if (len < 1e-3) { ux = 1; uy = 0; len = 1; }
            double nx = ux / len, ny = uy / len;
            if (st.mode == Studio.M_ROT) {
                double tx = -ny, ty = nx;
                amount = (len < 14 * dp) ? dx * 0.5 : (dx * tx + dy * ty) * 0.5;
            } else if (st.mode == Studio.M_SCALE) {
                amount = (dx * nx + dy * ny) * 0.01;
            } else {
                double pxPerUnit = Math.max(1e-3, len / L);
                amount = (dx * nx + dy * ny) / pxPerUnit;
            }
            st.dragAxis(st.sel, gAxis, amount);
        }
        refreshSliders();
        timeline.invalidate();
        gl.requestRender();
    }

    // ------------------------------------------------------------------ file IO
    void pickFile(int rq, String mime) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        startActivityForResult(i, rq);
    }

    void createFile(int rq, String name, String mime) {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime);
        i.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(i, rq);
    }

    String nameOf(Uri u) {
        try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) return c.getString(i);
            }
        } catch (Exception ignored) { }
        return "model";
    }

    @Override
    protected void onActivityResult(int rq, int res, Intent data) {
        super.onActivityResult(rq, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();
        switch (rq) {
            case RQ_OPEN_ZIP: loadZip(u); break;
            case RQ_SAVE_ZIP: writeOut(u, os -> st.proj.save(os), "ZIP tersimpan"); break;
            case RQ_OPEN_OBJ: loadObj(u); break;
            case RQ_OPEN_IMG: loadImage(u); break;
            case RQ_OPEN_VIDEO: loadVideo(u); break;
            case RQ_OPEN_TEX: replaceTexture(u); break;
            case RQ_IMPORT_ZIP: importZip(u); break;
            case RQ_SAVE_ANIM: {
                final String json = animJson();
                writeOut(u, os -> os.write(json.getBytes(StandardCharsets.UTF_8)), "JSON animasi tersimpan");
                break;
            }
            case RQ_SAVE_MODEL: {
                final String json = st.model.toJson();
                writeOut(u, os -> os.write(json.getBytes(StandardCharsets.UTF_8)), "JSON model tersimpan");
                break;
            }
            default: break;
        }
    }

    interface Writer { void write(OutputStream os) throws Exception; }

    void writeOut(final Uri u, final Writer w, final String okMsg) {
        setStatus("Menulis file…");
        new Thread(() -> {
            try (OutputStream os = getContentResolver().openOutputStream(u, "wt")) {
                w.write(os);
                os.flush();
                runOnUiThread(() -> { toast(okMsg); setStatus(okMsg); });
            } catch (Throwable t) {
                final String m = String.valueOf(t);
                runOnUiThread(() -> toast("Gagal menulis: " + m));
            }
        }).start();
    }

    String animJson() {
        LinkedHashMap<String, Object> root = new LinkedHashMap<>();
        root.put("format_version", "1.8.0");
        LinkedHashMap<String, Object> an = new LinkedHashMap<>();
        if (st.edit != null) an.put(st.edit.name, st.edit.toMap());
        root.put("animations", an);
        return Json.write(root);
    }

    void exportMenu() {
        if (!ok()) { toast("Muat model dulu"); return; }
        showList("Ekspor JSON", java.util.Arrays.asList("Animasi yang diedit (.animation.json)", "Model/rangka (geometry .json)"), i -> {
            if (i == 0) {
                if (st.edit == null) { toast("Belum ada animasi yang diedit"); return; }
                createFile(RQ_SAVE_ANIM, st.edit.name + ".animation.json", "application/json");
            } else createFile(RQ_SAVE_MODEL, "model.json", "application/json");
        });
    }

    void saveZip() {
        if (st.proj == null) { toast("Belum ada proyek"); return; }
        if (st.edit != null && !st.edit.bones.isEmpty()) st.commitEdit(null);
        createFile(RQ_SAVE_ZIP, (st.proj.name.replaceAll("\\.zip$", "")) + "_edit.zip", "application/zip");
    }

    void loadZip(final Uri u) {
        setStatus("Memuat ZIP…");
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(u);
                final Project p = Project.load(in, nameOf(u));
                in.close();
                p.parseAnimFiles();
                runOnUiThread(() -> { openProject(p); toast("Dimuat: " + p.model.bones.size() + " tulang"); });
            } catch (Throwable t) {
                final String m = String.valueOf(t);
                runOnUiThread(() -> { toast("Gagal memuat: " + m); setStatus("Gagal: " + m); });
            }
        }).start();
    }

    void openProject(Project p) {
        synchronized (st) { st.setProject(p); }
        rd.markTextureDirty();
        frameModel();
        rebuildBoneList();
        refreshSliders();
        // pakai animasi idle sebagai dasar bila ada
        for (Studio.AnimRef r : st.listAnims()) {
            if (r.name.equals("idle")) { Anim a = st.loadAnim(r); if (a != null && !a.bones.isEmpty()) { st.setBase(a, r.toString()); break; } }
        }
        updateTimeLabel();
        timeline.invalidate();
        setStatus(p.name + " · " + p.model.bones.size() + " tulang · " + (p.model.vertexCount / 3) + " segitiga");
        gl.requestRender();
    }

    void importZip(final Uri u) {
        if (st.proj == null) { toast("Muat/buat model dulu"); return; }
        setStatus("Memuat ZIP sumber animasi…");
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(u);
                final Project o = Project.load(in, nameOf(u));
                in.close();
                final int n = st.proj.importAnimationsFrom(o);
                st.proj.parseAnimFiles();
                runOnUiThread(() -> { toast("Diimpor " + n + " file animasi/controller. Nama tulang harus cocok."); setStatus("Animasi diimpor"); });
            } catch (Throwable t) {
                final String m = String.valueOf(t);
                runOnUiThread(() -> toast("Gagal: " + m));
            }
        }).start();
    }

    void loadObj(final Uri u) {
        setStatus("Membaca OBJ…");
        new Thread(() -> {
            try {
                InputStream in = getContentResolver().openInputStream(u);
                final ObjImport o = ObjImport.parse(new java.io.BufferedInputStream(in, 1 << 16));
                in.close();
                runOnUiThread(() -> objDialog(o));
            } catch (Throwable t) {
                final String m = String.valueOf(t);
                runOnUiThread(() -> toast("OBJ gagal: " + m));
            }
        }).start();
    }

    void objDialog(final ObjImport o) {
        final LinearLayout l = vbox();
        l.addView(label(o.faceCount() + " face, " + o.groupCount() + " grup"));
        final CheckBox flip = new CheckBox(this);
        flip.setText("Depan model = -Z (Roblox/Blender). Matikan jika depan = +Z");
        flip.setChecked(true);
        flip.setTextColor(0xFF000000);
        final CheckBox auto = new CheckBox(this);
        auto.setText("Auto-rig humanoid (kepala, tangan, kaki)");
        auto.setChecked(true);
        auto.setTextColor(0xFF000000);
        final EditText hh = numField("30");
        final EditText tor = numField("20"), neck = numField("80"), hip = numField("47");
        l.addView(flip); l.addView(auto);
        l.addView(label("Tinggi model (px, 30 ≈ tinggi pemain)")); l.addView(hh);
        l.addView(label("Lebar badan setengah (% tinggi)")); l.addView(tor);
        l.addView(label("Tinggi leher (% tinggi)")); l.addView(neck);
        l.addView(label("Tinggi pinggul (% tinggi)")); l.addView(hip);
        new AlertDialog.Builder(this).setTitle("Opsi impor OBJ").setView(scroll(l))
            .setPositiveButton("Buat model", (d, w) -> {
                final ObjImport.Opts op = new ObjImport.Opts();
                op.flipX = flip.isChecked(); op.flipZ = !flip.isChecked();
                op.autoRig = auto.isChecked();
                try {
                    op.targetHeight = Double.parseDouble(hh.getText().toString());
                    op.torsoHalf = Double.parseDouble(tor.getText().toString()) / 100;
                    op.neckY = Double.parseDouble(neck.getText().toString()) / 100;
                    op.hipY = Double.parseDouble(hip.getText().toString()) / 100;
                } catch (Exception ignored) { }
                setStatus("Membangun model dari OBJ…");
                new Thread(() -> {
                    try {
                        Model m = o.build(op);
                        final Project old = st.proj;
                        final Project np = Project.empty(m, null);
                        np.name = "obj_model";
                        int copied = 0;
                        if (old != null) { copied = np.importAnimationsFrom(old); }
                        np.parseAnimFiles();
                        final int cp = copied;
                        runOnUiThread(() -> { openProject(np); toast("Model OBJ siap" + (cp > 0 ? ", animasi dari proyek sebelumnya disalin (" + cp + " file)" : "") + ". Tambah tekstur lewat tab Model."); });
                    } catch (Throwable t) {
                        final String msg = String.valueOf(t);
                        runOnUiThread(() -> toast("Gagal: " + msg));
                    }
                }).start();
            }).setNegativeButton("Batal", null).show();
    }

    void replaceTexture(Uri u) {
        if (st.proj == null) { toast("Muat model dulu"); return; }
        try {
            InputStream in = getContentResolver().openInputStream(u);
            byte[] b = Project.readAll(in);
            in.close();
            st.proj.setTexture(b);
            rd.markTextureDirty();
            toast("Tekstur diganti");
        } catch (Throwable t) { toast("Gagal: " + t); }
    }

    Bitmap decodeTexture() {
        byte[] b = st.proj == null ? null : st.proj.files.get(st.proj.texPath);
        if (b == null) {
            Bitmap w = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            w.eraseColor(0xFFD0D4DC);
            return w;
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        int max = lowMem ? 1024 : 2048;
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / s > max) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap r = BitmapFactory.decodeByteArray(b, 0, b.length, o);
        if (r == null) { r = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888); r.eraseColor(0xFFD0D4DC); }
        return r;
    }

    // ------------------------------------------------------------------ referensi
    void loadImage(Uri u) {
        try {
            releaseVideo();
            InputStream in = getContentResolver().openInputStream(u);
            byte[] b = Project.readAll(in);
            in.close();
            rd.setBackground(decodeScaled(b, 1280));
            tvVideo.setText("foto referensi dimuat");
        } catch (Throwable t) { toast("Gagal: " + t); }
    }

    Bitmap decodeScaled(byte[] b, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(b, 0, b.length, o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / s > max) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeByteArray(b, 0, b.length, o);
    }

    void releaseVideo() {
        videoSync = false;
        if (mmr != null) { try { mmr.release(); } catch (Throwable ignored) { } mmr = null; }
        videoUri = null; videoDurMs = 0;
    }

    void loadVideo(Uri u) {
        releaseVideo();
        try {
            mmr = new MediaMetadataRetriever();
            mmr.setDataSource(this, u);
            String d = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            videoDurMs = d == null ? 0 : Long.parseLong(d);
            videoUri = u;
            tvVideo.setText("video " + (videoDurMs / 1000.0) + " dtk — geser slider");
            requestFrame(0);
        } catch (Throwable t) { toast("Video gagal: " + t); releaseVideo(); }
    }

    void syncVideo() {
        if (mmr == null || !videoSync) return;
        double t = st.edit != null ? st.edit.effectiveTime(st.time) : st.time;
        long ms = (long) ((videoOffset + t * videoRate) * 1000);
        ms = Math.max(0, Math.min(videoDurMs, ms));
        requestFrame(ms);
    }

    void requestFrame(final long ms) {
        if (mmr == null) return;
        framePending = ms;
        if (frameBusy) return;
        frameBusy = true;
        final MediaMetadataRetriever r = mmr;
        new Thread(() -> {
            try {
                while (framePending >= 0) {
                    long m = framePending;
                    framePending = -1;
                    Bitmap bm = r.getFrameAtTime(m * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                    if (bm != null) {
                        int mw = 720;
                        if (Math.max(bm.getWidth(), bm.getHeight()) > mw) {
                            float f = (float) mw / Math.max(bm.getWidth(), bm.getHeight());
                            bm = Bitmap.createScaledBitmap(bm, Math.max(1, (int) (bm.getWidth() * f)), Math.max(1, (int) (bm.getHeight() * f)), true);
                        }
                        rd.setBackground(bm);
                        final long mm = m;
                        runOnUiThread(() -> tvVideo.setText(String.format(java.util.Locale.US, "video %.2f / %.2f s", mm / 1000.0, videoDurMs / 1000.0)));
                    }
                }
            } catch (Throwable ignored) {
            } finally { frameBusy = false; }
        }).start();
    }

    // ------------------------------------------------------------------ util
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void setStatus(String s) { if (status != null) status.setText(s); }

    @Override protected void onPause() { super.onPause(); gl.onPause(); }
    @Override protected void onResume() { super.onResume(); gl.onResume(); }
    @Override protected void onDestroy() { super.onDestroy(); releaseVideo(); ui.removeCallbacksAndMessages(null); }
}
