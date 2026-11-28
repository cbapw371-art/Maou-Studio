package com.ysmstudio;

import java.util.*;

/** Evaluator Molang mini: cukup untuk ekspresi keyframe & toggle bone YSM/Bedrock. */
public final class Molang {
    public static final class Ctx {
        public double animTime, lifeTime, delta = 1.0 / 30;
        public final HashMap<String, Double> vars = new HashMap<>();
    }

    interface Node { double eval(Ctx c); }

    private static final HashMap<String, Node> CACHE = new HashMap<>();
    /** variabel v.xxx yang ditemukan saat compile (untuk panel variabel). */
    public static final TreeSet<String> SEEN_VARS = new TreeSet<>();
    private static final Node ZERO = c -> 0;

    public static double eval(String src, Ctx ctx) {
        Node n = CACHE.get(src);
        if (n == null) {
            try { n = new Parser(src).program(); } catch (Throwable t) { n = ZERO; }
            CACHE.put(src, n);
        }
        try { return n.eval(ctx); } catch (Throwable t) { return 0; }
    }

    private static String normVar(String id) {
        if (id.startsWith("variable.")) return "v." + id.substring(9);
        if (id.startsWith("temp.")) return "t." + id.substring(5);
        return id;
    }

    private static final class Parser {
        final ArrayList<String> tk = new ArrayList<>();
        int p;

        Parser(String s) {
            int i = 0, n = s.length();
            while (i < n) {
                char c = s.charAt(i);
                if (c <= ' ') { i++; continue; }
                if ((c >= '0' && c <= '9') || (c == '.' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                    int st = i;
                    while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                    if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E') && i + 1 < n && (Character.isDigit(s.charAt(i + 1)) || s.charAt(i + 1) == '-')) {
                        i += 2;
                        while (i < n && Character.isDigit(s.charAt(i))) i++;
                    }
                    tk.add(s.substring(st, i));
                } else if (Character.isLetter(c) && c < 128 || c == '_') {
                    int st = i;
                    while (i < n && ((s.charAt(i) < 128 && Character.isLetterOrDigit(s.charAt(i))) || s.charAt(i) == '_' || s.charAt(i) == '.')) i++;
                    tk.add(s.substring(st, i).toLowerCase(Locale.ROOT));
                } else if (c == '\'') {
                    int st = i++;
                    while (i < n && s.charAt(i) != '\'') i++;
                    i++;
                    tk.add("'str'");
                } else {
                    String two = i + 1 < n ? s.substring(i, i + 2) : "";
                    if (two.equals("<=") || two.equals(">=") || two.equals("==") || two.equals("!=") || two.equals("&&") || two.equals("||") || two.equals("??")) {
                        tk.add(two); i += 2;
                    } else if ("+-*/<>!?:(),;=".indexOf(c) >= 0) { tk.add(String.valueOf(c)); i++; }
                    else i++;
                }
            }
        }

        String peek() { return p < tk.size() ? tk.get(p) : ""; }
        String next() { return p < tk.size() ? tk.get(p++) : ""; }
        boolean eat(String t) { if (peek().equals(t)) { p++; return true; } return false; }

        Node program() {
            ArrayList<Node> st = new ArrayList<>();
            while (p < tk.size()) {
                if (eat(";")) continue;
                st.add(statement());
            }
            if (st.isEmpty()) return ZERO;
            if (st.size() == 1) return st.get(0);
            final Node[] arr = st.toArray(new Node[0]);
            return c -> { double r = 0; for (Node n : arr) r = n.eval(c); return r; };
        }

        Node statement() {
            if (peek().equals("return")) { p++; return expr(); }
            if (p + 1 < tk.size() && tk.get(p + 1).equals("=") && isIdent(peek())) {
                final String key = normVar(next());
                p++;
                final Node e = expr();
                if (key.startsWith("v.")) SEEN_VARS.add(key);
                return c -> { double v = e.eval(c); c.vars.put(key, v); return v; };
            }
            return expr();
        }

