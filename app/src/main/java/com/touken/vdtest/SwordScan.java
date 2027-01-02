package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;

import java.util.List;

/**
 * 「刀劍男士一覽」取数：读当前这一屏的刀名。
 *
 * 这一版只做「读一屏」：截一张整屏，交给 {@link SwordBook} 认刀名，一行一把返回。
 * 进页面的自动跳转、滑动翻屏、数值读取都还没接，所以读不到行时不动游戏界面，
 * 只把结果交回去让界面如实提示，绝不乱点。
 */
public class SwordScan {

    /** 一屏至少要有这么多行才认为停在「刀劍男士一覽」上 */
    private static final int MIN_ROWS = 2;

    /** 写后台日志（运行日志里带「[刀剑]」前缀，出问题直接搜这个） */
    static void log(String s) {
        try { VdService.detail("[刀剑] " + s); } catch (Throwable ignored) { }
    }

    /** 把这次认读用的整屏存一份，出问题时直接发这张图，这边能一模一样地复现 */
    static String lastShot = "";

    private static void saveShot(Bitmap f) { saveShot(f, "sword_screen.png"); }

    /** 存一张证据图：入口判断失败时也存，方便照着图核对点击位置 */
    private static void saveShot(Bitmap f, String name) {
        try {
            java.io.File dir = new java.io.File(VdCore.shotDir());
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, name);
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
                f.compress(Bitmap.CompressFormat.PNG, 100, fo);
            }
            if ("sword_screen.png".equals(name)) lastShot = out.getAbsolutePath();
            log("整屏已存 " + out.getAbsolutePath());
        } catch (Throwable e) {
            log("存图失败 " + e);
        }
    }

    public static boolean looksLikeList(List<SwordBook.Row> rows) {
        return rows != null && rows.size() >= MIN_ROWS;
    }

    /** Two frames count as the same picture when the sampled grayscale barely moves. */
    private static boolean same(Bitmap a, Bitmap b) {
        if (a == null || b == null) return false;
        int W = a.getWidth(), H = a.getHeight();
        if (W != b.getWidth() || H != b.getHeight()) return false;
        /* 只比「名字列」那一竖条：整屏比会被立绘呼吸动画、光效判定成一直在动，
           而列表是不是还在滑，看名字列最准 */
        int xa = (int) Math.round(W * 520 / 2772.0), xb = (int) Math.round(W * 880 / 2772.0);
        int step = 6;
        int[] pa = new int[W], pb = new int[W];
        long sum = 0;
        int n = 0;
        for (int y = 60; y < H; y += step) {
            a.getPixels(pa, 0, W, 0, y, W, 1);
            b.getPixels(pb, 0, W, 0, y, W, 1);
            for (int x = xa; x < xb; x += step) {
                int p = pa[x], q = pb[x];
                int ga = 77 * ((p >> 16) & 0xff) + 150 * ((p >> 8) & 0xff) + 29 * (p & 0xff);
                int gb = 77 * ((q >> 16) & 0xff) + 150 * ((q >> 8) & 0xff) + 29 * (q & 0xff);
                sum += Math.abs(ga - gb);
                n++;
            }
        }
        return n > 0 && sum / (double) n / 256.0 < 2.5;
    }

    /**
     * Take a frame that is not mid-scroll: compare two snapshots and retry while the list is still
     * moving. Reading a moving list anchors every row to the wrong pixels, which came out as
     * 1-digit garbage in the stat grid.
     */
    private static boolean sameTops(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length || a.length < 2) return false;
        for (int i = 0; i < a.length; i++) if (Math.abs(a[i] - b[i]) > 3) return false;
        return true;
    }

    private static Bitmap still(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) return null;
        int[] ta = SwordBook.segTops(f);
        for (int i = 0; i < 8; i++) {
            try { Thread.sleep(300); } catch (Throwable ignored) { }
            Bitmap g = core.snapshot();
            if (g == null) break;
            if (sameTops(ta, SwordBook.segTops(g))) { g.recycle(); return f; }
            log("列表还在动，重截 " + (i + 1));
            f.recycle();
            f = g;
            ta = SwordBook.segTops(g);
        }
        log("等了 2.4 秒还在动 → 用最后一帧读");
        return f;
    }

    /** 读当前屏；返回 null 表示截图这一步就失败了 */
    public static List<SwordBook.Row> readScreen(Context c, VdCore core) {
        return readScreen(c, core, false);
    }

    /** quiet=true 时不存整屏图（翻屏连续读的时候每屏都存会拖慢一万倍） */
    public static List<SwordBook.Row> readScreen(Context c, VdCore core, boolean quiet) {
        if (c == null || core == null) return null;
        long t0 = System.currentTimeMillis();
        SwordBook.load(c);
        log("模板已载入 " + SwordBook.ready());
        Bitmap f = still(core);
        if (f == null) {
            log("截屏失败：snapshot 返回 null");
            return null;
        }
        log("截屏 " + f.getWidth() + "x" + f.getHeight() + "（虚拟屏 " + core.curWidth() + "x"
                + core.curHeight() + "）");
        if (!quiet) saveShot(f);
        List<SwordBook.Row> rows = SwordBook.scan(f);
        f.recycle();
        log("扫描耗时 " + (System.currentTimeMillis() - t0) + "ms，认到 " + rows.size() + " 行");
        log(SwordBook.lastDetail);
        return rows;
    }

    /* ---------------- 翻屏读全册 + 极化两轮 ----------------
     * 「刀劍男士一覽」一屏只站 6 把，380 把要一百来屏，所以刷新得自己往下翻：
     * 每翻一次都读一屏，和上一屏比对取重叠，接不上或整屏重复就到底了。
     * 极化（極/初）行内小标量不出来，改成打开「絞り込み」分两轮各读一遍，
     * 第一轮点全部解除再点「極」，第二轮同样点「初」，读回来的行各打上标。
     * 点击坐标都是在这张 2772×1280 的虚拟屏上量出来的，按屏宽屏高等比换算。
     */

    /** 基准虚拟屏（量坐标用的那一套尺寸） */
    private static final int BW = 2772, BH = 1280;

    /* 絞り込み面板上各颗按钮的中心点（2772×1280 基准下的像素） */
    private static final float[] P_FILTER = {1767f, 168f};   /* 一览页顶部「絞込/並び」 */
    private static final float[] P_CLEAR  = {1812f, 270f};   /* 面板右上「全選択解除」 */
    private static final float[] P_KYOKU  = {897f, 800f};    /* 「極」 */
    private static final float[] P_HATSU  = {582f, 800f};    /* 「初」 */
    private static final float[] P_DECIDE = {1385f, 1138f};  /* 底部「決定」 */
    private static final float[] P_SWORD  = {109f, 319f};   /* 本丸左上「刀劍男士」斜标签实测 x0~218、y282~354，中心 (109,319)；只在模板没命中时兜底 */
    private static final float[] P_MENU   = {2676f, 64f};    /* 右上「目録」 */
    private static final float[] P_BACK   = {267f, 50f};     /* 一览页左上那颗返回箭头 */

    /** 翻屏进度回调（第几屏、累计多少把），给界面显示用 */
    public interface Prog { void step(int screens, int rows); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (Throwable ignored) { }
    }

    private static void tapP(VdCore core, float[] p) {
        core.tapAt(Math.round(p[0] * core.curWidth() / (float) BW),
                   Math.round(p[1] * core.curHeight() / (float) BH));
    }

    /** 往下翻：慢拖，松手速度低所以几乎没有惯性，落点可预期 */
    private static void swipePage(VdCore core) {
        /* 慢拖：先按住 700ms 再匀速走 36 步，合计约 1.85 秒走 0.46 屏高（约 3.5 行）。
           之前那版走得太快，松手还有惯性，一甩就滑过一整屏，中间的行既没被读到、
           也和上一屏接不上，最后两轮只凑出 165 把（持有 380）。 */
        int x = Math.round(0.55f * core.curWidth());
        int h = core.curHeight();
        core.dragAt(x, Math.round(0.86f * h), x, Math.round(0.40f * h), 700, 16, 40);
    }

    /** 往上翻回顶部：切筛选后列表本来会回顶，这一步是给「第一轮」兜底的 */
    private static void scrollTop(VdCore core) {
        int x = Math.round(0.55f * core.curWidth());
        int h = core.curHeight();
        for (int i = 0; i < 10; i++) {
            core.dragAt(x, Math.round(0.20f * h), x, Math.round(0.90f * h), 240, 14, 26);
            sleep(260);
        }
    }

    /** 一行的指纹：用来判「整屏没动」和「两屏重叠了几行」 */
    private static String key(SwordBook.Row r) {
        return (r.name == null ? "?" : r.name) + '/' + r.lv + '/' + r.hp + '/' + r.hpMax
                + '/' + r.ki + '/' + r.v[0] + '/' + r.v[7] + '/' + r.inj;
    }

    private static List<String> keys(List<SwordBook.Row> rows) {
        List<String> k = new java.util.ArrayList<>();
        for (SwordBook.Row r : rows) k.add(key(r));
        return k;
    }

    /** 上一屏的尾巴和新一屏的开头重合几行 */
    private static int overlap(List<String> prev, List<String> cur) {
        int max = Math.min(prev.size(), cur.size());
        for (int k = max; k > 0; k--) {
            boolean ok = true;
            for (int i = 0; i < k; i++) {
                if (!prev.get(prev.size() - k + i).equals(cur.get(i))) { ok = false; break; }
            }
            if (ok) return k;
        }
        return 0;
    }

    /**
     * 从当前这一屏往下一直读到列表底，返回整册。
     * 读完的判据是连续两屏内容完全一样（不设固定翻动次数）；整屏都落在上一屏里也算到底。
     */
    public static List<SwordBook.Row> scanAll(Context c, VdCore core, Prog prog) {
        List<SwordBook.Row> all = new java.util.ArrayList<>();
        List<String> prev = null;
        int[] prevTops = null;
        int stuck = 0;
        for (int s = 1; s <= 120; s++) {
            List<SwordBook.Row> rows = readScreen(c, core, true);
            /* 一屏读不到行不一定是到底：画面可能还在滑、或者刚好停在行与行的缝里。
               先等一会儿再读两次，三次都没有才算异常收手，别把后面上百把刀直接丢掉。 */
            for (int k = 0; k < 2 && (rows == null || rows.isEmpty()); k++) {
                log("第 " + s + " 屏没读到行，等 1 秒重读（" + (k + 1) + "/2）");
                sleep(1000);
                rows = readScreen(c, core, true);
            }
            if (rows == null) { log("第 " + s + " 屏截图失败，停"); break; }
            if (rows.isEmpty()) { log("第 " + s + " 屏连读三次都没行 → 停在这里"); break; }
            int[] tops = SwordBook.lastSegTops;
            List<String> sig = keys(rows);
            int fresh;
            if (prev == null) {
                all.addAll(rows);
                fresh = rows.size();
            } else {
                int ov = overlap(prev, sig);
                if (ov >= rows.size()) {
                    log("第 " + s + " 屏整屏都在上一屏里");
                    fresh = 0;
                } else {
                    all.addAll(rows.subList(ov, rows.size()));
                    fresh = rows.size() - ov;
                }
            }
            prev = sig;
            if (prog != null) prog.step(s, all.size());
            /* 到底 = 滑动之后名字段还是原地不动（没得滚了），或者连着两屏都没读到新行。
               单看名字序列会把「好几把同名同值的刀」当成没动，误判到底。 */
            if (sameTops(prevTops, tops) || fresh == 0) {
                if (++stuck >= 2) {
                    log("第 " + s + " 屏起滚不动了 → 到底，共 " + all.size() + " 把");
                    break;
                }
            } else stuck = 0;
            prevTops = tops;
            swipePage(core);
            sleep(700);
        }
        /* 顶部「所持刀劍 a/b」能读到的话，拿总数核一下：差太多就是没读全，立刻写在日志里 */
        if (SwordBook.lastHold > 0 && all.size() < SwordBook.lastHold - 3)
            log("注意：只读到 " + all.size() + " 把，游戏里持有一共 " + SwordBook.lastHold + " 把 → 这一轮没读全");
        return all;
    }

    /** 现在是不是站在「刀劍男士一覽」上：读顶部「所持刀劍 a/b」，读得到就是 */
    private static boolean inList(Context c, VdCore core) {
        /* 用台账那套「现抓一帧」：core.snapshot() 有时拿到的是几秒前的旧帧甚至黑帧，
           拿它去判「在不在一览」会把已经进到一览的画面判成不在 */
        Bitmap f = Ledger.grab(core);
        if (f == null) return false;
        SwordBook.load(c);
        SwordBook.readHold(f);
        int hold = SwordBook.lastHold;
        f.recycle();
        return hold > 0;
    }

    /** 点完按钮后别只看一眼：一览页要加载，等它一下，最多等 ms 毫秒，期间每 500ms 核一次 */
    private static boolean waitList(Context c, VdCore core, int ms) {
        for (int t = 0; t <= ms; t += 500) {
            if (inList(c, core)) return true;
            sleep(500);
        }
        return false;
    }

    /**
     * 站到「刀劍男士一覽」上：已经在一览就不动；不在就先点右侧「目録」退回本丸，
     * 再点左侧竖排的「刀劍男士」进去。和其他模块的入口是同一套。
     */
    /**
     * 点「刀劍男士」那颗按钮。这颗按钮在不同页面形态完全不同：
     * 本丸页是左上黑底斜标签（x0~218 / y282~354），組織図等内页是左侧深蓝竖块（x0~102 / y500~730）。
     * 模板只裁按钮本体、不含周围背景，命中后点模板框中心（必落在按钮内）。
     */
    private static boolean tapTagByTpl(Context c, VdCore core, List<Matcher.Tpl> tpls) {
        if (tpls == null || tpls.isEmpty()) return false;
        Bitmap f = Ledger.grab(core);
        if (f == null) return false;
        Matcher.Hit best = null;
        try {
            List<Matcher.Hit> hits = Matcher.allIn(f, tpls, 2, 0.0, 0.04, 0.42, 0.62);
            for (Matcher.Hit h : hits) if (h.score >= 0.78 && (best == null || h.score > best.score)) best = h;
        } catch (Throwable e) {
            log("模板匹配出错 " + e);
        }
        int bw = f.getWidth();
        f.recycle();
        if (best == null) return false;
        int cx = best.x + best.tw / 2, cy = best.y + best.th / 2;
        log("模板认出「" + best.name + "」分 " + String.format(java.util.Locale.US, "%.2f", best.score)
                + " 框 " + best.tw + "x" + best.th + " @(" + best.x + "," + best.y + ") → 点它中心 (" + cx + "," + cy + ")");
        core.tapAt(cx, cy);
        return true;
    }

    private static void tapTag(Context c, VdCore core, List<Matcher.Tpl> tpls) {
        if (!tapTagByTpl(c, core, tpls)) {
            Bitmap f = Ledger.grab(core);
            if (f != null) { saveShot(f, "sword_tag_missing.png"); f.recycle(); }
            log("模板没找到「刀劍男士」→ 不乱点（固定坐标在本丸会点进組織図，已弃用；画面已存 sword_tag_missing.png）");
        }
    }

    /** 认不出页面时把这一刻的判读结果写进日志：四种参照模板各自的分数、命中位置、顶部持有数 */
    private static void diagPage(Context c, VdCore core, String tag) {
        Bitmap f = Ledger.grab(core);
        if (f == null) { log("[" + tag + "] 抓帧失败"); return; }
        StringBuilder sb = new StringBuilder("[" + tag + "] 页面判读：");
        try {
            java.util.List<Matcher.Tpl> all = Matcher.loadAll(c, null);
            String[] keys = new String[]{"本丸", "組織図", "刀剑男士"};
            for (String k : keys) {
                java.util.List<Matcher.Tpl> ts = new java.util.ArrayList<>();
                for (Matcher.Tpl t : all) if (t.name.startsWith(k)) ts.add(t);
                if (ts.isEmpty()) { sb.append(k).append("=没模板 "); continue; }
                Matcher.Hit best = null;
                for (Matcher.Hit h : Matcher.allIn(f, ts, 2, 0.0, 0.04, 0.42, 0.80)) if (best == null || h.score > best.score) best = h;
                sb.append(k).append("=");
                if (best == null || best.score <= 0f) sb.append("未命中 ");
                else sb.append(String.format(java.util.Locale.US, "%.2f@%d,%d ", best.score, best.x, best.y));
            }
        } catch (Throwable e) { sb.append("模板比对出错 ").append(e).append(" "); }
        try {
            SwordBook.load(c);
            SwordBook.readHold(f);
            sb.append("持有数=").append(SwordBook.lastHold);
        } catch (Throwable e) { sb.append("持有数=读不出"); }
        saveShot(f, "diag_" + tag + ".png");
        f.recycle();
        log(sb.toString());
        /* 顺手把「目録」面板存一张下来：面板里那颗「刀劍男士」格是最稳的入口，
           要给它做模板就得有一张面板的整屏图 */
        try {
            tapP(core, P_MENU);
            sleep(1300);
            Bitmap pf = Ledger.grab(core);
            if (pf != null) { saveShot(pf, "panel.png"); pf.recycle(); log("「目録」面板整屏已存 panel.png"); }
        } catch (Throwable e) { log("存面板图出错 " + e); }
    }

    /** 当前停在「組織図」页（该页左侧那颗灰底竖块是它独有的标记） */
    private static boolean onOrgPage(Context c, VdCore core) {
        java.util.List<Matcher.Tpl> tpls = new java.util.ArrayList<>();
        try {
            for (Matcher.Tpl t : Matcher.loadAll(c, null)) if (t.name.startsWith("組織図")) tpls.add(t);
        } catch (Throwable e) { return false; }
        if (tpls.isEmpty()) return false;
        Bitmap f = Ledger.grab(core);
        if (f == null) return false;
        boolean on = false;
        try {
            for (Matcher.Hit h : Matcher.allIn(f, tpls, 2, 0.0, 0.04, 0.42, 0.80)) if (h.score >= 0.80) on = true;
        } catch (Throwable e) { }
        f.recycle();
        if (on) log("认出「組織図」页");
        return on;
    }

    private static boolean gotoList(Context c, VdCore core) {
        java.util.List<Matcher.Tpl> tagTpls = new java.util.ArrayList<>();
        try {
            for (Matcher.Tpl t : Matcher.loadAll(c, null)) if (t.name.startsWith("刀剑男士")) tagTpls.add(t);
        } catch (Throwable e) {
            log("载入「刀劍男士」模板失败 " + e);
        }
        /* ① 已经在一览：不跳转，直接读 */
        if (inList(c, core)) { log("入口①：已站在一览页，直接开始读"); return true; }

        boolean home = Ledger.atHome(core);
        /* ② 站在本丸：左侧那颗「刀劍男士」直接点进去，别去点目録
              （在本丸点目録会打开面板，反而把左边那排按钮盖住） */
        if (home) {
            log("入口②：不在一览、当前在本丸 → 点左上「刀劍男士」");
            tapTag(c, core, tagTpls);
            if (waitList(c, core, 7000)) { log("入口②：进到一览了"); return true; }
            /* 点了本丸左上那颗却停在「組織図」页：那页左侧竖排也有「刀劍男士」，就地点它进去。
               两块模板在各自页面的分差很大（本页 1.00 / 隔壁 0.48~0.53），所以不会串页。 */
            if (onOrgPage(c, core)) {
                log("入口②：停在組織図页 → 点该页左侧竖排那颗「刀劍男士」");
                tapTag(c, core, tagTpls);
                if (waitList(c, core, 10000)) { log("入口②：从組織図页进到一览了"); return true; }
            }
            diagPage(c, core, "入口②点完");
            log("入口②：本丸这条路没走通，降到入口③兜底");
        } else {
            log("入口③：既不在本丸也不在一览（面板开着或停在别的页）");
        }

        /* ③ 兜底：交给刷花那套「归位」——点右上目録，再用「目録本丸」小模板在面板里找出那颗
              绿色「本丸」格才点它，最后核一次本丸。以前踩过的坑都在这套里处理掉了：
              先点 ✕ 会打到位图上的「設定」齿轮；盲点死坐标会点到面板别处。
              ②失败也走这里。 */
        log("入口③：不在本丸 → 借用刷花那套「目録 → 面板里的本丸格」归位");
        boolean back = false;
        try {
            Flower.CTX = c;
            back = Flower.backToHome(core);
        } catch (Throwable e) {
            log("入口③：归位抛错 " + e);
        }
        if (back) {
            log("入口③：已回到本丸 → 点左上「刀劍男士」（一览要加载，最长等 10 秒）");
            tapTag(c, core, tagTpls);
            if (waitList(c, core, 10000)) { log("入口③：进到一览了"); return true; }
            if (onOrgPage(c, core)) {
                log("入口③：停在組織図页 → 点该页左侧竖排那颗「刀劍男士」");
                tapTag(c, core, tagTpls);
                if (waitList(c, core, 10000)) { log("入口③：从組織図页进到一览了"); return true; }
            }
            Bitmap after = Ledger.grab(core);
            if (after != null) {
                saveShot(after, "sword_after_tag.png");
                after.recycle();
                log("入口③：等 10 秒还没进到一览，画面已存 sword_after_tag.png，再点一次");
            }
            tapTag(c, core, tagTpls);
            if (waitList(c, core, 10000)) { log("入口③：第二次进去了"); return true; }
        } else {
            log("入口③：没能归位到本丸（游戏可能不在前台）");
        }
        /* 三条都走完了还不行：把这一刻的画面存下来，日志给出路径，照着图核对点击点 */
        Bitmap bad = Ledger.grab(core);
        if (bad != null) { saveShot(bad, "sword_entry_fail.png"); bad.recycle(); }
        diagPage(c, core, "入口③点完");
        log("入口③：兜底也没能进到一览 → 交给界面提示，不乱点");
        return false;
    }

    /** 打开面板 → 全部解除 → 点「極」或「初」→ 決定，然后整册读一轮 */
    private static List<SwordBook.Row> oneRound(Context c, VdCore core, boolean polar, Prog prog) {
        tapP(core, P_FILTER);
        sleep(900);
        tapP(core, P_CLEAR);                 /* 清掉上次留下的勾选，免得两轮混在一起 */
        sleep(600);
        tapP(core, polar ? P_KYOKU : P_HATSU);
        sleep(600);
        tapP(core, P_DECIDE);
        sleep(1500);
        List<SwordBook.Row> rows = scanAll(c, core, prog);
        for (SwordBook.Row r : rows) r.pol = polar ? 1 : 0;
        log((polar ? "極" : "初") + " 这一轮读到 " + rows.size() + " 把");
        return rows;
    }

    /** 读完退回本丸：点左上那颗返回箭头，确认真的离开了列表再收手 */
    private static void backToHonmaru(Context c, VdCore core) {
        for (int i = 0; i < 2; i++) {
            tapP(core, P_BACK);
            sleep(1300);
            if (!inList(c, core)) { log("读完已退回本丸"); return; }
            log("点了返回还停在列表，再点一次");
        }
        log("两次返回都没离开一览 → 停在原地，不继续乱点");
    }

    /**
     * 极化两轮读：先读「極」再读「初」，两轮行数相加就是整册。
     * 页面状态不对（不在一览、面板没关）时返回 null，交给界面如实提示。
     */
    public static List<SwordBook.Row> readAllPolar(Context c, VdCore core, Prog prog) {
        if (c == null || core == null) return null;
        SwordBook.load(c);
        if (!gotoList(c, core)) {
            log("没能站到「刀劍男士一覽」上，这一轮不读，也不乱点");
            return null;
        }
        try {
            scrollTop(core);                 /* 先回到第一屏，两个轮次都从顶开始 */
            List<SwordBook.Row> all = new java.util.ArrayList<>();
            List<SwordBook.Row> pol = oneRound(c, core, true, prog);
            if (!looksLikeList(pol)) {
                log("極 这一轮没读到行，停止（多半是页面不在一览或面板没关）");
                return null;
            }
            all.addAll(pol);
            scrollTop(core);
            List<SwordBook.Row> base = oneRound(c, core, false, prog);
            if (!looksLikeList(base)) {
                log("初 这一轮没读到行，先按極 这一轮的结果交回去");
                return all;
            }
            all.addAll(base);
            log("两轮合计 " + all.size() + " 把（極 " + pol.size() + " / 初 " + base.size() + "）");
            return all;
        } finally {
            backToHonmaru(c, core);          /* 不管读成没读成，收尾都退回本丸 */
        }
    }
}
