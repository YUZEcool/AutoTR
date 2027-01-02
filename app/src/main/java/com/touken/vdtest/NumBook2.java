package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;

/**
 * 数字识别（真机字库版）。
 *
 * 和旧版 NumBook 最大的不同在于「先找墨迹、再切字、再归一化」，而不是拿一个固定窗口去滑模板：
 *   1. 窗口给得宽松一点，进来先按灰度 <150 取墨迹；
 *   2. 顶/底 5 行里若有一整条几乎满宽的横线，那是属性格的边框，先擦掉 ——
 *      这条边框以前一直混在窗口里，把所有字形都「串」在一起（同一根横线成了共同项），
 *      4 和 6、3 和 8 的相似度被硬抬到 0.7 以上，识别就乱认，这是数字读不全的真凶；
 *   3. 属性格：数字串被游戏拉伸撑满格宽，所以按「猜几位数」等分（1~3 位各试一遍，
 *      取每一格里平均分最高的那种），每份再裁紧归一化后跟字模比；
 *   4. 右对齐的小字（Lv / 乱舞 / 生存 / 気力）：按列投影切段，从右往左累加，
 *      遇到相似度不够的段就停 —— 左边「Lv.」这类字母自然被挡在外面；
 *   5. 归一化统一成「按字高缩放到 40，宽度按比例，居中放进 48×48」，
 *      所以大字号（属性格，字高 54）和小字号（Lv，字高 24）共用一个字库也能认。
 *
 * 字库 assets/swordbook/num2.png + num2.json：由开发者从真机整屏截图里挖出来随版本下发，
 * App 端只读，不自己学习。
 */
public class NumBook2 {

    private static final int N = 48;         // 字模边长
    private static final int COARSE = 12;    // 粗筛用的降采样边长
    private static final int PAD = 4;        // 归一化时上下留白
    private static final int COLS = 16;      // 图集列数
    private static final int INK = 150;      // 灰度小于它算墨迹
    private static final float MIN_DOT = 0.80f;

    private static float[][] V;      // 精细字模（单位向量）
    private static float[][] C;      // 粗筛字模（单位向量）
    private static char[] L;         // 每张字模对应的字符
    private static volatile boolean loading;

    public static boolean ready() { return V != null && V.length > 0; }

    public static synchronized void load(Context c) {
        if (ready() || loading || c == null) return;
        loading = true;
        try {
            String labs = "";
            int count = 0;
            try (InputStream in = c.getAssets().open("swordbook/num2.json");
                 BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                StringBuilder sb = new StringBuilder();
                String ln;
                while ((ln = br.readLine()) != null) sb.append(ln);
                String s = sb.toString();
                int i = s.indexOf("\"labels\"");
                if (i > 0) {
                    int a = s.indexOf('"', s.indexOf(':', i) + 1);
                    int b = s.indexOf('"', a + 1);
                    if (a > 0 && b > a) labs = s.substring(a + 1, b);
                }
                int j = s.indexOf("\"count\"");
                if (j > 0) {
                    int k = s.indexOf(':', j), e = k;
                    while (e < s.length() && !Character.isDigit(s.charAt(e))) e++;
                    int t = e;
                    while (t < s.length() && Character.isDigit(s.charAt(t))) t++;
                    try { count = Integer.parseInt(s.substring(e, t)); } catch (Throwable ignored) { }
                }
            }
            Bitmap at;
            try (InputStream in = c.getAssets().open("swordbook/num2.png")) {
                at = BitmapFactory.decodeStream(in);
            }
            if (at == null) return;
            int total = count > 0 ? count : (at.getWidth() / N) * (at.getHeight() / N);
            if (labs.length() < total || total <= 0) { at.recycle(); return; }
            float[][] v = new float[total][];
            float[][] cs = new float[total][];
            char[] lc = new char[total];
            int n = 0;
            for (int i = 0; i < total; i++) {
                int ox = (i % COLS) * N, oy = (i / COLS) * N;
                if (oy + N > at.getHeight() || ox + N > at.getWidth()) break;
                float[] t = tile(at, ox, oy);
                if (t == null) continue;
                v[n] = unit(t, N);
                cs[n] = coarsen(t);
                lc[n] = labs.charAt(i);
                n++;
            }
            at.recycle();
            if (n == 0) return;
            float[][] vv = new float[n][], cc = new float[n][];
            char[] ll = new char[n];
            System.arraycopy(v, 0, vv, 0, n);
            System.arraycopy(cs, 0, cc, 0, n);
            System.arraycopy(lc, 0, ll, 0, n);
            V = vv;
            C = cc;
            L = ll;
        } catch (Throwable e) {
            V = null;
        } finally {
            loading = false;
        }
    }

