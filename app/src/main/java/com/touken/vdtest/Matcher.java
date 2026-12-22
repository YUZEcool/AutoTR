package com.touken.vdtest;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 纯 Java 的模板匹配（零均值归一化互相关，和 OpenCV 的 TM_CCOEFF_NORMED 同一套数学）。
 * 不引 native 库：不占包体、不会因 .so 加载失败崩。
 * 模板来源：APK 内置 assets/tpl/*.png（开箱可用）+ 外置目录（可热更新覆盖）。
 */
public class Matcher {

    /** 外置模板目录：丢 png 进去即可覆盖/新增，改文件名就是页面名 */
    public static final String TPL_DIR = "/storage/emulated/0/刀剑新版脚本/模板";
    /** 底图目录：抓下来的整帧，用来裁模板 */
    public static final String BASE_DIR = "/storage/emulated/0/刀剑新版脚本/模板底图";

    public static class Hit {
        public String name;
        public double score;
        public int x, y, tw, th;
        public long ms;

        public int cx() { return x < 0 ? -1 : x + tw / 2; }

        public int cy() { return y < 0 ? -1 : y + th / 2; }

        @Override
        public String toString() {
            return String.format(Locale.US, "%s｜分数 %.3f｜位置 (%d,%d)｜模板 %dx%d｜%dms",
                    name, score, x, y, tw, th, ms);
        }
    }

    /** 一份模板：原图分辨率灰度 + 尺寸 */
    public static class Tpl {
        public String name;
        public int[] g;
        public int w, h;
    }

    /** ARGB 像素数组 → 灰度（0~255） */
    public static int[] gray(int[] argb, int w, int h) {
        int[] g = new int[w * h];
        for (int i = 0, n = w * h; i < n; i++) {
            int c = argb[i];
            g[i] = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
        }
        return g;
    }

