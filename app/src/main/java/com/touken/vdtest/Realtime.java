package com.touken.vdtest;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 实时状态：本丸左下角「状況」那张面板上的倒计时。
 *
 * 面板长这样（真机 2772×1280 实测）：
 *   左列 5 支部队：红牌「第一部隊」…「第五部隊」+ 状態（待機中 / 遠征中(11:40:42)）
 *   右上 手入部屋一~四（手入中(00:22:55) / 未使用）
 *   右中 内番中(19:33:12)
 *   右下 鍛錬所一~四（鍛刀中(00:19:46) / 待機中）
 *
 * 读法：只读括号里的 hh:mm:ss。
 *   倒计时结构固定 = 括号 + 两位 + 冒号 + 两位 + 冒号 + 两位 + 括号，
 *   所以先切出「字形块」，用两颗冒号（矮于正常字高）定位三段数字，各取两个，
 *   再逐字和随包的字形模板比形状（0.62 以下、或第一名第二名太接近，一律算读不出，绝不猜）。
 * 没有括号倒计时的行 = 待機中 / 未使用（空闲），不猜状态文字。
 * 全程只点「状況」页签和再点一次关掉，不点面板里的任何东西。
 */
public class Realtime {

    private static final int BASE_W = 2772, BASE_H = 1280;

    /** 本丸左下角竖排页签：「催物」409~620 / 「状況」642~844 / 「他」868~1068，宽度到 x≈118 */
    private static final double P_ST_X = 0.0213, P_ST_Y = 0.5805;

    /* 部队 5 行的状态带（红牌 x106~281，状態文字从 x≈262 起） */
    private static final int[] ARMY_Y = {64, 274, 484, 694, 904};
    private static final int[] ARMY_BAND_X = {395, 620};
    /* 手入部屋 4 行（値在右边面板里，x≈2160 起） */
    private static final int[][] ROOM_BAND = {
            {85, 132}, {145, 205}, {255, 315}, {370, 430}};
    private static final int[] ROOM_BAND_X = {2150, 2450};
    private static final int[][] ROOM_BAND_X_TRY = {{2150, 2450}, {2140, 2470}, {2160, 2440}};
    /* 内番 */
    private static final int[] NAIBAN_BAND_Y = {552, 604};
    private static final int[] NAIBAN_BAND_X = {2130, 2475};
    /* 鍛錬所 4 行（行距 60，牌高 38） */
    private static final int[][] TANREN_BAND = {
            {1022, 1072}, {1082, 1132}, {1142, 1192}, {1202, 1252}};
    private static final int[] TANREN_BAND_X = {2160, 2520};

    private static final String[] ARMY_NAME = {"第一部隊", "第二部隊", "第三部隊", "第四部隊", "第五部隊"};
    private static final String[] ROOM_NAME = {"手入部屋一", "手入部屋二", "手入部屋三", "手入部屋四"};
    private static final String[] TANREN_NAME = {"鍛錬所一", "鍛錬所二", "鍛錬所三", "鍛錬所四"};

    private static final String K_TS = "rt.ts";
    private static final String NA = "--:--:--";

    /* ---- 字形模板 ---- */
    private static double[][] unit;
    private static char[] cls;
    private static boolean tplOk;

    static void loadGlyph(Context c) {
        if (unit != null) return;
        char[] order = {'0', '1', '2', '3', '4', '5', '6', '7', '8', '9'};
        List<double[]> out = new ArrayList<>();
        List<Character> ok = new ArrayList<>();
        for (char ch : order) {
            try (InputStream in = c.getAssets().open("rt/d/" + ch + ".png")) {
                Bitmap b = BitmapFactory.decodeStream(in);
                int w = b.getWidth(), h = b.getHeight();
                int[] p = new int[w * h];
                b.getPixels(p, 0, w, 0, 0, w, h);
                int[] g = Matcher.gray(p, w, h);
                b.recycle();
                double[] v = vector(g, w, h);
                if (v != null) {
                    out.add(v);
                    ok.add(ch);
                }
            } catch (Throwable ignored) {
            }
        }
        unit = out.toArray(new double[0][]);
        char[] cc = new char[ok.size()];
        for (int i = 0; i < cc.length; i++) cc[i] = ok.get(i);
        cls = cc;
        tplOk = unit.length >= 10;
    }

