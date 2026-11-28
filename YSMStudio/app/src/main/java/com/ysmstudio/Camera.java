package com.ysmstudio;

/** Kamera orbit sederhana. Ruang tampilan: Y atas, depan model = -Z, kamera default di -Z. */
public final class Camera {
    public double yaw = 25, pitch = 12, dist = 60, fov = 40;
    public double tx = 0, ty = 15, tz = 0;
    public final double[] view = new double[16], proj = new double[16], vp = new double[16];
    public double[] eye = new double[3];
    public int w = 1, h = 1;

    public void copyFrom(Camera o) {
        yaw = o.yaw; pitch = o.pitch; dist = o.dist; fov = o.fov; tx = o.tx; ty = o.ty; tz = o.tz;
    }

    public void update(int w, int h) {
        this.w = Math.max(1, w); this.h = Math.max(1, h);
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double cp = Math.cos(pr);
        eye[0] = tx + dist * Math.sin(yr) * cp;
        eye[1] = ty + dist * Math.sin(pr);
        eye[2] = tz - dist * Math.cos(yr) * cp;
        // lookAt
        double fx = tx - eye[0], fy = ty - eye[1], fz = tz - eye[2];
        double fl = Math.sqrt(fx * fx + fy * fy + fz * fz);
        fx /= fl; fy /= fl; fz /= fl;
        // right = f x up(0,1,0)
        double rx = -fz, ry = 0, rz = fx;
        double rl = Math.sqrt(rx * rx + rz * rz);
        if (rl < 1e-9) { rx = 1; rz = 0; rl = 1; }
        rx /= rl; rz /= rl;
        // up = r x f
        double ux = ry * fz - rz * fy, uy = rz * fx - rx * fz, uz = rx * fy - ry * fx;
        double[] v = view;
        v[0] = rx; v[4] = ry; v[8] = rz; v[12] = -(rx * eye[0] + ry * eye[1] + rz * eye[2]);
        v[1] = ux; v[5] = uy; v[9] = uz; v[13] = -(ux * eye[0] + uy * eye[1] + uz * eye[2]);
        v[2] = -fx; v[6] = -fy; v[10] = -fz; v[14] = (fx * eye[0] + fy * eye[1] + fz * eye[2]);
        v[3] = 0; v[7] = 0; v[11] = 0; v[15] = 1;
        double asp = (double) this.w / this.h;
        double f = 1.0 / Math.tan(Math.toRadians(fov) / 2);
        double n = Math.max(0.5, dist / 100), fa = dist * 60 + 500;
        for (int i = 0; i < 16; i++) proj[i] = 0;
        proj[0] = f / asp; proj[5] = f; proj[10] = (fa + n) / (n - fa); proj[11] = -1; proj[14] = 2 * fa * n / (n - fa);
        Mat.mul(proj, 0, view, 0, vp, 0);
    }

    /** Dunia -> layar (piksel, origin kiri-atas). Mengembalikan false jika di belakang kamera. */
    public boolean project(double x, double y, double z, double[] out) {
        double cx = vp[0] * x + vp[4] * y + vp[8] * z + vp[12];
        double cy = vp[1] * x + vp[5] * y + vp[9] * z + vp[13];
        double cw = vp[3] * x + vp[7] * y + vp[11] * z + vp[15];
        if (cw < 1e-6) return false;
        out[0] = (cx / cw * 0.5 + 0.5) * w;
        out[1] = (1 - (cy / cw * 0.5 + 0.5)) * h;
        out[2] = cw;
        return true;
    }

    /** Sinar dari piksel layar. */
    public void ray(double sx, double sy, double[] o, double[] d) {
        double nx = sx / w * 2 - 1, ny = 1 - sy / h * 2;
        double asp = (double) w / h, t = Math.tan(Math.toRadians(fov) / 2);
        double vx = nx * t * asp, vy = ny * t;
        // arah dalam ruang kamera (-Z maju), ke dunia: transpose rotasi view
        double dx = view[0] * vx + view[1] * vy + view[2] * -1;
        double dy = view[4] * vx + view[5] * vy + view[6] * -1;
        double dz = view[8] * vx + view[9] * vy + view[10] * -1;
        double l = Math.sqrt(dx * dx + dy * dy + dz * dz);
        o[0] = eye[0]; o[1] = eye[1]; o[2] = eye[2];
        d[0] = dx / l; d[1] = dy / l; d[2] = dz / l;
    }

    /** Titik pada bidang yang tegak lurus arah pandang melewati (px,py,pz), ditembus sinar layar. */
    public void planePoint(double sx, double sy, double px, double py, double pz, double[] out) {
        double[] o = new double[3], d = new double[3];
        ray(sx, sy, o, d);
        double fx = -view[2], fy = -view[6], fz = -view[10]; // arah maju
        double den = d[0] * fx + d[1] * fy + d[2] * fz;
        if (Math.abs(den) < 1e-9) { out[0] = px; out[1] = py; out[2] = pz; return; }
        double t = ((px - o[0]) * fx + (py - o[1]) * fy + (pz - o[2]) * fz) / den;
        out[0] = o[0] + d[0] * t; out[1] = o[1] + d[1] * t; out[2] = o[2] + d[2] * t;
    }

    public void pan(double dxPx, double dyPx) {
        double world = 2 * dist * Math.tan(Math.toRadians(fov) / 2) / h;
        double rx = view[0], ry = view[4], rz = view[8], ux = view[1], uy = view[5], uz = view[9];
        tx -= (rx * dxPx - ux * dyPx) * world;
        ty -= (ry * dxPx - uy * dyPx) * world;
        tz -= (rz * dxPx - uz * dyPx) * world;
    }
}
