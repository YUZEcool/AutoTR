package com.touken.vdtest;

import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 实时状态（第 6 页任务模块）：本丸左下角「状況」面板里那些倒计时。
 *
 * 执行：轮到本项时 —— 在本丸主页就直接点「状況」；在本丸其他界面就点「目録」回本丸再点。
 *       读完点画面中间收起面板，并且要再抓一帧确认面板真的关掉了（红牌全消失），
 *       关不掉就只记警告、绝不盲点面板里的坐标。读完按本地时钟排闹钟，到点提醒。
 * 读数：只认字形。字库 = assets/rt/d 下 0-9 十张 32x32（开发者随版本下发），
 *       读不出就显示 —:—:—，不猜。
 */
public class Realtime {

    /* ---- 基准坐标：2772×1280 真机截图实测 ---- */
    static final int BW = 2772, BH = 1280;

    static final int TAB_X = 59, TAB_Y = 743;        /* 左下角「状況」页签中心 */
    static final int MENU_X = 2680, MENU_Y = 65;      /* 右上角「目録」 */
    static final int CLOSE_X = 1386, CLOSE_Y = 640;   /* 画面中间（收面板） */

    static final int[] TEAM_Y = {64, 274, 484, 694, 904};      /* 五支部隊行中心 */
    static final int[] TEAM_BX = {330, 750};                   /* 整行带（右侧 + 号、冒号都在里面） */
    static final int TEAM_DY = 40;                             /* 行高 ±40 */

    static final int[] HEAL_Y = {65, 175, 285, 395};           /* 手入部屋一~四：标签行 y（间距 110） */
    static final int[] HEAL_BX = {2100, 2545};
    static final int[] HEAL_BY = {25, 82};                     /* 倒计时在标签下面那一行 */

    static final int[] NAIBAN_BX = {2020, 2545};               /* 内番中(hh:mm:ss) 那一行的带 */
    static final int[] NAIBAN_BY = {545, 605};

    static final int[] FORGE_Y = {1047, 1107, 1167, 1227};     /* 鍛錬所一~四：标签行 y（间距 60） */
    static final int[] FORGE_BX = {2140, 2545};                /* 倒计时跟标签同一行，在名字右边 */
    static final int[] FORGE_BY = {-37, 21};

    /* 没倒计时时状态词出现的左上角（实测：部隊 294,46 / 手入 2247,46 / 鍛錬 2197,1027） */
    static final int TEAM_WX = 294, TEAM_WDY = -18;
    static final int HEAL_WX = 2247, HEAL_WDY = -17;
    static final int FORGE_WX = 2197, FORGE_WDY = -20;

    static final int RED_PLATE_X = 150;
    static final int[] SAMPLE_Y = TEAM_Y;

    /* ---- 参数键 ---- */
    static final String K_TS = "rt.ts";
    /* 每行倒计时的目标时刻（对表后存下；0 = 没有，退回「基准+面板数字」） */
    static final String[] K_Z = {"rt.z0", "rt.z1", "rt.z2", "rt.z3", "rt.z4", "rt.z5", "rt.z6",
            "rt.z7", "rt.z8", "rt.z9", "rt.z10", "rt.z11", "rt.z12", "rt.z13"};
    static final String[] K_TEAM = {"rt.v.a1", "rt.v.a2", "rt.v.a3", "rt.v.a4", "rt.v.a5"};
    static final String[] K_HEAL = {"rt.v.h1", "rt.v.h2", "rt.v.h3", "rt.v.h4"};
    static final String K_NAIBAN = "rt.v.nb";
    static final String[] K_FORGE = {"rt.v.t1", "rt.v.t2", "rt.v.t3", "rt.v.t4"};

    public static final String K_REM_ON = "rt.rem.master";
    public static final String K_REM_TEAM = "rt.rem.b";
    public static final String K_REM_HEAL = "rt.rem.h";
    public static final String K_REM_FORGE = "rt.rem.f";
    public static final String K_REM_NAIBAN = "rt.rem.n";
    /** 任务完成提醒：跑图任务自己跑完时弹一条，跟上面「状况到点提醒」那套互不牵连 */
    public static final String K_REM_TASK = "rt.rem.task";

    static final String CHANNEL = "rt_remind";

    /* ======================= 字形 ======================= */

    static final class Glyph {
        static double[][] unit;
        static char[] cls;

        static void load(Context c) {
            if (unit != null) return;
            char[] order = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9'};
            List<double[]> out = new ArrayList<>();
            for (char ch : order) {
                try (InputStream in = c.getAssets().open("rt/d/" + ch + ".png")) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    int w = b.getWidth(), h = b.getHeight();
                    int[] p = new int[w * h];
                    b.getPixels(p, 0, w, 0, 0, w, h);
                    int[] g = Matcher.gray(p, w, h);
                    b.recycle();
                    double[] v = vector(g, w, h);
                    if (v != null) out.add(v);
                } catch (Throwable ignored) {
                }
            }
            unit = out.toArray(new double[0][]);
            cls = order;
        }

        /** 灰度图按比例归一到高 32，右侧补零成 32×32，再取零均值单位向量。必须块平均采样 */
        static double[] vector(int[] g, int w, int h) {
            double mn = 255, mx = 0;
            for (int i = 0; i < w * h; i++) {
                if (g[i] < mn) mn = g[i];
                if (g[i] > mx) mx = g[i];
            }
            double[] c = new double[1024];
            double nw = 32.0 / h;
            double tw = w * nw;
            if (tw > 32) tw = 32;
            for (int y = 0; y < 32; y++) {
                int sy0 = (int) (y / nw), sy1 = (int) ((y + 1) / nw);
                if (sy1 <= sy0) sy1 = sy0 + 1;
                if (sy1 > h) sy1 = h;
                if (sy0 >= h) sy0 = h - 1;
                for (int x = 0; x < 32; x++) {
                    if (x >= tw) continue;
                    int sx0 = (int) (x / nw), sx1 = (int) ((x + 1) / nw);
                    if (sx1 <= sx0) sx1 = sx0 + 1;
                    if (sx1 > w) sx1 = w;
                    if (sx0 >= w) sx0 = w - 1;
                    double s = 0;
                    int n = 0;
                    for (int yy = sy0; yy < sy1; yy++) {
                        for (int xx = sx0; xx < sx1; xx++) {
                            s += g[yy * w + xx];
                            n++;
                        }
                    }
                    c[y * 32 + x] = n == 0 ? 0 : (s / n - mn) / (mx - mn + 1e-6);
                }
            }
            return normalize(c);
        }

        static double[] normalize(double[] c) {
            double mean = 0;
            for (double v : c) mean += v;
            mean /= c.length;
            double sum = 0;
            for (int i = 0; i < c.length; i++) {
                c[i] -= mean;
                sum += c[i] * c[i];
            }
            double n = Math.sqrt(sum);
            if (n < 1e-6) return null;
            for (int i = 0; i < c.length; i++) c[i] /= n;
            return c;
        }