    /** 字形（高归一到 32，宽度按原比例）→ 32x32 去均值单位向量 */
    private static double[] vector(int[] g, int w, int h) {
        if (w <= 0 || h <= 0) return null;
        int mn = 255, mx = 0;
        for (int i = 0; i < w * h; i++) {
            if (g[i] < mn) mn = g[i];
            if (g[i] > mx) mx = g[i];
        }
        if (mx - mn < 12) return null;
        double[] c = new double[1024];
        double nw = 32.0 / h;
        int tw = (int) Math.max(1, Math.round(w * nw));
        for (int y = 0; y < 32; y++) {
            /* 块平均（不是取最近像素）：字形缩小一点点时笔画粗细不同的问题会被磨平，
               实机截图里「内番中」那行字比部队行略粗，用最近像素采样相似度会掉到 0.3，块平均才稳 */
            int sy0 = (int) (y / nw);
            int sy1 = Math.min(h, Math.max(sy0 + 1, (int) ((y + 1) / nw) + 1));
            if (sy0 >= h) sy0 = h - 1;
            for (int x = 0; x < 32; x++) {
                if (x >= tw) {
                    c[y * 32 + x] = 0;          /* 右侧补零，不把窄字拉宽 */
                    continue;
                }
                int sx0 = (int) (x / nw);
                int sx1 = Math.min(w, Math.max(sx0 + 1, (int) ((x + 1) / nw) + 1));
                if (sx0 >= w) sx0 = w - 1;
                double sum = 0;
                int n = 0;
                for (int yy = sy0; yy < sy1; yy++)
                    for (int xx = sx0; xx < sx1; xx++) { sum += g[yy * w + xx]; n++; }
                c[y * 32 + x] = (sum / Math.max(1, n) - mn) / (mx - mn + 1e-6);
            }
        }
        return normalize(c);
    }

