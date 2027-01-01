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
 * 刀名整串识别：把「刀劍男士一覽」行内那一串刀名，直接跟随版本下发的整套刀名模板比。
 *
 * 不走逐字 OCR —— 逐字在「藤四郎」系那批形近刀名（博多 / 骨喰 / 秋田 / 後藤 …）上会错字，
 * 而且刀名用字本来就只有两百多个、候选名只有一百多个，整串一次比对就是在这批候选里挑最像的，
 * 比逐字更稳、也省掉了切字那一步的不确定性。
 *
 * 模板 = 每个基础名按 3 种字号（26/30/34px）用 IPA 明朝体渲成 160x32 的归一化位图，
 * 打包在 assets/swordbook/name_tpl.png（开发者随版本下发，App 端只读不生成）。
 *
 * 判定：最高分要 ≥ MIN，且领先第二名 ≥ MARGIN，否则这一行算「未识别」，不猜。
 */
public class SwordBook {

    public static final int TW = 160, TH = 32;
    private static final int COLS = 16;
    private static final float MIN = 0.26f, MARGIN = 0.010f;

    /** 名字列在整屏里的横向占比（2772x1280 基准下 x 548..860） */
    private static final float X0 = 548f / 2772f, X1 = 860f / 2772f;
    /** 行高范围、以及顶部筛选行以下才算（2772x1280 基准下 25..42 高、y>250） */
    private static final float HR0 = 25f / 1280f, HR1 = 42f / 1280f, YMIN = 250f / 1280f;

    /** 上一次扫描的诊断：检测到几段、每行的判定细节（日志用） */
    public static int lastSegs = 0;
    public static String lastDetail = "";

    private static String[] names;      // 基础刀名（模板按这个顺序渲，每名 per 张）
    private static String[] tplName;    // 每张模板各自对应的刀名（长度 = 模板数）
    private static float[][] vec;
    private static volatile boolean loading;

    public static class Row {
        public int y0, y1;          // 这一行刀名文字在整屏里的上下边
        public String name;         // 读到的刀名；未识别为 null
        public float score, second; // 最高分与次高分（日志用）
        public int chars;           // 这一行墨迹估出来的字数
    }

    public static boolean ready() { return vec != null && vec.length > 0; }

    /** 载入模板（第一次调用时读 assets，之后常驻内存） */
    public static synchronized void load(Context c) {
        if (ready() || loading) return;
        loading = true;
        try {
            names = readNames(c);
            int[] meta = readMeta(c);
            if (names == null || names.length == 0) return;
            Bitmap at;
            try (InputStream in = c.getAssets().open("swordbook/name_tpl.png")) {
                at = BitmapFactory.decodeStream(in);
            }
            if (at == null) return;

            List<float[]> out = new ArrayList<>();
            List<String> outName = new ArrayList<>();
            int per = Math.max(1, meta[2] > 0 ? meta[2] : 3);   // 每个名字几张
            int i = 0;
            for (int n = 0; n < names.length; n++) {
                for (int k = 0; k < per; k++, i++) {
                    int ox = (i % COLS) * TW, oy = (i / COLS) * TH;
                    if (oy + TH > at.getHeight() || ox + TW > at.getWidth()) break;
                    float[] v = unit(tile(at, ox, oy));
                    if (v == null) continue;
                    out.add(v);
                    outName.add(names[n]);
                }
            }
            at.recycle();
            vec = out.toArray(new float[0][]);
            tplName = outName.toArray(new String[0]);
        } catch (Throwable e) {
            vec = null;
        } finally {
            loading = false;
        }
    }