        boolean isIdent(String t) { return !t.isEmpty() && (Character.isLetter(t.charAt(0)) || t.charAt(0) == '_'); }

        Node expr() { return ternary(); }

        Node ternary() {
            final Node cond = nullish();
            if (eat("?")) {
                final Node a = expr();
                final Node b = eat(":") ? expr() : ZERO;
                return c -> cond.eval(c) != 0 ? a.eval(c) : b.eval(c);
            }
            return cond;
        }

        Node nullish() {
            Node l = or();
            while (eat("??")) { final Node a = l, b = or(); l = c -> { double v = a.eval(c); return v != 0 ? v : b.eval(c); }; }
            return l;
        }

        Node or() {
            Node l = and();
            while (eat("||")) { final Node a = l, b = and(); l = c -> (a.eval(c) != 0 || b.eval(c) != 0) ? 1 : 0; }
            return l;
        }

        Node and() {
            Node l = eq();
            while (eat("&&")) { final Node a = l, b = eq(); l = c -> (a.eval(c) != 0 && b.eval(c) != 0) ? 1 : 0; }
            return l;
        }

        Node eq() {
            Node l = rel();
            while (true) {
                if (eat("==")) { final Node a = l, b = rel(); l = c -> Math.abs(a.eval(c) - b.eval(c)) < 1e-9 ? 1 : 0; }
                else if (eat("!=")) { final Node a = l, b = rel(); l = c -> Math.abs(a.eval(c) - b.eval(c)) < 1e-9 ? 0 : 1; }
                else return l;
            }
        }

        Node rel() {
            Node l = add();
            while (true) {
                if (eat("<=")) { final Node a = l, b = add(); l = c -> a.eval(c) <= b.eval(c) ? 1 : 0; }
                else if (eat(">=")) { final Node a = l, b = add(); l = c -> a.eval(c) >= b.eval(c) ? 1 : 0; }
                else if (eat("<")) { final Node a = l, b = add(); l = c -> a.eval(c) < b.eval(c) ? 1 : 0; }
                else if (eat(">")) { final Node a = l, b = add(); l = c -> a.eval(c) > b.eval(c) ? 1 : 0; }
                else return l;
            }
        }

        Node add() {
            Node l = mul();
            while (true) {
                if (eat("+")) { final Node a = l, b = mul(); l = c -> a.eval(c) + b.eval(c); }
                else if (eat("-")) { final Node a = l, b = mul(); l = c -> a.eval(c) - b.eval(c); }
                else return l;
            }
        }

        Node mul() {
            Node l = unary();
            while (true) {
                if (eat("*")) { final Node a = l, b = unary(); l = c -> a.eval(c) * b.eval(c); }
                else if (eat("/")) { final Node a = l, b = unary(); l = c -> { double d = b.eval(c); return d == 0 ? 0 : a.eval(c) / d; }; }
                else return l;
            }
        }

        Node unary() {
            if (eat("-")) { final Node a = unary(); return c -> -a.eval(c); }
            if (eat("+")) return unary();
            if (eat("!")) { final Node a = unary(); return c -> a.eval(c) == 0 ? 1 : 0; }
            return primary();
        }

        Node primary() {
            String t = next();
            if (t.isEmpty()) return ZERO;
            char ch = t.charAt(0);
            if (Character.isDigit(ch) || ch == '.') { final double v = Double.parseDouble(t); return c -> v; }
            if (t.equals("(")) { Node e = expr(); eat(")"); return e; }
            if (t.equals("'str'")) return ZERO;
            if (isIdent(t)) {
                if (peek().equals("(")) {
                    p++;
                    ArrayList<Node> args = new ArrayList<>();
                    if (!peek().equals(")")) {
                        do { args.add(expr()); } while (eat(","));
                    }
                    eat(")");
                    return func(t, args.toArray(new Node[0]));
                }
                return variable(t);
            }
            return ZERO;
        }

