package com.touken.vdtest;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 本丸台账：页面本体 + 刷新流程 + 读数。
 *
 * 页面：審神者那排（名字 / Lv / 眼睛 / 修改 / 刷新）+ 三张卡（資源 / 貨幣 / 札）。
 * 读数：不认文字只认字形。字库= assets/ledger/digits 下 0-9 十张 32x32（开发者随版本下发），
 *       真机截图上切出来的字形归一化后逐字比形状，分数低于 0.55 一律算读不出（绝不猜）。
 * 刷新：本丸截图 → 判本丸 → 读四项资源 + 甲州金 + Lv + 名字 → 目録 → 所持道具 →
 *       读所持小判 → 点「札」页读六项（依頼札/手伝い札 在下方，App 自己滑一屏再读）→ ✕ → 回本丸。
 *       任一步认不出就停手，不乱点。
 */
public class Ledger {

    private static final int BASE_W = 2772, BASE_H = 1280;

    /* ---- 分区与行 ---- */
    static final String[][] RES = {
            {"mokutan", "木炭"}, {"tamahagane", "玉鋼"}, {"reikyaku", "冷却材"}, {"toishi", "砥石"}};
    static final String[][] CUR = {
            {"koban", "小判"}, {"koshukin", "甲州金"}};
    static final String[][] CARD = {
            {"irai", "依頼札"}, {"teden", "手伝い札"}, {"fuji", "御札・富士"},
            {"matsu", "御札・松"}, {"take", "御札・竹"}, {"ume", "御札・梅"}};
    /* 補給：固定八行，只登记这八项，页面里其余道具（含联动款）不记 */
    static final String[][] SUP = {
            {"shonin", "仙人団子"}, {"hitokuchi", "一口団子"}, {"kasutera", "かすていら"},
            {"makunouchi", "幕の内弁当"}, {"bar30", "気力+30バー"},
            {"nehei_nami", "根兵糖・並"}, {"nehei_jo", "根兵糖・上"}, {"nehei_momiji", "根兵糖・紅葉"}};

    static final String K_TS_RES = "lg.ts.res", K_TS_CUR = "lg.ts.cur", K_TS_CARD = "lg.ts.card",
            K_TS_SUP = "lg.ts.sup";
    /** 页面上根本没有这一项时的显示口径（不是数字，不按数值样式排） */
    static final String NA = "未持有";
    static final String K_NAME = "lg.name", K_LV = "lg.lv";

    /* ---- 采样窗口（基准 2772x1280，均按真机截量取并实测读对） ---- */
    private static final int[][] WIN_RES = {
            {800, 1012, 30, 72},
            {1120, 1342, 30, 72},
            {1486, 1658, 30, 72},
            {1806, 2078, 30, 72}};
    private static final int[] WIN_KOSHUKIN = {2200, 2265, 28, 66};
    /* Lv 那枚黑底牌面很小、周围是亮背景：窗口必须整个落在牌面里，
       否则亮边会把整条并成一个簇读成乱码，所以按顺序多试几个窗口 */
    private static final int[][] WIN_LV_TRY = {
            {196, 266, 36, 70}, {198, 262, 38, 70}, {200, 264, 40, 72}, {194, 268, 34, 74}};
    private static final int[] WIN_KOBAN = {1998, 2213, 74, 128};

    /* ---- 点击点（基准坐标） ---- */
    private static final int MENU_X = 2676, MENU_Y = 64;
    private static final int HOME_X = 2190, HOME_Y = 345;
    private static final int ITEMS_X = 2107, ITEMS_Y = 1136;
    private static final int CLOSE_X = 2470, CLOSE_Y = 62;
    /** 所持道具面板顶部那一排页签里的「札」（真机截图量的：催物 588-763、札 780-957、補給 965-1147…） */
    private static final int TAB_CARD_X = 868, TAB_CARD_Y = 168;
    private static final int TAB_SUP_X = 1060, TAB_SUP_Y = 178;
    private static final int W_HALF = 1386;

    /* ---- 界面状态 ---- */
    static boolean QUIET = false;
    private static Activity act;
    private static LinearLayout host;
    private static boolean showName = false;
    private static boolean scanning = false;
    private static volatile String hint = "";

    /** 扫描走完（成功或失败）后的额外回调：本丸内務那页靠它把自己那一份也重填一遍。
        默认 null，台账自己的行为一个字都不变。 */
    static Runnable afterScan;

    /** 供别的页面共用台账这套排版：先把 act / 缩放比设好，后面的 section / row 才有得算 */
    static void adopt(Activity a) {
        act = a;
        scale = a.getResources().getDisplayMetrics().widthPixels / 1440f;
    }