    /** 识别整屏，按自上而下顺序返回每一行；画面不像一览（读不到行）就返回空表 */
    public static List<Row> scan(Bitmap f) {
        List<Row> res = new ArrayList<>();
        if (!ready() || f == null) return res;
        int W = f.getWidth(), H = f.getHeight();
        if (W < 200 || H < 100) return res;

        int x0 = (int) (W * X0), x1 = (int) (W * X1);
        if (x1 <= x0) return res;
        int w = x1 - x0;

        /* 一次性把名字列那块转成灰度，后面按行裁 */
        float[] gray = new float[w * H];
        int[] px = new int[w];
        for (int y = 0; y < H; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                gray[y * w + x] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff)
                        + 0.114f * (p & 0xff);
            }
        }

        /* 行检测：名字列上「有墨」的行连成段，段高落在 25..42px（按屏高折算）里才算一行 */
        int hMin = Math.max(6, (int) (H * HR0)), hMax = (int) (H * HR1);
        int yMin = (int) (H * YMIN);
        int need = Math.max(4, w / 40);
        List<int[]> segs = new ArrayList<>();
        int s = -1, last = -1;
        for (int y = 0; y < H; y++) {
            int dark = 0;
            for (int x = 0; x < w; x++) if (gray[y * w + x] < 110f) dark++;
            boolean has = dark > need;
            if (has) {
                if (s < 0) s = y;
                last = y;
            } else if (s >= 0) {
                int len = last - s + 1;
                if (len >= hMin && len <= hMax && s > yMin) segs.add(new int[]{s, last});
                s = -1;
            }
        }
        if (s >= 0 && last - s + 1 >= hMin && last - s + 1 <= hMax && s > yMin) segs.add(new int[]{s, last});

        lastSegs = segs.size();
        StringBuilder det = new StringBuilder();
        for (int[] sg : segs) {
            Row r = oneRow(gray, w, H, x0, sg[0] - 6, sg[1] + 8);
            if (r != null) {
                res.add(r);
                det.append(" | y").append(sg[0]).append("-").append(sg[1])
                        .append(" 字").append(r.chars)
                        .append(" 分").append(fmt(r.score)).append("/").append(fmt(r.second))
                        .append(" → ").append(r.name == null ? "未识别" : r.name);
            } else {
                det.append(" | y").append(sg[0]).append("-").append(sg[1]).append(" 太窄/无墨，跳过");
            }
        }
        lastDetail = "屏 " + W + "x" + H + "  名字列 x" + x0 + "~" + x1
                + "  段数 " + segs.size() + det;
        return res;
    }

    /** 读一行：裁名字带 → 墨迹框 → 缩成 160x32 → 跟全部模板比 */
    private static Row oneRow(float[] gray, int w, int H, int xOff, int y0, int y1) {
        if (y0 < 0) y0 = 0;
        if (y1 >= H) y1 = H - 1;
        int h = y1 - y0 + 1;
        if (h < 8 || w < 20) return null;

        float min = 255f, max = 0f;
        for (int y = y0; y <= y1; y++) {
            for (int x = 0; x < w; x++) {
                float g = gray[y * w + x];
                if (g < min) min = g;
                if (g > max) max = g;
            }
        }
        if (max - min < 25f) return null;
        float th = min + (max - min) * 0.45f;

        int ix0 = w, ix1 = -1, iy0 = h, iy1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (gray[(y0 + y) * w + x] < th) {
                    if (x < ix0) ix0 = x;
                    if (x > ix1) ix1 = x;
                    if (y < iy0) iy0 = y;
                    if (y > iy1) iy1 = y;
                }
            }
        }
        if (ix1 <= ix0 || iy1 <= iy0) return null;
        int bw = ix1 - ix0 + 1, bh = iy1 - iy0 + 1;
        /* 底部被屏边切一半的那一行不读（字只有上半截，读出来必错），留到下一屏 */
        if (bh < H * 0.018f) return null;

        /* 双线性把墨迹框拉成 TW×TH，笔画取亮（跟模板同向） */
        float[] q = new float[TW * TH];
        for (int gy = 0; gy < TH; gy++) {
            float sy = iy0 + (gy + 0.5f) * bh / TH - 0.5f;
            int ay = (int) Math.floor(sy);
            float dy = sy - ay;
            int y_a = clamp(ay, 0, h - 1), y_b = clamp(ay + 1, 0, h - 1);
            for (int gx = 0; gx < TW; gx++) {
                float sx = ix0 + (gx + 0.5f) * bw / TW - 0.5f;
                int axx = (int) Math.floor(sx);
                float dx = sx - axx;
                int x_a = clamp(axx, 0, w - 1), x_b = clamp(axx + 1, 0, w - 1);
                float g00 = gray[(y0 + y_a) * w + x_a], g10 = gray[(y0 + y_a) * w + x_b];
                float g01 = gray[(y0 + y_b) * w + x_a], g11 = gray[(y0 + y_b) * w + x_b];
                float g = (g00 * (1 - dx) + g10 * dx) * (1 - dy) + (g01 * (1 - dx) + g11 * dx) * dy;
                q[gy * TW + gx] = 255f - g;
            }
        }
        float[] qv = unit(q);
        if (qv == null) return null;

        Row r = new Row();
        r.y0 = y0; r.y1 = y1;
        r.chars = Math.max(1, Math.min(9, Math.round(bw / (float) bh)));

        /* 按「名字」归并打分：同一个刀名的几种字号只算一个候选，避免自己压自己 */
        float[] top = new float[2];
        int bi = match(qv, top);
        r.score = top[0];
        r.second = top[1];
        r.name = (bi >= 0 && top[0] >= MIN && top[0] - top[1] >= MARGIN) ? names[bi] : null;
        return r;
    }

    /** 跟全部模板比一遍，按名字归并后返回最高分的名字下标，out[0]=最高分 out[1]=次高（不同名字） */
    private static int match(float[] qv, float[] out) {
        int m = names.length;
        float[] bestPer = new float[m];
        java.util.Arrays.fill(bestPer, -9f);
        for (int i = 0; i < vec.length; i++) {
            float[] t = vec[i];
            float dot = 0;
            for (int k = 0; k < qv.length; k++) dot += t[k] * qv[k];
            int ni = nameIndex(i);
            if (dot > bestPer[ni]) bestPer[ni] = dot;
        }
        int bi = 0;
        float b1 = -9f, b2 = -9f;
        for (int i = 0; i < m; i++) {
            float v = bestPer[i];
            if (v > b1) {
                b2 = b1; b1 = v; bi = i;
            } else if (v > b2) {
                b2 = v;
            }
        }
        out[0] = b1;
        out[1] = b2;
        return b1 > -8f ? bi : -1;
    }

    /** 模板下标 → 刀名下标的对应关系（每个名字连着 per 张模板） */
    private static int per = 3;
    private static int nameIndex(int tplIndex) { return tplIndex / per; }

    private static String fmt(float v) { return String.format(java.util.Locale.US, "%.3f", v); }

    private static int clamp(int v, int a, int b) { return v < a ? a : (v > b ? b : v); }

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

    /** 刀帳一覽里的基础刀名（去掉「・極」并去重），模板就是按这个顺序渲的 */
    private static String[] readNames(Context c) {
        List<String> out = new ArrayList<>();
        try (InputStream in = c.getAssets().open("swordbook/list.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] p = line.split("\t");
                String nm = (p.length > 1 ? p[1] : p[0]).replace("・極", "").replace(" ", "");
                if (!nm.isEmpty() && !out.contains(nm)) out.add(nm);
            }
        } catch (Throwable e) {
            return null;
        }
        return out.toArray(new String[0]);
    }

    /** 读模板元信息：0=宽 1=高 2=每个名字几张 3=总数 */
    private static int[] readMeta(Context c) {
        int[] meta = new int[]{TW, TH, 3, 0};
        try (InputStream in = c.getAssets().open("swordbook/name_tpl.json");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            String s = sb.toString();
            meta[2] = num(s, "\"sizes\"", 3, true);
            meta[3] = num(s, "\"count\"", 0, false);
        } catch (Throwable ignored) {
        }
        per = Math.max(1, meta[2]);
        return meta;
    }

    /** 从 json 文本里抓个数字：isArray=true 抓数组长度 */
    private static int num(String s, String key, int def, boolean isArray) {
        int i = s.indexOf(key);
        if (i < 0) return def;
        int a = s.indexOf(isArray ? '[' : ':', i);
        if (a < 0) return def;
        if (isArray) {
            int b = s.indexOf(']', a);
            if (b < 0) return def;
            int commas = 0;
            for (int k = a; k < b; k++) if (s.charAt(k) == ',') commas++;
            return commas + 1;
        }
        int b = a;
        while (b < s.length() && !Character.isDigit(s.charAt(b))) b++;
        int e = b;
        while (e < s.length() && Character.isDigit(s.charAt(e))) e++;
        try {
            return Integer.parseInt(s.substring(b, e));
        } catch (Throwable t) {
            return def;
        }
    }
}