    private static double[] normalize(double[] c) {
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

    /* ======================= 读数 ======================= */

    private static final class Box {
        int x0, x1, y0, y1, w, h;
    }

    /** 一条横向亮块（一个字形块）；threshold 取 195：面板文字是近白色 */
    private static List<Box> runs(int[] g, int gw, int x0, int y0, int x1, int y1, int th) {
        List<Box> out = new ArrayList<>();
        x0 = Math.max(0, x0); y0 = Math.max(0, y0);
        x1 = Math.min(gw - 1, x1);
        int gh = g.length / gw;
        y1 = Math.min(gh - 1, y1);
        if (x1 <= x0 || y1 <= y0) return out;
        boolean[] col = new boolean[x1 - x0 + 1];
        for (int y = y0; y <= y1; y++) {
            int base = y * gw;
            for (int x = x0; x <= x1; x++) if (g[base + x] > th) col[x - x0] = true;
        }
        int start = -1;
        for (int i = 0; i <= col.length; i++) {
            boolean v = i < col.length && col[i];
            if (v && start < 0) start = i;
            if (!v && start >= 0) {
                Box b = new Box();
                b.x0 = x0 + start; b.x1 = x0 + i - 1;
                int top = -1, bot = -1;
                for (int y = y0; y <= y1; y++) {
                    int base = y * gw;
                    boolean any = false;
                    for (int x = b.x0; x <= b.x1; x++) if (g[base + x] > th) { any = true; break; }
                    if (any) { if (top < 0) top = y; bot = y; }
                }
                if (top >= 0) {
                    b.y0 = top; b.y1 = bot;
                    b.w = b.x1 - b.x0 + 1;
                    b.h = b.y1 - b.y0 + 1;
                    out.add(b);
                }
                start = -1;
            }
        }
        return out;
    }

    /**
     * 在一条带里读 hh:mm:ss。读不到（没有倒计时 / 字形不认识）返回 null。
     * 结构：两颗冒号（矮块）把数字分成 2/2/2 三段，最后一个是右括号。
     */
    private static String readClock(int[] g, int gw, int[] bandX, int[] bandY) {
        List<Box> bs = runs(g, gw, bandX[0], bandY[0], bandX[1], bandY[1], 195);
        if (bs.size() < 7) return null;
        List<Box> tall = new ArrayList<>(), colon = new ArrayList<>();
        for (Box b : bs) {
            if (b.h >= 22) tall.add(b);
            else if (b.h >= 12) colon.add(b);
        }
        if (colon.size() != 2 || tall.size() < 7) return null;
        int c1 = colon.get(0).x0, c2 = colon.get(1).x0;
        List<Box> ss = new ArrayList<>();
        for (Box b : tall) if (b.x0 > c2) ss.add(b);
        /* 最右边那个是右括号：比数字窄、又够高 */
        if (!ss.isEmpty()) {
            Box last = ss.get(ss.size() - 1);
            if (last.w <= 14 && last.h >= 26) ss.remove(ss.size() - 1);
        }
        List<Box> mm = new ArrayList<>(), hh = new ArrayList<>();
        for (Box b : tall) {
            if (b.x0 > c1 && b.x0 < c2) mm.add(b);
            else if (b.x0 <= c1) hh.add(b);
        }
        if (ss.size() != 2 || mm.size() != 2 || hh.size() < 2) return null;
        List<Box> digits = new ArrayList<>();
        digits.add(hh.get(hh.size() - 2));
        digits.add(hh.get(hh.size() - 1));
        digits.addAll(mm);
        digits.addAll(ss);
        String s = "";
        for (Box b : digits) {
            char ch = classify(g, gw, b);
            if (ch == 0) return null;
            if (s.length() == 2 || s.length() == 5) s += ":";
            s += ch;
        }
        return s;
    }

    /** 一个字形块 → 数字；认不准返回 0（绝不猜） */
    private static char classify(int[] g, int gw, Box b) {
        if (unit == null) return 0;
        int w = b.w, h = b.h;
        int[] sub = new int[w * h];
        for (int y = 0; y < h; y++) {
            int base = (b.y0 + y) * gw + b.x0;
            for (int x = 0; x < w; x++) sub[y * w + x] = g[base + x] > 195 ? 255 : 0;
        }
        double[] v = vector(sub, w, h);
        if (v == null) return 0;
        double best = -9, second = -9;
        int bi = -1;
        for (int i = 0; i < unit.length; i++) {
            double s = 0;
            double[] u = unit[i];
            for (int k = 0; k < 1024; k++) s += v[k] * u[k];
            if (s > best) { second = best; best = s; bi = i; }
            else if (s > second) second = s;
        }
        if (bi < 0 || best < 0.60 || best - second < 0.10) return 0;
        return cls[bi];
    }

    /** 面板在不在：看左列 5 张红牌（部队标签）有没有出现 */
    private static boolean isPanel(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        double kx = w / (double) BASE_W, ky = h / (double) BASE_H;
        int ok = 0;
        for (int cy : ARMY_Y) {
            int px = (int) Math.round(150 * kx), py = (int) Math.round(cy * ky);
            if (px < 0 || px >= w || py < 0 || py >= h) continue;
            int c = f.getPixel(px, py);
            int r = Color.red(c), gg = Color.green(c), b = Color.blue(c);
            if (r > 110 && r - gg > 45 && r - b > 45) ok++;
        }
        return ok >= 4;
    }

    private static int sx(Bitmap f, int baseX) {
        return (int) Math.round(baseX * f.getWidth() / (double) BASE_W);
    }

    private static int sy(Bitmap f, int baseY) {
        return (int) Math.round(baseY * f.getHeight() / (double) BASE_H);
    }

    private static int[] bandX(Bitmap f, int[] base) {
        return new int[]{sx(f, base[0]), sx(f, base[1])};
    }

    private static int[] bandY(Bitmap f, int[] base) {
        return new int[]{sy(f, base[0]), sy(f, base[1])};
    }

    /* ======================= 执行 ======================= */

    /**
     * 跑一次：点「状況」→ 读 14 行倒计时 → 再点一次关掉回本丸。
     * 只在认得出本丸时被调度器调用（本丸级任务）。
     */
    public static void run(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        loadGlyph(ctx);
        VdService.cardOpen("rt", "实时状态 · 本丸倒计时");
        VdService.cardLine("rt", "点左下角「状況」→ 读 部队 / 手入部屋 / 内番 / 鍛錬所 的倒计时");
        log(cb, "实时状态：点本丸左下角「状況」页签");
        if (!tplOk) log(cb, "  ↳ ⚠ 字形模板没加载全（assets/rt/d 少于 10 个），倒计时会读不出");

        int tx = (int) Math.round(P_ST_X * core.curWidth());
        int ty = (int) Math.round(P_ST_Y * core.curHeight());
        core.tapAt(tx, ty);
        sleep(1200);

        Bitmap f = core.snapshot();
        if (f == null) {
            log(cb, "  ↳ 抓不到画面 → 这次不读");
            card(cb, "抓不到画面，没读成");
            return;
        }
        if (!isPanel(f)) {
            log(cb, "  ↳ 没看到「状況」面板（5 张红牌没认到）→ 再点一次页签等 1 秒");
            f.recycle();
            core.tapAt(tx, ty);
            sleep(1000);
            f = core.snapshot();
            if (f == null || !isPanel(f)) {
                log(cb, "  ↳ 还是没打开 → 存图后收手，不再乱点");
                if (f != null) {
                    log(cb, "  ↳ 已存图：" + core.saveFrame(f, "状況面板没打开_"
                            + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
                    f.recycle();
                }
                close(core, tpls, cb);
                card(cb, "没打开「状況」面板，没读成");
                return;
            }
        }

        int gw = f.getWidth();
        int[] gray = Matcher.gray(f);
        String[] army = new String[5];
        int armyOn = 0;
        for (int i = 0; i < 5; i++) {
            int[] bx = bandX(f, ARMY_BAND_X);
            int[] by = {sy(f, ARMY_Y[i] - 26), sy(f, ARMY_Y[i] + 26)};
            army[i] = readClock(gray, gw, bx, by);
            if (army[i] != null) armyOn++;
        }
        String[] room = new String[4];
        int roomOn = 0;
        for (int i = 0; i < 4; i++) {
            String got = null;
            for (int[] bx0 : ROOM_BAND_X_TRY) {
                got = readClock(gray, gw, bandX(f, bx0), bandY(f, ROOM_BAND[i]));
                if (got != null) break;
            }
            room[i] = got;
            if (got != null) roomOn++;
        }
        String naiban = readClock(gray, gw, bandX(f, NAIBAN_BAND_X), bandY(f, NAIBAN_BAND_Y));
        String[] tanren = new String[4];
        int tanrenOn = 0;
        for (int i = 0; i < 4; i++) {
            tanren[i] = readClock(gray, gw, bandX(f, TANREN_BAND_X), bandY(f, TANREN_BAND[i]));
            if (tanren[i] != null) tanrenOn++;
        }

        for (int i = 0; i < 5; i++) log(cb, "  ↳ " + ARMY_NAME[i] + "：" + (army[i] == null ? "待機中" : "遠征/出陣中 " + army[i]));
        for (int i = 0; i < 4; i++) log(cb, "  ↳ " + ROOM_NAME[i] + "：" + (room[i] == null ? "未使用" : "手入中 " + room[i]));
        log(cb, "  ↳ 内番：" + (naiban == null ? "空闲" : "内番中 " + naiban));
        for (int i = 0; i < 4; i++) log(cb, "  ↳ " + TANREN_NAME[i] + "：" + (tanren[i] == null ? "待機中" : "鍛刀中 " + tanren[i]));

        if (armyOn + roomOn + tanrenOn + (naiban == null ? 0 : 1) == 0) {
            log(cb, "  ↳ 一行倒计时都没读出来（可能本丸真的全空闲，也可能读数失效）→ 存图");
            log(cb, "  ↳ 已存图：" + core.saveFrame(f, "状況全空_"
                    + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
        }
        f.recycle();

        /* 落盘：值 + 这一轮的点検时间 */
        SharedPreferences.Editor e = Ledger.sp(ctx).edit();
        SimpleDateFormat hh = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        String now = hh.format(new Date());
        for (int i = 0; i < 5; i++) e.putString("rt.v.a" + (i + 1), army[i] == null ? "" : army[i]);
        for (int i = 0; i < 4; i++) e.putString("rt.v.h" + (i + 1), room[i] == null ? "" : room[i]);
        e.putString("rt.v.nb", naiban == null ? "" : naiban);
        for (int i = 0; i < 4; i++) e.putString("rt.v.t" + (i + 1), tanren[i] == null ? "" : tanren[i]);
        e.putString(K_TS, now);
        e.apply();
        card(cb, "点検 " + now + "：部队 " + armyOn + "/5 有倒计时 · 手入 " + roomOn + "/4 · 鍛錬 "
                + tanrenOn + "/4" + (naiban == null ? "" : " · 内番进行中"));
        refreshPage();

        log(cb, "实时状态：读完 → 再点一次「状況」关掉回本丸");
        close(core, tpls, cb);
    }

    /** 再点一次「状況」把面板关掉，认到本丸就算成功；最多试 3 次 */
    private static void close(VdCore core, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        int tx = (int) Math.round(P_ST_X * core.curWidth());
        int ty = (int) Math.round(P_ST_Y * core.curHeight());
        for (int i = 0; i < 3; i++) {
            core.tapAt(tx, ty);
            sleep(900);
            Bitmap f = core.snapshot();
            if (f == null) continue;
            boolean home = isHome(f, tpls);
            f.recycle();
            if (home) {
                log(cb, "  ↳ 面板已关掉，回到本丸");
                return;
            }
            log(cb, "  ↳ 面板还在 → 再点一次（第 " + (i + 2) + " 次）");
        }
        log(cb, "  ↳ ⚠ 点了 3 次还没关掉 → 不硬点别的坐标，交回主流程归位处理");
    }

    private static boolean isHome(Bitmap f, List<Matcher.Tpl> tpls) {
        List<Matcher.Tpl> h = new ArrayList<>();
        if (tpls != null) for (Matcher.Tpl t : tpls) if ("本丸".equals(t.name)) h.add(t);
        if (h.isEmpty()) return false;
        Matcher.Hit best = null;
        for (Matcher.Hit x : Matcher.all(f, h, 1)) if (best == null || x.score > best.score) best = x;
        return best != null && best.score >= 0.60;
    }

    private static void log(Pilot.Cb cb, String s) {
        if (cb != null) cb.log(s);
    }

    private static void card(Pilot.Cb cb, String line) {
        VdService.cardLine("rt", line);
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    /* ======================= 界面 ======================= */

    private static Activity act;
    private static LinearLayout host;
    private static float scale = 1f;

    private static int dp(float v) {
        return Math.round(v * scale);
    }

    public static View page(Activity a) {
        act = a;
        scale = a.getResources().getDisplayMetrics().widthPixels / 1440f;
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        host = new LinearLayout(a);
        host.setOrientation(LinearLayout.VERTICAL);
        host.setPadding(dp(30), dp(18), dp(30), dp(18));
        sv.addView(host);
        populate();
        return sv;
    }

    public static void refreshPage() {
        if (host == null || act == null) return;
        act.runOnUiThread(Realtime::populate);
    }

    static void populate() {
        if (host == null || act == null) return;
        Activity a = act;
        host.removeAllViews();

        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(Theme.card, dp(18)));
        card.setPadding(dp(54), dp(20), dp(54), dp(20));
        host.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout head = new LinearLayout(a);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(a);
        t.setText("本丸倒计时");
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(44));
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.title);
        head.addView(t);
        View sp = new View(a);
        head.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));
        TextView ts = new TextView(a);
        String tm = Ledger.sp(a).getString(K_TS, "");
        ts.setText(tm.isEmpty() ? "点検 未采集" : ("点検 " + tm));
        ts.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(29));
        ts.setTextColor(Theme.sub);
        ts.setFontFeatureSettings("tnum");
        head.addView(ts);
        card.addView(head, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < 5; i++) card.addView(row(a, ARMY_NAME[i], armyState(i), "rt.v.a" + (i + 1)));
        card.addView(gap(a));
        for (int i = 0; i < 4; i++) card.addView(row(a, ROOM_NAME[i], roomState(i), "rt.v.h" + (i + 1)));
        card.addView(gap(a));
        card.addView(row(a, "内番", "空闲", "rt.v.nb"));
        card.addView(gap(a));
        for (int i = 0; i < 4; i++) card.addView(row(a, TANREN_NAME[i], "待機中", "rt.v.t" + (i + 1)));

        TextView note = new TextView(a);
        note.setText("点本丸左下角「状況」，读上面这些倒计时（剩余 hh:mm:ss）；读完自动关掉面板回本丸。"
                + "没有倒计时的行显示待機中 / 空闲。");
        note.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(28));
        note.setTextColor(Theme.sub);
        note.setLineSpacing(dp(6), 1f);
        note.setPadding(0, dp(14), 0, 0);
        card.addView(note);