    /** 重置时把台账这几样内存态也清掉，不然页面还挂着上一轮的字样 */
    static void resetMemory() {
        scanning = false;
        hint = "";
        showName = false;
    }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE);
    }

    static String val(Context c, String key) {
        return sp(c).getString("lg.v." + key, "");
    }

    static void setVal(Context c, String key, String v) {
        sp(c).edit().putString("lg.v." + key, v).apply();
    }

    static long ts(Context c, String key) {
        return sp(c).getLong(key, 0L);
    }

    static String tsText(Context c, String key) {
        long t = ts(c, key);
        if (t <= 0) return "未采集";
        return "点検 " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(t));
    }

    /* =======================  字形读数  ======================= */

    static final class Glyph {
        static int[][] tpl;
        static double[][] unit;
        static char[] cls;

        static void load(Context c) {
            if (unit != null) return;
            char[] order = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9'};
            List<double[]> out = new ArrayList<>();
            for (char ch : order) {
                try (InputStream in = c.getAssets().open("ledger/digits/" + ch + ".png")) {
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

        /** 32x32 灰度 → 去均值单位向量 */
        static double[] vector(int[] g, int w, int h) {
            double mn = 255, mx = 0;
            for (int i = 0; i < w * h; i++) {
                if (g[i] < mn) mn = g[i];
                if (g[i] > mx) mx = g[i];
            }
            double[] c = new double[1024];
            double nw = 32.0 / h;
            for (int y = 0; y < 32; y++) {
                int sy = (int) (y / nw);
                if (sy >= h) sy = h - 1;
                for (int x = 0; x < 32; x++) {
                    int sx = (int) (x / nw);
                    if (sx >= w) sx = w - 1;
                    c[y * 32 + x] = (g[sy * w + sx] - mn) / (mx - mn + 1e-6);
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

        static char match(double[] v) {
            if (v == null || unit == null) return '?';
            double best = -2;
            int bi = -1;
            for (int i = 0; i < unit.length; i++) {
                double s = 0;
                double[] t = unit[i];
                for (int k = 0; k < 1024; k++) s += t[k] * v[k];
                if (s > best) { best = s; bi = i; }
            }
            if (best < 0.55) return '?';
            return cls[bi];
        }
    }

    /** Otsu 阈值（32 档直方图） */
    static int otsu(int[] g, int n) {
        int[] hist = new int[32];
        for (int i = 0; i < n; i++) hist[Math.min(31, g[i] / 8)]++;
        double tot = n, best = -1;
        int bt = 128;
        double wb = 0, mb = 0;
        for (int t = 0; t < 31; t++) {
            wb += hist[t];
            if (wb == 0) continue;
            double wf = tot - wb;
            if (wf == 0) break;
            mb = (mb * (wb - hist[t]) + hist[t] * (t * 8 + 4)) / wb;
            double mf = 0, cnt = 0;
            for (int k = t + 1; k < 32; k++) { mf += hist[k] * (k * 8 + 4); cnt += hist[k]; }
            mf = cnt == 0 ? 0 : mf / cnt;
            double var = wb * wf * (mb - mf) * (mb - mf);
            if (var > best) { best = var; bt = t * 8; }
        }
        return bt;
    }

    /** 把一窗灰度里的一串数字读成字符串；读不出就返回 null（不猜） */
    static String readDigits(Bitmap f, int[] baseWin, boolean white, String tag) {
        return readDigits(f, baseWin, white, tag, false);
    }

    /**
     * dropLast：札页那排「N 枚」的 N 和「枚」贴得近，窗口一宽就会把「枚」也切进来。
     * 那里「枚」永远是最右的最后一簇，所以直接丢最后一簇再读数字。
     * quiet：战斗循环里每帧都要读「残敵数」，成功和失败都不往日志里写（只写场次变化那一行）。
     */
    static String readDigits(Bitmap f, int[] baseWin, boolean white, String tag, boolean dropLast) {
        return readDigits(f, baseWin, white, tag, dropLast, false);
    }

    static String readDigits(Bitmap f, int[] baseWin, boolean white, String tag, boolean dropLast, boolean quiet) {
        int fw = f.getWidth(), fh = f.getHeight();
        int x0 = (int) ((long) baseWin[0] * fw / BASE_W), x1 = (int) ((long) baseWin[1] * fw / BASE_W);
        int y0 = (int) ((long) baseWin[2] * fh / BASE_H), y1 = (int) ((long) baseWin[3] * fh / BASE_H);
        if (x1 <= x0 || y1 <= y0) return null;
        int w = x1 - x0, h = y1 - y0;
        int[] g = new int[w * h];
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            f.getPixels(row, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = row[x];
                int v = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
                g[y * w + x] = white ? 255 - v : v;
            }
        }
        int t = otsu(g, w * h);
        boolean[] ink = new boolean[w * h];
        for (int i = 0; i < w * h; i++) ink[i] = g[i] < t;

        /* 按列切块 */
        List<int[]> clusters = new ArrayList<>();
        int st = -1, prev = -1;
        for (int x = 0; x < w; x++) {
            boolean any = false;
            for (int y = 0; y < h; y++) if (ink[y * w + x]) { any = true; break; }
            if (any) {
                if (st < 0) st = x;
                else if (x - prev > 2) { clusters.add(new int[]{st, prev + 1}); st = x; }
                prev = x;
            }
        }
        if (st >= 0) clusters.add(new int[]{st, prev + 1});
        if (dropLast && clusters.size() > 1) clusters.remove(clusters.size() - 1);
        if (clusters.isEmpty()) return null;

        StringBuilder sb = new StringBuilder();
        for (int[] cl : clusters) {
            int cy0 = h, cy1 = 0;
            for (int x = cl[0]; x < cl[1]; x++)
                for (int y = 0; y < h; y++)
                    if (ink[y * w + x]) { if (y < cy0) cy0 = y; if (y + 1 > cy1) cy1 = y + 1; }
            int bh = cy1 - cy0, bw = cl[1] - cl[0];
            if (bh < 12) continue;
            if (bw > w * 0.9f && bh < h * 0.9f) {
                if (!QUIET && !quiet) log("窗口里有大块亮底，读数作废：" + tag);
                return null;
            }
            int n = Math.max(1, (int) Math.round(bw / (bh * 0.60)));
            if (n == 1) {
                sb.append(oneGlyph(g, ink, w, h, cl[0], cl[1], cy0, cy1));
            } else {
                int[] cut = new int[n + 1];
                cut[0] = cl[0];
                cut[n] = cl[1];
                for (int i = 1; i < n; i++) {
                    int mid = cl[0] + bw * i / n;
                    int lo = Math.max(cl[0] + 1, mid - (int) (bh * 0.22));
                    int hi = Math.min(cl[1] - 1, mid + (int) (bh * 0.22));
                    int bx = lo, bn = Integer.MAX_VALUE;
                    for (int x = lo; x < hi; x++) {
                        int c = 0;
                        for (int y = cy0; y < cy1; y++) if (ink[y * w + x]) c++;
                        if (c < bn) { bn = c; bx = x; }
                    }
                    cut[i] = bx;
                }
                for (int i = 0; i < n; i++) {
                    int lx0 = cut[i], lx1 = cut[i + 1];
                    if (lx1 <= lx0) continue;
                    int ly0 = h, ly1 = 0;
                    for (int x = lx0; x < lx1; x++)
                        for (int y = cy0; y < cy1; y++)
                            if (ink[y * w + x]) { if (y < ly0) ly0 = y; if (y + 1 > ly1) ly1 = y + 1; }
                    if (ly1 - ly0 < 12) continue;
                    sb.append(oneGlyph(g, ink, w, h, lx0, lx1, ly0, ly1));
                }
            }
        }
        String s = sb.toString();
        if (s.isEmpty() || s.indexOf('?') >= 0) {
            if (!QUIET && !quiet) log("读数失败：" + tag + " → " + s);
            return null;
        }
        if (!QUIET && !quiet) log("读数：" + tag + " → " + s);
        return s;
    }

    /** 同一处数字按几个候选窗口依次试，第一个读得出且没乱码的算数 */
    static String readDigitsAny(Bitmap f, int[][] wins, boolean white, String tag) {
        for (int[] w : wins) {
            String v = readDigits(f, w, white, tag + " 窗口" + w[0] + "-" + w[1] + "/" + w[2] + "-" + w[3]);
            if (v != null) return v;
        }
        return null;
    }

    /** 单字归一化 + 匹配 */
    static char oneGlyph(int[] g, boolean[] ink, int w, int h, int x0, int x1, int y0, int y1) {
        int gw = x1 - x0, gh = y1 - y0;
        if (gw < 2 || gh < 12) return '?';
        int nw = Math.max(1, Math.min(32, (int) Math.round(gw * 32.0 / gh)));
        double[] c = new double[1024];
        double mn = 255, mx = 0;
        int[] crop = new int[gw * gh];
        for (int y = 0; y < gh; y++)
            for (int x = 0; x < gw; x++) {
                int v = g[(y0 + y) * w + (x0 + x)];
                crop[y * gw + x] = v;
                if (v < mn) mn = v;
                if (v > mx) mx = v;
            }
        int off = (32 - nw) / 2;
        for (int y = 0; y < 32; y++) {
            double sy = y * 1.0 / 32 * gh;
            int iy = Math.min(gh - 1, (int) sy);
            for (int x = 0; x < nw; x++) {
                double sx = x * 1.0 / nw * gw;
                int ix = Math.min(gw - 1, (int) sx);
                c[y * 32 + off + x] = (crop[iy * gw + ix] - mn) / (mx - mn + 1e-6);
            }
        }
        double[] v = Glyph.normalize(c);
        return Glyph.match(v);
    }

    /** 读取中按钮上的字，页首和页级共用，别各写一套 */
    static final String BUSY_TEXT = "采集中…";

    /* =======================  刷新流程  ======================= */

    static void log(String s) {
        try { VdService.detail("[台账] " + s); } catch (Throwable ignored) {}
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    static void tapB(VdCore core, int bx, int by) {
        core.tapAt((int) Math.round(bx * core.curWidth() / (double) BASE_W),
                (int) Math.round(by * core.curHeight() / (double) BASE_H));
    }

    static void refresh(Activity a) {
        final VdCore core = VdService.core;
        if (core == null || core.getDisplayId() < 0) {
            toast("还没有虚拟屏，先在首页看服务状态");
            return;
        }
        if (scanning) return;
        scanning = true;
        populate();
        Glyph.load(a);
        new Thread(() -> {
            boolean ok = scan(a, core);
            scanning = false;
            if (a != null) a.runOnUiThread(() -> {
                populate();
                if (afterScan != null) afterScan.run();
                toast(ok ? "台账已更新" : (hint.isEmpty() ? "这次没读全，已停手（详见运行日志）" : hint));
                if (sp(a).getString(K_NAME, "").isEmpty()) warnName(a);
            });
        }, "ledger-scan").start();
    }

    /** 本丸一站：判本丸 → 按卡片顺序逐项读；单项读不出只记日志，绝不挡住后面的卡 */
    static boolean scan(Activity a, VdCore core) {
        Context c = a;
        int bad = 0;
        hint = "";
        try {
            Bitmap probe = core.snapshot();
            if (probe == null) { log("拿不到画面 → 停手"); hint = "没拿到游戏画面，请先打开游戏"; return false; }
            probe.recycle();
            if (!atHome(core)) {
                log("当前不在本丸 → 先点 ✕ 收掉可能开着的面板，再点目録回本丸");
                tapB(core, CLOSE_X, CLOSE_Y);
                sleep(700);
                if (!tapAndChange(core, MENU_X, MENU_Y, "目録")) {
                    log("目録点了两次画面都没动 → 停手");
                    hint = "点目録没反应（可能点击偏了），请手动回到本丸再刷新";
                    return false;
                }
                tapB(core, HOME_X, HOME_Y);
                sleep(1400);
                if (!atHome(core)) {
                    log("归位后仍认不出本丸 → 停手");
                    hint = "没认出本丸画面：请先把游戏打开并进到本丸，再点刷新";
                    return false;
                }
            }
            Bitmap f = grab(core);
            if (f == null) { log("拿不到画面 → 停手"); hint = "没拿到游戏画面，请先打开游戏"; return false; }

            /* ⓪ 屏幕上要是还挂着目録/所持道具的面板，先收干净：不然点目録会打到「設定」上 */
            if (!cleanHome(core, f)) {
                log("本丸顶栏资源位被面板盖住 → 先点 ✕ 收面板");
                f.recycle();
                if (!closePanels(core)) {
                    hint = "屏幕上还挂着面板（点 ✕ 没收掉），请手动回到「本丸」主界面再点刷新";
                    return false;
                }
                f = grab(core);
                if (f == null) { log("拿不到画面 → 停手"); hint = "没拿到游戏画面，请先打开游戏"; return false; }
            }

            /* ① 資源卡：四项各读各的，读出一个就立刻存一个并刷时间 */
            int okRes = 0;
            for (int i = 0; i < 4; i++) {
                String v = readDigits(f, WIN_RES[i], false, RES[i][1]);
                if (v != null) { setVal(c, RES[i][0], v); okRes++; }
                else { bad++; log("✗ " + RES[i][1] + " 没读出，跳过、继续读后面的");
                }
            }
            /* 点検时间＝这张卡这一轮整张读全才更新，缺一项就保留旧时间 */
            if (okRes == 4) stamp(c, K_TS_RES);
            log("資源卡 落点検 " + okRes + "/4：" + joined(c, RES));

            /* ② 貨幣卡：甲州金（小判稍后在所持道具页里读） */
            String koshukin = readDigits(f, WIN_KOSHUKIN, true, "甲州金");
            if (koshukin != null) setVal(c, "koshukin", koshukin);
            else { bad++; log("✗ 甲州金 没读出，跳过、继续读后面的"); }

            /* ③ 名字与等级：读不出只报错，不挡后面的卡 */
            String lv = readDigitsAny(f, WIN_LV_TRY, true, "Lv");
            if (lv != null) {
                String oldLv = sp(c).getString(K_LV, "");
                if (!lv.equals(oldLv)) {
                    sp(c).edit().putString(K_LV, lv).apply();
                    log("Lv " + (oldLv.isEmpty() ? "首次读到 " : (oldLv + " → ")) + lv);
                } else {
                    log("Lv 未变 " + lv);
                }
            } else {
                bad++;
                log("✗ Lv 没读出，先留 ???，不影响后面读数");
            }
            /* ④ 審神者名：只在还没有值时读一次，读到就存住；读不出留「未读」不猜 */
            if (sp(c).getString(K_NAME, "").isEmpty()) {
                String nm = NameReader.read(c, f);
                if (nm != null) {
                    sp(c).edit().putString(K_NAME, nm).apply();
                    log("名字首次读到：" + nm);
                } else {
                    bad++;
                    log("✗ 名字没读出（字库比对不够可信）→ 留「未读」，不猜");
                }
            }
            f.recycle();

            /* ④ 目録 → 所持道具 → 所持小判 */
            {
                Bitmap chk = grab(core);
                boolean cleanNow = cleanHome(core, chk);
                if (chk != null) chk.recycle();
                if (!cleanNow) {
                    log("⚠ 点目録之前发现本丸还被面板盖着 → 先收面板（不然这一下会点到面板里的「設定」）");
                    if (!closePanels(core)) {
                        bad++;
                        hint = "屏幕上压着面板没关掉，这轮先不动，请手动回到本丸再刷新";
                        log("✗ 收不掉面板 → 这轮不点目録，免得点到設定");
                        return false;
                    }
                }
            }
            boolean menuOk = tapAndChange(core, MENU_X, MENU_Y, "目録");
            if (!menuOk) {
                bad++;
                log("✗ 目録点两次画面都没动 → 不乱点，本轮到此为止");
                hint = "点目録没反应：请确认游戏画面没被冻结（点一下屏幕让它重绘），再点刷新";
                return false;
            }
            tapB(core, ITEMS_X, ITEMS_Y);
            sleep(1400);
            log("点了「所持道具」，开始读所持小判");
            boolean panelOpen = false;
            for (int t = 0; t < 3 && !panelOpen; t++) {
                if (t > 0) sleep(500);
                Bitmap pk = grab(core);
                panelOpen = pk != null && hasInk(pk, WIN_KOBAN);
                if (pk != null) pk.recycle();
                if (!panelOpen) log("· 所持道具面板第 " + (t + 1) + " 次看着还没出来");
            }
            if (!panelOpen) {
                bad++;
                log("✗ 点了「所持道具」但面板没出来（顶栏小判位是空的，连截 3 次都空）→ 这轮跳过小判与札");
                hint = "点「所持道具」没打开面板（可能点击偏了），请手动确认目録能正常打开再刷新";
            }
            /* 所持道具面板是滑出来的，落定前截会读到半截数字（46?? 这种），
               所以同一个位置多截几次，读到一次就算过 */
            String koban = null;
            for (int t = 0; t < 4 && koban == null; t++) {
                if (t > 0) sleep(400);
                Bitmap g2 = grab(core);
                if (g2 == null) { log("✗ 所持道具页第 " + (t + 1) + " 次没出画面"); continue; }
                koban = readDigits(g2, WIN_KOBAN, false, "所持小判");
                g2.recycle();
                if (koban == null) log("· 所持小判 第 " + (t + 1) + " 次没读出，再截一次");
            }
            {
                if (koban != null) setVal(c, "koban", koban);
                else { bad++; log("✗ 所持小判 连截 4 次都没读出，跳过、继续"); }
                /* 小判读出来了就说明面板其实是开的：刚才那次「面板没出来」只是截到旧画面 */
                if (koban != null && !panelOpen) {
                    panelOpen = true;
                    log("· 小判读出来了 → 面板其实是开着的（先前那帧是旧的），继续读札和補給");
                }
            }
            if (koban != null && koshukin != null) stamp(c, K_TS_CUR);
            log("貨幣卡 落点検：" + joined(c, CUR));

            /* ⑤ 札卡 / 補給卡：同一个「所持道具」面板里各自点页签，按图标认身份逐项读 */
            if (!panelOpen) menuOk = false;
            if (!menuOk) {
                log("目録/所持道具面板没打开，札卡和補給卡这轮都跳过");
            } else {
                if (!readSection(core, c, 1, TAB_CARD_X, TAB_CARD_Y, "札", CARD, K_TS_CARD, 3)) bad++;
                if (!readSection(core, c, 2, TAB_SUP_X, TAB_SUP_Y, "補給", SUP, K_TS_SUP, 12)) bad++;
            }

            /* ⑤ 关面板回本丸：先确认面板真关了再点目録，不然那一下会点到面板里的「設定」 */
            for (int t = 0; t < 3; t++) {
                Bitmap pf = grab(core);
                boolean shown = pf != null && panelShown(pf);
                if (pf != null) pf.recycle();
                if (!shown) break;
                log("· 收尾：面板还开着，点 ✕ 收一下（第 " + (t + 1) + " 次）");
                tapB(core, CLOSE_X, CLOSE_Y);
                sleep(900);
            }
            tapB(core, MENU_X, MENU_Y);
            sleep(1100);
            tapB(core, HOME_X, HOME_Y);
            sleep(1100);
            {
                Bitmap end = grab(core);
                boolean clean = end != null && cleanHome(core, end);
                if (end != null) end.recycle();
                if (!clean) {
                    log("· 收尾时面板还没收干净，再点 ✕ 收一次");
                    closePanels(core);
                }
            }
            log("本轮结束：未读出的项 " + bad + " 个" + (bad == 0 ? "" : "，其余照常入账"));
            return bad == 0;
        } catch (Throwable e) {
            log("异常：" + e);
            return false;
        }
    }

    /**
     * 在札页里找「所持」框：那是两个同宽的圆角小框（左列、右列各一），
     * 上下两条边线长度约 0.049 屏宽、间距 40~72px（基准 2772x1280）。
     * 找到框就用它定位数字窗口，屏幕换分辨率也不会跑偏。
     */
    /** 一行里这段横向范围有没有「边」（框的浅灰描边 ~190，奶白底 ~245，按 215 划界） */
    static boolean sideEdge(Bitmap f, int xs, int xe, int y) {
        int w = f.getWidth();
        if (y < 0 || y >= f.getHeight()) return false;
        int a0 = Math.max(0, Math.min(xs, xe)), a1 = Math.min(w - 1, Math.max(xs, xe));
        int[] px = new int[a1 - a0 + 1];
        f.getPixels(px, 0, px.length, a0, y, px.length, 1);
        for (int c : px) {
            int g = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
            if (g < 215) return true;
        }
        return false;
    }

    /**
     * 在所持道具面板顶部找那一排页签，返回第 2 个（「札」）的外框 {x0,x1,y0,y1}。
     * 页签就两种颜色：没选中是深绿、选中变灰，宽度约 0.06 屏宽。
     * 找 6 个并排、等宽、同高的块，按 x 排第 2 个就是「札」。
     */
    static int[] findTab(Bitmap f, int ord) {
        int W = f.getWidth(), H = f.getHeight();
        int minW = (int) (W * 0.052), maxW = (int) (W * 0.075);
        int bestY = -1;
        List<int[]> best = null;
        int[] px = new int[W];
        for (int y = (int) (H * 0.095); y < (int) (H * 0.155); y++) {
            f.getPixels(px, 0, W, 0, y, W, 1);
            List<int[]> runs = new ArrayList<>();
            int st = -1, gap = 0;
            for (int x = (int) (W * 0.12); x < (int) (W * 0.75); x++) {
                boolean tab = isTabColor(px[x]);
                if (tab) {
                    if (st < 0) st = x;
                    gap = 0;
                } else if (st >= 0) {
                    gap++;
                    if (gap > 2) {
                        if (x - gap - st >= minW && x - gap - st <= maxW) runs.add(new int[]{st, x - gap});
                        st = -1;
                    }
                }
            }
            if (st >= 0 && W - st >= minW) runs.add(new int[]{st, W - 1});
            if (runs.size() >= 5 && (best == null || runs.size() > best.size())) {
                best = runs;
                bestY = y;
            }
        }
        if (best == null || best.size() < 2 || bestY < 0) return null;
        /* 按 x 排：第 2 个是「札」、第 3 个是「補給」；再把它的上下边界量出来 */
        java.util.Collections.sort(best, (p1, p2) -> p1[0] - p2[0]);
        if (best.size() <= ord) return null;
        int[] tab = best.get(ord);
        int x0 = tab[0], x1 = tab[1];
        int y0 = bestY, y1 = bestY;
        int mid = (x0 + x1) / 2;
        while (y0 > 0 && isTabColor(f.getPixel(mid, y0 - 1))) y0--;
        while (y1 < H - 1 && isTabColor(f.getPixel(mid, y1 + 1))) y1++;
        return new int[]{x0, x1, y0, y1};
    }

    static boolean isTabColor(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        if ((mx - mn) < 16 && mx > 120 && mx < 225) return true;          /* 选中的灰 */
        return g > r + 22 && g > b + 8 && g > 70 && g < 190;                 /* 没选中的深绿 */
    }

    /** 选中的页签变灰（RGB 三通道接近、亮度 150~215）；没选中是深绿 */
    static boolean tabGrey(Bitmap f, int x, int y) {
        if (x < 0 || y < 0 || x >= f.getWidth() || y >= f.getHeight()) return false;
        int c = f.getPixel(x, y);
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        return (mx - mn) < 16 && mx > 120 && mx < 225;
    }

    static boolean tabSelected(Bitmap f, int bx, int by) {
        int x = (int) ((long) bx * f.getWidth() / BASE_W), y = (int) ((long) by * f.getHeight() / BASE_H);
        if (x < 0 || y < 0 || x >= f.getWidth() || y >= f.getHeight()) return false;
        int c = f.getPixel(x, y);
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
        return (mx - mn) < 16 && mx > 120 && mx < 225;
    }

    static boolean isDark(Bitmap f, int x, int y) {
        if (x < 0 || y < 0 || x >= f.getWidth() || y >= f.getHeight()) return false;
        int c = f.getPixel(x, y);
        int g = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
        return g < 120;
    }

    static List<int[]> chips(Bitmap f) {
        int W = f.getWidth(), H = f.getHeight();
        int minLen = (int) (W * 0.040), maxLen = (int) (W * 0.060);
        int[] px = new int[W];
        List<int[]> lines = new ArrayList<>();
        for (int y = (int) (H * 0.14); y < (int) (H * 0.94); y++) {
            f.getPixels(px, 0, W, 0, y, W, 1);
            int st = -1;
            for (int x = (int) (W * 0.10); x < (int) (W * 0.92); x++) {
                int c = px[x];
                boolean dark = (((c >> 16) & 0xff) * 77 + ((c >> 8) & 0xff) * 150 + (c & 0xff) * 29) >> 8 < 120;
                if (dark) {
                    if (st < 0) st = x;
                } else if (st >= 0) {
                    int len = x - st;
                    if (len >= minLen && len <= maxLen) lines.add(new int[]{st, x, y});
                    st = -1;
                }
            }
        }
        /* 相邻 3px 内的同一条线合并（抗锯齿会把一条边描成两行） */
        List<int[]> uniq = new ArrayList<>();
        for (int[] l : lines) {
            boolean dup = false;
            for (int[] u : uniq) {
                if (Math.abs(u[2] - l[2]) <= 4 && Math.abs(u[0] - l[0]) <= 8) { dup = true; break; }
            }
            if (!dup) uniq.add(l);
        }
        List<int[]> out = new ArrayList<>();
        for (int[] a : uniq) {
            /* 上方 34px 内还有一条同宽线，说明这条是框里的内线，不是框顶 */
            boolean hasAbove = false;
            for (int[] b : uniq)
                if (Math.abs(b[0] - a[0]) <= 8 && a[2] - b[2] > 0 && a[2] - b[2] < 34) { hasAbove = true; break; }
            if (hasAbove) continue;
            for (int[] b : uniq) {
                int dy = b[2] - a[2];
                if (dy >= (int) (H * 0.030) && dy <= (int) (H * 0.058) && Math.abs(b[0] - a[0]) <= 10) {
                    /* 真「所持」框左右两侧有一圈浅灰竖边（标题下划线没有），拿它把假框挡掉 */
                    int leftHits = 0, rightHits = 0, rows = 0;
                    for (int y = a[2] + 8; y <= b[2] - 8; y++) {
                        rows++;
                        if (sideEdge(f, a[0], a[0] + 7, y)) leftHits++;
                        if (sideEdge(f, a[1] - 7, a[1] + 1, y)) rightHits++;
                    }
                    if (rows == 0 || leftHits < rows * 0.5 || rightHits < rows * 0.5) continue;
                    out.add(new int[]{a[0], a[1], a[2], b[2]});
                    break;
                }
            }
        }
        /* 按行聚（同一排的左右两框算一行），行内按 x 排 */
        List<int[]> rows = new ArrayList<>();
        for (int[] ch : out) {
            int[] hit = null;
            for (int[] r : rows) if (Math.abs(r[0] - ch[2]) <= (int) (H * 0.05)) { hit = r; break; }
            if (hit != null && ch[2] < hit[0]) hit[0] = ch[2];
        }
        java.util.Collections.sort(out, (p1, p2) -> {
            int r1 = 0, r2 = 0;
            for (int[] r : rows) { if (Math.abs(r[0] - p1[2]) <= (int) (H * 0.05)) r1 = r[0]; if (Math.abs(r[0] - p2[2]) <= (int) (H * 0.05)) r2 = r[0]; }
            if (r1 != r2) return r1 - r2;
            return p1[0] - p2[0];
        });
        return out;
    }

    /** 框右侧那串数字（「枚」是最右一簇，读的时候丢掉） */
    static String chipValue(Context c, Bitmap f, int[] chip, String key, String label) {
        int W = f.getWidth();
        int bx0 = (int) ((long) (chip[1] + (int) (W * 0.006)) * BASE_W / W);
        int bx1 = (int) ((long) (chip[1] + (int) (W * 0.115)) * BASE_W / W);
        int by0 = (int) ((long) (chip[2] - 4) * BASE_H / f.getHeight());
        int by1 = (int) ((long) (chip[3] + 4) * BASE_H / f.getHeight());
        return readDigits(f, new int[]{bx0, bx1, by0, by1}, false, label, true);
    }

    /** 把找到的框按「排」分组：同排左右两个框算一组，组按上下排、组内按左右排 */
    static List<List<int[]>> chipRows(Bitmap f, List<int[]> cs) {
        int tol = (int) (f.getHeight() * 0.05);
        List<List<int[]>> rows = new ArrayList<>();
        List<Integer> anchors = new ArrayList<>();
        for (int[] ch : cs) {
            int at = -1;
            for (int i = 0; i < anchors.size(); i++)
                if (Math.abs(anchors.get(i) - ch[2]) <= tol) { at = i; break; }
            if (at < 0) { anchors.add(ch[2]); List<int[]> r = new ArrayList<>(); r.add(ch); rows.add(r); }
            else rows.get(at).add(ch);
        }
        final List<Integer> keys = anchors;
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) order.add(i);
        java.util.Collections.sort(order, (i1, i2) -> keys.get(i1) - keys.get(i2));
        List<List<int[]>> sorted = new ArrayList<>();
        for (int i : order) {
            List<int[]> r = rows.get(i);
            java.util.Collections.sort(r, (p1, p2) -> p1[0] - p2[0]);
            sorted.add(r);
        }
        return sorted;
    }

    static void logChips(List<int[]> cs) {
        StringBuilder sb = new StringBuilder();
        for (int[] ch : cs) sb.append("(").append(ch[0]).append(",").append(ch[2]).append("-").append(ch[3]).append(") ");
        log("找到 " + cs.size() + " 个「所持」框：" + sb.toString().trim());
    }

    /* ===============  认卡身份：随版本下发的小图标做多尺度归一化相关  =============== */

    static java.util.Map<String, float[][]> ICONS;
    /** 图标的不透明掩码（1=参与比对）：透明边不参与，免得安卓预乘 alpha 把透明处变黑、把相关拉低 */
    static java.util.Map<String, byte[][]> ICON_MASK;

    /** 图标读成灰度矩阵（越亮数值越大），只读一次后缓存 */
    static float[][] iconOf(Context c, String key) {
        if (ICONS == null) ICONS = new java.util.HashMap<>();
        float[][] g = ICONS.get(key);
        if (g != null) return g;
        try (InputStream in = c.getAssets().open("ledger/icons/" + key + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) return null;
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            g = new float[h][w];
            byte[][] m = new byte[h][w];
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    int v = px[y * w + x];
                    g[y][x] = (((v >> 16) & 0xFF) * 77 + ((v >> 8) & 0xFF) * 150 + (v & 0xFF) * 29) / 256f;
                    m[y][x] = (byte) (((v >>> 24) >= 160) ? 1 : 0);
                }
            ICONS.put(key, g);
            if (ICON_MASK == null) ICON_MASK = new java.util.HashMap<>();
            ICON_MASK.put(key, m);
            b.recycle();
            return g;
        } catch (Throwable e) {
            log("读图标 " + key + " 失败 " + e);
            return null;
        }
    }

    /** 一块区域里的最佳归一化相关（stride 越大越粗） */
    static float nccAt(float[] gray, int rw, int rh, float[][] tpl, byte[][] msk, int tw, int th, int ox, int oy, int stride) {
        double sa = 0, saa = 0, sb = 0, sbb = 0, sab = 0, n = 0;
        for (int y = 0; y < th; y += stride) {
            int gy = oy + y;
            if (gy < 0 || gy >= rh) continue;
            float[] row = tpl[y];
            int base = gy * rw;
            for (int x = 0; x < tw; x += stride) {
                if (msk != null && msk[y][x] == 0) continue;
                int gx = ox + x;
                if (gx < 0 || gx >= rw) continue;
                double a = row[x], b = gray[base + gx];
                sa += a; saa += a * a; sb += b; sbb += b * b; sab += a * b; n++;
            }
        }
        if (n < 80) return -1f;
        double num = n * sab - sa * sb;
        double den = Math.sqrt(Math.max(1e-9, (n * saa - sa * sa)) * Math.max(1e-9, (n * sbb - sb * sb)));
        return (float) (num / den);
    }

    static final float[] ICON_SCALES = {0.95f, 1.0f, 1.05f, 1.12f, 1.2f};
    /** 这一屏里最靠上的「所持」框 y（基准坐标），用来判「是不是上一屏滚上来的重影」 */
    static int MIN_CHIP_Y = Integer.MAX_VALUE;
    /** 六项各自「图标最像的那一处」：{区域原x, 区域原y, 偏移x, 偏移y, 模板宽, 模板高} */
    static final int[][] ID_BOX = new int[Math.max(CARD.length, SUP.length)][6];

    /**
     * 看「所持」框上方的道具图标，给出六张札各自的相似度（下标同 CARD）。
     * 只在这六项里比（依頼札/手伝い札/御札富士・松・竹・梅），不认识的画面拿不到高分，
     * 所以分数低就说明这不是札，绝不硬猜。
     */
    static float[] idScores(Context c, Bitmap f, int[] chip, String[][] items) {
        int fw = f.getWidth(), fh = f.getHeight();
        double sx = fw / (double) BASE_W, sy = fh / (double) BASE_H;
        /* 图标在框上方，位置随排略有出入，所以给一块宽一点的搜索区，靠相关自己找位置 */
        int bx0 = (int) Math.round((chip[0] - 40) * sx), bx1 = (int) Math.round((chip[0] + 160) * sx);
        int by0 = (int) Math.round((chip[2] - 262) * sy), by1 = (int) Math.round((chip[2] - 2) * sy);
        bx0 = Math.max(0, bx0); by0 = Math.max(0, by0);
        bx1 = Math.min(fw, bx1); by1 = Math.min(fh, by1);
        int rw = bx1 - bx0, rh = by1 - by0;
        if (rw < 60 || rh < 80) return null;

        int[] px = new int[rw * rh];
        f.getPixels(px, 0, rw, bx0, by0, rw, rh);
        float[] gray = new float[rw * rh];
        for (int i = 0; i < gray.length; i++) {
            int v = px[i];
            gray[i] = (((v >> 16) & 0xFF) * 77 + ((v >> 8) & 0xFF) * 150 + (v & 0xFF) * 29) / 256f;
        }

        /* 每一项（六张札）各自取全场最好分，最后取最高的一项、以及只差一点的第二名做判断 */
        double[] keyScore = new double[items.length];
        for (int i = 0; i < keyScore.length; i++) keyScore[i] = -1;
        int bestIdx = -1;
        int bestOx = 0, bestOy = 0, bestTw = 0, bestTh = 0;
        float[][] bestTpl = null;
        byte[][] bestMask = null;

        for (int ki = 0; ki < items.length; ki++) {
            String[] it = items[ki];
            float[][] t0 = iconOf(c, it[0]);
            if (t0 == null) continue;
            byte[][] m0 = ICON_MASK == null ? null : ICON_MASK.get(it[0]);
            int h0 = t0.length, w0 = t0[0].length;
            for (float sc : ICON_SCALES) {
                int tw = Math.max(8, Math.round(w0 * sc)), th = Math.max(8, Math.round(h0 * sc));
                if (tw > rw || th > rh) continue;
                /* 先按比例把模板缩出来（双线性） */
                float[][] t = new float[th][tw];
                for (int y = 0; y < th; y++) {
                    float fy = y * (h0 - 1) / (float) Math.max(1, th - 1);
                    int y0 = (int) fy, y1 = Math.min(h0 - 1, y0 + 1);
                    float wy = fy - y0;
                    for (int x = 0; x < tw; x++) {
                        float fx = x * (w0 - 1) / (float) Math.max(1, tw - 1);
                        int x0 = (int) fx, x1 = Math.min(w0 - 1, x0 + 1);
                        float wx = fx - x0;
                        float v00 = t0[y0][x0], v01 = t0[y0][x1], v10 = t0[y1][x0], v11 = t0[y1][x1];
                        t[y][x] = (v00 * (1 - wx) + v01 * wx) * (1 - wy) + (v10 * (1 - wx) + v11 * wx) * wy;
                    }
                }
                /* 掩码按同一比例最近邻缩，保持「哪些像素算数」和灰度一致 */
                byte[][] msk = null;
                if (m0 != null) {
                    msk = new byte[th][tw];
                    for (int y = 0; y < th; y++) {
                        int my = Math.min(h0 - 1, Math.round(y * (h0 - 1) / (float) Math.max(1, th - 1)));
                        for (int x = 0; x < tw; x++) {
                            int mx = Math.min(w0 - 1, Math.round(x * (w0 - 1) / (float) Math.max(1, tw - 1)));
                            msk[y][x] = m0[my][mx];
                        }
                    }
                }
                int step = 8;
                for (int oy = 0; oy + th <= rh; oy += step) {
                    for (int ox = 0; ox + tw <= rw; ox += step) {
                        float s = nccAt(gray, rw, rh, t, msk, tw, th, ox, oy, 2);
                        if (s > keyScore[ki]) {
                            keyScore[ki] = s;
                            /* 记下这一项「最像的位置」，后面要按它去读牌面上的字 */
                            ID_BOX[ki][0] = bx0;
                            ID_BOX[ki][1] = by0;
                            ID_BOX[ki][2] = ox;
                            ID_BOX[ki][3] = oy;
                            ID_BOX[ki][4] = tw;
                            ID_BOX[ki][5] = th;
                            if (bestIdx < 0 || s > keyScore[bestIdx]) bestIdx = ki;
                            if (bestIdx == ki) { bestOx = ox; bestOy = oy; bestTw = tw; bestTh = th; bestTpl = t; bestMask = msk; }
                        }
                    }
                }
            }
        }
        if (bestIdx < 0 || bestTpl == null) return null;

        /* 再在最好那一处附近细搜一遍，把分数做实 */
        float fine = -1f;
        for (int oy = Math.max(0, bestOy - 8); oy <= Math.min(rh - bestTh, bestOy + 8); oy++)
            for (int ox = Math.max(0, bestOx - 8); ox <= Math.min(rw - bestTw, bestOx + 8); ox++) {
                float s = nccAt(gray, rw, rh, bestTpl, bestMask, bestTw, bestTh, ox, oy, 1);
                if (s > fine) fine = s;
            }
        float best = Math.max(fine, (float) keyScore[bestIdx]);
        keyScore[bestIdx] = best;   /* 最好那一项换成细搜后的分数，其余保持粗搜分 */
        float[] out = new float[items.length];
        for (int i = 0; i < items.length; i++) out[i] = (float) keyScore[i];
        return out;
    }

    static int idxOf(String key) {
        return idxOf(key, CARD);
    }

    static int idxOf(String key, String[][] items) {
        for (int i = 0; i < items.length; i++) if (items[i][0].equals(key)) return i;
        return -1;
    }

    /* ============  第二重识别：读牌面上的字（依 还是 手）  ============ */

    static String[] BANK_LABELS;
    static final java.util.Map<Integer, Bitmap> BANK_ATLAS = new java.util.HashMap<>();
    static final java.util.Map<Character, java.util.List<float[]>> CHAR_TPL = new java.util.HashMap<>();

    static void loadBankLabels(Context c) {
        if (BANK_LABELS != null) return;
        try (InputStream in = c.getAssets().open("ledger/name/labels.txt")) {
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, "UTF-8"));
            List<String> ls = new ArrayList<>();
            String line;
            while ((line = r.readLine()) != null) if (!line.isEmpty()) ls.add(line);
            BANK_LABELS = ls.toArray(new String[0]);
        } catch (Throwable e) {
            log("读字库名表失败 " + e);
            BANK_LABELS = new String[0];
        }
    }

    /** 取一个字在字库里的全部模板（32x32，零均值单位化），只挑需要的字，不扫全库 */
    static java.util.List<float[]> charTemplates(Context c, char ch) {
        java.util.List<float[]> has = CHAR_TPL.get(ch);
        if (has != null) return has;
        loadBankLabels(c);
        has = new ArrayList<>();
        for (int i = 0; i < BANK_LABELS.length; i++) {
            if (BANK_LABELS[i].charAt(0) != ch) continue;
            int a = i / 1024, k = i % 1024;
            Bitmap bmp = BANK_ATLAS.get(a);
            try {
                if (bmp == null) {
                    try (InputStream in = c.getAssets().open("ledger/name/bank" + a + ".png")) {
                        bmp = BitmapFactory.decodeStream(in);
                    }
                    if (bmp == null) continue;
                    BANK_ATLAS.put(a, bmp);
                }
                int ox = (k % 32) * 32, oy = (k / 32) * 32;
                float[] t = new float[1024];
                int[] row = new int[32];
                float m = 0;
                for (int y = 0; y < 32; y++) {
                    bmp.getPixels(row, 0, 32, ox, oy + y, 32, 1);
                    for (int x = 0; x < 32; x++) {
                        int p = row[x];
                        t[y * 32 + x] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff) + 0.114f * (p & 0xff);
                        m += t[y * 32 + x];
                    }
                }
                m /= 1024f;
                float nrm = 0;
                for (int j = 0; j < 1024; j++) { t[j] -= m; nrm += t[j] * t[j]; }
                nrm = (float) Math.sqrt(nrm);
                if (nrm < 1e-3f) continue;
                for (int j = 0; j < 1024; j++) t[j] /= nrm;
                has.add(t);
            } catch (Throwable ignored) {
            }
        }
        CHAR_TPL.put(ch, has);
        return has;
    }

    /**
     * 读「所持」框上方那块牌子上的第一枚字，给出候选字各自的分数。
     * 木牌（依頼札 / 手伝い札）图形很像，这一步是第二重校验：依頼札首字是「依」、手伝い札是「手」。
     */
    static float[] firstGlyphScores(Context c, Bitmap f, int[] box, char[] cands) {
        float[] out = new float[cands.length];
        for (int i = 0; i < out.length; i++) out[i] = -1f;
        if (box == null || box[4] <= 0 || box[5] <= 0) return out;
        int fw = f.getWidth(), fh = f.getHeight();
        double kx = fw / (double) BASE_W, ky = fh / (double) BASE_H;
        /* 牌面上字的竖列：取图标范围的中上部 */
        int gx0 = (int) Math.round((box[0] + box[2] + 0.26 * box[4]) * 1.0);
        int gx1 = (int) Math.round((box[0] + box[2] + 0.72 * box[4]) * 1.0);
        int gy0 = (int) Math.round((box[1] + box[3] + 0.05 * box[5]) * 1.0);
        int gy1 = (int) Math.round((box[1] + box[3] + 0.34 * box[5]) * 1.0);
        if (gx1 - gx0 < 10 || gy1 - gy0 < 10) return out;
        int w = gx1 - gx0, h = gy1 - gy0;
        int[] px = new int[w * h];
        f.getPixels(px, 0, w, gx0, gy0, w, h);
        float[] g = new float[w * h];
        float mn = 255, mx = 0;
        for (int i = 0; i < g.length; i++) {
            int p = px[i];
            g[i] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff) + 0.114f * (p & 0xff);
            if (g[i] < mn) mn = g[i];
            if (g[i] > mx) mx = g[i];
        }
        float th = mn + 0.45f * (mx - mn);
        /* 找最上面那一枚字（竖排逐字往下） */
        int bestS = -1, bestE = -1, runS = -1;
        for (int y = 0; y < h; y++) {
            int cnt = 0;
            for (int x = 0; x < w; x++) if (g[y * w + x] < th) cnt++;
            boolean on = cnt >= 2;
            if (on && runS < 0) runS = y;
            if (!on && runS >= 0) {
                if (y - runS >= 8) { bestS = runS; bestE = y; break; }
                runS = -1;
            }
        }
        if (bestS < 0) return out;
        int cx0 = w, cx1 = 0;
        for (int y = bestS; y < bestE; y++)
            for (int x = 0; x < w; x++)
                if (g[y * w + x] < th) { if (x < cx0) cx0 = x; if (x > cx1) cx1 = x; }
        if (cx1 <= cx0) return out;
        /* 裁紧后缩到 32x32 做单位向量 */
        float[] q = new float[1024];
        for (int y = 0; y < 32; y++) {
            int sy = bestS + (int) ((bestE - bestS) * y / 32.0);
            for (int x = 0; x < 32; x++) {
                int sx2 = cx0 + (int) ((cx1 - cx0 + 1) * x / 32.0);
                q[y * 32 + x] = 255f - g[sy * w + Math.min(w - 1, sx2)];
            }
        }
        float m = 0;
        for (float v : q) m += v;
        m /= 1024f;
        float nrm = 0;
        for (int i = 0; i < 1024; i++) { q[i] -= m; nrm += q[i] * q[i]; }
        nrm = (float) Math.sqrt(nrm);
        if (nrm < 1e-3f) return out;
        for (int i = 0; i < 1024; i++) q[i] /= nrm;
        for (int i = 0; i < cands.length; i++) {
            java.util.List<float[]> tpls = charTemplates(c, cands[i]);
            float bs = -1f;
            for (float[] t : tpls) {
                float s = 0;
                for (int j = 0; j < 1024; j++) s += q[j] * t[j];
                if (s > bs) bs = s;
            }
            out[i] = bs;
        }
        return out;
    }

    static String labelOf(String key) {
        for (String[] it : CARD) if (it[0].equals(key)) return it[1];
        for (String[] it : SUP) if (it[0].equals(key)) return it[1];
        return key;
    }

    static int seenCount(boolean[] seen) {
        int n = 0;
        for (boolean b : seen) if (b) n++;
        return n;
    }

    /**
     * 读这一屏上的每张卡：先用图标认身份，再把「所持」框右边的数字挂到该项上。
     * 认不出身份、或数字读不出，都只记日志并把这一轮标成「没读全」，不硬猜、不套位置。
     */
    /**
     * 读「所持道具」里的一个分区（札 或 補給）：点页签 → 拖回顶端 → 逐屏按图标认身份读数字。
     * 全部条目都有结论才更新时间；有一项认不准或数字没读出，这张卡保留上一次的时间，不硬猜。
     */
    static boolean readSection(VdCore core, Context c, int ord, int fbX, int fbY, String name,
                               String[][] items, String tsKey, int maxScrolls) {
        boolean[] seen = new boolean[items.length];
        boolean[] incomplete = {false};
        boolean tabOk = false;
        int dupY = Integer.MAX_VALUE;   /* 比这个 y 更靠上的卡＝上一屏滚上来的重影 */
        for (int t = 0; t < 3 && !tabOk; t++) {
            Bitmap pos = grab(core);
            if (pos == null) { log("✗ 找" + name + "页签第 " + (t + 1) + " 次没拿到画面"); continue; }
            int[] tab = findTab(pos, ord);
            pos.recycle();
            if (tab == null) {
                log("✗ 没认出顶部那排页签（第 " + (t + 1) + " 次）→ 先按老位置点一下试试");
                tapB(core, fbX, fbY);
            } else {
                int cx = (tab[0] + tab[1]) / 2, cy = (tab[2] + tab[3]) / 2;
                log("找到「" + name + "」页签：" + tab[0] + "-" + tab[1] + " / " + tab[2] + "-" + tab[3]
                        + " → 点中心 (" + cx + "," + cy + ")");
                tapB(core, cx, cy);
            }
            sleep(900);
            Bitmap pg = grab(core);
            if (pg == null) { log("✗ " + name + "页签第 " + (t + 1) + " 次没拿到画面"); continue; }
            int[] now = findTab(pg, ord);
            boolean sel = now != null && tabGrey(pg, (now[0] + now[1]) / 2, (now[2] + now[3]) / 2);
            pg.recycle();
            tabOk = sel;
            log("· 点「" + name + "」页签第 " + (t + 1) + " 次：" + (tabOk ? "已切过去（页签变灰）" : "没切过去（页签还是绿的），再点一次"));
        }
        if (!tabOk) {
            log("✗ 「" + name + "」页签点不过去，这轮不读这张卡（免得读到别的页里的东西）");
            return false;
        }
        /* 切页签后列表可能还停在上一次的滚动位置，往上多拖几下拖回顶端（页越长拖得越多） */
        for (int t = 0; t < Math.min(8, Math.max(3, maxScrolls)); t++) {
            core.swipeAt((int) Math.round(W_HALF * core.curWidth() / (double) BASE_W),
                    (int) Math.round(700 * core.curHeight() / (double) BASE_H),
                    (int) Math.round(W_HALF * core.curWidth() / (double) BASE_W),
                    (int) Math.round(1150 * core.curHeight() / (double) BASE_H), 420);
            sleep(700);
        }
        Bitmap z = grab(core);
        int firstMinY = Integer.MAX_VALUE;
        if (z != null) {
            readCardScreen(c, z, items, seen, incomplete, -1);
            firstMinY = MIN_CHIP_Y;
            z.recycle();
        } else {
            incomplete[0] = true;
            log("✗ 回到列表顶端后没拿到画面");
        }
        dupY = firstMinY == Integer.MAX_VALUE ? -1 : firstMinY + 24;

        /* 认身份以后不再按「第几排＝第几项」套位置：先认这是哪一张，再挂它框右边的数字 */
        int noMove = 0, stuck = 0;
        boolean bottom = false;
        for (int t = 0; t < maxScrolls && seenCount(seen) < items.length; t++) {
            int was = seenCount(seen);
            Bitmap before = grab(core);
            boolean moved = false;
            /* 六种手势依次试，但都只推进一截（不超过一行高），保证上一屏最下面那行还会在这屏最上面重见一次，
               不然一次滑太远会把中间那一行整个跳过去（かすていら 就是这么被漏掉的） */
            for (int k = 0; k < 6 && !moved; k++) {
                swipeOnce(core, k);
                sleep(k == 3 ? 1000 : 1100);
                Bitmap z2 = grab(core);
                if (z2 == null) { incomplete[0] = true; log("✗ " + name + "页下滑后没拿到画面"); continue; }
                float d = frameDiff(before, z2);
                if (d < 4.5f) {
                    log("· 第 " + (t + 1) + " 轮第 " + (k + 1) + " 种手势：画面没动（差 "
                            + String.format(Locale.US, "%.1f", d) + "）→ 换手势再试");
                    z2.recycle();
                    continue;
                }
                moved = true;
                readCardScreen(c, z2, items, seen, incomplete, dupY);
                log("· 下滑第 " + (t + 1) + " 次（第 " + (k + 1) + " 种手势，画面变化 "
                        + String.format(Locale.US, "%.1f", d) + "），已认到 " + seenCount(seen) + "/" + items.length + " 项");
                if (seenCount(seen) < items.length) shot(core, z2, tsKey, t + 1);
                z2.recycle();
            }
            if (before != null) before.recycle();
            if (!moved) {
                /* 六个方向都推不动时，反着拖一下做试探：
                   反方向能带动 → 说明往下确实到头了（这才是列表底）；
                   反方向也带不动 → 是这一会儿的点击/滑动根本没生效，不能当列表底，更不能写「未持有」 */
                Bitmap b2 = grab(core);
                int cx = (int) Math.round(W_HALF * core.curWidth() / (double) BASE_W);
                int h = core.curHeight();
                core.swipeAt(cx, (int) Math.round(0.40 * h), cx, (int) Math.round(0.85 * h), 700);
                sleep(1000);
                Bitmap b3 = grab(core);
                float pd = frameDiff(b2, b3);
                if (b2 != null) b2.recycle();
                if (b3 != null) b3.recycle();
                if (pd >= 4.5f) {
                    log("· 六种手势都推不动，反向一拖却拉动（差 " + String.format(Locale.US, "%.1f", pd)
                            + "）→ 输入是通的，再从上方往前推两次确认");
                    boolean fwd = false;
                    for (int k = 0; k < 2 && !fwd; k++) {
                        Bitmap b4 = grab(core);
                        int wx = (int) Math.round(0.47 * core.curWidth());
                        int y1 = (int) Math.round((k == 0 ? 0.55 : 0.45) * h);
                        int y2 = (int) Math.round((k == 0 ? 0.25 : 0.16) * h);
                        core.swipeAt(wx, y1, wx, y2, 600);
                        sleep(1000);
                        Bitmap b5 = grab(core);
                        float fd = frameDiff(b4, b5);
                        if (b4 != null) b4.recycle();
                        if (b5 != null) b5.recycle();
                        log("· 从上方往前推第 " + (k + 1) + " 次：画面变化 " + String.format(Locale.US, "%.1f", fd));
                        if (fd >= 4.5f) fwd = true;
                    }
                    if (!fwd) {
                        bottom = true;
                        log("· 输入是通的（反向能拖），往前怎么推都不动 → 这确实是列表底");
                        break;
                    }
                    Bitmap b6 = grab(core);
                    if (b6 != null) {
                        readCardScreen(c, b6, items, seen, incomplete, dupY);
                        log("· 反向试探后又往前推动了 → 还没到底，继续（已认到 "
                                + seenCount(seen) + "/" + items.length + " 项）");
                        if (seenCount(seen) < items.length) shot(core, b6, tsKey, t + 1);
                        b6.recycle();
                    }
                    noMove = 0;
                    continue;
                }
                stuck++;
                log("· 正反两个方向都滑不动（差 " + String.format(Locale.US, "%.1f", pd)
                        + "）→ 更像滑动没生效，第 " + stuck + " 次");
                if (stuck >= 2) {
                    log("· 连着两次滑动都没生效 → 这轮先不下结论，保留旧值和时间");
                    break;
                }
                sleep(1200);
            } else {
                noMove = 0;
            }
            if (was == seenCount(seen) && moved && t > 0)
                log("· 这一屏没有八项里的东西（联动款行），继续往下滑");
        }
        /* 没真滑到列表底就不许判「未持有」：宁可这张卡保留旧时间和旧值，也不写错 */
        if (!bottom && seenCount(seen) < items.length) {
            incomplete[0] = true;
            log("· 没滑到列表底就停下了（不敢把没见着的项判成未持有）");
        }
        /* 前台只留一句结果，缺哪项、分数多少都写在后台日志里 */
        if (incomplete[0]) {
            StringBuilder miss = new StringBuilder();
            for (int i = 0; i < items.length; i++)
                if (!seen[i]) miss.append(miss.length() > 0 ? "、" : "").append(items[i][1]);
            log("✗ " + name + "卡这轮没读全（缺的项：" + (miss.length() == 0 ? "已认到但数字/身份没读准" : miss)
                    + "）→ 点検时间保留上一次的");
            log(name + "卡 落点検：" + joined(c, items));
            return false;
        }
        for (int i = 0; i < items.length; i++)
            if (!seen[i]) {
                setVal(c, items[i][0], NA);
                log("· " + items[i][1] + " 这一页里没有这项 → 未持有");
            }
        stamp(c, tsKey);
        log(name + "卡 落点検：" + joined(c, items));
        return true;
    }

    /** 滑动一截：六种手势，全部只推进一行以内，保证两屏之间有重叠、不会把中间某一行整行跳过 */
    static void swipeOnce(VdCore core, int kind) {
        int w = core.curWidth(), h = core.curHeight();
        int cx = (int) Math.round(W_HALF * w / (double) BASE_W);
        switch (kind) {
            case 0: core.swipeAt(cx, (int) Math.round(0.80 * h), cx, (int) Math.round(0.635 * h), 700); break;
            case 1: core.swipeAt((int) Math.round(0.22 * w), (int) Math.round(0.86 * h),
                    (int) Math.round(0.22 * w), (int) Math.round(0.66 * h), 620); break;
            case 2: core.swipeAt((int) Math.round(0.47 * w), (int) Math.round(0.78 * h),
                    (int) Math.round(0.47 * w), (int) Math.round(0.60 * h), 300); break;
            case 3: core.dragAt((int) Math.round(0.22 * w), (int) Math.round(0.88 * h),
                    (int) Math.round(0.22 * w), (int) Math.round(0.63 * h), 90, 8, 50); break;
            case 4: core.swipeAt(cx, (int) Math.round(0.90 * h), cx, (int) Math.round(0.62 * h), 900); break;
            default: core.swipeAt((int) Math.round(0.33 * w), (int) Math.round(0.70 * h),
                    (int) Math.round(0.33 * w), (int) Math.round(0.50 * h), 500); break;
        }
    }

    /** 存一屏图到 AutoTR/ledger 下（带 .nomedia，不进相册），名字用英文，方便事后核对识别 */
    static void shot(VdCore core, Bitmap b, String tsKey, int idx) {
        if (b == null) return;
        String nm = (K_TS_SUP.equals(tsKey) ? "sup" : "card") + "_" + idx + ".jpg";
        try {
            Context ctx = act;
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) dir = ctx.getFilesDir();
            File tmp = new File(dir, nm);
            FileOutputStream fo = new FileOutputStream(tmp);
            b.compress(Bitmap.CompressFormat.JPEG, 70, fo);
            fo.flush();
            fo.close();
            log("· 存图 " + nm + "：" + core.publish(tmp, "ledger", nm));
        } catch (Throwable t) {
            log("· 存图失败 " + nm + "：" + t);
        }
    }

    /** 一屏「所持」框的指纹（个数 + 最上/最下框的 y）：两屏指纹一样就是画面没再动 */
    static String screenSig(Bitmap f) {
        if (f == null) return "";
        List<int[]> cs = chips(f);
        if (cs.isEmpty()) return "0";
        int minY = Integer.MAX_VALUE, maxY = -1;
        for (int[] ch : cs) {
            if (ch[2] < minY) minY = ch[2];
            if (ch[2] > maxY) maxY = ch[2];
        }
        return cs.size() + "@" + minY + "-" + maxY;
    }

    static int readCardScreen(Context c, Bitmap f, String[][] items, boolean[] seen,
                              boolean[] incomplete, int dupY) {
        List<int[]> cs = chips(f);
        logChips(cs);
        if (cs.isEmpty()) {
            log("✗ 这一屏没找到「所持」框");
            return 0;
        }
        MIN_CHIP_Y = Integer.MAX_VALUE;
        for (int[] ch : cs) if (ch[2] < MIN_CHIP_Y) MIN_CHIP_Y = ch[2];
        for (int[] ch : cs) {
            float[] sc = idScores(c, f, ch, items);
            /* 往下滑以后，上面那几张会带着半截滚回来（图标顶到面板上沿），
               这种位置上的卡前面那屏已经读过，认不准也不该算「没读全」 */
            boolean dupZone = dupY > 0 && ch[2] < dupY;
            if (sc == null) {
                if (dupZone) { log("· 框 (" + ch[0] + "," + ch[2] + ") 是刚才那屏滚上来的重影 → 跳过"); continue; }
                incomplete[0] = true;
                log("? 「所持」框 (" + ch[0] + "," + ch[2] + ") 上方认不出图标 → 这轮不落「未持有」");
                continue;
            }
            int i1 = -1, i2 = -1;
            for (int k = 0; k < sc.length; k++) {
                if (i1 < 0 || sc[k] > sc[i1]) { i2 = i1; i1 = k; }
                else if (i2 < 0 || sc[k] > sc[i2]) i2 = k;
            }
            String key = items[i1][0];
            float lead = sc[i1] - (i2 >= 0 ? sc[i2] : 0f);
            /* 補給页里混着别的道具（联动款等），这些不登记：分数低就按「不是这八项」跳过，
               只有分数够高却分不清是哪一项时才算「没读准」。札页只有六张札，保持原判定 */
            boolean allowOther = items == SUP;
            float minSc = allowOther ? 0.55f : 0.45f, minLead = allowOther ? 0.12f : 0.10f;
            /* 依頼札 和 手伝い札 都是木牌、图形很像：图形不足以定案时，
               再读牌面上的首字（依 / 手）做第二重校验，两种识别都指向同一张才算认准 */
            boolean wooden = key.equals("irai") || key.equals("teden");
            /* 三张根兵糖（並/上/紅葉）是同一族的糖箱、图形接近：图形定不了案时，
               再读卡片标题的末字（並 / 上 / 葉）做第二重，两边一致才算认准 */
            boolean nehei = key.equals("nehei_nami") || key.equals("nehei_jo") || key.equals("nehei_momiji");
            String textSay = "";
            boolean ok = sc[i1] >= minSc && lead >= minLead;
            if (!ok && wooden && sc[i1] >= 0.40f) {
                int ai = idxOf("irai"), ti = idxOf("teden");
                int wi = sc[ai] >= sc[ti] ? ai : ti;
                float[] gv = firstGlyphScores(c, f, ID_BOX[wi], new char[]{'依', '手'});
                textSay = "依 " + String.format(Locale.US, "%.2f", gv[0]) + " / 手 " + String.format(Locale.US, "%.2f", gv[1]);
                if (gv[0] >= 0.10f && gv[0] - gv[1] >= 0.05f) {
                    if (key.equals("irai")) ok = true;
                    else log("  牌面字说「依」、图形说「手」→ 两边不一致，这张不认");
                } else if (gv[1] >= 0.10f && gv[1] - gv[0] >= 0.05f) {
                    if (key.equals("teden")) ok = true;
                    else log("  牌面字说「手」、图形说「依」→ 两边不一致，这张不认");
                }
            } else if (!ok && nehei && sc[i1] >= 0.40f) {
                char[] cand = {'並', '上', '葉'};
                String[] owner = {"nehei_nami", "nehei_jo", "nehei_momiji"};
                float[] gv = titleTailScores(c, f, ch, cand);
                textSay = "並 " + fmt(gv[0]) + " / 上 " + fmt(gv[1]) + " / 葉 " + fmt(gv[2]);
                int w = -1;
                for (int k = 0; k < gv.length; k++) if (w < 0 || gv[k] > gv[w]) w = k;
                int s2 = -1;
                for (int k = 0; k < gv.length; k++) if (k != w && (s2 < 0 || gv[k] > gv[s2])) s2 = k;
                float wl = gv[w] - (s2 >= 0 ? gv[s2] : 0f);
                if (gv[w] >= 0.10f && wl >= 0.05f) {
                    if (owner[w].equals(key)) ok = true;
                    else log("  标题末字说「" + cand[w] + "」、图形说「" + labelOf(key) + "」→ 两边不一致，这张不认");
                } else {
                    log("  标题末字也分不出（" + textSay + "）→ 这张不认");
                }
            }
            if (!ok && allowOther && sc[i1] < 0.42f) {
                log("· 框 (" + ch[0] + "," + ch[2] + ") 不是这八项里的道具（最好 "
                        + labelOf(key) + " " + fmt(sc[i1]) + "）→ 跳过不登记");
                continue;
            }
            if (!ok) {
                if (dupZone) {
                    log("· 框 (" + ch[0] + "," + ch[2] + ") 是刚才那屏滚上来的重影，认不准也不影响 → 跳过");
                    continue;
                }
                incomplete[0] = true;
                log("? 「所持」框 (" + ch[0] + "," + ch[2] + ") 认不准是哪一张（最好 "
                        + labelOf(key) + " " + fmt(sc[i1])
                        + "，领先 " + fmt(lead)
                        + (textSay.isEmpty() ? "" : "；文字 " + textSay)
                        + "）→ 这轮不落「未持有」");
                continue;
            }
            int idx = idxOf(key, items);
            if (idx < 0) continue;
            if (seen[idx] && wooden) {
                /* 同一屏里依頼札/手伝い札只会各出现一次：认到的这张已经记过，就是另一张 */
                String other = key.equals("irai") ? "teden" : "irai";
                int oi = idxOf(other, items);
                if (oi >= 0 && !seen[oi]) { key = other; idx = oi; }
            }
            log("· 框 (" + ch[0] + "," + ch[2] + ") → " + labelOf(key)
                    + "（图标 " + fmt(sc[i1]) + "，领先 " + fmt(lead) + "）");
            if (seen[idx]) continue;
            String v = chipValue(c, f, ch, key, labelOf(key));
            seen[idx] = true;
            if (v != null) setVal(c, key, v);
            else {
                incomplete[0] = true;
                log("✗ " + labelOf(key) + " 的数字没读出，跳过、继续");
            }
        }
        return cs.size();
    }

    static String fmt(float v) {
        return String.format(Locale.US, "%.2f", v);
    }

    /**
     * 读卡片标题那一行最右边的一个字（根兵糖・並 → 並，根兵糖・上 → 上，根兵糖・紅葉 → 葉），
     * 与字库里每个候选字的全部模板取最大相似度。标题是游戏里的毛笔/楷体风格，正好和字库对得上。
     */
    static float[] titleTailScores(Context c, Bitmap f, int[] chip, char[] cands) {
        float[] out = new float[cands.length];
        for (int i = 0; i < out.length; i++) out[i] = -1f;
        int fw = f.getWidth(), fh = f.getHeight();
        double kx = fw / (double) BASE_W, ky = fh / (double) BASE_H;
        int x0 = Math.max(0, (int) Math.round((chip[0] - 10) * kx));
        int x1 = Math.min(fw, (int) Math.round((chip[0] + 430) * kx));
        int y0 = Math.max(0, (int) Math.round((chip[2] - 340) * ky));
        int y1 = Math.min(fh, (int) Math.round((chip[2] - 140) * ky));
        int w = x1 - x0, h = y1 - y0;
        if (w < 120 || h < 60) return out;
        int[] px = new int[w * h];
        f.getPixels(px, 0, w, x0 + 0, y0 + 0, w, h);
        float[] g = new float[w * h];
        float mn = 255, mx = 0;
        for (int i = 0; i < g.length; i++) {
            int p = px[i];
            g[i] = (((p >> 16) & 0xFF) * 77 + ((p >> 8) & 0xFF) * 150 + (p & 0xFF) * 29) / 256f;
            if (g[i] < mn) mn = g[i];
            if (g[i] > mx) mx = g[i];
        }
        float th = mn + 0.45f * (mx - mn);
        boolean[] ink = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            int cnt = 0, lo = -1, hi = -1;
            for (int x = 0; x < w; x++) {
                if (g[y * w + x] < th) { ink[y * w + x] = true; cnt++; if (lo < 0) lo = x; hi = x; }
            }
            /* 卡片边框、标题下划线那种长横线不算字 */
            if (cnt > 0 && hi - lo > 0.75 * w) for (int x = 0; x < w; x++) ink[y * w + x] = false;
        }
        /* 找最上面那一条字行（标题在最上面，下面才是道具说明） */
        int bs = -1, be = -1, rs = -1;
        for (int y = 0; y < h; y++) {
            int cnt = 0;
            for (int x = 0; x < w; x++) if (ink[y * w + x]) cnt++;
            boolean on = cnt >= 4;
            if (on && rs < 0) rs = y;
            if (!on && rs >= 0) {
                if (y - rs >= 22 && y - rs <= 72) { bs = rs; be = y - 1; break; }
                rs = -1;
            }
        }
        if (bs < 0) return out;
        /* 行内按横向空档切成一个个字，取最后一个字 */
        int lastS = -1, lastE = -1, runS = -1;
        for (int x = 0; x < w; x++) {
            boolean on = false;
            for (int y = bs; y <= be; y++) if (ink[y * w + x]) { on = true; break; }
            if (on && runS < 0) runS = x;
            if (!on && runS >= 0) {
                if (x - runS >= 8) { lastS = runS; lastE = x - 1; }
                runS = -1;
            }
        }
        if (runS >= 0 && w - runS >= 8) { lastS = runS; lastE = w - 1; }
        if (lastS < 0) return out;
        int topY = -1, botY = -1;
        for (int y = bs; y <= be; y++)
            for (int x = lastS; x <= lastE; x++)
                if (ink[y * w + x]) { if (topY < 0) topY = y; botY = y; break; }
        if (topY < 0 || botY <= topY) return out;
        float[] q = new float[1024];
        for (int y = 0; y < 32; y++) {
            int sy = topY + (int) ((botY - topY + 1) * y / 32.0);
            for (int x = 0; x < 32; x++) {
                int sx2 = lastS + (int) ((lastE - lastS + 1) * x / 32.0);
                q[y * 32 + x] = ink[sy * w + Math.min(w - 1, sx2)] ? 255f : 0f;
            }
        }
        float m = 0;
        for (float v : q) m += v;
        m /= 1024f;
        float nrm = 0;
        for (int i = 0; i < 1024; i++) { q[i] -= m; nrm += q[i] * q[i]; }
        nrm = (float) Math.sqrt(nrm);
        if (nrm < 1e-3f) return out;
        for (int i = 0; i < 1024; i++) q[i] /= nrm;
        for (int i = 0; i < cands.length; i++) {
            java.util.List<float[]> tpls = charTemplates(c, cands[i]);
            float bscr = -1f;
            for (float[] t : tpls) {
                float sco = 0;
                for (int j = 0; j < 1024; j++) sco += q[j] * t[j];
                if (sco > bscr) bscr = sco;
            }
            out[i] = bscr;
        }
        return out;
    }

    /** 某个窗口里有没有「墨」（数字/文字），用来判断这块画面是不是被面板盖住了 */
    static boolean hasInk(Bitmap f, int[] baseWin) {
        int fw = f.getWidth(), fh = f.getHeight();
        int x0 = (int) ((long) baseWin[0] * fw / BASE_W), x1 = (int) ((long) baseWin[1] * fw / BASE_W);
        int y0 = (int) ((long) baseWin[2] * fh / BASE_H), y1 = (int) ((long) baseWin[3] * fh / BASE_H);
        if (x1 <= x0 || y1 <= y0) return false;
        int w = x1 - x0, h = y1 - y0, dark = 0;
        int[] px = new int[w];
        for (int y = 0; y < h; y++) {
            f.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int c = px[x];
                int g = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
                if (g < 130) dark++;
            }
        }
        return dark >= w * h / 40;
    }

    /**
     * 干净的「本丸」＝认得出本丸 + 顶栏资源位上有字。
     * 只要上面开着目録/所持道具这类面板，资源位就被面板盖住（日志里那种「大块亮底」），
     * 这时去点目録，那一下会打到面板里的「設定」上——这就是用户遇到的情况。
     */
    static boolean cleanHome(VdCore core, Bitmap f) {
        if (f == null) return false;
        /* 正面证据才算干净：屏上没有「所持道具」的页签排，而且顶栏资源位真的读得出数
           （被目録/所持道具面板压着时，四项读数会因为「大块亮底」全部作废） */
        if (panelShown(f)) return false;
        return resProbe(f) >= 3;
    }

    /** 屏上有没有「所持道具」那排绿色页签：有就说明面板开着（这是面板独有的东西，不会误判） */
    static boolean panelShown(Bitmap f) {
        if (f == null) return false;
        return findTab(f, 0) != null || findTab(f, 1) != null || findTab(f, 2) != null;
    }

    /** 四项资源位能读出几个（只用来判断本丸干不干净，不写日志） */
    static int resProbe(Bitmap f) {
        int ok = 0;
        QUIET = true;
        try {
            for (int i = 0; i < 4; i++) if (readDigits(f, WIN_RES[i], false, "資源") != null) ok++;
        } finally {
            QUIET = false;
        }
        return ok;
    }

    /** 这个窗口是不是被亮白底盖住了（取平均亮度，>205 就当盖住了） */
    static boolean covered(Bitmap f, int[] baseWin) {
        int fw = f.getWidth(), fh = f.getHeight();
        int x0 = (int) ((long) baseWin[0] * fw / BASE_W), x1 = (int) ((long) baseWin[1] * fw / BASE_W);
        int y0 = (int) ((long) baseWin[2] * fh / BASE_H), y1 = (int) ((long) baseWin[3] * fh / BASE_H);
        if (x1 <= x0 || y1 <= y0) return false;
        int w = x1 - x0, h = y1 - y0;
        if (w > 4000) return false;
        int[] px = new int[w];
        long sum = 0;
        int n = 0;
        for (int y = 0; y < h; y += 2) {
            f.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x += 2) {
                int c = px[x];
                sum += (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
                n++;
            }
        }
        return n > 0 && sum / n > 205;
    }

    /** 关掉挡在屏幕上的面板：反复点右上角 ✕，直到顶栏资源位重新露出来 */
    static boolean closePanels(VdCore core) {
        for (int t = 0; t < 3; t++) {
            Bitmap f = grab(core);
            if (f == null) { log("✗ 收面板第 " + (t + 1) + " 次没拿到画面"); continue; }
            boolean clean = cleanHome(core, f);
            f.recycle();
            if (clean) return true;
            log("· 屏幕上有面板挡着，点右上角 ✕ 收一下（第 " + (t + 1) + " 次）");
            tapB(core, CLOSE_X, CLOSE_Y);
            sleep(900);
        }
        Bitmap f = grab(core);
        boolean ok = f != null && cleanHome(core, f);
        if (f != null) f.recycle();
        return ok;
    }

    static void stamp(Context c, String key) {
        sp(c).edit().putLong(key, System.currentTimeMillis()).apply();
    }

    static String joined(Context c, String[][] items) {
        StringBuilder sb = new StringBuilder();
        for (String[] it : items) {
            String v = val(c, it[0]);
            sb.append(it[1]).append(' ').append(v.isEmpty() ? "未采集" : v).append("   ");
        }
        return sb.toString().trim();
    }

    /** 判本丸：拿内置模板比一次，够分就是本丸 */

    /** 两帧有多不一样（粗采样，只用来判断"点了以后画面有没有动"） */
    static float frameDiff(Bitmap a, Bitmap b) {
        if (a == null || b == null) return 999f;
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) return 999f;
        int w = a.getWidth(), h = a.getHeight();
        int sum = 0, n = 0;
        for (int gy = 1; gy < 16; gy++) {
            int y = h * gy / 16;
            for (int gx = 1; gx < 36; gx++) {
                int x = w * gx / 36;
                int p1 = a.getPixel(x, y), p2 = b.getPixel(x, y);
                sum += Math.abs(((p1 >> 16) & 0xff) - ((p2 >> 16) & 0xff))
                        + Math.abs(((p1 >> 8) & 0xff) - ((p2 >> 8) & 0xff))
                        + Math.abs((p1 & 0xff) - (p2 & 0xff));
                n += 3;
            }
        }
        return n == 0 ? 0f : sum / (float) n;
    }

    /** 点一下再看画面有没有变化；没变化就重点一次，两次都没动算点偏/没生效 */
    /**
     * 拿一张「当前」的画面：先等虚拟屏吐新帧；画面静止不重绘时（比如本丸放着不动），
     * ImageReader 里那帧会一直停在旧画面，这时候改用 screencap 现抓一帧。
     */
    static Bitmap grab(VdCore core) {
        /* 一律先用 screencap 现抓一帧：ImageReader 里存的那帧可能已经是几秒前的旧画面，
           两条取图路径混用会出现「面板开没开」「页签在不在」跟真正读数对不上的情况 */
        Bitmap d = core.snapshotDirect();
        if (d != null && !d.isRecycled() && d.getWidth() > 0) return d;
        int f0 = core.frameCount();
        Bitmap b = core.snapshot();
        long t0 = System.currentTimeMillis();
        while (System.currentTimeMillis() - t0 < 900 && core.frameCount() == f0) sleep(70);
        if (core.frameCount() != f0) {
            if (b != null) b.recycle();
            return core.snapshot();
        }
        if (b != null) b.recycle();
        log("· screencap 没抓到、画面也没再重绘 → 这一下拿不到画面");
        return null;
    }

    static boolean tapAndChange(VdCore core, int bx, int by, String what) {
        Bitmap before = grab(core);
        try {
            for (int i = 0; i < 2; i++) {
                tapB(core, bx, by);
                sleep(i == 0 ? 1000 : 1200);
                Bitmap after = grab(core);
                float d = frameDiff(before, after);
                if (after != null) after.recycle();
                log("点了「" + what + "」画面变化 " + String.format(Locale.US, "%.1f", d)
                        + "（第 " + (i + 1) + " 次）");
                if (d >= 4f) return true;
                if (i == 0) log("  ↳ 画面没动，可能那一下没点准，再点一次");
            }
            return false;
        } finally {
            if (before != null) before.recycle();
        }
    }

    static boolean atHome(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) return false;
        try {
            List<Matcher.Tpl> tpls = new ArrayList<>();
            Context ctx = act;
            for (Matcher.Tpl t : Matcher.loadAll(ctx, null)) if (t.name.startsWith("本丸")) tpls.add(t);
            if (tpls.isEmpty()) { log("没有本丸模板"); return false; }
            List<Matcher.Hit> hits = Matcher.all(f, tpls, 2);
            for (Matcher.Hit h : hits) {
                if (h.score >= 0.70) {
                    log("认出本丸 " + String.format(Locale.US, "%.3f", h.score) + " @" + h.x + "," + h.y);
                    return true;
                }
            }
            log("本丸模板最好只 " + String.format(Locale.US, "%.3f", hits.isEmpty() ? 0 : hits.get(0).score));
            return false;
        } catch (Throwable e) {
            log("判本丸异常 " + e);
            return false;
        } finally {
            f.recycle();
        }
    }

    /* =======================  页面  ======================= */

    static float scale = 1f;

    /** dp→px：给需要跟其它页面（用 dp 排版）对齐的元素用 */
    static int dpLs(float d) {
        return act == null ? Math.round(d * 3f)
                : Math.round(d * act.getResources().getDisplayMetrics().density);
    }

    /** 浅色写死色值跟着主题切成深色版 */
    static int dpColor(int light) {
        return Theme.c(light);
    }

    static int sx(float px1440) {
        return (int) Math.round(px1440 * scale);
    }

    public static View page(Activity a) {
        act = a;
        scale = a.getResources().getDisplayMetrics().widthPixels / 1440f;
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        host = new LinearLayout(a);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setPadding(sx(30), sx(18), sx(30), sx(18));
        sv.addView(host);
        populate();
        return sv;
    }

    static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    static void populate() {
        if (host == null) return;
        Activity a = act;
        host.removeAllViews();

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(Theme.card, sx(18), 0, 0));
        card.setPadding(sx(54), sx(20), sx(54), sx(20));
        host.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        card.addView(header(a));
        /* 審神者那排和下面的「資源」卡之间空一行，两段信息拉开距离 */
        View gap = new View(a);
        card.addView(gap, lp(LinearLayout.LayoutParams.MATCH_PARENT, sx(26)));
        card.addView(section(a, "資源", K_TS_RES, RES));
        card.addView(section(a, "貨幣", K_TS_CUR, CUR));
        card.addView(section(a, "札", K_TS_CARD, CARD));
        card.addView(section(a, "補給", K_TS_SUP, SUP));
        /* 台账里所有数字统一用等宽数字（tnum）：资源/貨幣/札/補給的数值、審神者的 Lv、每张卡的「点検」时间。
           0~9 各占同宽，含「1」的行不会被压窄、也不会显得字更小；汉字不受影响（只影响数字字形） */
        tabular(host);
    }

    /* ==========  本丸内務 · 物品页：与台账共用同一份数据与排版  ========== */

    /** 中文关键字：日文原名之外，打中文也能搜到（钢 → 玉鋼、团子 → 仙人団子） */
    static final String[] ALIAS_KEYS = {"mokutan","tamahagane","reikyaku","toishi","koban","koshukin",
            "irai","teden","fuji","matsu","take","ume","shonin","hitokuchi","kasutera","makunouchi",
            "bar30","nehei_nami","nehei_jo","nehei_momiji"};
    static final String[] ALIAS_WORDS = {"炭 木材","玉钢 钢 铁矿","冷却 冷却材","砥石 磨刀石","小判 金币",
            "甲州金 金币","委托 依赖札 札","手传札 帮手 札","富士 御札 符","松 御札 符","竹 御札 符","梅 御札 符",
            "团子 丸子 甜点","团子 丸子","蛋糕 糕点","便当 弁当 饭","气力 气力条 条","糖 根兵糖","糖 根兵糖","糖 根兵糖"};

    static String aliasOf(String key) {
        for (int i = 0; i < ALIAS_KEYS.length; i++) if (ALIAS_KEYS[i].equals(key)) return ALIAS_WORDS[i];
        return "";
    }

    /** 任意位置包含即命中：日文名、中文关键字、内部键名都算，不要求从第一个字开始 */
    static boolean hit(String[] it, String q) {
        if (q == null || q.trim().isEmpty()) return true;
        String k = q.trim().toLowerCase(java.util.Locale.US);
        if (it[1].toLowerCase(java.util.Locale.US).contains(k)) return true;
        if (it[0].toLowerCase(java.util.Locale.US).contains(k)) return true;
        return aliasOf(it[0]).toLowerCase(java.util.Locale.US).contains(k);
    }

    static String[][] pickItems(String[][] items, String q) {
        List<String[]> out = new ArrayList<>();
        for (String[] it : items) if (hit(it, q)) out.add(it);
        return out.toArray(new String[0][]);
    }

    /** 四段整份物品填进给定容器：能带搜索词，命中不到数的段整段不占位置 */
    static int populateItems(Activity a, LinearLayout box, String filter) {
        adopt(a);
        box.removeAllViews();
        int n = 0;
        n += fillSection(a, box, "資源", RES, filter);
        n += fillSection(a, box, "貨幣", CUR, filter);
        n += fillSection(a, box, "札", CARD, filter);
        n += fillSection(a, box, "補給", SUP, filter);
        tabular(box);
        return n;
    }

    private static int fillSection(Activity a, LinearLayout box, String title, String[][] all, String filter) {
        String[][] sub = pickItems(all, filter);
        if (sub.length == 0) return 0;
        String cnt = sub.length == all.length
                ? sub.length + " 项"
                : sub.length + " / " + all.length + " 项";
        box.addView(section(a, title, cnt, sub));
        return sub.length;
    }

    /** 物品项数：带搜索词就是命中数，不带就是全部 */
    static int countItems(String filter) {
        return pickItems(RES, filter).length + pickItems(CUR, filter).length
                + pickItems(CARD, filter).length + pickItems(SUP, filter).length;
    }

    /** 页级那一个点検时间：四段里最新的一次，只留时分；一次都没读过返回空 */
    static String tsLatest(Activity a) {
        long t = Math.max(Math.max(ts(a, K_TS_RES), ts(a, K_TS_CUR)),
                Math.max(ts(a, K_TS_CARD), ts(a, K_TS_SUP)));
        if (t <= 0) return "";
        return new SimpleDateFormat("HH:mm", Locale.US).format(new Date(t));
    }

    /** 整棵视图树里的数字都改成等宽字形，一次搞定，不用逐个控件去设 */
    static void tabular(View v) {
        if (v instanceof TextView) {
            try { ((TextView) v).setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tabular(g.getChildAt(i));
        }
    }

    static View header(Activity a) {
        return header(a, () -> refresh(a), Ledger::populate);
    }

    /** 同一排页首（審神者 + 名字 + Lv + 眼睛 + 刷新）；刷新、重绘交给调用方决定，
        台账仍旧 refresh + populate，本丸内務交给它自己。 */
    static View header(Activity a, final Runnable onRefresh, final Runnable onRepaint) {
        return header(a, onRefresh, onRepaint, null);
    }

    /** 带「重置」的那一版：onReset 传 null 就不出按钮（台账页仍走上面那条，样式一点不变） */
    static View header(Activity a, final Runnable onRefresh, final Runnable onRepaint,
                       final Runnable onReset) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        /* 行高与台账行一致（96），整排按这一档居中，不再靠上下 padding 撑 */
        row.setPadding(0, 0, 0, 0);
        row.setLayoutParams(lp(LinearLayout.LayoutParams.MATCH_PARENT, sx(96)));

        TextView t = new TextView(a);
        String nm = sp(a).getString(K_NAME, "");
        String lv = sp(a).getString(K_LV, "");
        /* 名字：读到就按眼睛开关显示；还没读到时直接打 ***，并在刷新结束后弹一次提醒 */
        String shown = nm.isEmpty() || !showName ? "***" : nm;
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append("審神者 ");
        sb.setSpan(new ForegroundColorSpan(Theme.primaryD), 0, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        int n0 = sb.length();
        sb.append(shown);
        sb.setSpan(new ForegroundColorSpan(nm.isEmpty() ? Theme.disabled : Theme.title),
                n0, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), n0, sb.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        int l0 = sb.length();
        sb.append("  Lv ");
        sb.setSpan(new ForegroundColorSpan(Theme.primaryD), l0, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        int v0 = sb.length();
        sb.append(lv.isEmpty() ? "???" : lv);
        sb.setSpan(new ForegroundColorSpan(Theme.title), v0, sb.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), v0, sb.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        t.setText(sb);
        /* 字号 13sp；这一行后面还有眼睛、修改、刷新，绝不能加权重去抢宽度，
           否则「審神者 名字 Lv」的尾巴（Lv）会被裁掉。
           排版完成后按整排实测宽度逐档缩字（13→10），保证整行内容完整显示 */
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setSingleLine(true);
        row.addView(t);
        final boolean[] fitted = {false};
        t.addOnLayoutChangeListener((v, l, top, r, bt, ol, ot, or, ob) -> {
            if (fitted[0]) return;
            fitted[0] = true;
            row.post(() -> {
                try {
                    int avail = row.getWidth();
                    if (avail <= 0) { fitted[0] = false; return; }
                    float size = 13f;
                    while (size > 10f) {
                        float need = android.text.Layout.getDesiredWidth(t.getText(), t.getPaint());
                        int others = 0;
                        for (int i = 0; i < row.getChildCount(); i++) {
                            View c = row.getChildAt(i);
                            if (c == t || c.getVisibility() != View.VISIBLE) continue;
                            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) c.getLayoutParams();
                            others += c.getMeasuredWidth() + p.leftMargin + p.rightMargin;
                        }
                        if (others + need <= avail) break;
                        size -= 1f;
                        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
                        t.requestLayout();
                    }
                } catch (Throwable ignored) {}
            });
        });

        View eye = new EyeView(a);
        LinearLayout.LayoutParams elp = lp(sx(64), sx(64));
        elp.leftMargin = sx(28);
        eye.setLayoutParams(elp);
        press(eye, () -> {
            if (sp(a).getString(K_NAME, "").isEmpty()) {
                toast("審神者名暂时识别不到，点「刷新」会再试一次");
                return;
            }
            showName = !showName;
            onRepaint.run();
        });
        row.addView(eye);

        View sp0 = new View(a);
        row.addView(sp0, new LinearLayout.LayoutParams(0, 1, 1f));

        /* 刷新左边那颗「重置」：清空本丸内務已采集的全部数据，从头再采一次 */
        if (onReset != null) {
            TextView rs = refreshButton(a, onReset);
            rs.setText("重置");
            rs.setTextColor(Theme.sub);
            rs.setLayoutParams(lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            row.addView(rs);
            /* 用一个固定宽度的空档把两颗按钮隔开：不靠 margin，宽度写死一定生效 */
            View gapR = new View(a);
            row.addView(gapR, lp(sx(100), 1));   /* 约 28dp 的空档 */
        }

        TextView rf = refreshButton(a, onRefresh);
        rf.setText(scanning ? BUSY_TEXT : "刷新");
        if (scanning) rf.setAlpha(0.45f);
        rf.setLayoutParams(lp(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        row.addView(rf);
        return row;
    }

    /** 「刷新」按钮的唯一出处：页首那颗、本丸内務页级那颗都用这一个，
        保证两处永远一模一样（12sp 主色深字 + 淡粉底 + 1dp 淡粉描边 + 小圆角，宽高跟着字走） */
    static TextView refreshButton(Activity a, Runnable onRefresh) {
        TextView rf = new TextView(a);
        rf.setText("刷新");
        rf.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        rf.setTextColor(Theme.primaryD);
        rf.setGravity(Gravity.CENTER);
        rf.setIncludeFontPadding(false);
        rf.setPadding(dpLs(12), dpLs(5), dpLs(12), dpLs(5));
        rf.setBackground(round(Theme.soft, dpLs(9), Math.max(1, dpLs(1)), dpColor(0xFFF0DCE3)));
        if (onRefresh != null) press(rf, onRefresh);
        return rf;
    }

    static View section(Activity a, String title, String tsKey, String[][] items) {
        return buildSection(a, title, tsText(a, tsKey), items);
    }

    /** 段头不带点検时间：本丸内務的物品页整页只留页级一个时间 */
    static View section(Activity a, String title, String[][] items) {
        return buildSection(a, title, null, items);
    }

    static View buildSection(Activity a, String title, String tsLine, String[][] items) {
        LinearLayout wrap = new LinearLayout(a);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, sx(12), 0, 0);

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, sx(6), 0, sx(10));

        TextView t = new TextView(a);
        t.setText(title);
        /* 卡片左上角的分区名（資源/貨幣/札/補給）：13sp 粗体 */
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.title);
        head.addView(t);
        if (tsLine != null) {
            View sp0 = new View(a);
            head.addView(sp0, new LinearLayout.LayoutParams(0, 1, 1f));
            TextView ts = new TextView(a);
            ts.setText(tsLine);
            /* 点検时间参考实时状态页那条刷新时间（11sp）再降 2sp → 9sp 灰字 */
            ts.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9);
            ts.setTextColor(Theme.disabled);
            head.addView(ts);
        }
        wrap.addView(head);

        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(Theme.soft, sx(18), 0, 0));
        for (int i = 0; i < items.length; i++) {
            box.addView(row(a, items[i][0], items[i][1]));
            if (i < items.length - 1) {
                View d = new View(a);
                d.setBackgroundColor(Theme.line);
                box.addView(d, lp(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, sx(2))));
            }
        }
        wrap.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    static View row(Activity a, String key, String name) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(sx(6), 0, sx(70), 0);

        ImageView icon = new ImageView(a);
        /* 三组图标原图比例差得多（资源是横的、札是竖条），按组给不同高度，
           让每组看着差不多大，竖条札也不会显得缩水 */
        int ih = 48;
        for (String[] it : RES) if (it[0].equals(key)) ih = 48;
        for (String[] it : CUR) if (it[0].equals(key)) ih = 56;
        for (String[] it : CARD) if (it[0].equals(key)) ih = 66;
        for (String[] it : SUP) if (it[0].equals(key)) ih = 66;
        ih = sx(ih);
        int iw = sx(52);
        try (InputStream in = a.getAssets().open("ledger/icons/" + key + ".png")) {
            Bitmap bmp = BitmapFactory.decodeStream(in);
            icon.setImageBitmap(bmp);
            if (bmp != null && bmp.getHeight() > 0) {
                iw = Math.max(1, (int) Math.round(ih * bmp.getWidth() / (double) bmp.getHeight()));
            }
        } catch (Throwable ignored) {}
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setAdjustViewBounds(false);
        /* 图标放进固定宽度的槽里居中，各行名称就能从同一条竖线开始 */
        FrameLayout slot = new FrameLayout(a);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(iw, ih);
        ilp.gravity = Gravity.CENTER;
        slot.addView(icon, ilp);
        r.addView(slot, new LinearLayout.LayoutParams(sx(88), sx(72)));

        TextView nm = new TextView(a);
        nm.setText(name);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_PX, sx(44));
        nm.setTextColor(Theme.text);
        LinearLayout.LayoutParams nlp = lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.leftMargin = sx(22);
        nm.setLayoutParams(nlp);
        r.addView(nm);

        View sp0 = new View(a);
        r.addView(sp0, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView v = new TextView(a);
        String value = val(a, key);
        boolean na = NA.equals(value);
        v.setText(value.isEmpty() ? "未采集" : value);
        if (value.isEmpty() || na) {
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, sx(32));
            v.setTextColor(Theme.disabled);
        } else {
            v.setTextSize(TypedValue.COMPLEX_UNIT_PX, sx(48));
            v.setTypeface(null, Typeface.BOLD);
            v.setTextColor(Theme.title);
            /* 等宽数字：0~9 占同样宽度，含「1」（字形本来就窄）的行不会显得字更小、
               也不会因为位数里 1 的个数不同而整体宽度差一截，四行右对齐后看着一样大 */
            v.setFontFeatureSettings("tnum");
        }
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        r.addView(v);
        r.setLayoutParams(lp(LinearLayout.LayoutParams.MATCH_PARENT, sx(96)));

        /* 竖直对齐交给行的 CENTER_VERTICAL，不再手动补位移：
           之前按基线算墨迹中心会多减一截，整排图标都被顶到行上面去 */
        return r;
    }

    /**
     * 按键反馈：按下 45ms 缩到 0.88、压暗到 0.85，松手 110ms 弹回 1.0，不做光环、不回弹过冲。
     * 与「快捷选项」里那些按钮的反馈一致；只做视觉，不拦点击（返回 false 让 click 照常触发）。
     */
    static void press(final View v, final Runnable act) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    view.animate().cancel();
                    view.setPivotX(view.getWidth() / 2f);
                    view.setPivotY(view.getHeight() / 2f);
                    view.animate().scaleX(0.86f).scaleY(0.86f).alpha(0.78f)
                            .setDuration(40).start();
                    break;
                case android.view.MotionEvent.ACTION_UP:
                case android.view.MotionEvent.ACTION_CANCEL:
                    view.animate().cancel();
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(120)
                            .setInterpolator(new android.view.animation.DecelerateInterpolator())
                            .start();
                    break;
            }
            return false;
        });
        if (act == null) return;
        /* 动作延后 130ms 再执行：以前一点就立刻弹窗/立刻换文案，按钮在动画演完之前就被盖住，
           看着「按下去没反应」。先把压缩-回弹这一段演出来，再执行功能。 */
        final Runnable fire = act::run;
        v.setOnClickListener(view -> {
            view.removeCallbacks(fire);
            view.postDelayed(fire, 130);
        });
    }

    static android.graphics.drawable.GradientDrawable round(int color, int radius, int stroke, int strokeColor) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke > 0) g.setStroke(stroke, strokeColor);
        return g;
    }

    /** 名字读不到时提醒一次（同一次运行只弹一次，避免每次刷新都打扰） */
    static boolean nameWarned = false;

    static void warnName(Activity a) {
        if (nameWarned) return;
        nameWarned = true;
        try {
            new AlertDialog.Builder(a)
                    .setTitle("審神者名暂时识别不到")
                    .setMessage("顶栏名字这次没读准，先按 *** 显示。\n点「刷新」会再读一次；要是换了设备一直读不出来，多半是名字里有字库暂时没收录的字。")
                    .setPositiveButton("知道了", null)
                    .show();
        } catch (Throwable ignored) {}
    }

    static void toast(String s) {
        try { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
    }

    /** 眼睛：睁眼＝显示名字，眯眼＝遮住 */
    static class EyeView extends View {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Path path = new Path();

        EyeView(Context c) { super(c); }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            p.setColor(Theme.sub);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, h * 0.09f));
            path.reset();
            float cx = w / 2f, cy = h / 2f, rx = w * 0.42f, ry = h * 0.26f;
            path.moveTo(cx - rx, cy);
            path.quadTo(cx, cy - ry * 2, cx + rx, cy);
            path.quadTo(cx, cy + ry * 2, cx - rx, cy);
            c.drawPath(path, p);
            if (!showName) {
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, h * 0.16f, p);
                p.setStyle(Paint.Style.STROKE);
                c.drawLine(cx - rx, cy + ry, cx + rx, cy - ry, p);
            } else {
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(cx, cy, h * 0.16f, p);
            }
        }
    }
}