    /* ---------------- 对外：两种读法 ---------------- */

    /** 属性格：整格一个数（1~3 位），读不出或有字不可信返回 null */
    public static String cell(Bitmap f, int x0, int y0, int x1, int y1) {
        Mask m = mask(f, x0, y0, x1, y1);
        if (m == null) return null;
        int[] box = tight(m);
        if (box == null) return null;
        int bw = box[2] - box[0] + 1;
        String best = null;
        float bestSc = -1f;
        for (int dig = 1; dig <= 3; dig++) {
            StringBuilder sb = new StringBuilder();
            float sum = 0f;
            boolean ok = true;
            for (int k = 0; k < dig; k++) {
                int a = box[0] + Math.round(k * bw / (float) dig);
                int b = box[0] + Math.round((k + 1) * bw / (float) dig) - 1;
                Res r = one(m, a, box[1], b, box[3]);
                if (r == null) { ok = false; break; }
                sb.append(r.ch);
                sum += r.sc;
            }
            if (!ok) continue;
            float avg = sum / dig;
            if (avg > bestSc) { bestSc = avg; best = sb.toString(); }
        }
        if (best == null || bestSc < MIN_DOT) return null;
        return best;
    }

    /** 右对齐的小字：从右往左取，遇到不认识的段就停（左侧「Lv.」自然被挡掉） */
    public static String tail(Bitmap f, int x0, int y0, int x1, int y1) {
        Mask m = mask(f, x0, y0, x1, y1);
        if (m == null) return null;
        int[] box = tight(m);
        if (box == null) return null;
        int[] seg = segs(m, box);
        if (seg == null) return null;
        StringBuilder sb = new StringBuilder();
        for (int i = seg.length / 2 - 1; i >= 0; i--) {
            Res r = one(m, seg[i * 2], box[1], seg[i * 2 + 1], box[3]);
            if (r == null || r.sc < MIN_DOT) break;
            sb.insert(0, r.ch);
        }
        if (sb.length() == 0) return null;
        return sb.toString();
    }

    /* ---------------- 内部 ---------------- */

    private static class Mask {
        boolean[] ink;
        int w, h;
    }

    private static class Res {
        char ch;
        float sc;
    }

