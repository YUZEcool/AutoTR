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
            if (!VdCore.DBG_ON) return;
            java.io.File dir = new java.io.File(VdCore.swordDir());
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
        SwordBook.scrollP(f);          /* 顺带量一下右侧滚动条，0=在顶 1=到底 */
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

    /** 往下翻：慢拖，到位后先按住不放、停稳了再抬手，落点可预期、没有惯性 */
    private static final float H_REF = 1280f;

    /** 上一屏各个名字段的起点之间的典型行距 */
    private static int rowH(int[] tops) {
        if (tops == null || tops.length < 2) return 0;
        int[] d = new int[tops.length - 1];
        for (int i = 0; i < d.length; i++) d[i] = tops[i + 1] - tops[i];
        java.util.Arrays.sort(d);
        return d[d.length / 2];
    }

    private static void swipePage(VdCore core) { swipePage(core, 1f); }

    private static void swipePage(VdCore core, float factor) {
        /* 慢拖 24 步 × 45ms（约 1.1 秒）走 0.46 屏高（约 3 行），
           到终点先按住 500ms 再抬手 —— 手指是停着抬起来的，松手速度≈0，
           列表不会因为惯性再滑一段。这样每屏都停在同一个落点，行能和上一屏对上，
           判重叠、判到底、去重都靠得住。 */
        int x = Math.round(0.55f * core.curWidth());
        int h = core.curHeight();
        /* 距离用 swipePx（按实测滚动量实时校准），没校准过就用 0.46 屏高。
           起点固定在 0.88 屏高处，保证往下拖的距离不够时也还在列表里。 */
        int px = swipePx > 0 ? Math.round(swipePx * h / H_REF) : Math.round(0.41f * h);  /* = 3 行 */
        px = Math.round(px * factor);
        int cap = Math.round(0.50f * h);
        if (px > cap) px = cap;
        if (px < Math.round(0.18f * h)) px = Math.round(0.18f * h);
        int y1 = Math.round(0.88f * h);
        int y2 = y1 - px;
        if (y2 < Math.round(0.20f * h)) y2 = Math.round(0.20f * h);
        core.dragAtHold(x, y1, x, y2, 200, 24, 45, 500);
    }

    /** 往上翻回顶部：切筛选后列表本来会回顶，这一步是给「第一轮」兜底的 */
    /** 往回滑一小段：补读漏掉的行。手指从上往下拖，内容就往下挪，露出更早的几行。 */
    private static void scrollBack(VdCore core) {
        int px = swipePx > 0 ? Math.round(swipePx * 0.65f) : Math.round(H_REF * 0.28f);
        int x = BW / 2;
        core.dragAtHold(x, Math.round(H_REF * 0.34f), x, Math.round(H_REF * 0.34f) + px,
                1100, 18, 30, 320);
    }

    private static void scrollTop(VdCore core) {
        int x = Math.round(0.55f * core.curWidth());
        int h = core.curHeight();
        for (int i = 0; i < 10; i++) {
            core.dragAtHold(x, Math.round(0.20f * h), x, Math.round(0.90f * h), 150, 16, 30, 350);
            sleep(200);
        }
    }

    /** 一行的指纹：用来判「整屏没动」和「两屏重叠了几行」 */
    /**
     跨屏对缝只认刀名：以前把 Lv/生存/气力/两格属性也编进去，只要哪一次有一格没读到，
     整排就对不上，于是每一屏都被当成全新内容加进去（380 只能读出 497）。
     数值读漏是常事，名字认得就说明是同一把。
     */
    /**
     * 一行刀的身份。光用刀名不够 —— 藤四郎一家一屏能站六把同名的，
     * 名字对缝时它们全会撞成同一把，新行就被当成重叠吞掉（初轮少几十把就是这么来的）。
     * 所以名字后面再拼一段数值指纹：等级、乱舞、生存、気力和八格属性，
     * 只有名字一样且读到的数也一样才判为同一把。没读到数的格子留空、不参与比较。
     */
    private static String key(SwordBook.Row r) {
        StringBuilder sb = new StringBuilder(r.name == null ? "?" : r.name);
        if (r.lv >= 0) sb.append('|').append(r.lv);
        if (r.rp >= 0) sb.append('/').append(r.rp);
        if (r.hp >= 0) sb.append('|').append(r.hp).append('-').append(r.hpMax);
        if (r.ki >= 0) sb.append('|').append(r.ki).append('-').append(r.kiMax);
        sb.append('|');
        for (int i = 0; i < 8; i++) sb.append(r.v[i] < 0 ? "" : r.v[i]).append(',');
        return sb.toString();
    }

    private static List<String> keys(List<SwordBook.Row> rows) {
        List<String> k = new java.util.ArrayList<>();
        for (SwordBook.Row r : rows) k.add(key(r));
        return k;
    }

    /** 上一屏的尾巴和新一屏的开头重合几行 */
    /**
     两屏按「名字段的 y 位置」做配准：返回 {dy, 命中行数, 与上一屏尾部连续重合的行数}。
     列表每滚一次，行位置会整体上移若干个像素；用位置配准能精确知道滚了多少、重了几行，
     不依赖读数（读数一漏就整排对不上，是 497 那个数的来源）。
     */
    private static int[] alignTops(int[] prev, int[] cur) {
        int[] out = {-1, 0, 0};
        if (prev == null || cur == null || prev.length == 0 || cur.length == 0) return out;
        int bestDy = -1, bestHit = 0;
        for (int i = 0; i < prev.length; i++) {
            for (int j = 0; j < cur.length; j++) {
                int dy = prev[i] - cur[j];
                int hit = 0;
                for (int a = 0; a < prev.length; a++) {
                    int want = prev[a] - dy;
                    for (int b = 0; b < cur.length; b++) {
                        if (Math.abs(cur[b] - want) <= 4) { hit++; break; }
                    }
                }
                if (hit > bestHit) { bestHit = hit; bestDy = dy; }
            }
        }
        if (bestHit < 2 || bestDy <= 0) return out;
        /* 从上一屏尾部往前数，有连续多少行能在这一屏里找到对应位置 */
        int ov = 0;
        for (int a = prev.length - 1; a >= 0; a--) {
            int want = prev[a] - bestDy;
            boolean found = false;
            for (int b = 0; b < cur.length; b++) {
                if (Math.abs(cur[b] - want) <= 4) { found = true; break; }
            }
            if (!found) break;
            ov++;
        }
        out[0] = bestDy;
        out[1] = bestHit;
        out[2] = ov;
        return out;
    }

    /** 每次翻屏滚多远（像素，按当前屏高实时改）：按实测的滚动量校准，让它稳定地滚约三行 */
    private static int swipePx = -1;

    /** 上一轮扫描里已经收进槽位的行；拼接中途出错时留着，别整轮白读 */
    private static List<SwordBook.Row> lastPartial = new java.util.ArrayList<>();

    /**
     * 给某个重叠行数打分：数值全对上 +3、名字对上 +2、有一边没认出来 -1、名字都不一样直接判死。
     * 光认名字不行 —— 未识别行（"?"）两边都有，k 越大越容易靠它蒙对，结果把真实的新行吞掉；
     * 所以未识别只当弱证据，不能当证据用。
     */
    private static int ovScore(List<String> prev, List<String> cur, int k) {
        int sc = 0;
        for (int i = 0; i < k; i++) {
            String a = prev.get(prev.size() - k + i), b = cur.get(i);
            if (a.equals(b)) { sc += 3; continue; }
            if (nameOf(a).equals("?") || nameOf(b).equals("?")) { sc -= 1; continue; }
            String nb = nameOf(b);
            if (!nameOf(a).equals(nb)) return -1000;
            /* 極轮一把一个名字，同名就是同一把，直接算对上；
               初轮有同名刀（藤四郎一家），这时必须数值也对上才算同一把，
               否则同一屏里的两把同名刀会被当成一把吞掉。 */
            if (countName(cur, k, nb) > 1) return -1000;
            sc += 2;
        }
        return sc;
    }

    /** 这一屏前 n 行里叫这个名字的有几行 */
    private static int countName(List<String> list, int n, String name) {
        int c = 0;
        for (int i = 0; i < n && i < list.size(); i++) if (nameOf(list.get(i)).equals(name)) c++;
        return c;
    }

    /**
     * 求重叠行数。guess ≥ 0 时（滚动条已经能换算前进行数了）只在 guess 上下两行内挑，
     * 避免「k 越大越容易被未识别行蒙对」；拿不到 guess 时退回从大到小找完全对得上的那个。
     */
    private static int overlap(List<String> prev, List<String> cur, int guess) {
        int max = Math.min(prev.size(), cur.size());
        if (guess >= 0) {
            int lo = Math.max(0, guess - 2), hi = Math.min(max, guess + 2);
            int bestK = Math.max(0, Math.min(max, guess)), bestSc = -99999;
            for (int k = lo; k <= hi; k++) {
                int sc = ovScore(prev, cur, k);
                if (sc > bestSc || (sc == bestSc && k > bestK)) { bestSc = sc; bestK = k; }
            }
            return bestK;
        }
        for (int k = max; k > 0; k--) {
            int sc = ovScore(prev, cur, k);
            if (sc >= 2 * k) return k;          /* 每一行都是实打实对上的才算 */
            if (k <= 2 && sc >= k) return k;    /* 只重叠一两行时放宽一点 */
        }
        return 0;
    }

    /** 从身份串里取出刀名部分（身份 = 刀名 + 数值指纹） */
    private static String nameOf(String k) {
        int i = k.indexOf('|');
        return i < 0 ? k : k.substring(0, i);
    }

    /** 两屏之间「这一屏第一行 = 上一屏第一行 + shift」的那个 shift，用名字序列对缝定 */
    private static int bestShift(List<String> prev, List<String> cur, int pred) {
        int ps = prev == null ? 0 : prev.size();
        int cs = cur == null ? 0 : cur.size();
        if (ps == 0 || cs == 0) return pred > 0 ? pred : 1;
        /* 下界必须保证 k = ps - shift ≤ cs：否则取 cur 会越界，0.739 就崩在这里。 */
        int lo = Math.max(1, ps - cs), hi = Math.min(ps, cs);
        if (hi < lo) return pred > 0 ? pred : Math.max(1, ps - cs);
        if (pred > 0) {
            /* 下界只能往上抬、不能把上面那条 ps-cs 的约束冲掉，否则 k>cs 又要越界 */
            lo = Math.max(lo, pred - 2);
            hi = Math.min(hi, pred + 2);
        }
        int bestShift = -1, bestSc = -99999, bestSolid = 0;
        for (int sh = lo; sh <= hi; sh++) {
            int k = ps - sh;                 /* 重叠行数 */
            if (k < 0) continue;
            int sc = 0, solid = 0;
            boolean dead = false;
            for (int i = 0; i < k; i++) {
                String a = nameOf(prev.get(ps - k + i)), b = nameOf(cur.get(i));
                if (a.equals(b) && !"?".equals(a)) { sc += 3; solid++; continue; }
                if ("?".equals(a) || "?".equals(b)) { sc -= 1; continue; }
                dead = true; break;
            }
            if (dead) continue;
            if (solid == 0) continue;        /* 全靠未识别行对上 = 不算证据 */
            int cand = sc + (pred > 0 && Math.abs(sh - pred) <= 1 ? 2 : 0);
            if (cand > bestSc) { bestSc = cand; bestShift = sh; bestSolid = solid; }
        }
        if (bestShift > 0 && bestSolid >= 1) return bestShift;
        return pred > 0 ? pred : 1;
    }

    /** 往行号槽位里填一行；同一行被读到两次时，各自没认出来的字段互相补 */
    private static void putRow(java.util.TreeMap<Integer, SwordBook.Row> slot,
                               java.util.TreeMap<Integer, String> names,
                               int rowno, SwordBook.Row r) {
        SwordBook.Row old = slot.get(rowno);
        if (old == null) {
            slot.put(rowno, r);
            names.put(rowno, r.name == null ? "?" : r.name);
            return;
        }
        /* 同一个行号上来了一把别的刀：说明这一屏的行号算偏了。宁可多留一行，也不把已有的刀挤掉。 */
        if (old.name != null && r.name != null && !old.name.equals(r.name)) {
            int spare = slot.lastKey() + 1;
            if (spare <= rowno) spare = rowno + 1;
            slot.put(spare, r);
            names.put(spare, r.name);
            log("行号 " + rowno + " 上原本是「" + old.name + "」，这次读到「" + r.name
                    + "」→ 判为行号算偏，另存到 " + spare);
            return;
        }
        if (old.lv < 0 && r.lv >= 0) old.lv = r.lv;
        if (old.rp < 0 && r.rp >= 0) old.rp = r.rp;
        if (old.hp < 0 && r.hp >= 0) { old.hp = r.hp; old.hpMax = r.hpMax; }
        if (old.ki < 0 && r.ki >= 0) { old.ki = r.ki; old.kiMax = r.kiMax; }
        for (int i = 0; i < 8; i++) if (old.v[i] < 0 && r.v[i] >= 0) old.v[i] = r.v[i];
        if (old.inj < 0 && r.inj >= 0) old.inj = r.inj;
    }

    /**
     * 从当前这一屏往下一直读到列表底，返回整册。
     *
     * 去重不靠「这一屏比上一屏新几行」的单点推断，而是给每一行编一个绝对行号：
     *   行号 = 上一屏第一行的行号 + shift，shift 由滚动条进度换算（主）+ 名字序列对缝（校准）。
     * 行号相同就是同一行 —— 重复的那几行自动合并，不会多认；
     * 行号跳号就是中间漏了行 —— 立刻能发现，往回滑一小段补读，不会少认。
     * 第一次读到的字段是「—」、第二次读到了，两边互补，顺带把「—」也减少一批。
     */
    /* 数值越界的项一律作废，不让它冒充读数 */
    private static void sanitize(SwordBook.Row r) {
        if (r.hpMax < 1 || r.hpMax > 250) { r.hpMax = -1; r.hp = -1; }
        if (r.hp < 0 || (r.hpMax > 0 && r.hp > r.hpMax)) { r.hp = -1; }
        if (r.ki < 0 || r.ki > 100) r.ki = -1;
        if (r.kiMax != -1 && (r.kiMax < 1 || r.kiMax > 100)) r.ki = r.kiMax = -1;
        if (r.lv < 1 || r.lv > 199) r.lv = -1;
        if (r.rp < 0 || r.rp > 10) r.rp = -1;
        for (int i = 0; i < 8; i++) if (r.v[i] < 0 || r.v[i] > 200) r.v[i] = -1;
    }

    /* 这一段到底是不是一行真的刀：没认出名字的，必须数值站得住才算，
       否则就是从滚动中/空白处/边框上切下来的碎片 —— 它们正是"未识别"那些条目和多数重复的来源。 */
    private static boolean looksReal(SwordBook.Row r) {
        if (r.name != null) return true;
        if (r.hpMax < 10 || r.hp < 0 || r.hp > r.hpMax) return false;
        if (r.lv < 1 || r.lv > 199) return false;
        int ok = 0;
        for (int i = 0; i < 8; i++) if (r.v[i] >= 10 && r.v[i] <= 200) ok++;
        return ok >= 5;
    }

    /* 一行的身份 = 内容指纹（刀名 + 已读到的数值）。绝对行号那套一旦位移判错，
       同一行就被当成新的一行"另存到末尾"，多认就是这么来的。
       改成按内容去重：同一把刀第二次出现只补空字段，不再往列表里加。 */
    private static String rowKey(SwordBook.Row r) {
        StringBuilder b = new StringBuilder(64);
        b.append(r.name == null ? "?" : r.name);
        b.append('|').append(r.lv).append('|').append(r.rp);
        b.append('|').append(r.hp).append('/').append(r.hpMax);
        b.append('|').append(r.ki).append('/').append(r.kiMax);
        for (int i = 0; i < 8; i++) b.append('|').append(r.v[i]);
        b.append('|').append(r.inj);
        return b.toString();
    }

    /* 同一把刀两次读到的字段完整度不一样（这次缺気力、上次缺打撃），指纹就对不上，
       所以再加一条"可合并"判定：刀名相同、双方都读到的字段全相等，就当同一行，把空字段补齐。 */
    private static boolean mergeable(SwordBook.Row a, SwordBook.Row b) {
        boolean named = a.name != null && b.name != null && a.name.equals(b.name);
        if (a.name != null && b.name != null && !named) return false;   /* 两个都认出来了但名字不同 = 两把 */
        int hit = 0;
        int[] fa = {a.lv, a.rp, a.hp, a.hpMax, a.ki, a.kiMax, a.inj};
        int[] fb = {b.lv, b.rp, b.hp, b.hpMax, b.ki, b.kiMax, b.inj};
        for (int i = 0; i < fa.length; i++) {
            if (fa[i] < 0 || fb[i] < 0) continue;
            if (fa[i] != fb[i]) return false;
            hit++;
        }
        for (int i = 0; i < 8; i++) {
            if (a.v[i] < 0 || b.v[i] < 0) continue;
            if (a.v[i] != b.v[i]) return false;
            hit++;
        }
        /* 都没认名字的那一次，数值得对上至少 6 项才敢并；一边有名字一边没有，也要 6 项 */
        return named ? hit >= 2 : hit >= 6;
    }

    private static void fillBlanks(SwordBook.Row to, SwordBook.Row from) {
        if (to.lv < 0) to.lv = from.lv;
        if (to.rp < 0) to.rp = from.rp;
        if (to.hp < 0) to.hp = from.hp;
        if (to.hpMax < 0) to.hpMax = from.hpMax;
        if (to.ki < 0) to.ki = from.ki;
        if (to.kiMax < 0) to.kiMax = from.kiMax;
        for (int i = 0; i < 8; i++) { if (to.v[i] < 0) to.v[i] = from.v[i]; }
        if (to.inj < 0) to.inj = from.inj;
        if (to.kd == null) to.kd = from.kd;
        if (to.pol < 0) to.pol = from.pol;
    }

    /* ---------- 位置基准：直接量「这一屏比上一屏往上挪了多少像素」 ----------
     * 内容指纹治不了「同样的刀有好几把」：初轮里一把今剣站六行、数值一字不差，
     * 按内容去重就把它们折成一把，然后判「没有新的了」提前收工（只读 155 把）。
     * 所以改成量像素位移：位移 ÷ 行距 = 这一下翻了几行，新行就是屏幕最下面那几行。
     * 跟刀名认没认出来、数值读没读到都无关，同名的刀各算各的。
     */
    private static int[] grayCols(Bitmap b, int sx, int ex, int y0, int y1, int stepX, int stepY) {
        int W = b.getWidth();
        int cols = Math.max(1, (ex - sx) / stepX);
        int rows = Math.max(1, (y1 - y0) / stepY);
        int[] g = new int[rows * cols];
        int[] buf = new int[W];
        for (int r = 0; r < rows; r++) {
            int y = y0 + r * stepY;
            b.getPixels(buf, 0, W, 0, y, W, 1);
            int o = r * cols;
            for (int i = 0; i < cols; i++) {
                int p = buf[sx + i * stepX];
                g[o + i] = ((p >> 16 & 0xff) * 77 + (p >> 8 & 0xff) * 150 + (p & 0xff) * 29) >> 8;
            }
        }
        return g;
    }

    /** 一屏各行相对整册网格的相位残差（取中位数）：这就是坐标现在偏了多少 */
    private static float gridResidual(List<SwordBook.Row> rows, float curs, int phi, int rh) {
        if (rows.isEmpty()) return 0;
        float[] v = new float[rows.size()];
        for (int i = 0; i < rows.size(); i++) {
            float d = (curs + rows.get(i).y0 - phi) % rh;
            if (d < 0) d += rh;
            if (d > rh / 2f) d -= rh;
            v[i] = d;
        }
        java.util.Arrays.sort(v);
        return v[v.length / 2];
    }

    /** 这一行在整册里的绝对位置 → 取整成位置槽；同一条刀在不同屏都落进同一个槽 */
    private static int slotOf(float curs, int phi, int y0, int rh) {
        return Math.round((curs + y0 - phi) / (float) rh);
    }

    /** 同一个槽再次出现：名字没认出来的让位给认出来的，数值缺的补上 */
    private static void putSlot(java.util.TreeMap<Integer, SwordBook.Row> slots,
                                java.util.HashMap<Integer, Integer> hits, int sl, SwordBook.Row r) {
        hits.put(sl, hits.containsKey(sl) ? hits.get(sl) + 1 : 1);
        SwordBook.Row old = slots.get(sl);
        if (old == null) { slots.put(sl, r); return; }
        if ("?".equals(old.name) && !"?".equals(r.name)) { slots.put(sl, r); return; }
        if (old.hpMax <= 1 && r.hpMax > 1) { slots.put(sl, r); }
    }

    /** 只留落在行网格上的段：一屏行距固定，偏出网格的都是碎片 */
    private static List<SwordBook.Row> gridSnap(List<SwordBook.Row> rows, int rh) {
        if (rows.size() < 2 || rh < 60) return rows;
        /* 试所有相位，挑让最多行落在网格上的那个 */
        int bestPh = 0, bestN = -1;
        for (int ph = 0; ph < rh; ph++) {
            int n = 0;
            for (SwordBook.Row r : rows) {
                int d = ((r.y0 - ph) % rh + rh) % rh;
                if (Math.min(d, rh - d) <= 30) n++;
            }
            if (n > bestN) { bestN = n; bestPh = ph; }
        }
        List<SwordBook.Row> keep = new java.util.ArrayList<>();
        int drop = 0;
        for (SwordBook.Row r : rows) {
            int d = ((r.y0 - bestPh) % rh + rh) % rh;
            if (Math.min(d, rh - d) <= 30) keep.add(r); else drop++;
        }
        if (drop > 0) log("行网格丢掉 " + drop + " 段（相位 " + bestPh + "，行距 " + rh + "）");
        return keep;
    }

    /** 上一屏的画面这一屏整体往上挪了多少像素；返回 -1 表示没量出来（换屏、缩放之类） */
    /** hint<0 时全范围搜；否则只在 hint±96px 内搜，避开「一模一样的相邻行」给出的假零点 */
    private static int measureShift(Bitmap prev, Bitmap cur, int hint) {
        if (prev == null || cur == null) return -1;
        int W = cur.getWidth(), H = cur.getHeight();
        if (prev.getWidth() != W || prev.getHeight() != H) return -1;
        int sx = Math.round(520f * W / 2772f), ex = Math.round(1100f * W / 2772f);
        int y0 = Math.round(230f * H / 1280f), y1 = Math.round(1252f * H / 1280f);
        final int stepX = 6, stepY = 6;
        int[] a = grayCols(prev, sx, ex, y0, y1, stepX, stepY);
        int[] b = grayCols(cur, sx, ex, y0, y1, stepX, stepY);
        int cols = Math.max(1, (ex - sx) / stepX);
        int rows = Math.max(1, (y1 - y0) / stepY);
        int maxR = rows - 10;
        int lo = 0, hi = maxR;
        if (hint > 0) {
            lo = Math.max(0, hint - 96) / stepY;
            hi = Math.min(maxR, (hint + 96) / stepY);
        }
        double best = 1e18;
        int bestR = -1;
        for (int r0 = lo; r0 <= hi; r0++) {
            long sum = 0;
            int n = 0;
            for (int r = r0; r < rows; r++) {
                int oa = r * cols, ob = (r - r0) * cols;
                for (int i = 0; i < cols; i++) sum += Math.abs(a[oa + i] - b[ob + i]);
                n += cols;
            }
            /* 重叠不足三分之一时这个偏移不算数，否则空白区会给出假的最小值 */
            if (n < cols * (rows / 4)) continue;
            double avg = sum / (double) n;
            /* 轻微偏好接近预期位移的那个：一排一模一样的行（九把骨喰藤四郎）会让
               正好偏 3 行、2 行的偏移同样像，只有这个惩罚项能把它压下去 */
            if (hint > 0) avg += Math.abs(r0 * stepY - hint) * 0.05;
            if (avg < best) { best = avg; bestR = r0; }
        }
        if (bestR < 0 && hint > 0) return measureShift(prev, cur, -1);
        if (bestR < 0) return -1;
        return bestR * stepY;
    }

    /** 抓一屏并读行，同时把这张图留给下一次量位移 */
    private static List<SwordBook.Row> lastRows = new java.util.ArrayList<>();

    /** 本次刷新的取证目录：debug/sword/<时间>/，一次刷新一个文件夹，打包发人只用压这个 */
    static String seqDir = "";

    static String openSeqDir() {
        if (!VdCore.DBG_ON) return "";
        try {
            String stamp = new java.text.SimpleDateFormat("MMdd_HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            java.io.File base = new java.io.File(VdCore.swordDir());
            java.io.File dir = new java.io.File(base, stamp);
            if (!dir.exists()) dir.mkdirs();
            /* 只留最近 3 次，免得攒一堆找不到这次的 */
            java.io.File[] olds = base.listFiles();
            if (olds != null && olds.length > 3) {
                java.util.Arrays.sort(olds, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                for (int i = 0; i + 3 < olds.length; i++) deleteTree(olds[i]);
            }
            seqDir = dir.getAbsolutePath();
            log("本次取证目录 " + seqDir);
        } catch (Throwable e) {
            seqDir = VdCore.swordSeqDir();
            log("建取证目录失败，退回 " + seqDir + "：" + e);
        }
        return seqDir;
    }

    private static void deleteTree(java.io.File f) {
        try {
            java.io.File[] kids = f.listFiles();
            if (kids != null) for (java.io.File k : kids) deleteTree(k);
            f.delete();
        } catch (Throwable ignored) { }
    }

    /** 逐屏证据：每屏存一张缩图 + 一份逐行 TSV，出问题直接照图核对，不用再靠猜 */
    static void auditShot(Bitmap f, int s) {
        try {
            if (!VdCore.DBG_ON) return;
            if (seqDir.isEmpty()) openSeqDir();
            java.io.File dir = new java.io.File(seqDir);
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, String.format("%03d.jpg", s));
            /* 缩到六成再压：一张约 100KB，一整轮 90 屏也就 10MB 上下，
               行位置和刀名还看得清，够核对了 */
            Bitmap small = Bitmap.createScaledBitmap(f,
                    Math.max(1, f.getWidth() * 6 / 10), Math.max(1, f.getHeight() * 6 / 10), true);
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
                small.compress(Bitmap.CompressFormat.JPEG, 70, fo);
            }
            if (small != f) small.recycle();
        } catch (Throwable e) { log("存逐屏图失败 " + e); }
    }

    static void auditRows(int s, List<SwordBook.Row> rows, float p, int[] tops) {
        try {
            if (!VdCore.DBG_ON) return;
            if (seqDir.isEmpty()) openSeqDir();
            java.io.File dir = new java.io.File(seqDir);
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, "rows.tsv");
            boolean fresh = !out.exists();
            try (java.io.FileWriter w = new java.io.FileWriter(out, true)) {
                if (fresh) w.write("screen\tscrollP\ttopY\tname\tlv\trp\thp\thpMax\tki\tkiMax\t8stats\n");
                for (int i = 0; i < rows.size(); i++) {
                    SwordBook.Row r = rows.get(i);
                    StringBuilder sb = new StringBuilder();
                    sb.append(s).append('\t').append(String.format("%.4f", p)).append('\t');
                    sb.append(tops != null && i < tops.length ? tops[i] : -1).append('\t');
                    sb.append(r.name == null ? "?" : r.name).append('\t');
                    sb.append(r.lv).append('\t').append(r.rp).append('\t');
                    sb.append(r.hp).append('\t').append(r.hpMax).append('\t');
                    sb.append(r.ki).append('\t').append(r.kiMax).append('\t');
                    for (int k = 0; k < 8; k++) sb.append(r.v[k]).append(k == 7 ? "" : ",");
                    w.write(sb.append('\n').toString());
                }
            }
        } catch (Throwable e) { log("写逐行表失败 " + e); }
    }

    private static Bitmap grab(Context c, VdCore core, int s) {
        SwordBook.load(c);
        Bitmap f = still(core);
        if (f == null) { log("第 " + s + " 屏截屏失败：snapshot 返回 null"); return null; }
        SwordBook.scrollP(f);
        lastRows = SwordBook.scan(f);
        auditShot(f, s);
        auditRows(s, lastRows, SwordBook.lastScrollP, SwordBook.segTops(f));
        log("第 " + s + " 屏 截屏 " + f.getWidth() + "x" + f.getHeight() + " 认到 " + lastRows.size()
                + " 行，滚动条 " + Math.round(SwordBook.lastScrollP * 100) + "%");
        log(SwordBook.lastDetail);
        return f;
    }

    /**
     * 一屏一屏翻着把「刀劍男士一覽」读全。
     * 记数只认位置：每翻一下量出画面实际往上挪了几个行距，就收最下面那几行。
     * 刀名/数值只用来填字段和写日志，不参与「算不算新的一把」的判断。
     */
    public static List<SwordBook.Row> scanAll(Context c, VdCore core, Prog prog) {
        seqDir = "";
        openSeqDir();
        /* 全局坐标法：把每屏每行的 y 换成「整册里的绝对位置」，同一条刀在不同屏会落进同一个
           位置槽，槽的数量就是刀的数量。跟「这一屏该收最后几行」无关，所以不管一下翻 2.6 行
           还是 3.4 行都不会多算少算 —— 之前按 k 取整，差了 1 行就多认 1 把、17 屏就多出 5 把。 */
        float curs = 0;            /* 到现在为止画面整体往上挪了多少像素 */
        int phi = -1;              /* 第一屏第一行在屏上的 y，给整册当基准 */
        java.util.TreeMap<Integer, SwordBook.Row> slots = new java.util.TreeMap<>();
        java.util.HashMap<Integer, Integer> hits = new java.util.HashMap<>();
        float p0 = -1;
        int rh = 174;
        int hint = 462;            /* 一次拖 3 行的预期位移，量位移时只在这个附近找 */              /* 虚拟屏固定 2772×1280，一行 174px */

        List<SwordBook.Row> all = new java.util.ArrayList<>();
        Bitmap prev = null;
        int stuck = 0;
        for (int s = 1; s <= 400; s++) {
            Bitmap cur = null;
            List<SwordBook.Row> rows = null;
            for (int k = 0; k < 3; k++) {
                cur = grab(c, core, s);
                if (cur == null) { sleep(800); continue; }
                rows = new java.util.ArrayList<>(lastRows);
                if (!rows.isEmpty()) break;
                log("第 " + s + " 屏没读到行，重读（" + (k + 1) + "/3）");
                if (k < 2) { cur.recycle(); cur = null; }
                sleep(800);
            }
            if (cur == null) { log("第 " + s + " 屏反复截屏失败 → 停，已收 " + all.size() + " 把"); break; }
            if (rows == null || rows.isEmpty()) {
                log("第 " + s + " 屏怎么读都没有行 → 停，已收 " + all.size() + " 把");
                cur.recycle();
                break;
            }
            int junk = 0;
            List<SwordBook.Row> kept = new java.util.ArrayList<>();
            for (SwordBook.Row r : rows) {
                sanitize(r);
                if (looksReal(r)) kept.add(r); else junk++;
            }
            if (junk > 0) log("第 " + s + " 屏丢掉 " + junk + " 段不像真行的碎片");
            if (kept.isEmpty()) {
                log("第 " + s + " 屏全是碎片，重翻一屏");
                cur.recycle();
                if (++stuck >= 3) { log("连着 3 屏全是碎片 → 停，已收 " + all.size() + " 把"); break; }
                swipePage(core);
                sleep(400);
                continue;
            }

            /* 行距按屏高钉死。以前是每屏现算中位数，一屏只认出 3 行或有两段黏在一起时，
               中位数会算成 347、523 这类鬼值，紧接着「挪了 456px ÷ 523 = 1 行」就少收两把。 */
            if (cur.getHeight() != 1280) rh = Math.round(174f * cur.getHeight() / 1280f);

            /* 行网格吸附：一屏的行距是固定的，落在网格之外的段都是碎片
               （同一行的名字被切成两段的 222/284、行间冒出来的 803 那种）。 */
            kept = gridSnap(kept, rh);

            if (prev == null) {
                phi = kept.get(0).y0;
                p0 = SwordBook.lastScrollP;
                for (SwordBook.Row r : kept) putSlot(slots, hits, slotOf(curs, phi, r.y0, rh), r);
                all = new java.util.ArrayList<>(slots.values());
                lastPartial = new java.util.ArrayList<>(all);
                if (prog != null) prog.step(s, all.size());
                log("第 1 屏：屏上 " + kept.size() + " 行，基准 y=" + phi + "，先收 " + all.size() + " 把");
                prev = cur;
                swipePage(core);
                sleep(400);
                continue;
            }

            int dy = measureShift(prev, cur, hint);
            if (dy < 0) {
                dy = 0;
                log("第 " + s + " 屏：位移量不出来，按没滑动处理");
            }
            /* 没滑动（不到一行）→ 这一下拖空了（多半在列表底回弹），加大力度重拖；
               绝对不要把拖动距离按这次的位移改小 —— 以前就是这么把 522px 一步步缩到 176px，
               结果一整轮每屏只翻 1 行，331 屏、19 分钟还多认 15 把。 */
            if (dy < rh * 1.0f) {
                if (++stuck >= 3) {
                    if (SwordBook.lastScrollP >= 0.90f) {
                        log("连三次滑不动，滚动条在 " + Math.round(SwordBook.lastScrollP * 100)
                                + "% → 到底，共 " + all.size() + " 把");
                    } else {
                        log("连三次滑不动，滚动条只有 " + Math.round(SwordBook.lastScrollP * 100)
                                + "% → 停（没读全），共 " + all.size() + " 把");
                    }
                    cur.recycle();
                    break;
                }
                log("第 " + s + " 屏：只挪了 " + dy + "px（不足半个行距）→ 列表没滑动，加大力度重拖（"
                        + stuck + "/3）");
                prev.recycle();
                prev = cur;
                swipePage(core, 1.3f + 0.3f * stuck);
                sleep(500);
                continue;
            }
            stuck = 0;
            /* 累积坐标。度量本身误差 ±6px，一百多屏会漂，但绝对不要拿滚动条来校正 ——
               滚动条是「按像素估出来的百分比」，900 那一档被它按回去过一次，整册所有行挤进
               11 个槽，合计只剩 11 把。现在只用「每屏自己的行顶相对整册网格的相位」锁相：
               一屏里的行本来就排在同一组 174px 网格上，它们的相位残差就是坐标误差的精确值。 */
            if (dy > 0) hint = Math.round(hint * 0.7f + dy * 0.3f);
            curs += dy;
            float res = gridResidual(kept, curs, phi, rh);
            if (Math.abs(res) > 4) {
                curs -= res;
                // 锁相只在日志留痕，不再按残差改写别的东西
                if (s % 20 == 0) log("第 " + s + " 屏：网格锁相 " + Math.round(res) + "px，坐标 " + Math.round(curs));
            }

            int fresh = 0;
            for (SwordBook.Row r : kept) {
                int sl = slotOf(curs, phi, r.y0, rh);
                boolean isNew = !slots.containsKey(sl);
                putSlot(slots, hits, sl, r);
                if (isNew) fresh++;
            }
            all = new java.util.ArrayList<>(slots.values());
            lastPartial = new java.util.ArrayList<>(all);
            if (prog != null) prog.step(s, all.size());
            log("第 " + s + " 屏：屏上 " + kept.size() + " 行，往上挪了 " + dy + "px，坐标 " + Math.round(curs)
                    + "px，新占 " + fresh + " 个槽，已收 " + all.size() + " 把");
            prev.recycle();
            prev = cur;
            /* 以前这里看「滚动条 ≥98.5% 就收工」。滚动条是按像素读出来的，读高两三个百分点，
               整轮就在还差 18 行的地方提前停了（0.748 就这么少了 20 把，合计永远凑不满 380）。
               现在只有「连着三下真的拖不动」才算到底，滚动条只当日志参考。 */
            if (SwordBook.lastScrollP >= 0.999f) {
                log("滚动条读到底（" + Math.round(SwordBook.lastScrollP * 100) + "%），再拖一下确认");
            }
            swipePage(core);
            sleep(400);
        }
        if (prev != null) prev.recycle();
        /* 只露过一屏、名字又没认出来的槽，多半是半截碎片而不是一条刀，剔掉 */
        int lonely = 0;
        java.util.Iterator<java.util.Map.Entry<Integer, SwordBook.Row>> it = slots.entrySet().iterator();
        while (it.hasNext()) {
            java.util.Map.Entry<Integer, SwordBook.Row> e = it.next();
            Integer h = hits.get(e.getKey());
            if (h != null && h == 1 && "?".equals(e.getValue().name) && slots.size() > 3) {
                it.remove();
                lonely++;
            }
        }
        if (lonely > 0) log("剔掉 " + lonely + " 个只露一屏又没认出来的半截槽");
        all = new java.util.ArrayList<>(slots.values());
        log("位置槽一共 " + all.size() + " 个");
        if (SwordBook.lastHold > 0 && all.size() < SwordBook.lastHold - 3)
            log("注意：只读到 " + all.size() + " 把，游戏里持有一共 " + SwordBook.lastHold
                    + " 把 → 这一轮没读全，差 " + (SwordBook.lastHold - all.size()) + " 把");
        return all;
    }

    /** 现在是不是站在「刀劍男士一覽」上：读顶部「所持刀劍 a/b」，读得到就是 */
    /** 一览页顶部标题「刀劍男士一覽」的模板，只在首次用时载一次 */
    private static Matcher.Tpl LIST_TPL;
    private static boolean LIST_TRIED;

    private static Matcher.Tpl listTpl(Context c) {
        if (!LIST_TRIED) {
            LIST_TRIED = true;
            try {
                for (Matcher.Tpl t : Matcher.loadAll(c, null)) if (t.name.startsWith("一览横幅")) { LIST_TPL = t; break; }
            } catch (Throwable e) { }
        }
        return LIST_TPL;
    }

    private static boolean inList(Context c, VdCore core) {
        /* 用台账那套「现抓一帧」：core.snapshot() 有时拿到的是几秒前的旧帧甚至黑帧，
           拿它去判「在不在一览」会把已经进到一览的画面判成不在 */
        Bitmap f = Ledger.grab(core);
        if (f == null) return false;
        boolean on = false;
        /* 先认页面标题：一览页顶部那颗「刀劍男士一覽」大字（本页 1.00、本丸 0.24、組織図 0.38）。
           以前只靠读顶部「所持刀剣 380/380」那串数字，数字窗口偏右切掉了前半，
           明明已经进了一览却被判成没进去，才一路乱点。 */
        try {
            Matcher.Tpl t = listTpl(c);
            if (t != null) {
                java.util.List<Matcher.Tpl> one = new java.util.ArrayList<>();
                one.add(t);
                for (Matcher.Hit h : Matcher.allIn(f, one, 2, 0.30, 0.0, 0.60, 0.12)) if (h.score >= 0.80) on = true;
            }
        } catch (Throwable e) { }
        if (!on) {
            try {
                SwordBook.load(c);
                SwordBook.readHold(f);
                on = SwordBook.lastHold > 0;
            } catch (Throwable e) { }
        }
        f.recycle();
        return on;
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
        /* 点在按钮下沿内侧、水平居中：避开正上方「本丸」那颗大绿字可能外扩的点击域，
           也别贴着屏幕最左边。框内下沿减 1/6 框高，仍在按钮里。 */
        int cx = best.x + best.tw / 2;
        int cy = best.y + best.th - Math.max(4, best.th / 6);
        log("模板认出「" + best.name + "」分 " + String.format(java.util.Locale.US, "%.2f", best.score)
                + " 框 " + best.tw + "x" + best.th + " @(" + best.x + "," + best.y + ") → 点 (" + cx + "," + cy + ")");
        core.tapAt(cx, cy);
        return true;
    }

    private static void tapTag(Context c, VdCore core, List<Matcher.Tpl> tpls) {
        if (!tapTagByTpl(c, core, tpls)) {
            Bitmap f = Ledger.grab(core);
            if (f != null) { saveShot(f, "sword_tag_missing.png"); f.recycle(); }
            log("这一屏找不到「刀劍男士」那颗按钮 → 不乱点，画面已存 sword_tag_missing.png");
        }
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
        List<SwordBook.Row> rows;
        try {
            rows = scanAll(c, core, prog);
        } catch (Throwable e) {
            /* 拼接逻辑万一抛错，也不能把已经读到的部分丢掉，更不能让整轮流程无声中断 */
            log("扫描这一轮出错：" + e + " → 已读到的先留着，退回本丸");
            rows = lastPartial;
            lastPartial = new java.util.ArrayList<>();
        }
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
