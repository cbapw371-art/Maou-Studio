package com.ysmstudio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.View;

/** Timeline: playhead bisa digeser, berlian = keyframe bone terpilih (oranye rot, hijau pos, biru skala). */
public final class TimelineView extends View {
    public interface Scrub { void onScrub(double t); }

    private final Studio st;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    public Scrub scrub;
    private final float d;

    public TimelineView(Context c, Studio st) {
        super(c);
        this.st = st;
        d = c.getResources().getDisplayMetrics().density;
        p.setTextSize(10 * d);
    }

    private float pad() { return 14 * d; }

    @Override
    protected void onDraw(Canvas cv) {
        int w = getWidth(), h = getHeight();
        cv.drawColor(0xFF1B1E25);
        double len = st.duration();
        float l = pad(), r = w - pad();
        p.setColor(0xFF2B303B);
        p.setStyle(Paint.Style.FILL);
        cv.drawRect(l, 0, r, h, p);
        // tick tiap 0.1 s (garis panjang tiap 0.5 s)
        for (double t = 0; t <= len + 1e-6; t += 0.1) {
            float x = (float) (l + (r - l) * t / len);
            boolean big = Math.abs(t * 2 - Math.rint(t * 2)) < 1e-6;
            p.setColor(big ? 0xFF6B7385 : 0xFF3C4350);
            cv.drawLine(x, h * (big ? 0.55f : 0.75f), x, h, p);
            if (big && len <= 12) { p.setColor(0xFF8A93A6); cv.drawText(String.format("%.1f", t), x + 2 * d, h * 0.5f, p); }
        }
        // keyframe
        Studio s = st;
        if (s.model != null && s.sel >= 0 && s.edit != null) {
            int[] cols = {0xFFFFA64D, 0xFF5CE08A, 0xFF6EA8FF};
            for (int ch = 0; ch < 3; ch++) {
                double[] ts = s.keyTimes(s.sel, ch);
                float y = h * (0.18f + 0.15f * ch);
                p.setColor(cols[ch]);
                for (double t : ts) {
                    float x = (float) (l + (r - l) * t / len);
                    float sz = 5 * d;
                    path.reset();
                    path.moveTo(x, y - sz); path.lineTo(x + sz, y); path.lineTo(x, y + sz); path.lineTo(x - sz, y); path.close();
                    cv.drawPath(path, p);
                }
            }
        }
        // playhead
        double t = s.edit != null ? s.edit.effectiveTime(s.time) : Math.min(s.time, len);
        float x = (float) (l + (r - l) * Math.min(1, t / len));
        p.setColor(0xFFFF4D6A);
        p.setStrokeWidth(2 * d);
        cv.drawLine(x, 0, x, h, p);
        cv.drawCircle(x, 6 * d, 5 * d, p);
        p.setStrokeWidth(1);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_MOVE) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float l = pad(), r = getWidth() - pad();
            double f = Math.max(0, Math.min(1, (e.getX() - l) / (r - l)));
            double t = Math.rint(f * st.duration() * 60) / 60.0;
            if (scrub != null) scrub.onScrub(t);
            return true;
        }
        return true;
    }
}