        /**
         * 单个数字：在切出来的那一格左右上下各滑 1 像素，取最高分的那一次再判。
         * 切列靠"有墨迹的列"，边界常差一两像素，不滑的话 8 会被判成 3、整串就被拒了。
         */
        static char matchShift(int[] g, int bw, int bh, Seg sg, double[] out) {
            char bestCh = '?';
            double best = -2, second = -2;
            if (unit == null || unit.length == 0) return '?';
            for (int dx0 = -1; dx0 <= 1; dx0++)
                for (int dx1 = -1; dx1 <= 1; dx1++)
                    for (int dy = -1; dy <= 1; dy++) {
                        int x0 = sg.x0 + dx0, x1 = sg.x1 + dx1, y0 = sg.y0 + dy, y1 = sg.y1 + dy;
                        if (x0 < 0 || x1 >= bw || x1 - x0 < 4 || y0 < 0 || y1 >= bh || y1 - y0 < 8) continue;
                        int w = x1 - x0, h = y1 - y0;
                        int[] one = new int[w * h];
                        for (int y = 0; y < h; y++)
                            for (int x = 0; x < w; x++)
                                one[y * w + x] = g[(y0 + y) * bw + (x0 + x)];
                        double[] v = vector(one, w, h);
                        if (v == null) continue;
                        double bs = -2, sd = -2;
                        int bi = -1;
                        for (int k = 0; k < unit.length; k++) {
                            double sc = 0;
                            double[] t = unit[k];
                            for (int q = 0; q < 1024; q++) sc += t[q] * v[q];
                            if (sc > bs) { sd = bs; bs = sc; bi = k; }
                            else if (sc > sd) sd = sc;
                        }
                        if (bi < 0) continue;
                        if (bs > best) { best = bs; second = sd; bestCh = cls[bi]; }
                    }
            out[0] = best; out[1] = second;
            if (bestCh == '?' || best < 0.60 || best - second < 0.10) return '?';
            return bestCh;
        }