        tabular(host);
    }

    private static String armyState(int i) {
        String v = Ledger.sp(act).getString("rt.v.a" + (i + 1), "");
        return v.isEmpty() ? "待機中" : "遠征/出陣中";
    }

    private static String roomState(int i) {
        String v = Ledger.sp(act).getString("rt.v.h" + (i + 1), "");
        return v.isEmpty() ? "未使用" : "手入中";
    }

    private static View gap(Activity a) {
        View v = new View(a);
        v.setBackground(round(Theme.line, 0));
        v.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(2))));
        LinearLayout wrap = new LinearLayout(a);
        wrap.setPadding(0, dp(10), 0, dp(10));
        wrap.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(2))));
        return wrap;
    }

    private static View row(Activity a, String name, String state, String key) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, 0, 0, 0);
        r.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(84)));

        TextView nm = new TextView(a);
        nm.setText(name);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(40));
        nm.setTextColor(Theme.text);
        r.addView(nm);

        View sp = new View(a);
        r.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        TextView st = new TextView(a);
        st.setText(state);
        st.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(28));
        st.setTextColor(Theme.sub);
        st.setPadding(0, 0, dp(28), 0);
        r.addView(st);

        String v = Ledger.sp(a).getString(key, "");
        TextView vl = new TextView(a);
        boolean on = !v.isEmpty();
        vl.setText(on ? v : NA);
        vl.setTextSize(TypedValue.COMPLEX_UNIT_PX, dp(on ? 44 : 36));
        vl.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        vl.setTextColor(on ? Theme.title : Theme.disabled);
        vl.setGravity(Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        vl.setFontFeatureSettings("tnum");
        vl.setMinWidth(dp(150));
        r.addView(vl);
        return r;
    }

    private static GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(r);
        return g;
    }

    private static void tabular(View v) {
        if (v instanceof TextView) {
            try { ((TextView) v).setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) tabular(g.getChildAt(i));
        }
    }
}