        Node variable(String id) {
            if (id.equals("math.pi")) return c -> Math.PI;
            if (id.equals("true")) return c -> 1;
            if (id.equals("false")) return c -> 0;
            if (id.equals("query.anim_time") || id.equals("q.anim_time")) return c -> c.animTime;
            if (id.equals("query.life_time") || id.equals("q.life_time")) return c -> c.lifeTime;
            if (id.equals("query.delta_time") || id.equals("q.delta_time")) return c -> c.delta;
            if (id.startsWith("v.") || id.startsWith("variable.") || id.startsWith("t.") || id.startsWith("temp.")) {
                final String key = normVar(id);
                if (key.startsWith("v.")) SEEN_VARS.add(key);
                return c -> { Double d = c.vars.get(key); return d == null ? 0 : d; };
            }
            return ZERO;
        }

        Node func(String f, final Node[] a) {
            switch (f) {
                case "math.sin": return c -> Math.sin(Math.toRadians(a[0].eval(c)));
                case "math.cos": return c -> Math.cos(Math.toRadians(a[0].eval(c)));
                case "math.tan": return c -> Math.tan(Math.toRadians(a[0].eval(c)));
                case "math.asin": return c -> Math.toDegrees(Math.asin(a[0].eval(c)));
                case "math.acos": return c -> Math.toDegrees(Math.acos(a[0].eval(c)));
                case "math.atan": return c -> Math.toDegrees(Math.atan(a[0].eval(c)));
                case "math.atan2": return c -> Math.toDegrees(Math.atan2(a[0].eval(c), a[1].eval(c)));
                case "math.abs": return c -> Math.abs(a[0].eval(c));
                case "math.sqrt": return c -> Math.sqrt(Math.max(0, a[0].eval(c)));
                case "math.exp": return c -> Math.exp(a[0].eval(c));
                case "math.ln": return c -> Math.log(a[0].eval(c));
                case "math.pow": return c -> Math.pow(a[0].eval(c), a[1].eval(c));
                case "math.min": return c -> Math.min(a[0].eval(c), a[1].eval(c));
                case "math.max": return c -> Math.max(a[0].eval(c), a[1].eval(c));
                case "math.clamp": return c -> Math.max(a[1].eval(c), Math.min(a[2].eval(c), a[0].eval(c)));
                case "math.lerp": return c -> { double x = a[0].eval(c), y = a[1].eval(c), t = a[2].eval(c); return x + (y - x) * t; };
                case "math.lerprotate": return c -> {
                    double x = a[0].eval(c), y = a[1].eval(c), t = a[2].eval(c);
                    double d = ((y - x) % 360 + 540) % 360 - 180;
                    return x + d * t;
                };
                case "math.floor": return c -> Math.floor(a[0].eval(c));
                case "math.ceil": return c -> Math.ceil(a[0].eval(c));
                case "math.round": return c -> Math.rint(a[0].eval(c));
                case "math.trunc": return c -> { double v = a[0].eval(c); return v < 0 ? Math.ceil(v) : Math.floor(v); };
                case "math.mod": return c -> { double d = a[1].eval(c); return d == 0 ? 0 : a[0].eval(c) % d; };
                case "math.sign": return c -> Math.signum(a[0].eval(c));
                case "math.random": return c -> 0.5;
                case "math.random_integer": return c -> a.length > 0 ? a[0].eval(c) : 0;
                case "math.die_roll": case "math.die_roll_integer": return c -> 0;
                case "math.hermite_blend": return c -> { double t = a[0].eval(c); return 3 * t * t - 2 * t * t * t; };
                case "math.min_angle": return c -> ((a[0].eval(c) % 360 + 540) % 360) - 180;
                default: return ZERO;
            }
        }
    }
}
