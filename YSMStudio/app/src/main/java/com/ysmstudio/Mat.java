package com.ysmstudio;

/** Matriks 4x4 kolom-mayor (double[16]) + utilitas. */
public final class Mat {
    private Mat() {}

    public static void identity(double[] m, int o) {
        for (int i = 0; i < 16; i++) m[o + i] = 0;
        m[o] = m[o + 5] = m[o + 10] = m[o + 15] = 1;
    }

    private static final ThreadLocal<double[]> TMP = new ThreadLocal<double[]>() {
        @Override protected double[] initialValue() { return new double[16]; }
    };

    /** out = a * b (boleh alias). */
    public static void mul(double[] a, int ao, double[] b, int bo, double[] out, int oo) {
        double[] t = TMP.get();
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                double s = 0;
                for (int k = 0; k < 4; k++) s += a[ao + k * 4 + r] * b[bo + c * 4 + k];
                t[c * 4 + r] = s;
            }
        }
        System.arraycopy(t, 0, out, oo, 16);
    }

    public static void xform(double[] m, int o, double x, double y, double z, double[] out) {
        double rx = m[o] * x + m[o + 4] * y + m[o + 8] * z + m[o + 12];
        double ry = m[o + 1] * x + m[o + 5] * y + m[o + 9] * z + m[o + 13];
        double rz = m[o + 2] * x + m[o + 6] * y + m[o + 10] * z + m[o + 14];
        out[0] = rx; out[1] = ry; out[2] = rz;
    }

    /** R = Rz * Ry * Rx (radian), tulis ke r[9] baris-mayor r[row*3+col]. */
    public static void eulerZYX(double ax, double ay, double az, double[] r) {
        double cx = Math.cos(ax), sx = Math.sin(ax), cy = Math.cos(ay), sy = Math.sin(ay), cz = Math.cos(az), sz = Math.sin(az);
        r[0] = cz * cy; r[1] = cz * sy * sx - sz * cx; r[2] = cz * sy * cx + sz * sx;
        r[3] = sz * cy; r[4] = sz * sy * sx + cz * cx; r[5] = sz * sy * cx - cz * sx;
        r[6] = -sy; r[7] = cy * sx; r[8] = cy * cx;
    }

    /** Kebalikan eulerZYX. out = {ax, ay, az}. */
    public static void toEulerZYX(double[] r, double[] out) {
        double sy = -r[6];
        sy = Math.max(-1, Math.min(1, sy));
        double ay = Math.asin(sy);
        double ax, az;
        if (Math.abs(sy) < 0.999999) {
            ax = Math.atan2(r[7], r[8]);
            az = Math.atan2(r[3], r[0]);
        } else {
            az = 0;
            ax = Math.atan2(-r[5], r[4]);
        }
        out[0] = ax; out[1] = ay; out[2] = az;
    }

    public static void mul3(double[] a, double[] b, double[] o) {
        double[] t = new double[9];
        for (int i = 0; i < 3; i++)
            for (int j = 0; j < 3; j++)
                t[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j];
        System.arraycopy(t, 0, o, 0, 9);
    }

    public static void transpose3(double[] a, double[] o) {
        double[] t = {a[0], a[3], a[6], a[1], a[4], a[7], a[2], a[5], a[8]};
        System.arraycopy(t, 0, o, 0, 9);
    }

    /** Rotasi sumbu-sudut (axis ternormalisasi) -> r[9]. */
    public static void axisAngle(double ax, double ay, double az, double ang, double[] r) {
        double c = Math.cos(ang), s = Math.sin(ang), t = 1 - c;
        r[0] = t * ax * ax + c; r[1] = t * ax * ay - s * az; r[2] = t * ax * az + s * ay;
        r[3] = t * ax * ay + s * az; r[4] = t * ay * ay + c; r[5] = t * ay * az - s * ax;
        r[6] = t * ax * az - s * ay; r[7] = t * ay * az + s * ax; r[8] = t * az * az + c;
    }

    /** Rotasi 3x3 bagian atas world matrix (kolom dinormalisasi) -> r[9] baris-mayor. */
    public static void rot3(double[] m, int o, double[] r) {
        for (int c = 0; c < 3; c++) {
            double x = m[o + c * 4], y = m[o + c * 4 + 1], z = m[o + c * 4 + 2];
            double l = Math.sqrt(x * x + y * y + z * z);
            if (l < 1e-9) { x = c == 0 ? 1 : 0; y = c == 1 ? 1 : 0; z = c == 2 ? 1 : 0; l = 1; }
            r[0 * 3 + c] = x / l; r[1 * 3 + c] = y / l; r[2 * 3 + c] = z / l;
        }
    }

    public static boolean invertAffine(double[] m, double[] out) {
        double a = m[0], b = m[4], c = m[8], d = m[1], e = m[5], f = m[9], g = m[2], h = m[6], i = m[10];
        double det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (Math.abs(det) < 1e-12) return false;
        double id = 1 / det;
        double[] r = new double[16];
        r[0] = (e * i - f * h) * id; r[4] = (c * h - b * i) * id; r[8] = (b * f - c * e) * id;
        r[1] = (f * g - d * i) * id; r[5] = (a * i - c * g) * id; r[9] = (c * d - a * f) * id;
        r[2] = (d * h - e * g) * id; r[6] = (b * g - a * h) * id; r[10] = (a * e - b * d) * id;
        double tx = m[12], ty = m[13], tz = m[14];
        r[12] = -(r[0] * tx + r[4] * ty + r[8] * tz);
        r[13] = -(r[1] * tx + r[5] * ty + r[9] * tz);
        r[14] = -(r[2] * tx + r[6] * ty + r[10] * tz);
        r[15] = 1;
        System.arraycopy(r, 0, out, 0, 16);
        return true;
    }
}
