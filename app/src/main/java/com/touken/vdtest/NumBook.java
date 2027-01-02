package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 数字识别：给一块矩形区域，切出字符、逐个跟随版本下发的数字字模比，返回数字串（可能含「/」）。
 *
 * 字模 = 0-9 加「/」按 13 档字号用 IPA 黑体（游戏里数值就是这款黑体）渲成 32x32 的归一化位图，
 * 打包在 assets/swordbook/num_tpl.png（开发者随版本下发，App 端只读不生成）。
 *
 * 切字与判定：
 *   1. 子区取反成「笔画亮」，用 min/max 之间的 0.55 处二值化；
 *   2. 只剥最外两圈里几乎整列/整行都是墨的那种（表格线），不误伤数字的竖笔；
 *   3. 沿列投影切块，极窄的竖笔（宽高比 < 0.34）直接判「1」——「1」被拉成方形后跟模板差得远，按形状判更稳；
 *   4. 其余块按墨迹框双线性拉成 32x32，跟全部字模点积取最高分类。
 */
public class NumBook {

    public static final int TW = 32, TH = 32;
    private static final int COLS = 16;
    private static final int MINW = 2;
    private static final float NARROW = 0.34f;   // 宽高比小于这个 = 「1」
    private static final float TH_F = 0.55f;     // 二值化位置
    private static final float EDGE = 0.75f;     // 边缘整列/整行墨密度超过这个 = 表格线
    private static final float MIN_DOT = 0.72f; // 单字跟字模的相似度下限：低于这个宁可不认，也不硬猜

    private static float[][] vec;      // 每张字模一个单位向量
    private static int[] cls;          // 每张字模的类别下标
    private static char[] label;       // 类别字符表
    private static int per = 1;
    private static volatile boolean loading;

    public static boolean ready() { return vec != null && vec.length > 0; }

    public static synchronized void load(Context c) {
        if (ready() || loading) return;
        loading = true;
        try {
            String lab = "0123456789/";
            int count = 0;
            try (InputStream in = c.getAssets().open("swordbook/num_tpl.json");
                 BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                String s = sb.toString();
                int i = s.indexOf("\"labels\"");
                if (i > 0) {
                    int a = s.indexOf('"', s.indexOf(':', i) + 1);
                    int b = s.indexOf('"', a + 1);
                    if (a > 0 && b > a) lab = s.substring(a + 1, b);
                }
                int j = s.indexOf("\"count\"");
                if (j > 0) {
                    int k = s.indexOf(':', j);
                    int e = k;
                    while (e < s.length() && !Character.isDigit(s.charAt(e))) e++;
                    int t = e;
                    while (t < s.length() && Character.isDigit(s.charAt(t))) t++;
                    try { count = Integer.parseInt(s.substring(e, t)); } catch (Throwable ignored) {}
                }
            }
            label = lab.toCharArray();
            if (label.length == 0) return;
            Bitmap at;
            try (InputStream in = c.getAssets().open("swordbook/num_tpl.png")) {
                at = BitmapFactory.decodeStream(in);
            }
            if (at == null) return;
            List<float[]> out = new ArrayList<>();
            List<Integer> outCls = new ArrayList<>();
            int total = count > 0 ? count : (at.getWidth() / TW) * (at.getHeight() / TH);
            /* 图集里同一个字符是连着放的（每类 perT 张），所以第 i 张属于第 i/perT 类 */
            int perT = Math.max(1, total / label.length);
            for (int i = 0; i < total; i++) {
                int ox = (i % COLS) * TW, oy = (i / COLS) * TH;
                if (oy + TH > at.getHeight() || ox + TW > at.getWidth()) break;
                float[] v = unit(tile(at, ox, oy));
                if (v == null) continue;
                out.add(v);
                outCls.add(i / perT);
            }
            at.recycle();
            if (out.isEmpty()) return;
            vec = out.toArray(new float[0][]);
            cls = new int[outCls.size()];
            for (int i = 0; i < cls.length; i++) cls[i] = outCls.get(i);
            per = Math.max(1, cls.length / label.length);
        } catch (Throwable e) {
            vec = null;
        } finally {
            loading = false;
        }
    }