    /** 取窗口 → 灰度 → 墨迹 → 擦掉顶/底那根贯穿横线 */
    private static Mask mask(Bitmap f, int x0, int y0, int x1, int y1) {
        if (f == null) return null;
        int W = f.getWidth(), H = f.getHeight();
        if (x0 < 0) x0 = 0;
        if (y0 < 0) y0 = 0;
        if (x1 > W) x1 = W;
        if (y1 > H) y1 = H;
        int w = x1 - x0, h = y1 - y0;
        if (w < 6 || h < 6) return null;
        Mask m = new Mask();
        m.w = w;
        m.h = h;
        m.ink = new boolean[w * h];
        int[] px = new int[w];
        for (int y = 0; y < h; y++) {
            f.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                int g = (((p >> 16) & 0xff) * 299 + ((p >> 8) & 0xff) * 587 + (p & 0xff) * 114) / 1000;
                m.ink[y * w + x] = g < INK;
            }
        }
        /* 几乎贯穿整宽的横线 = 属性格边框。数字不管几位都撑不满整格宽（1 更是竖笔），
           所以不限定在顶/底几行，整窗扫一遍，免得窗口偏一点就把边框漏进来。 */
        for (int y = 0; y < h; y++) {
            int cnt = 0;
            for (int x = 0; x < w; x++) if (m.ink[y * w + x]) cnt++;
            if (cnt > w * 0.8f) {
                for (int x = 0; x < w; x++) m.ink[y * w + x] = false;
            }
        }
        return m;
    }

    /** 墨迹包围盒 {左, 上, 右, 下} */
    private static int[] tight(Mask m) {
        int l = m.w, t = m.h, r = -1, b = -1;
        for (int y = 0; y < m.h; y++) {
            for (int x = 0; x < m.w; x++) {
                if (!m.ink[y * m.w + x]) continue;
                if (x < l) l = x;
                if (x > r) r = x;
                if (y < t) t = y;
                if (y > b) b = y;
            }
        }
        if (r < 0) return null;
        return new int[]{l, t, r, b};
    }

    /** 列投影切段：返回 {x0,x1, x0,x1, ...} 的扁平数组 */
    private static int[] segs(Mask m, int[] box) {
        int gap = 0, start = -1;
        java.util.ArrayList<Integer> out = new java.util.ArrayList<>();
        for (int x = box[0]; x <= box[2] + 1; x++) {
            boolean on = false;
            if (x <= box[2]) {
                for (int y = box[1]; y <= box[3] && !on; y++) if (m.ink[y * m.w + x]) on = true;
            }
            if (on) {
                if (start < 0) start = x;
                gap = 0;
            } else if (start >= 0) {
                gap++;
                if (gap > 1) {
                    int e = x - gap;
                    if (e - start >= 2) { out.add(start); out.add(e); }
                    start = -1;
                }
            }
        }
        /* 收尾：循环最后一个 x 只够让 gap 变成 1（判定「断开」要求 gap>1），
           所以最右边那段永远关不上 —— 以前 199 读成 19、10 读成 1、68/68 读成 68/6
           全是这一个原因。补上。 */
        if (start >= 0) {
            int e = box[2];
            if (e - start >= 1) { out.add(start); out.add(e); }
        }
        if (out.isEmpty()) return null;
        int[] r = new int[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** 单块识别：裁紧 → 归一化 → 粗筛 → 精细比 */
    private static Res one(Mask m, int a, int t, int b, int bb) {
        int cl = -1, cr = -1, ct = -1, cb = -1;
        for (int x = Math.max(0, a); x <= Math.min(m.w - 1, b); x++) {
            for (int y = Math.max(0, t); y <= Math.min(m.h - 1, bb); y++) {
                if (!m.ink[y * m.w + x]) continue;
                if (cl < 0 || x < cl) cl = x;
                if (x > cr) cr = x;
                if (ct < 0 || y < ct) ct = y;
                if (y > cb) cb = y;
            }
        }
        if (cl < 0 || cr - cl < 1) return null;
        float[] v = norm(m, cl, ct, cr, cb);
        if (v == null) return null;
        float[] cv = coarsen(v);
        int[] idx = new int[18];
        float[] sc = new float[18];
        for (int i = 0; i < idx.length; i++) { idx[i] = -1; sc[i] = -9f; }
        int total = V.length;
        for (int i = 0; i < total; i++) {
            float s = dot(cv, C[i]);
            for (int k = 0; k < idx.length; k++) {
                if (s > sc[k]) {
                    for (int j = idx.length - 1; j > k; j--) { sc[j] = sc[j - 1]; idx[j] = idx[j - 1]; }
                    sc[k] = s;
                    idx[k] = i;
                    break;
                }
            }
        }
        float best = -1f;
        int bi = -1;
        for (int k = 0; k < idx.length; k++) {
            if (idx[k] < 0) break;
            float s = dot(v, V[idx[k]]);
            if (s > best) { best = s; bi = idx[k]; }
        }
        if (bi < 0) return null;
        Res r = new Res();
        r.ch = L[bi];
        r.sc = best;
        return r;
    }

    /** 按字高缩放到 40，宽按比例，居中放进 48×48 */
    private static float[] norm(Mask m, int l, int t, int r, int b) {
        int h = b - t + 1, w = r - l + 1;
        if (h < 3 || w < 1) return null;
        int th = N - 2 * PAD;
        int tw = Math.max(1, Math.round(w * th / (float) h));
        if (tw > N) tw = N;
        float[] out = new float[N * N];
        int ox = (N - tw) / 2, oy = PAD;
        for (int y = 0; y < th; y++) {
            float sy = t + (y + 0.5f) * h / th - 0.5f;
            int y0 = (int) Math.floor(sy);
            float fy = sy - y0;
            int ya = Math.max(t, Math.min(b, y0)), yb = Math.max(t, Math.min(b, y0 + 1));
            for (int x = 0; x < tw; x++) {
                float sx = l + (x + 0.5f) * w / tw - 0.5f;
                int x0 = (int) Math.floor(sx);
                float fx = sx - x0;
                int xa = Math.max(l, Math.min(r, x0)), xb = Math.max(l, Math.min(r, x0 + 1));
                float p00 = m.ink[ya * m.w + xa] ? 1f : 0f;
                float p10 = m.ink[ya * m.w + xb] ? 1f : 0f;
                float p01 = m.ink[yb * m.w + xa] ? 1f : 0f;
                float p11 = m.ink[yb * m.w + xb] ? 1f : 0f;
                float v0 = p00 + (p10 - p00) * fx;
                float v1 = p01 + (p11 - p01) * fx;
                out[(oy + y) * N + ox + x] = v0 + (v1 - v0) * fy;
            }
        }
        return out;
    }

    private static float[] coarsen(float[] v) {
        float[] o = new float[COARSE * COARSE];
        int f = N / COARSE;
        for (int y = 0; y < COARSE; y++) {
            for (int x = 0; x < COARSE; x++) {
                float s = 0f;
                for (int dy = 0; dy < f; dy++)
                    for (int dx = 0; dx < f; dx++) s += v[(y * f + dy) * N + x * f + dx];
                o[y * COARSE + x] = s / (f * f);
            }
        }
        return o;
    }

    private static float[] unit(float[] v, int n) {
        if (v == null) return null;
        double s = 0;
        for (float x : v) s += x * x;
        if (s < 1e-6) return null;
        float inv = (float) (1.0 / Math.sqrt(s));
        for (int i = 0; i < v.length; i++) v[i] *= inv;
        return v;
    }

    private static float dot(float[] a, float[] b) {
        if (a.length != b.length) return -1f;
        float s = 0f;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    private static float[] tile(Bitmap at, int ox, int oy) {
        float[] v = new float[N * N];
        int mn = 999, mx = -1;
        int[] px = new int[N];
        int[] buf = new int[N * N];
        for (int y = 0; y < N; y++) {
            at.getPixels(px, 0, N, ox, oy + y, N, 1);
            System.arraycopy(px, 0, buf, y * N, N);
        }
        for (int i = 0; i < N * N; i++) {
            int p = buf[i];
            int g = (((p >> 16) & 0xff) * 299 + ((p >> 8) & 0xff) * 587 + (p & 0xff) * 114) / 1000;
            v[i] = g;
            if (g < mn) mn = g;
            if (g > mx) mx = g;
        }
        if (mx - mn < 25) return null;
        for (int i = 0; i < N * N; i++) v[i] = v[i] / 255f;
        return v;
    }
}