    public static int[] gray(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] p = new int[w * h];
        b.getPixels(p, 0, w, 0, 0, w, h);
        return gray(p, w, h);
    }

    /** 按整数倍降采样（块平均），保证整数倍缩放无插值误差 */
    static int[] shrink(int[] g, int w, int h, int s) {
        if (s <= 1) return g;
        int nw = w / s, nh = h / s;
        int[] o = new int[Math.max(1, nw * nh)];
        int area = s * s;
        for (int y = 0; y < nh; y++) {
            for (int x = 0; x < nw; x++) {
                int sum = 0;
                int base = y * s * w + x * s;
                for (int j = 0; j < s; j++) {
                    int row = base + j * w;
                    for (int i = 0; i < s; i++) sum += g[row + i];
                }
                o[y * nw + x] = sum / area;
            }
        }
        return o;
    }

    /** 在一块灰度图里找模板；step>1 时先粗搜、再在最佳点周围 ±step 细搜 */
    public static Hit match(int[] F, int fw, int fh, int[] T, int tw, int th,
                            String name, int step) {
        long t0 = System.currentTimeMillis();
        Hit hit = new Hit();
        hit.name = name;
        hit.tw = tw;
        hit.th = th;
        hit.score = 0;
        hit.x = -1;
        hit.y = -1;

        if (fw < tw || fh < th || tw < 8 || th < 6) {
            hit.ms = 0;
            return hit;
        }

        double mt = 0;
        for (int v : T) mt += v;
        mt /= T.length;
        double[] tz = new double[T.length];
        double tn = 0;
        for (int i = 0; i < T.length; i++) {
            tz[i] = T[i] - mt;
            tn += tz[i] * tz[i];
        }
        tn = Math.sqrt(tn);
        if (tn < 1e-6) { hit.ms = 0; return hit; }

        /* 积分图：把窗口方差算成 O(1)，剩下只有模板点乘 */
        int sw = fw + 1;
        double[] sat = new double[sw * (fh + 1)];
        double[] sat2 = new double[sw * (fh + 1)];
        for (int y = 0; y < fh; y++) {
            double rs = 0, rs2 = 0;
            for (int x = 0; x < fw; x++) {
                int v = F[y * fw + x];
                rs += v;
                rs2 += (double) v * v;
                sat[(y + 1) * sw + (x + 1)] = sat[y * sw + (x + 1)] + rs;
                sat2[(y + 1) * sw + (x + 1)] = sat2[y * sw + (x + 1)] + rs2;
            }
        }

        int cw = fw - tw, ch = fh - th;
        int bestX = -1, bestY = -1;
        double best = -2;

        for (int y = 0; y <= ch; y += step) {
            for (int x = 0; x <= cw; x += step) {
                double s = ncc(F, fw, T, tz, tn, x, y, tw, th, sat, sat2, sw);
                if (s > best) { best = s; bestX = x; bestY = y; }
            }
        }
        if (bestX >= 0) {
            int x0 = Math.max(0, bestX - step), x1 = Math.min(cw, bestX + step);
            int y0 = Math.max(0, bestY - step), y1 = Math.min(ch, bestY + step);
            for (int y = y0; y <= y1; y++) {
                for (int x = x0; x <= x1; x++) {
                    double s = ncc(F, fw, T, tz, tn, x, y, tw, th, sat, sat2, sw);
                    if (s > best) { best = s; bestX = x; bestY = y; }
                }
            }
        }
        hit.score = best;
        hit.x = bestX;
        hit.y = bestY;
        hit.ms = System.currentTimeMillis() - t0;
        return hit;
    }

    private static double ncc(int[] F, int fw, int[] T, double[] tz, double tn,
                              int ox, int oy, int tw, int th,
                              double[] sat, double[] sat2, int sw) {
        double dot = 0;
        for (int j = 0; j < th; j++) {
            int frow = (oy + j) * fw + ox;
            int trow = j * tw;
            for (int i = 0; i < tw; i++) dot += F[frow + i] * tz[trow + i];
        }
        int x1 = ox, y1 = oy, x2 = ox + tw, y2 = oy + th;
        double s = sat[y2 * sw + x2] - sat[y1 * sw + x2] - sat[y2 * sw + x1] + sat[y1 * sw + x1];
        double s2 = sat2[y2 * sw + x2] - sat2[y1 * sw + x2] - sat2[y2 * sw + x1] + sat2[y1 * sw + x1];
        int n = tw * th;
        double var = s2 - s * s / n;
        if (var <= 1e-6) return -1;
        return dot / (tn * Math.sqrt(var));
    }

    /** 读外置模板目录里所有图片 */
    public static List<File> listTemplates(File d) {
        List<File> r = new ArrayList<>();
        if (d == null) return r;
        if (!d.isDirectory()) { d.mkdirs(); return r; }
        File[] fs = d.listFiles();
        if (fs == null) return r;
        Arrays.sort(fs);
        for (File f : fs) {
            String n = f.getName().toLowerCase(Locale.US);
            if (f.isFile() && (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".webp"))) r.add(f);
        }
        return r;
    }

    private static Tpl fromBitmap(String name, Bitmap tb) {
        if (tb == null) return null;
        Tpl t = new Tpl();
        int dot = name.lastIndexOf('.');
        t.name = dot > 0 ? name.substring(0, dot) : name;
        t.w = tb.getWidth();
        t.h = tb.getHeight();
        t.g = gray(tb);
        tb.recycle();
        return t;
    }

    /** 载入模板：先 assets/tpl（内置），再外置目录（同名覆盖） */
    public static List<Tpl> loadAll(Context ctx, File extDir, LogSink log) {
        List<Tpl> out = new ArrayList<>();
        try {
            AssetManager am = ctx.getAssets();
            String[] names = am.list("tpl");
            if (names != null) {
                Arrays.sort(names);
                for (String n : names) {
                    String low = n.toLowerCase(Locale.US);
                    if (!(low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".webp"))) continue;
                    try (InputStream in = am.open("tpl/" + n)) {
                        Tpl t = fromBitmap(n, BitmapFactory.decodeStream(in));
                        if (t != null) out.add(t);
                    }
                }
            }
        } catch (Throwable e) {
            if (log != null) log.log("内置模板读取失败：" + e);
        }
        for (File f : listTemplates(extDir)) {
            try {
                Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath());
                Tpl t = fromBitmap(f.getName(), b);
                if (t == null) continue;
                out.removeIf(o -> o.name.equals(t.name));
                out.add(t);
                if (log != null) log.log("外置模板生效：" + t.name + "（" + t.w + "x" + t.h + "）");
            } catch (Throwable e) {
                if (log != null) log.log("外置模板读不出：" + f.getName() + " " + e);
            }
        }
        return out;
    }

    /** 一帧跟所有模板比，返回每一项的命中（原图坐标） */
    public static List<Hit> checkAll(Bitmap frame, List<Tpl> tpls, int S, LogSink log) {
        List<Hit> hits = new ArrayList<>();
        if (frame == null) return hits;
        int w = frame.getWidth(), h = frame.getHeight();
        int[] F = shrink(gray(frame), w, h, S);
        int fw = w / S, fh = h / S;
        for (Tpl t : tpls) {
            int tw = t.w / S, th = t.h / S;
            Hit hit = match(F, fw, fh, shrink(t.g, t.w, t.h, S), tw, th, t.name, 3);
            hit.x = hit.x < 0 ? -1 : hit.x * S;
            hit.y = hit.y < 0 ? -1 : hit.y * S;
            hit.tw = t.w;
            hit.th = t.h;
            hits.add(hit);
            if (log != null) log.log("  " + hit);
        }
        return hits;
    }

    /** 一帧跟所有模板比一遍，返回每个模板的命中（按传入顺序，面板/子菜单这种多命中场景要用） */
    public static List<Hit> all(Bitmap frame, List<Tpl> tpls, int S) {
        List<Hit> hits = new ArrayList<>();
        if (frame == null) return hits;
        int w = frame.getWidth(), h = frame.getHeight();
        int[] F = shrink(gray(frame), w, h, S);
        int fw = w / S, fh = h / S;
        for (Tpl t : tpls) {
            Hit hit = match(F, fw, fh, shrink(t.g, t.w, t.h, S), t.w / S, t.h / S, t.name, 3);
            hit.x = hit.x < 0 ? -1 : hit.x * S;
            hit.y = hit.y < 0 ? -1 : hit.y * S;
            hit.tw = t.w;
            hit.th = t.h;
            hits.add(hit);
        }
        return hits;
    }

    /** 只要最高分那一个 */
    public static Hit best(Bitmap frame, List<Tpl> tpls, int S) {
        Hit best = null;
        int w = frame.getWidth(), h = frame.getHeight();
        int[] F = shrink(gray(frame), w, h, S);
        int fw = w / S, fh = h / S;
        for (Tpl t : tpls) {
            Hit hit = match(F, fw, fh, shrink(t.g, t.w, t.h, S), t.w / S, t.h / S, t.name, 3);
            hit.x = hit.x < 0 ? -1 : hit.x * S;
            hit.y = hit.y < 0 ? -1 : hit.y * S;
            hit.tw = t.w;
            hit.th = t.h;
            if (best == null || hit.score > best.score) best = hit;
        }
        return best;
    }

    public interface LogSink {
        void log(String s);
    }
}