    /** 读一块矩形里的数字串；读不到返回 null（调用方据此判「未识别」） */
    public static String read(Bitmap f, int x0, int x1, int y0, int y1) {
        if (!ready() || f == null) return null;
        int W = f.getWidth(), H = f.getHeight();
        if (x0 < 0) x0 = 0;
        if (y0 < 0) y0 = 0;
        if (x1 > W) x1 = W;
        if (y1 > H) y1 = H;
        int w = x1 - x0, h = y1 - y0;
        if (w < 6 || h < 6) return null;

        float[] sub = new float[w * h];
        int[] px = new int[w];
        float mn = 999f, mx = -1f;
        for (int y = 0; y < h; y++) {
            f.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                float g = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff)
                        + 0.114f * (p & 0xff);
                float s = 255f - g;
                sub[y * w + x] = s;
                if (s < mn) mn = s;
                if (s > mx) mx = s;
            }
        }
        if (mx - mn < 30f) return null;

        boolean[] ink = new boolean[w * h];
        float th = mn + (mx - mn) * TH_F;
        for (int i = 0; i < ink.length; i++) ink[i] = sub[i] > th;

        /* 只在外两圈里剥表格线：整列/整行几乎都是墨才算 */
        for (int y = 0; y < h; y++) {
            if (y >= Math.max(3, (int) (h * 0.13f)) && y < h - Math.max(3, (int) (h * 0.13f))) continue;
            int cnt = 0;
            for (int x = 0; x < w; x++) if (ink[y * w + x]) cnt++;
            if (cnt > w * EDGE) for (int x = 0; x < w; x++) ink[y * w + x] = false;
        }
        for (int x = 0; x < w; x++) {
            if (x >= Math.max(3, (int) (w * 0.10f)) && x < w - Math.max(3, (int) (w * 0.10f))) continue;
            int cnt = 0;
            for (int y = 0; y < h; y++) if (ink[y * w + x]) cnt++;
            if (cnt > h * EDGE) for (int y = 0; y < h; y++) ink[y * w + x] = false;
        }

        /* 纵向按行投影切成若干「墨迹带」，只留穿过窗口中心的那一带：
           数字行上下各有空白，窗口开大一点也不会把上一行/下一行的半个字读进来。 */
        int iy0 = h, iy1 = -1;
        int mid0 = -1, mid1 = -1;
        int bandStart = -1, bandEnd = -1;
        int center = h / 2;
        for (int y = 0; y <= h; y++) {
            boolean has = false;
            if (y < h) {
                for (int x = 0; x < w; x++) {
                    if (ink[y * w + x]) { has = true; break; }
                }
            }
            if (has) {
                if (bandStart < 0) bandStart = y;
                bandEnd = y;
                if (bandStart <= center && y >= center && mid0 < 0) { mid0 = bandStart; mid1 = y; }
            } else if (bandStart >= 0) {
                if (bandStart <= center && bandEnd >= center) { mid0 = bandStart; mid1 = bandEnd; }
                bandStart = -1;
            }
        }
        if (mid0 >= 0) { iy0 = mid0; iy1 = mid1; }
        if (iy1 < 0) {
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    if (ink[y * w + x]) {
                        if (y < iy0) iy0 = y;
                        if (y > iy1) iy1 = y;
                        break;
                    }
                }
            }
        }
        if (iy1 < 0) return null;

        StringBuilder sb = new StringBuilder();
        int s = -1;
        for (int x = 0; x <= w; x++) {
            boolean on = false;
            if (x < w) {
                for (int y = 0; y < h && !on; y++) if (ink[y * w + x]) on = true;
            }
            if (on) {
                if (s < 0) s = x;
            } else if (s >= 0) {
                if (x - s >= MINW) {
                    char ch = oneChar(sub, ink, w, h, s, x - 1, iy0, iy1);
                    if (ch == 0) return null;
                    sb.append(ch);
                }
                s = -1;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 读一个字符块：块内墨迹框拉成 32x32 后跟全部字模比 */
    private static char oneChar(float[] sub, boolean[] ink, int w, int h, int bx0, int bx1,
                                int iy0, int iy1) {
        int cy0 = h, cy1 = -1;
        for (int y = iy0; y <= iy1; y++) {
            for (int x = bx0; x <= bx1; x++) {
                if (ink[y * w + x]) {
                    if (y < cy0) cy0 = y;
                    if (y > cy1) cy1 = y;
                    break;
                }
            }
        }
        if (cy1 < 0) return 0;
        int bw = bx1 - bx0 + 1, bh = cy1 - cy0 + 1;
        if (bw < 1 || bh < 1) return 0;
        /* 极窄竖笔 = 「1」 */
        if ((float) bw / (float) bh < NARROW) return '1';

        float[] q = new float[TW * TH];
        for (int gy = 0; gy < TH; gy++) {
            float sy = cy0 + (gy + 0.5f) * bh / TH - 0.5f;
            int ay = (int) Math.floor(sy);
            float dy = sy - ay;
            int ya = clamp(ay, 0, h - 1), yb = clamp(ay + 1, 0, h - 1);
            for (int gx = 0; gx < TW; gx++) {
                float sx = bx0 + (gx + 0.5f) * bw / TW - 0.5f;
                int ax = (int) Math.floor(sx);
                float dx = sx - ax;
                int xa = clamp(ax, 0, w - 1), xb = clamp(ax + 1, 0, w - 1);
                float v00 = sub[ya * w + xa], v10 = sub[ya * w + xb];
                float v01 = sub[yb * w + xa], v11 = sub[yb * w + xb];
                q[gy * TW + gx] = (v00 * (1 - dx) + v10 * dx) * (1 - dy)
                        + (v01 * (1 - dx) + v11 * dx) * dy;
            }
        }
        float[] qv = unit(q);
        if (qv == null) return 0;

        float best = -9f;
        int bi = -1;
        for (int i = 0; i < vec.length; i++) {
            float[] t = vec[i];
            float dot = 0;
            for (int k = 0; k < qv.length; k++) dot += t[k] * qv[k];
            if (dot > best) { best = dot; bi = i; }
        }
        if (bi < 0 || best < MIN_DOT) return 0;
        return label[cls[bi]];
    }

    private static float[] tile(Bitmap at, int ox, int oy) {
        float[] v = new float[TW * TH];
        int[] row = new int[TW];
        for (int y = 0; y < TH; y++) {
            at.getPixels(row, 0, TW, ox, oy + y, TW, 1);
            for (int x = 0; x < TW; x++) {
                int p = row[x];
                v[y * TW + x] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff)
                        + 0.114f * (p & 0xff);
            }
        }
        return v;
    }

    private static float[] unit(float[] v) {
        float m = 0;
        for (float z : v) m += z;
        m /= v.length;
        float nrm = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] -= m;
            nrm += v[i] * v[i];
        }
        nrm = (float) Math.sqrt(nrm);
        if (nrm < 1e-3f) return null;
        for (int i = 0; i < v.length; i++) v[i] /= nrm;
        return v;
    }

    private static int clamp(int v, int a, int b) { return v < a ? a : (v > b ? b : v); }
}