        /** 返回识别到的字；同时把 best / second 通过数组回传，用来判 margin */
        static char match(double[] v, double[] out) {
            out[0] = -2; out[1] = -2;
            if (v == null || unit == null || unit.length == 0) return '?';
            double best = -2, second = -2;
            int bi = -1;
            for (int i = 0; i < unit.length; i++) {
                double s = 0;
                double[] t = unit[i];
                for (int k = 0; k < 1024; k++) s += t[k] * v[k];
                if (s > best) { second = best; best = s; bi = i; }
                else if (s > second) second = s;
            }
            out[0] = best; out[1] = second;
            if (bi < 0 || best < 0.60 || best - second < 0.10) return '?';
            return cls[bi];
        }
    }

    /* ======================= 读一个倒计时串 ======================= */

    static final class Seg {
        int x0, x1, y0, y1;
        Seg(int a, int b, int c, int d) { x0 = a; x1 = b; y0 = c; y1 = d; }
        int w() { return x1 - x0; }
        int h() { return y1 - y0; }
    }

    /** 从一段带里切列块；贴边的块视为被截断，直接丢掉 */
    static List<Seg> segs(int[] g, int bw, int bh, int thr) {
        List<Seg> out = new ArrayList<>();
        int[] cols = new int[bw];
        for (int x = 0; x < bw; x++) {
            int c = 0;
            for (int y = 0; y < bh; y++) if (g[y * bw + x] > thr) c++;
            cols[x] = c;
        }
        int run = -1;
        for (int x = 0; x <= bw; x++) {
            boolean ink = x < bw && cols[x] > 0;
            if (ink && run < 0) run = x;
            if (!ink && run >= 0) {
                int x0 = run, x1 = x;
                int y0 = -1, y1 = -1;
                for (int y = 0; y < bh; y++) {
                    boolean any = false;
                    for (int xx = x0; xx < x1; xx++) if (g[y * bw + xx] > thr) { any = true; break; }
                    if (any) { if (y0 < 0) y0 = y; y1 = y + 1; }
                }
                run = -1;
                if (y0 < 0) continue;
                if (y0 <= 0 || y1 >= bh) continue;   /* 贴上下边 = 这一段被裁了，不认 */
                out.add(new Seg(x0, x1, y0, y1));
            }
        }
        return out;
    }

    /**
     * 带里读一个 (hh:mm:ss)：从右往左，最右必然是「)」，再按 d d : d d : d d 取六枚数字。
     * 任何一位认不出、或数字只读到一半，直接返回 null（显示 —:—:—），绝不猜。
     */
    static String readCountdown(int[] g, int bw, int bh, double s) {
        double sc = s <= 0 ? 1 : s;
        for (int thr : new int[]{200, 210, 190}) {
            List<Seg> sg = segs(g, bw, bh, thr);
            if (sg.size() < 9) continue;
            List<Seg> rev = new ArrayList<>();
            for (int i = sg.size() - 1; i >= 0 && rev.size() < 9; i--) rev.add(sg.get(i));
            boolean ok = true;
            for (int i = 0; i < 9; i++) {
                Seg seg = rev.get(i);
                if (i == 0) {
                    if (!(seg.w() <= 18 * sc && seg.h() >= 26 * sc)) ok = false;
                } else if (i == 3 || i == 6) {
                    if (!(seg.w() <= 12 * sc && seg.h() <= 24 * sc)) ok = false;
                } else {
                    if (!(seg.h() >= 26 * sc && seg.w() >= 5 * sc)) ok = false;
                }
                if (!ok) break;
            }
            if (!ok) continue;
            Seg[] d = {rev.get(8), rev.get(7), rev.get(5), rev.get(4), rev.get(2), rev.get(1)};
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) {
                double[] scores = new double[2];
                char ch = Glyph.matchShift(g, bw, bh, d[i], scores);
                if (ch == '?') { sb.setLength(0); break; }
                sb.append(ch);
                if (i == 1 || i == 3) sb.append(':');
            }
            if (sb.length() == 8) return sb.toString();
        }
        return null;
    }

    static Bitmap GS;
    static int[] GC;
    static int GW, GH;

    /** 同一帧只转一次灰度，14 行共用 */
    static int[] gray(Bitmap f) {
        if (GC != null && GS == f) return GC;
        int w = f.getWidth(), h = f.getHeight();
        int[] p = new int[w * h];
        f.getPixels(p, 0, w, 0, 0, w, h);
        GC = Matcher.gray(p, w, h);
        GW = w;
        GH = h;
        GS = f;
        return GC;
    }

    /** 从整帧里按基准坐标切一段带读一个倒计时 */
    static String readAt(Bitmap f, int bx0, int bx1, int by0, int by1) {
        if (f == null) return null;
        double fx = f.getWidth() / (double) BW, fy = f.getHeight() / (double) BH;
        int x0 = (int) Math.round(bx0 * fx), x1 = (int) Math.round(bx1 * fx);
        int y0 = (int) Math.round(by0 * fy), y1 = (int) Math.round(by1 * fy);
        x0 = Math.max(0, Math.min(f.getWidth() - 2, x0));
        x1 = Math.max(x0 + 2, Math.min(f.getWidth(), x1));
        y0 = Math.max(0, Math.min(f.getHeight() - 2, y0));
        y1 = Math.max(y0 + 2, Math.min(f.getHeight(), y1));
        int bw = x1 - x0, bh = y1 - y0;
        int[] g = gray(f);
        int w = GW;
        int[] band = new int[bw * bh];
        for (int y = 0; y < bh; y++)
            for (int x = 0; x < bw; x++)
                band[y * bw + x] = g[(y0 + y) * w + (x0 + x)];
        return readCountdown(band, bw, bh, fy);
    }

    /* ======================= 状态词（待機中 / 未使用 / 完成）======================= */

    /**
     * 面板上没倒计时的行只写一个状态词，词也是字形：三张随包下发的模板，
     * 在「词该出现的位置」左右各滑几像素比一下，够像才认，不像就返回 null。
     */
    static final class State {
        static final String[] NAMES = {"待機中", "未使用", "完成"};
        static final String[] FILES = {"wait", "unused", "done"};
        static double[][] T;
        static int[] TW = new int[3], TH = new int[3];
        static boolean loaded = false;

        static void load(Context c) {
            if (loaded) return;
            loaded = true;
            T = new double[3][];
            for (int i = 0; i < 3; i++) {
                try (InputStream in = c.getAssets().open("rt/s/" + FILES[i] + ".png")) {
                    Bitmap b = BitmapFactory.decodeStream(in);
                    int w = b.getWidth(), h = b.getHeight();
                    int[] p = new int[w * h];
                    b.getPixels(p, 0, w, 0, 0, w, h);
                    b.recycle();
                    int[] g = Matcher.gray(p, w, h);
                    double mn = 255, mx = 0;
                    for (int k = 0; k < w * h; k++) { if (g[k] < mn) mn = g[k]; if (g[k] > mx) mx = g[k]; }
                    double[] v = new double[w * h];
                    for (int k = 0; k < w * h; k++) v[k] = (g[k] - mn) / (mx - mn + 1e-6);
                    T[i] = Glyph.normalize(v);
                    TW[i] = w;
                    TH[i] = h;
                } catch (Throwable t) {
                    T[i] = null;
                }
            }
        }

        /** 帧里一块矩形按块平均采成 tw×th */
        static double[] box(int[] g, int W, int x0, int y0, int x1, int y1, int tw, int th) {
            double[] c = new double[tw * th];
            for (int y = 0; y < th; y++) {
                int sy0 = y0 + (int) (y * (y1 - y0) / (double) th);
                int sy1 = y0 + (int) ((y + 1) * (y1 - y0) / (double) th);
                if (sy1 <= sy0) sy1 = sy0 + 1;
                for (int x = 0; x < tw; x++) {
                    int sx0 = x0 + (int) (x * (x1 - x0) / (double) tw);
                    int sx1 = x0 + (int) ((x + 1) * (x1 - x0) / (double) tw);
                    if (sx1 <= sx0) sx1 = sx0 + 1;
                    int sm = 0, n = 0;
                    for (int yy = sy0; yy < sy1; yy++)
                        for (int xx = sx0; xx < sx1; xx++) { sm += g[yy * W + xx]; n++; }
                    c[y * tw + x] = n == 0 ? 0 : sm / (double) n;
                }
            }
            double mn = 255, mx = 0;
            for (double v : c) { if (v < mn) mn = v; if (v > mx) mx = v; }
            for (int i = 0; i < c.length; i++) c[i] = (c[i] - mn) / (mx - mn + 1e-6);
            return c;
        }

        /** 基准坐标 (bx,by) 是词的左上角；左右上下各滑一点找最像的那次 */
        static String at(Bitmap f, int bx, int by) {
            if (f == null || T == null) return null;
            int[] g = gray(f);
            int W = GW, H = GH;
            double fx = W / (double) BW, fy = H / (double) BH;
            int pad = Math.max(2, (int) Math.round(9 * Math.max(fx, fy)));
            String best = null;
            double bs = -2, second = -2;
            for (int i = 0; i < 3; i++) {
                if (T[i] == null) continue;
                int tw = TW[i], th = TH[i];
                double perTpl = -2;
                int wpx = Math.max(8, (int) Math.round(tw * fx));
                int hpx = Math.max(8, (int) Math.round(th * fy));
                for (int dy = -pad; dy <= pad; dy++) {
                    for (int dx = -pad; dx <= pad; dx++) {
                        int x0 = (int) Math.round(bx * fx) + dx;
                        int y0 = (int) Math.round(by * fy) + dy;
                        if (x0 < 0 || y0 < 0 || x0 + wpx >= W || y0 + hpx >= H) continue;
                        double[] v = Glyph.normalize(box(g, W, x0, y0, x0 + wpx, y0 + hpx, tw, th));
                        if (v == null) continue;
                        double sc = 0;
                        for (int k = 0; k < tw * th; k++) sc += T[i][k] * v[k];
                        if (sc > perTpl) perTpl = sc;
                    }
                }
                if (perTpl > bs) { second = bs; bs = perTpl; best = NAMES[i]; }
                else if (perTpl > second) second = perTpl;
            }
            return (best != null && bs >= 0.80 && bs - second >= 0.15) ? best : null;
        }
    }

    /* ======================= 面板开 / 关 判定 ======================= */

    static int px(Bitmap f, int bx, int by) {
        double fx = f.getWidth() / (double) BW, fy = f.getHeight() / (double) BH;
        int x = (int) Math.round(bx * fx), y = (int) Math.round(by * fy);
        x = Math.max(0, Math.min(f.getWidth() - 1, x));
        y = Math.max(0, Math.min(f.getHeight() - 1, y));
        return f.getPixel(x, y);
    }

    static boolean onPanel(Bitmap f) {
        if (f == null) return false;
        int hit = 0;
        for (int by : SAMPLE_Y) {
            int c = px(f, RED_PLATE_X, by);
            int r = (c >> 16) & 255, gg = (c >> 8) & 255, b = c & 255;
            if (r > 110 && r - gg > 45 && r - b > 45) hit++;
        }
        return hit >= 4;
    }

    static boolean atHome(Bitmap f, List<Matcher.Tpl> tpls) {
        if (f == null || tpls == null) return false;
        List<Matcher.Tpl> h = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if ("本丸".equals(t.name)) h.add(t);
        if (h.isEmpty()) return false;
        Matcher.Hit best = null;
        for (Matcher.Hit x : Matcher.all(f, h, 4)) {
            if (x.name.equals("本丸") && (best == null || x.score > best.score)) best = x;
        }
        return best != null && best.score >= 0.60;
    }

    /* ======================= 执行 ======================= */

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    static Bitmap shot(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) sleep(300);
        return f;
    }

    /**
     * 截一帧，同时把「这帧画面属于哪一刻」算出来：截图调用要花几十毫秒，
     * 画面是这段时间里截下来的，取调用区间的中点最接近真实时刻。
     * 用"发起前"会偏早、用"返回后"会偏晚，两种都会让倒计时整体差半拍。
     */
    static Bitmap shotAt(VdCore core, long[] t) {
        long t0 = System.currentTimeMillis();
        Bitmap f = core.snapshot();
        if (f == null) { sleep(120); f = core.snapshot(); }
        long t1 = System.currentTimeMillis();
        t[0] = (t0 + t1) / 2;
        if (f == null) sleep(300);
        return f;
    }

    /**
     * 跑一遍：进本丸 → 点状況 → 读 14 项 → 点中间关面板并确认关掉 → 存盘 + 排提醒。
     * 返回 false 表示这一步做不完（不猜、不乱点），交给主循环继续下一项。
     */
    public static boolean run(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        Glyph.load(ctx);
        int w = core.curWidth(), h = core.curHeight();
        int tabX = (int) Math.round(TAB_X * w / (double) BW);
        int tabY = (int) Math.round(TAB_Y * h / (double) BH);
        int menuX = (int) Math.round(MENU_X * w / (double) BW);
        int menuY = (int) Math.round(MENU_Y * h / (double) BH);
        VdService.cardOpen("rt", "实时状态 · 本丸倒计时");

        /* 1) 先站在本丸主页；不在就先点目録回本丸 */
        Bitmap f = shot(core);
        if (!atHome(f, tpls)) {
            if (f != null) f.recycle();
            cb.log("实时状态：现在不在本丸主页 → 点右上角「目録」回本丸 (" + menuX + "," + menuY + ")");
            boolean home = false;
            for (int i = 1; i <= 3; i++) {
                core.tapAt(menuX, menuY);
                sleep(900);
                Bitmap g = shot(core);
                home = atHome(g, tpls);
                if (g != null) g.recycle();
                if (home) { cb.log("实时状态：第 " + i + " 次点目録后回到本丸"); break; }
            }
            if (!home) {
                cb.log("实时状态：点 3 次目録还没回到本丸 → 这一步做不了，跳过（不乱点）");
                VdService.cardDone("rt", "没回到本丸，跳过");
                return false;
            }
        } else {
            f.recycle();
            cb.log("实时状态：已经站在本丸主页，直接点左下角「状況」");
        }

        /* 2) 点状況，等面板出来 */
        core.tapAt(tabX, tabY);
        cb.log("实时状态：点「状況」(" + tabX + "," + tabY + ") → 等面板出来");
        boolean open = false;
        for (int i = 1; i <= 10; i++) {
            sleep(320);
            Bitmap g = shot(core);
            open = onPanel(g);
            if (g != null) g.recycle();
            if (open) { cb.log("实时状态：面板已打开（五处部队红牌认到）"); break; }
        }
        if (!open) {
            cb.log("实时状态：点「状況」后没认到面板打开 → 不读、不乱点，跳过");
            VdService.cardDone("rt", "没认到面板");
            return false;
        }

        /* 3) 读 14 项。基准时刻取「发起截图」那一刻：帧里的画面就是那时截下来的，
           等图回来再记时间会凭空多算一段截图耗时 */
        long[] tFr = new long[1];
        Bitmap r = shotAt(core, tFr);
        long readAt = tFr[0];
        if (r == null) {
            cb.log("实时状态：面板打开但取不到帧 → 跳过");
            VdService.cardDone("rt", "取帧失败");
            return false;
        }
        String[] team = new String[5];
        String[] heal = new String[4];
        String[] forge = new String[4];
        String naiban;
        State.load(ctx);
        for (int i = 0; i < 5; i++) {
            team[i] = readAt(r, TEAM_BX[0], TEAM_BX[1], TEAM_Y[i] - TEAM_DY, TEAM_Y[i] + TEAM_DY);
            if (team[i] == null) team[i] = State.at(r, TEAM_WX, TEAM_Y[i] + TEAM_WDY);
        }
        for (int i = 0; i < 4; i++) {
            heal[i] = readAt(r, HEAL_BX[0], HEAL_BX[1], HEAL_Y[i] + HEAL_BY[0], HEAL_Y[i] + HEAL_BY[1]);
            if (heal[i] == null) heal[i] = State.at(r, HEAL_WX, HEAL_Y[i] + HEAL_WDY);
        }
        naiban = readAt(r, NAIBAN_BX[0], NAIBAN_BX[1], NAIBAN_BY[0], NAIBAN_BY[1]);
        if (naiban == null) naiban = State.at(r, 2330, 557);
        for (int i = 0; i < 4; i++) {
            forge[i] = readAt(r, FORGE_BX[0], FORGE_BX[1], FORGE_Y[i] + FORGE_BY[0], FORGE_Y[i] + FORGE_BY[1]);
            if (forge[i] == null) forge[i] = State.at(r, FORGE_WX, FORGE_Y[i] + FORGE_WDY);
        }
        r.recycle();

        /* 补读：偶尔有一两行一次没认准（面板还在淡入、切列边界差一像素）→ 隔 300ms 再取一帧，
           只重读空着的那几行；补到就补上，还补不到就留「未识别」，绝不猜 */
        List<String> miss = missList(team, heal, naiban, forge);
        if (!miss.isEmpty()) {
            sleep(320);
            Bitmap r2 = shot(core);
            if (r2 == null) r2 = shot(core);
            if (r2 != null) {
                for (int i = 0; i < 5; i++) if (team[i] == null) {
                    team[i] = readAt(r2, TEAM_BX[0], TEAM_BX[1], TEAM_Y[i] - TEAM_DY, TEAM_Y[i] + TEAM_DY);
                    if (team[i] == null) team[i] = State.at(r2, TEAM_WX, TEAM_Y[i] + TEAM_WDY);
                }
                for (int i = 0; i < 4; i++) if (heal[i] == null) {
                    heal[i] = readAt(r2, HEAL_BX[0], HEAL_BX[1], HEAL_Y[i] + HEAL_BY[0], HEAL_Y[i] + HEAL_BY[1]);
                    if (heal[i] == null) heal[i] = State.at(r2, HEAL_WX, HEAL_Y[i] + HEAL_WDY);
                }
                if (naiban == null) {
                    naiban = readAt(r2, NAIBAN_BX[0], NAIBAN_BX[1], NAIBAN_BY[0], NAIBAN_BY[1]);
                    if (naiban == null) naiban = State.at(r2, 2330, 557);
                }
                for (int i = 0; i < 4; i++) if (forge[i] == null) {
                    forge[i] = readAt(r2, FORGE_BX[0], FORGE_BX[1], FORGE_Y[i] + FORGE_BY[0], FORGE_Y[i] + FORGE_BY[1]);
                    if (forge[i] == null) forge[i] = State.at(r2, FORGE_WX, FORGE_Y[i] + FORGE_WDY);
                }
                r2.recycle();
            }
            List<String> still = missList(team, heal, naiban, forge);
            cb.log("实时状态：补读一次（" + listStr(miss) + "）→ "
                    + (still.isEmpty() ? "全部补到" : "还差 " + listStr(still)));
        }

        /* 4) 对表：游戏里每一行都在「自己那一秒」的边界上减一。
           连抓十几帧，抓到每一行第一次减一的时刻 tFlip —— 这一行的目标时刻 = tFlip + 减一后的秒数×1000。
           用它排显示，减一的瞬间跟游戏同一拍，不会再整体差一秒。
           抓不到的（比如刚好在两次抓帧之间跳过了）就用「基准 + 面板数字」兜底。 */
        String[] vals = {team[0], team[1], team[2], team[3], team[4],
                heal[0], heal[1], heal[2], heal[3], naiban,
                forge[0], forge[1], forge[2], forge[3]};
        long[] zero = new long[14];
        int[] saw = new int[14];
        int total = 0;
        for (int i = 0; i < 14; i++) {
            int sec = hmsSecs(vals[i]);
            saw[i] = sec;
            zero[i] = sec < 0 ? -1 : readAt + sec * 1000L;
            if (sec >= 0) total++;
        }
        boolean[] locked = new boolean[14];
        long prevT = readAt;
        for (int round = 0; round < 16; round++) {
            int left = 0;
            for (int i = 0; i < 14; i++) if (saw[i] >= 0) left++;
            if (left == 0) break;
            sleep(90);
            long[] tC2 = new long[1];
            Bitmap c2 = shotAt(core, tC2);
            long now = tC2[0];
            if (c2 == null) break;
            for (int i = 0; i < 14; i++) {
                if (saw[i] < 0) continue;
                int s2 = hmsSecs(readRowAt(c2, i));
                if (s2 < 0) continue;
                if (s2 < saw[i]) {
                    /* 这一秒是在 (prevT, now] 之间翻的，取中点最准 */
                    zero[i] = (prevT + now) / 2 + s2 * 1000L;
                    locked[i] = true;
                    saw[i] = -1;
                }
            }
            c2.recycle();
            prevT = now;
        }
        int lockedN = 0;
        for (int i = 0; i < 14; i++) if (locked[i]) lockedN++;
        if (total > 0) {
            cb.log("实时状态：对表 " + lockedN + "/" + total + " 行抓到减一的瞬间");
        }

        /* 5) 校验：拿算出来的目标时刻预演一次，再抓一帧跟游戏对答案。
           这一行预演出来的数比游戏多一秒（我们慢了）或少一秒（我们快了），整行挪 ±1 秒。
           同一个方向连着两轮都成立才动手，免得刚好卡在秒边界上来回抖。 */
        int adjustN = 0;
        int[] lastD = new int[14];
        for (int pass = 0; pass < 4 && total > 0; pass++) {
            sleep(280);
            long[] tC3 = new long[1];
            Bitmap c3 = shotAt(core, tC3);
            long tS = tC3[0];
            if (c3 == null) break;
            boolean changed = false;
            for (int i = 0; i < 14; i++) {
                if (zero[i] <= 0) continue;
                int got = hmsSecs(readRowAt(c3, i));
                if (got < 0) continue;
                long pred = (zero[i] - tS + 999) / 1000;   /* 我们自己这一瞬会显示的数 */
                int d = 0;
                if (pred == got + 1) d = 1;
                else if (pred == got - 1) d = -1;
                if (d == 0) { lastD[i] = 0; continue; }
                if (lastD[i] == d) {
                    zero[i] -= d * 1000L;                 /* 多一秒就往前挪，少一秒就往后挪 */
                    lastD[i] = 0;
                    adjustN++;
                    changed = true;
                } else {
                    lastD[i] = d;
                }
            }
            c3.recycle();
            if (!changed) break;
        }
        if (total > 0) {
            cb.log("实时状态：跟游戏对答案 " + (adjustN == 0 ? "一次就对齐（没有偏一秒的行）"
                    : "修正 " + adjustN + " 行（偏一秒的行已挪回）"));
        }

        StringBuilder lg = new StringBuilder("实时状态：读得 ");
        for (int i = 0; i < 5; i++) lg.append("部隊").append(i + 1).append("=").append(vn(team[i])).append("　");
        for (int i = 0; i < 4; i++) lg.append("手入").append(i + 1).append("=").append(vn(heal[i])).append("　");
        lg.append("内番=").append(vn(naiban)).append("　");
        for (int i = 0; i < 4; i++) lg.append("鍛錬").append(i + 1).append("=").append(vn(forge[i])).append(i < 3 ? "　" : "");
        cb.log(lg.toString());

        /* 4) 点画面中间收面板，并确认真的关掉 */
        /* 收面板的安全点：画面中间那块空白最稳；中心不行再试上下两块空白 */
        int[][] spots = {{CLOSE_X, CLOSE_Y}, {1000, 300}, {1386, 1180}};
        boolean closed = false;
        outer:
        for (int i = 0; i < spots.length; i++) {
            int cx = (int) Math.round(spots[i][0] * w / (double) BW);
            int cy = (int) Math.round(spots[i][1] * h / (double) BH);
            for (int k = 1; k <= 2; k++) {
                core.tapAt(cx, cy);
                sleep(750);
                Bitmap g = shot(core);
                closed = g != null && !onPanel(g);
                boolean home = g != null && atHome(g, tpls);
                if (g != null) g.recycle();
                cb.log("实时状态：点 (" + cx + "," + cy + ") 第 " + k + " 次收面板 → 红牌"
                        + (closed ? "已消失" : "还在")
                        + (closed && home ? "，且认到本丸主页 = 确认关好" : ""));
                if (closed) break outer;
            }
        }
        if (!closed) {
            /* 关不掉就别往前走：下一项会从错界面开始 */
            cb.log("实时状态：面板关不掉（三处空白都试过）→ 停下等人工，绝不带着开着的面板继续");
            VdService.cardDone("rt", "面板关不掉，已停机");
            Pilot.running = false;
            return false;
        }

        /* 5) 存盘 + 排提醒 */
        SharedPreferences sp = ctx.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE);
        SharedPreferences.Editor e = sp.edit();
        for (int i = 0; i < 5; i++) e.putString(K_TEAM[i], team[i] == null ? "" : team[i]);
        for (int i = 0; i < 4; i++) e.putString(K_HEAL[i], heal[i] == null ? "" : heal[i]);
        for (int i = 0; i < 4; i++) e.putString(K_FORGE[i], forge[i] == null ? "" : forge[i]);
        e.putString(K_NAIBAN, naiban == null ? "" : naiban);
        for (int i = 0; i < 14; i++) e.putLong(K_Z[i], zero[i] > 0 ? zero[i] : 0L);
        e.putLong(K_TS, readAt);
        e.apply();

        reminderSchedule(ctx, sp, readAt, team, heal, naiban, forge);
        VdService.cardDone("rt", closed ? "点検完成，面板已关好" : "点检完成（面板未确认关闭）");
        if (MainActivity.INSTANCE != null) MainActivity.INSTANCE.refreshRealtimePage();
        return true;
    }

    /** hh:mm:ss → 总秒数；不是合法的倒计时返回 -1 */
    static int hmsSecs(String v) {
        if (v == null || v.length() != 8) return -1;
        try {
            int hh = Integer.parseInt(v.substring(0, 2));
            int mm = Integer.parseInt(v.substring(3, 5));
            int ss = Integer.parseInt(v.substring(6, 8));
            if (mm > 59 || ss > 59) return -1;
            return hh * 3600 + mm * 60 + ss;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 按第 i 行（0~4 部隊、5~8 手入、9 内番、10~13 鍛錬）读一次倒计时 */
    static String readRowAt(Bitmap f, int idx) {
        if (idx < 5) return readAt(f, TEAM_BX[0], TEAM_BX[1], TEAM_Y[idx] - TEAM_DY, TEAM_Y[idx] + TEAM_DY);
        if (idx < 9) return readAt(f, HEAL_BX[0], HEAL_BX[1],
                HEAL_Y[idx - 5] + HEAL_BY[0], HEAL_Y[idx - 5] + HEAL_BY[1]);
        if (idx == 9) return readAt(f, NAIBAN_BX[0], NAIBAN_BX[1], NAIBAN_BY[0], NAIBAN_BY[1]);
        return readAt(f, FORGE_BX[0], FORGE_BX[1],
                FORGE_Y[idx - 10] + FORGE_BY[0], FORGE_Y[idx - 10] + FORGE_BY[1]);
    }

    /** 还没读到的项，按页面上的叫法列出来（补读 & 日志用） */
    static List<String> missList(String[] team, String[] heal, String naiban, String[] forge) {
        List<String> m = new ArrayList<>();
        for (int i = 0; i < 5; i++) if (team[i] == null) m.add("部隊" + cn(i));
        for (int i = 0; i < 4; i++) if (heal[i] == null) m.add("手入部屋" + cn(i));
        if (naiban == null) m.add("内番");
        for (int i = 0; i < 4; i++) if (forge[i] == null) m.add("鍛錬所" + cn(i));
        return m;
    }

    static String listStr(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size(); i++) {
            if (i > 0) sb.append("・");
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    /* ======================= 提醒：排闹钟 ======================= */

    static String vn(String v) {
        return (v == null || v.length() == 0) ? "—" : v;
    }

    static String cn(int idx) {
        return new String[]{"一", "二", "三", "四", "五"}[(idx < 0 ? 0 : idx) % 5];
    }

    /** 把 hh:mm:ss 换算成绝对毫秒；读不出返回 -1 */
    static long fireAt(long base, String hms) {
        if (hms == null || hms.length() != 8) return -1;
        try {
            int hh = Integer.parseInt(hms.substring(0, 2));
            int mm = Integer.parseInt(hms.substring(3, 5));
            int ss = Integer.parseInt(hms.substring(6, 8));
            return base + ((hh * 3600L + mm * 60L + ss) * 1000L);
        } catch (Throwable t) {
            return -1;
        }
    }

    static final class Bucket {
        long at;
        String prefix, suffix;
        List<String> items = new ArrayList<>();
    }

    /** 同一类别、同一分钟到点的合并成一条（例：遠征　部隊二・四 帰還）；不同分钟各排各的 */
    static void reminderSchedule(Context ctx, SharedPreferences sp, long readAt,
                                 String[] team, String[] heal, String naiban, String[] forge) {
        if (!sp.getBoolean(K_REM_ON, true)) {
            cancelAll(ctx);
            return;
        }
        Map<String, Bucket> bk = new LinkedHashMap<>();
        if (sp.getBoolean(K_REM_TEAM, true)) {
            for (int i = 0; i < 5; i++)
                put(bk, "遠征", "帰還", "部隊" + cn(i), fireAt(readAt, team[i]));
        }
        if (sp.getBoolean(K_REM_HEAL, true)) {
            for (int i = 0; i < 4; i++)
                put(bk, "手入", "完成", "手入部屋" + cn(i), fireAt(readAt, heal[i]));
        }
        if (sp.getBoolean(K_REM_FORGE, true)) {
            for (int i = 0; i < 4; i++)
                put(bk, "鍛刀", "完成", "鍛錬所" + cn(i), fireAt(readAt, forge[i]));
        }
        if (sp.getBoolean(K_REM_NAIBAN, true))
            put(bk, "内番", "完成", "", fireAt(readAt, naiban));

        cancelAll(ctx);
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        long now = System.currentTimeMillis();
        int seq = 0;
        for (Map.Entry<String, Bucket> en : bk.entrySet()) {
            Bucket b = en.getValue();
            if (b.at <= now + 1000) continue;                 /* 已经过了就不补弹 */
            String text = b.items.isEmpty()
                    ? b.prefix + "\u3000" + b.suffix
                    : b.prefix + "\u3000" + join(b.items) + " " + b.suffix;
            Intent it = new Intent(ctx, ReminderRx.class);
            it.putExtra("text", text);
            PendingIntent pi = PendingIntent.getBroadcast(ctx, ++seq, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            try {
                if (Build.VERSION.SDK_INT >= 23) {
                    boolean exact = true;
                    if (Build.VERSION.SDK_INT >= 31) {
                        try { exact = am.canScheduleExactAlarms(); } catch (Throwable ignored) { exact = false; }
                    }
                    if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, b.at, pi);
                    else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, b.at, pi);
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, b.at, pi);
                }
            } catch (Throwable ignored) {
            }
        }
    }

    static String join(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append("・");
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    static void put(Map<String, Bucket> bk, String prefix, String suffix, String item, long at) {
        if (at <= 0) return;
        String key = (at / 60000L) + "|" + prefix;             /* 到点分钟 + 类别 = 合并单位 */
        Bucket b = bk.get(key);
        if (b == null) {
            b = new Bucket();
            b.at = at;
            b.prefix = prefix;
            b.suffix = suffix;
            bk.put(key, b);
        }
        if (item.length() > 0) b.items.add(item);
    }

    static void cancelAll(Context ctx) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        Intent it = new Intent(ctx, ReminderRx.class);
        for (int i = 0; i < 64; i++) {
            PendingIntent pi = PendingIntent.getBroadcast(ctx, i, it,
                    PendingIntent.FLAG_NO_CREATE | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            if (pi != null) { am.cancel(pi); pi.cancel(); }
        }
    }

    /* ======================= 通知 ======================= */

    static void ensureChannel(Context c) {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL, "本丸提醒", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription("本丸倒计时到点提醒");
        nm.createNotificationChannel(ch);
    }

    static void notifyNow(Context c, String text) {
        ensureChannel(c);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        android.app.Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) b = new android.app.Notification.Builder(c, CHANNEL);
        else b = new android.app.Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(text)
                .setAutoCancel(true);
        Intent it = new Intent();
        PendingIntent pi = PendingIntent.getActivity(c, 0,
                c.getPackageManager().getLaunchIntentForPackage(c.getPackageName()),
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        b.setContentIntent(pi);
        try {
            nm.notify(text.hashCode(), b.build());
        } catch (Throwable ignored) {
        }
    }

    /** 前台就弹 5 秒横幅，后台就走通知栏；两条路都不碰挂机流程 */
    static void deliver(Context c, String text) {
        MainActivity m = MainActivity.INSTANCE;
        if (m != null && m.isBannerable()) {
            m.showBanner(text);
            return;
        }
        notifyNow(c, text);
    }

    /** 任务完成提醒：只看它自己那颗开关，不走「狀況到點提醒」的总开关 */
    static void taskDone(Context c, String text) {
        SharedPreferences sp = c.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE);
        if (!sp.getBoolean(K_REM_TASK, true)) return;
        deliver(c, text);
    }

    static boolean canPost(Context c) {
        if (Build.VERSION.SDK_INT >= 33) {
            return c.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    /* ======================= 页面 ======================= */

    static Activity act;
    static LinearLayout host;
    static boolean remOpen = false;          /* 到点提醒里「全部通知内容」展开/收起 */

    static int dp(float v) {
        return (int) Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable round(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    /* 字号只取三档，跟「报酬领取」一模一样：标题 16 / 卡片标题与主要项 13 / 说明与次要 11 */
    static final float FS_TITLE = 14f;   /* 行内倒计时字号：比行名稍大即可，太大会显得挤 */
    static final float FS_MAIN = 13f;
    static final float FS_SUB = 11f;

    static TextView tx(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(sp);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(color);
        return t;
    }

    static TextView tx(String s, float sp, int color, boolean bold, int l, int t2, int r, int b) {
        TextView v = tx(s, sp, color, bold);
        v.setPadding(dp(l), dp(t2), dp(r), dp(b));
        return v;
    }

    static View spacer() {
        View v = new View(act);
        v.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        return v;
    }

    /** 一张只读卡：可选标题 13 加粗 + 若干行；right 放在卡片右上角（整页级别的信息都走这里） */
    static LinearLayout card(String title, String right) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable g = round(Theme.card, 14);
        g.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(10), 0, 0);
        c.setLayoutParams(lp);

        boolean hasTitle = title != null && title.length() > 0;
        boolean hasRight = right != null && right.length() > 0;
        if (hasTitle || hasRight) {
            LinearLayout head = new LinearLayout(act);
            head.setOrientation(LinearLayout.HORIZONTAL);
            head.setGravity(Gravity.CENTER_VERTICAL);
            if (hasTitle) {
                head.addView(tx(title, FS_MAIN, Theme.c(0xFF27272A), true),
                        new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            } else {
                /* 没有标题时用弹性空格把 right 顶到卡片右上角 */
                head.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
            }
            if (hasRight) head.addView(tx(right, FS_SUB, Theme.disabled, false));
            c.addView(head);
        }
        return c;
    }

    /**
     * 一行：左边名字 13，右边只放一样东西 ——
     *   面板上读到倒计时：16 加粗 hh:mm:ss + 11 的预计时刻；
     *   面板上读到状态词（待機中 / 未使用 / 完成）：原样灰字显示，跟游戏一字不差；
     *   读到倒计时但已经走完：部隊写 已帰還，其余写 完成；
     *   什么都没读到：未识别（不猜）。
     */
    static View row(String name, String v, long base, String doneWord, long z) {
        boolean ok = v != null && v.length() == 8;
        long alt = ok ? fireAt(base, v) : -1;
        /* 对表算出来的目标时刻优先；跟「基准+面板数字」差得离谱（改过系统时间）就退回兜底 */
        long at = (ok && z > 0 && Math.abs(z - alt) < 5000) ? z : alt;
        boolean over = at > 0 && at <= System.currentTimeMillis();
        String word = (v != null && !ok && v.length() > 0) ? v : null;

        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(7), 0, dp(7));

        r.addView(tx(name, FS_MAIN, Theme.text, false));
        r.addView(spacer());

        if (ok && !over) {
            LinearLayout right = new LinearLayout(act);
            right.setOrientation(LinearLayout.VERTICAL);
            right.setGravity(Gravity.RIGHT);
            TextView t1 = tx(v, FS_TITLE, Theme.c(0xFF27272A), true);
            t1.setGravity(Gravity.RIGHT);
            try { t1.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
            right.addView(t1);
            lives.add(new Live(t1, at, doneWord));
            String eta = etaText(base, v);
            if (eta.length() > 0) {
                TextView t2 = tx(eta, FS_SUB, Theme.sub, false);
                t2.setGravity(Gravity.RIGHT);
                try { t2.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
                right.addView(t2);
            }
            r.addView(right);
        } else if (ok && over) {
            r.addView(tx(doneWord, FS_MAIN, Theme.sub, false));
        } else {
            r.addView(tx(word != null ? word : "未识别", FS_MAIN,
                    word != null ? Theme.text : Theme.disabled, false));
        }
        return r;
    }

    /** 开关行：跟「报酬领取」同一套（13 加粗标签 + 全站 themeSwitch），点整行也能切 */
    static View toggle(final String label, final String key, boolean def) {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dp(9), 0, dp(3));

        r.addView(tx(label, FS_MAIN, Theme.text, true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final Switch sw = ((MainActivity) act).themeSwitch();
        final SharedPreferences spT = act.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE);
        sw.setChecked(spT.getBoolean(key, def));
        sw.setOnCheckedChangeListener((v, on) -> spT.edit().putBoolean(key, on).apply());
        r.addView(sw);
        /* 开关行只让开关本身可点：整行可点滚动参数页时很容易误触 */
        return r;
    }

    /* ======================= 页面上的实时倒计时 ======================= */

    /** 一条正在走的倒计时：每秒把文字换成剩余时间，走到 0 改写成「已帰還 / 完成」 */
    static final class Live {
        final TextView tv; final long at; final String done;
        String last;
        Live(TextView t, long a, String d) { tv = t; at = a; done = d; last = null; }
    }

    static final List<Live> lives = new ArrayList<>();
    static android.os.Handler tick;
    static Runnable tickRun;

    /** 剩余毫秒 → hh:mm:ss。向上取整：刚读完那一刻显示的就是画面上读到的那个数，
        不会一上来先少一秒；往后每秒走一格，跟游戏里的节奏对得齐 */
    static String hms(long ms) {
        if (ms < 0) ms = 0;
        long s = (ms + 999) / 1000;
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    /** 每秒刷一次页面上登记过的倒计时；页面离开（视图脱离窗口）就停，不再空转 */
    static void startTicker() {
        if (tick == null) tick = new android.os.Handler(android.os.Looper.getMainLooper());
        if (tickRun != null) tick.removeCallbacks(tickRun);
        tickRun = new Runnable() {
            @Override public void run() {
                long now = System.currentTimeMillis();
                long next = 1200;
                for (int i = 0; i < lives.size(); i++) {
                    Live l = lives.get(i);
                    long rem = l.at - now;
                    String text = rem <= 0 ? l.done : hms(rem);
                    if (l.last == null || !l.last.equals(text)) {
                        l.last = text;
                        try {
                            l.tv.setText(text);
                            if (rem <= 0) l.tv.setTextColor(Theme.sub);
                        } catch (Throwable ignored) {}
                    }
                    if (rem > 0) {
                        /* 下一次减一发生在 rem 走到整秒的时候；直接睡到那个点，显示跟游戏同一瞬间翻字 */
                        long toNext = rem - (rem / 1000) * 1000;
                        if (toNext < 30) toNext += 1000;
                        if (toNext < next) next = toNext;
                    }
                }
                if (host != null && host.isAttachedToWindow()) tick.postDelayed(this, next);
            }
        };
        tick.postDelayed(tickRun, 0);
    }

    static boolean refreshing = false;

    /** 手动刷新＝跟流程里轮到本项时一模一样的一次读数；流程在跑时不许手动，免得两边抢同一块虚拟屏 */
    static void manualRefresh(final Activity a, final VdCore core) {
        if (Pilot.running) {
            Toast.makeText(a, "流程正在跑：轮到本项时会自动刷新", Toast.LENGTH_SHORT).show();
            return;
        }
        if (core == null) {
            Toast.makeText(a, "服务还没连上，稍等再试", Toast.LENGTH_SHORT).show();
            return;
        }
        if (refreshing) return;
        refreshing = true;
        refresh();
        VdService.logS("实时状态：手动刷新（不走任务计划）");
        new Thread(() -> {
            boolean ok = false;
            try {
                List<Matcher.Tpl> ts = Matcher.loadAll(a, VdService::logS);
                ok = run(core, a.getApplicationContext(), ts, VdService::logS);
            } catch (Throwable t) {
                VdService.logS("实时状态：手动刷新出错：" + t);
            }
            final boolean r = ok;
            refreshing = false;
            a.runOnUiThread(() -> {
                refresh();
                Toast.makeText(a, r ? "已刷新" : "这次没读完，看日志", Toast.LENGTH_SHORT).show();
            });
        }, "rt-manual").start();
    }

    public static View page(Activity a) {
        act = a;
        remOpen = a.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE)
                .getBoolean("rt.rem.open", false);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        host = box;
        fill();
        return box;
    }

    /** 跑完一次读数后让页面跟着刷新（不切页、不动别的页） */
    public static void refresh() {
        try { fill(); } catch (Throwable ignored) {}
    }

    static long ts() {
        if (act == null) return 0;
        return act.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE).getLong(K_TS, 0);
    }

    static String tsText() {
        long t = ts();
        if (t <= 0) return "未采集";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(t));
    }

    static String etaText(long base, String hms) {
        if (hms == null || hms.length() != 8 || base <= 0) return "";
        long at = fireAt(base, hms);
        if (at <= 0) return "";
        Date d = new Date(at);
        Date now = new Date(base);
        boolean sameDay = new SimpleDateFormat("yyyyMMdd", Locale.US).format(d)
                .equals(new SimpleDateFormat("yyyyMMdd", Locale.US).format(now));
        return "预计 " + new SimpleDateFormat(sameDay ? "HH:mm" : "MM-dd HH:mm", Locale.US).format(d);
    }

    static void fill() {
        if (host == null || act == null) return;
        host.removeAllViews();
        lives.clear();
        final SharedPreferences sp = act.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE);

        /* 页内不再写「实时状态」主标题（左侧分页名已经写了）；
           第一排：弹性空格 + 「点検 MM-dd HH:mm」+「手动刷新」按钮，
           时间是整页的上次采集时刻，不再挂在部隊卡右上角；
           按钮点下去只变暗不可点、文字不变，行高就不会跳 */
        LinearLayout titleRow = new LinearLayout(act);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.addView(new android.view.View(act), new LinearLayout.LayoutParams(
                0, 1, 1f));

        TextView stamp = tx("点検 " + tsText(), FS_SUB, Theme.disabled, false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(8);
        stamp.setGravity(Gravity.CENTER);
        stamp.setIncludeFontPadding(false);
        titleRow.addView(stamp, slp);

        TextView btn = new TextView(act);
        btn.setText("手动刷新");
        btn.setTextSize(FS_SUB + 1);
        btn.setTextColor(Theme.primaryD);
        btn.setGravity(Gravity.CENTER);
        btn.setIncludeFontPadding(false);
        btn.setPadding(dp(12), dp(5), dp(12), dp(5));
        GradientDrawable bg = round(Theme.c(0xFFFBEEF2), 9);
        bg.setStroke(dp(1), Theme.c(0xFFF0DCE3));
        btn.setBackground(bg);
        btn.setEnabled(!refreshing);
        btn.setAlpha(refreshing ? 0.45f : 1f);
        btn.setOnClickListener(v -> manualRefresh(act, MainActivity.INSTANCE == null
                ? null : MainActivity.INSTANCE.rtCore()));
        titleRow.addView(btn);
        host.addView(titleRow);
        host.addView(tx("轮到本项时点「状況」读一次，读完点中间关掉并确认关好，接着下一项。",
                FS_SUB, themeSub(), false, 0, 0, 0, 4));

        /* 提醒卡：标题 + 总开关，下面一行「显示全部通知内容」折叠四个子开关 */
        LinearLayout rc = new LinearLayout(act);
        rc.setOrientation(LinearLayout.VERTICAL);
        rc.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable rg = round(Theme.card, 14);
        rg.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        rc.setBackground(rg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(10), 0, 0);
        rc.setLayoutParams(rlp);

        LinearLayout rh = new LinearLayout(act);
        rh.setOrientation(LinearLayout.HORIZONTAL);
        rh.setGravity(Gravity.CENTER_VERTICAL);
        rh.addView(tx("到点提醒", FS_MAIN, Theme.c(0xFF27272A), true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        final Switch ms = ((MainActivity) act).themeSwitch();
        ms.setChecked(sp.getBoolean(K_REM_ON, true));
        ms.setOnCheckedChangeListener((v, on) -> {
            sp.edit().putBoolean(K_REM_ON, on).apply();
            if (on) ((MainActivity) act).askNotifyPermission();
        });
        rh.addView(ms);
        rc.addView(rh);

        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setVisibility(remOpen ? View.VISIBLE : View.GONE);

        final TextView fold = new TextView(act);
        fold.setText(remOpen ? "收起全部通知内容 \u2303" : "显示全部通知内容 \u2304");
        fold.setTextSize(FS_SUB + 1);
        fold.setTextColor(Theme.sub);
        fold.setGravity(Gravity.CENTER);
        fold.setPadding(0, dp(7), 0, dp(7));
        fold.setOnClickListener(v -> {
            remOpen = box.getVisibility() != View.VISIBLE;
            box.setVisibility(remOpen ? View.VISIBLE : View.GONE);
            fold.setText(remOpen ? "收起全部通知内容 \u2303" : "显示全部通知内容 \u2304");
            sp.edit().putBoolean("rt.rem.open", remOpen).apply();
        });
        rc.addView(fold);

        box.addView(toggle("部隊遠征帰還", K_REM_TEAM, true));
        box.addView(toggle("手入完成", K_REM_HEAL, true));
        box.addView(toggle("鍛刀完成", K_REM_FORGE, true));
        box.addView(toggle("内番完成", K_REM_NAIBAN, false));
        rc.addView(box);
        host.addView(rc);

        long base = ts();
        long[] z = new long[14];
        for (int i = 0; i < 14; i++) z[i] = sp.getLong(K_Z[i], 0L);

        /* 部隊 */
        LinearLayout c1 = card("", "");        /* 卡头不写「部隊」；上次采集时刻已挪到第一排 */
        for (int i = 0; i < 5; i++) {
            String v = sp.getString(K_TEAM[i], "");
            c1.addView(row("部隊" + cn(i), v, base, "已帰還", z[i]));
        }
        host.addView(c1);

        /* 内番：单独一张轻量卡，只放时间 */
        String nb = sp.getString(K_NAIBAN, "");
        boolean nbOk = nb.length() == 8;
        LinearLayout c2 = new LinearLayout(act);
        c2.setOrientation(LinearLayout.HORIZONTAL);
        c2.setGravity(Gravity.CENTER_VERTICAL);
        c2.setPadding(dp(12), dp(11), dp(12), dp(11));
        GradientDrawable g2 = round(Theme.card, 14);
        g2.setStroke(dp(1), Theme.c(0xFFEFE3E7));
        c2.setBackground(g2);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        l2.setMargins(0, dp(10), 0, 0);
        c2.setLayoutParams(l2);
        c2.addView(tx("内番", FS_MAIN, Theme.c(0xFF27272A), true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        long nbAlt = nbOk ? fireAt(base, nb) : -1;
        long nbAt = (nbOk && z[9] > 0 && Math.abs(z[9] - nbAlt) < 5000) ? z[9] : nbAlt;
        boolean nbOver = nbAt > 0 && nbAt <= System.currentTimeMillis();
        if (nbOk && !nbOver) {
            LinearLayout nbRight = new LinearLayout(act);
            nbRight.setOrientation(LinearLayout.VERTICAL);
            nbRight.setGravity(Gravity.RIGHT);
            TextView n1 = tx(nb, FS_TITLE, Theme.c(0xFF27272A), true);
            n1.setGravity(Gravity.RIGHT);
            try { n1.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
            nbRight.addView(n1);
            lives.add(new Live(n1, nbAt, "完成"));
            String eta = etaText(base, nb);
            if (eta.length() > 0) {
                TextView n2 = tx(eta, FS_SUB, Theme.sub, false);
                n2.setGravity(Gravity.RIGHT);
                try { n2.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
                nbRight.addView(n2);
            }
            c2.addView(nbRight);
        } else if (nbOk) {
            c2.addView(tx("完成", FS_MAIN, Theme.sub, false));
        } else {
            c2.addView(tx(nb != null && nb.length() > 0 ? nb : "未识别", FS_MAIN,
                    nb != null && nb.length() > 0 ? Theme.text : Theme.disabled, false));
        }
        host.addView(c2);

        /* 手入部屋 */
        LinearLayout c3 = card("", "");
        for (int i = 0; i < 4; i++) {
            String v = sp.getString(K_HEAL[i], "");
            c3.addView(row("手入部屋" + cn(i), v, base, "完成", z[5 + i]));
        }
        host.addView(c3);

        /* 鍛錬所 */
        LinearLayout c4 = card("", "");
        for (int i = 0; i < 4; i++) {
            String v = sp.getString(K_FORGE[i], "");
            c4.addView(row("鍛錬所" + cn(i), v, base, "完成", z[10 + i]));
        }
        host.addView(c4);

        startTicker();   /* 页面排好就开始每秒走动，不用再等下一次点检 */


    }

    static int themeSub() {
        return Theme.sub;
    }

    static int C_SUB_LIKE() {
        return Theme.disabled;
    }
}

/** 到点闹钟的接收端：只干一件事——把文案交给 deliver()，不碰任务流程 */
class ReminderRx extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            String text = intent.getStringExtra("text");
            if (text == null || text.length() == 0) return;
            Realtime.deliver(context, text);
        } catch (Throwable ignored) {
        }
    }
}
