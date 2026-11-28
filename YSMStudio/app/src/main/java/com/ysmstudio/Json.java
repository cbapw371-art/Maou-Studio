package com.ysmstudio;

import java.util.*;

/** JSON ringan. Array angka murni -> double[] (hemat memori), objek -> LinkedHashMap, array campuran -> ArrayList. */
public final class Json {
    private final String s;
    private int p;

    private Json(String s) { this.s = s; }

    public static Object parse(String text) {
        Json j = new Json(text);
        j.ws();
        if (j.p < text.length() && text.charAt(j.p) == '﻿') j.p++;
        Object o = j.value();
        return o;
    }

    private void ws() {
        while (p < s.length()) {
            char c = s.charAt(p);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '﻿') p++;
            else break;
        }
    }

    private Object value() {
        ws();
        char c = s.charAt(p);
        switch (c) {
            case '{': return obj();
            case '[': return arr();
            case '"': return str();
            case 't': p += 4; return Boolean.TRUE;
            case 'f': p += 5; return Boolean.FALSE;
            case 'n': p += 4; return null;
            default: return num();
        }
    }

    private Double num() {
        int st = p;
        while (p < s.length()) {
            char c = s.charAt(p);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') p++;
            else break;
        }
        if (st == p) throw new RuntimeException("JSON: karakter tak dikenal '" + s.charAt(p) + "' di " + p);
        return Double.parseDouble(s.substring(st, p));
    }

    private String str() {
        p++; // "
        StringBuilder sb = null;
        int st = p;
        while (true) {
            char c = s.charAt(p);
            if (c == '"') {
                String r = sb == null ? s.substring(st, p) : sb.append(s, st, p).toString();
                p++;
                return r;
            }
            if (c == '\\') {
                if (sb == null) sb = new StringBuilder();
                sb.append(s, st, p);
                p++;
                char e = s.charAt(p++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u': sb.append((char) Integer.parseInt(s.substring(p, p + 4), 16)); p += 4; break;
                    default: sb.append(e);
                }
                st = p;
            } else p++;
        }
    }

    private Map<String, Object> obj() {
        p++; // {
        LinkedHashMap<String, Object> m = new LinkedHashMap<>();
        ws();
        if (s.charAt(p) == '}') { p++; return m; }
        while (true) {
            ws();
            String k = str();
            ws();
            p++; // :
            m.put(k, value());
            ws();
            char c = s.charAt(p++);
            if (c == '}') break;
        }
        return m;
    }

    private Object arr() {
        p++; // [
        ws();
        if (s.charAt(p) == ']') { p++; return new ArrayList<Object>(0); }
        ArrayList<Object> list = null;
        double[] nums = new double[4];
        int n = 0;
        while (true) {
            ws();
            char c = s.charAt(p);
            boolean isNum = (c >= '0' && c <= '9') || c == '-' || c == '.' || c == '+';
            if (isNum) {
                double d = num();
                if (list == null) {
                    if (n == nums.length) nums = Arrays.copyOf(nums, n * 2);
                    nums[n++] = d;
                } else list.add(d);
            } else {
                Object v = value();
                if (list == null) {
                    list = new ArrayList<>(n + 4);
                    for (int i = 0; i < n; i++) list.add(nums[i]);
                }
                list.add(v);
            }
            ws();
            char e = s.charAt(p++);
            if (e == ']') break;
        }
        return list == null ? Arrays.copyOf(nums, n) : list;
    }

    // ---------- writer ----------
    public static String write(Object o) {
        StringBuilder sb = new StringBuilder(1 << 16);
        w(o, sb);
        return sb.toString();
    }

    @SuppressWarnings("unchecked")
    private static void w(Object o, StringBuilder sb) {
        if (o == null) sb.append("null");
        else if (o instanceof String) ws((String) o, sb);
        else if (o instanceof Boolean) sb.append(o.toString());
        else if (o instanceof Number) wn(((Number) o).doubleValue(), sb);
        else if (o instanceof double[]) {
            double[] a = (double[]) o;
            sb.append('[');
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); wn(a[i], sb); }
            sb.append(']');
        } else if (o instanceof Map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> e : ((Map<String, Object>) o).entrySet()) {
                if (!first) sb.append(',');
                first = false;
                ws(e.getKey(), sb);
                sb.append(':');
                w(e.getValue(), sb);
            }
            sb.append('}');
        } else if (o instanceof List) {
            sb.append('[');
            boolean first = true;
            for (Object x : (List<Object>) o) {
                if (!first) sb.append(',');
                first = false;
                w(x, sb);
            }
            sb.append(']');
        } else if (o instanceof Object[]) {
            sb.append('[');
            Object[] a = (Object[]) o;
            for (int i = 0; i < a.length; i++) { if (i > 0) sb.append(','); w(a[i], sb); }
            sb.append(']');
        } else ws(o.toString(), sb);
    }

    private static void wn(double d, StringBuilder sb) {
        if (Double.isNaN(d) || Double.isInfinite(d)) { sb.append('0'); return; }
        if (d == Math.rint(d) && Math.abs(d) < 1e15) { sb.append((long) d); return; }
        double r = Math.rint(d * 1e6) / 1e6;
        if (r == Math.rint(r) && Math.abs(r) < 1e15) sb.append((long) r);
        else sb.append(r);
    }

    private static void ws(String v, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        sb.append('"');
    }

    // ---------- helper ----------
    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object o) { return o instanceof Map ? (Map<String, Object>) o : null; }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object o) {
        if (o instanceof List) return (List<Object>) o;
        if (o instanceof double[]) {
            double[] a = (double[]) o;
            ArrayList<Object> l = new ArrayList<>(a.length);
            for (double d : a) l.add(d);
            return l;
        }
        return null;
    }

    public static double num(Object o, double def) { return o instanceof Number ? ((Number) o).doubleValue() : def; }

    public static double[] vec(Object o, int n, double def) {
        double[] r = new double[n];
        Arrays.fill(r, def);
        if (o instanceof double[]) {
            double[] a = (double[]) o;
            for (int i = 0; i < n && i < a.length; i++) r[i] = a[i];
        } else if (o instanceof List) {
            List<?> l = (List<?>) o;
            for (int i = 0; i < n && i < l.size(); i++) r[i] = num(l.get(i), def);
        }
        return r;
    }

    public static Map<String, Object> path(Map<String, Object> m, String... keys) {
        Map<String, Object> cur = m;
        for (String k : keys) {
            if (cur == null) return null;
            cur = map(cur.get(k));
        }
        return cur;
    }

    public static Map<String, Object> ensure(Map<String, Object> m, String... keys) {
        Map<String, Object> cur = m;
        for (String k : keys) {
            Map<String, Object> n = map(cur.get(k));
            if (n == null) { n = new LinkedHashMap<>(); cur.put(k, n); }
            cur = n;
        }
        return cur;
    }
}
