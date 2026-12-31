package com.touken.vdtest;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.text.SimpleDateFormat;

/**
 * 一振刷花：只在「部隊選択」页干的那些活 —— 首轮编队准备、挑刀、装刀装、出陣前复核、
 * 刷完一振换下一振。真正的出陣/行军/战斗还是走 Pilot 既有的战斗引擎。
 *
 * 设计口径（用户逐段口述定稿）：
 *   · 出陣路径固定 1-1，选完地图后点右下「部隊選択」，部队選択页右下那颗「いざ出陣!!」才真出陣。
 *   · 首轮只做一次：按参数点部队页签 → 切刀装视图 → 部隊解散（はい）→ 隊長位「入替」挑刀。
 *   · 挑刀走「絞込/並び」：先全選択解除，再按参数勾刀种/初極/刀装状态，決定后回名单页。
 *   · 名前页一屏 5~6 行，读不出的贴边行不硬读 —— 靠滑动让每一振都落到屏幕中部再看。
 *   · 每轮回到部隊選択先读隊長位気力：< 设定值就直接出陣；≥ 设定值说明这振刷完了 → 换下一振。
 *   · 复核只为纠错：挑完刀、点いざ出陣!! 之前，把気力与刀装第一格再核一遍，不对就不出陣。
 */
public final class Flower {

    /** 刷花模式开着没有（Pilot.start 读参数时置位） */
    public static volatile boolean ON = false;

    /* ===== 参数（Pilot.start 从 vd_pref 读，键名跟参数页一致） ===== */
    public static int TEAM = 0;      /* flo_team：0~4 = 部隊一~五 */
    public static int COUNT = 12;    /* flo_count：刷几把刀（按刷完的振数计） */
    public static int LV = 5;        /* flo_lv：刀剑等级下限 */
    public static int KR = 100;      /* flo_kr：気力值（≥ 这个数算这振刷完） */
    public static int REST = 0;      /* flo_rest：轮与轮之间休息秒，刷花自己一份，不跟部队出阵共用 */
    public static boolean TP0 = true, TP1, TP2, TP3, TP4, TP5, TP6, TP7;  /* 短/脇/打/太/大太/槍/薙/剣 */
    public static boolean EQ_UNEQ = true, EQ_EQUIP = false;   /* 刀装 未装備 / 装備 */
    public static boolean UNEQ = false;   /* flo_uneq：队长気力已达标的这振，挑刀前先把刀装全卸掉 */
    public static int rounds = 0;         /* 已出陣过几轮：第一轮不卸装，第二轮起才卸 */
    public static boolean POL_INIT = true, POL_KAI = false;   /* 初 / 極 */

    /* ===== 运行态 ===== */
    public static int done = 0;              /* 已刷完的振数 */
    /** 这次跑里「決定是灰的、点不动」的刀（远征/内番/别的部队占着）。
        认不出刀名，就用「Lv/気力/刀装」当指纹记住，下次扫到同一振直接跳过，不再反复去点。 */
    static final java.util.Set<String> GRAY = new java.util.HashSet<>();
    static int graySkipped = 0;
    static int grayShots = 0;   /* 「決定灰」存图张数上限，免得一张张堆满 */
    public static boolean prepped = false;
    public static boolean pickedFirst = false;   /* 首轮挑刀做过没有：部队解散后必须先挑一振 */
    public static boolean sortied = false;       /* 这一振已经点过いざ出陣、正在打图 */
    public static boolean busy = false;          /* 这一拍不在部隊選択页：让 Pilot 别点出陣，等回到部隊選択 */

    /** Pilot 真点了いざ出陣 之后叫一下：之后这一振不再插手，直到回到部隊選択 */
    public static void markSortied() {
        sortied = true;
        rounds++;
    }
    static boolean cardUp = false;      /* 刷花卡是不是已经开出来了（只开一次） */   /* 首轮准备做过没有 */
    public static String endReason = null;

    private Flower() {
    }

    public static String progress() {
        return "已刷完 " + done + "/" + COUNT + " 振";
    }

    /* 截屏与实际分辨率无关，全部按 2772x1280 的比例换算 */
    private static final double BW = 2772.0, BH = 1280.0;

    /* 部隊選択页（实测 2772x1280） */
    private static final double[] TAB_X = {0.1872, 0.2652, 0.3431, 0.4210, 0.4989};
    private static final double TAB_Y = 0.1328;
    private static final double SWITCH_X = 2137 / BW, SWITCH_Y = 168 / BH;   /* 右上圆形显示切换 */
    private static final double ROW_IN_X = 2086 / BW, ROW_EQ_X = 1959 / BW;   /* 隊長位 入替 / 装備 */
    private static final double ROW1_Y = 299 / BH;
    private static final double DISBAND_X = 2382 / BW, DISBAND_Y = 372 / BH;  /* 部隊解散 */
    private static final double YES_X = 1642 / BW, YES_Y = 913 / BH;          /* 解散确认「はい」 */
    private static final double SORTIE_X = 2382 / BW, SORTIE_Y = 1114 / BH;   /* いざ出陣!! */

    /* 部隊員入替 名单页 */
    private static final double LIST_FILTER_X = 2017 / BW, LIST_FILTER_Y = 170 / BH;
    private static final double LIST_DEC_X = 2394 / BW;
    private static final int DEC_OFF_Y = 44;                                  /* 決定按钮中心 = 行锚点 y - 44 */

    /* 絞込/並び 弹窗 */
    private static final double F_CLEAR_X = 1820 / BW, F_CLEAR_Y = 271 / BH;   /* 全選択解除 */
    private static final double F_OK_X = 1386 / BW, F_OK_Y = 1145 / BH;        /* 決定 */
    private static final double[][] F_TP = {                                   /* 刀种八颗 */
            {577 / BW, 403 / BH}, {887 / BW, 403 / BH}, {1197 / BW, 403 / BH}, {1507 / BW, 403 / BH},
            {1817 / BW, 403 / BH}, {577 / BW, 537 / BH}, {887 / BW, 537 / BH}, {1197 / BW, 537 / BH}};
    private static final double F_INIT_X = 576 / BW, F_INIT_Y = 803 / BH;      /* 初 */
    private static final double F_KAI_X = 886 / BW, F_KAI_Y = 803 / BH;        /* 極 */
    private static final double F_EQ_ON_X = 575 / BW, F_EQ_ON_Y = 939 / BH;    /* 刀装装備 */
    private static final double F_EQ_OFF_X = 1815 / BW, F_EQ_OFF_Y = 939 / BH; /* 未装備 */

    /* 弹窗里每颗胶囊的状态：选中会被整颗填成黄绿色，没选是灰的。
       点完必须回读确认 —— 弹窗没开、点歪了都靠这个当场发现（v0.563 就是没回读才翻车的）。 */
    private static final double[][] F_PILL = {
            {577 / BW, 403 / BH}, {887 / BW, 403 / BH}, {1197 / BW, 403 / BH}, {1507 / BW, 403 / BH},
            {1817 / BW, 403 / BH}, {577 / BW, 537 / BH}, {887 / BW, 537 / BH}, {1197 / BW, 537 / BH},
            {576 / BW, 803 / BH}, {886 / BW, 803 / BH},
            {575 / BW, 939 / BH}, {1815 / BW, 939 / BH}};
    private static final int PI_INIT = 8, PI_KAI = 9, PI_EQ_ON = 10, PI_EQ_OFF = 11;
    private static final int PILL_ON = 3000, PILL_OFF = 500;

    /* 装備変更页 */
    private static final double EQ_OMAKASE_X = 1346 / BW, EQ_OMAKASE_Y = 170 / BH;  /* 刀装おまかせ */
    private static final double EQ_OFF_ALL_X = 1580 / BW, EQ_OFF_ALL_Y = 171 / BH;   /* 全て外す（真机量：x1485~1675 / y140~202） */
    private static final double EQ_BACK_X = 270 / BW, EQ_BACK_Y = 49 / BH;          /* 左上返回 */

    /* 判据用的区域与阈值（都按基准分辨率量过） */
    private static final int[] R_SORTIE = {2280, 2500, 990, 1215};   /* いざ出陣 橙块 */
    private static final int[] R_FILTER = {1909, 2126, 142, 199};    /* 絞込/並び 黑块 */
    private static final int[] R_OKGREEN = {1208, 1563, 1087, 1202}; /* 弹窗 決定 绿块 */
    private static final int[] R_YESGREEN = {1464, 1819, 856, 969};  /* 解散 はい 绿块 */
    private static final int[] R_OMAKASE = {1240, 1470, 120, 182};   /* 刀装おまかせ 黑块 */
    private static final int[] R_TABS_RED = {250, 1720, 80, 180};      /* 部隊選択页 顶部五条红页签 */
    private static final int[] R_SLOT_TEAM = {995, 1315, 226, 377};  /* 部隊選択页 刀装三格 */
    private static final int[] R_EQUIPBTN = {1900, 2010, 230, 365};  /* 部隊選択页 装備按钮 */
    private static final int[] R_SLOT_EQ = {800, 1100, 235, 350};    /* 装備変更页 第一格 */
    private static final int[] R_TEAMKR = {866, 984, 340, 378};      /* 部隊選択页 隊長位気力数字 */
    /* 回本丸就两步：点右上「目録」→ 面板里点「本丸」（坐标与台账刷新归位用的是同一套）。
       点之前先点一下 ✕（2470,62）收掉可能开着的面板，不然那一下会打到面板里的「設定」上 */
    private static final double MENU_X = 2676.0 / 2772, MENU_Y = 64.0 / 1280;
    private static final double MENU_HOME_X = 2190.0 / 2772, MENU_HOME_Y = 345.0 / 1280;
    private static final double CLOSE_X = 2470.0 / 2772, CLOSE_Y = 62.0 / 1280;

    private enum Page {UNKNOWN, TEAM, LIST, DIALOG, EQUIP}

    /* ================= 对外入口 ================= */

    /**
     * 在「編成 / 部隊選択」页调用一次。
     *
     * @return true = 现在可以点「いざ出陣!!」了；false = 这一趟该收工（原因在 endReason）
     */
    public static boolean step(VdCore core) {
        endReason = null;
        busy = false;
        /* 只有真站在部隊選択页才管这摊事：图里、过场、勝負あり 弹窗都不是我们该动的地方 */
        Page pg = page(core);
        if (sortied && pg == Page.TEAM) {
            sortied = false;
            log("已回到部隊選択（上一振打完）→ 接着排下一振");
        }
        if (pg != Page.TEAM) {
            if (waitPage(core, Page.TEAM, 4, 400)) {
                sortied = false;
            } else {
                busy = true;
                log("现在不在部隊選択页（" + pg + "：" + pageDesc(core) + "）→ 这一拍不插手，等图里打完回部隊選択");
                return true;
            }
        }
        if (!cardUp) {                       /* 真走到刷花这一步才开卡：先摊一轮参数，之后只留三行 */
            cardUp = true;
            VdService.cardOpen("flower", "刷花");
            VdService.cardLine("flower", "出陣固定 1-1（過去 → 时代第一张 → 地図第一张）");
            VdService.cardLine("flower", "部队 第 " + (TEAM + 1) + " 队"
                    + " · 刀种 " + tpText() + " · 极化 " + polText());
            VdService.cardLine("flower", "刀装 " + eqText() + " · 刀剑等级 ≥ " + LV + " · 気力 ≥ " + KR);
            VdService.cardLine("flower", "目标刷 " + COUNT + " 振（按刷完的振数计）· 手动停或名单到底就收工");
            live();
            sleep(900);                      /* 让参数露一下脸 */
        }
        live();
        if (!prepped) {
            prep(core);
        }
        /* 设计定稿：部队解散之后（哪怕隊長位还有一振）先按参数挑一振，再谈出陣 */
        if (!pickedFirst) {
            pickedFirst = true;
            log("首轮挑刀：部隊解散完 → 进「部隊員入替」按参数挑一振（刀种/极化/装备走絞込，Lv 与気力在名单上核）");
            if (!pick(core)) return false;
            log("首轮挑到：" + teamDesc(readTeam(core)));
        }
        int[] tr = readTeam(core);
        log("隊長位复核：" + teamDesc(tr));

        if (tr[0] < 0) {                       /* 先重读两拍：刚切页/刚换视图时抓到的可能是过渡帧 */
            for (int i = 0; i < 2 && tr[0] < 0; i++) {
                sleep(600);
                tr = readTeam(core);
                log("  隊長位再读一次：" + teamDesc(tr));
            }
        }
        if (tr[0] < 0) {
            log("隊長位读不到気力（空位或半行）→ 去「部隊員入替」挑一振");
            if (!pick(core)) return false;
            tr = readTeam(core);
            log("挑完刀回到部隊選択：" + teamDesc(tr));
            if (tr[0] < 0) {
                endReason = "挑完刀回来读不出隊長位気力 → 停手（请把这次的图发我）";
                return false;
            }
        }

        if (tr[0] >= KR) {
            done++;
            live();
            log("隊長位気力 " + tr[0] + " ≥ " + KR + " → 这振已经刷完（" + progress() + "）");
            if (done >= COUNT) {
                endReason = "刷够 " + COUNT + " 把刀 → 收工";
                return false;
            }
            /* 卸装开关：只在第二轮起、队长这振気力已达标、还没开始挑刀之前做 */
            if (UNEQ && rounds >= 1) {
                log("自动卸装：这振気力已达标、要换掉了 → 挑刀前先把它的刀装全卸掉");
                unequipCaptain(core);
                tr = readTeam(core);
                log("卸装后回到部隊選択：" + teamDesc(tr));
            } else if (UNEQ) {
                log("自动卸装：这一轮是第一轮出陣，按设定不动刀装");
            }
            if (!pick(core)) return false;
            tr = readTeam(core);
            log("换刀后回到部隊選択：" + teamDesc(tr));
            if (tr[0] < 0) {
                endReason = "换刀后读不出隊長位気力 → 停手（请把这次的图发我）";
                return false;
            }
            /* 挑刀时气力已达标的行本来就跳过，所以这里极少发生（多半是读数偏差）。
               真碰上了：不计一把（没刷过不能算刷完），直接再去挑下一振，最多补 4 次。 */
            for (int guard = 0; tr[0] >= KR && tr[0] >= 0 && guard < 4; guard++) {
                log("换上的这振気力已经是 " + tr[0] + " ≥ " + KR + " → 不计一把，再去挑下一振");
                if (!pick(core)) return false;
                tr = readTeam(core);
                log("再挑完回到部隊選択：" + teamDesc(tr));
                if (tr[0] < 0) {
                    endReason = "再挑刀后读不出隊長位気力 → 停手（请把这次的图发我）";
                    return false;
                }
            }
            if (tr[0] >= KR) {
                endReason = "连挑 5 振気力都已达标（名单读数可能偏差）→ 停手，麻烦看看名单";
                return false;
            }
        }

        if (tr[1] != 1) {
            log("出陣前复核：刀装第一格不是刀装（" + (tr[1] == 0 ? "空" : "判不准") + "）→ 自动装刀装");
            if (!equip(core)) return false;
            tr = readTeam(core);
            if (tr[1] != 1) {
                endReason = "装完刀装复核第一格仍不是刀装 → 停手（不带着没刀的队伍出陣）";
                return false;
            }
            log("装好刀装：" + teamDesc(tr));
        }

        log("出陣前复核通过：気力 " + tr[0] + "、刀装第一格已装（" + progress() + "）→ 点いざ出陣!!");
        return true;
    }

    /** 补点一次「いざ出陣!!」（第一下被过场/黑屏吞掉时用） */
    public static void tapSortieAgain(VdCore core) {
        tapRatio(core, SORTIE_X, SORTIE_Y);
    }

    /** 这一帧是不是基本全黑（出陣过场/加载中）：黑帧上认出来的页面一律不算数 */
    public static boolean mostlyDark(Bitmap b) {
        if (b == null) return false;
        int W = b.getWidth(), H = b.getHeight();
        long sum = 0;
        int n = 0;
        for (int y = H / 10; y < H * 9 / 10; y += Math.max(1, H / 40)) {
            for (int x = W / 10; x < W * 9 / 10; x += Math.max(1, W / 40)) {
                int p = b.getPixel(x, y);
                int r = (p >> 16) & 0xFF, g = (p >> 8) & 0xFF, bl = p & 0xFF;
                sum += (r + g + bl) / 3;
                n++;
            }
        }
        return n > 0 && sum / n < 26;
    }

    /** 点了「いざ出陣!!」没进图 → 这振出不了阵：换下一振（不算刷完），返回 false 表示该收工 */
    public static boolean swapAfterBlocked(VdCore core) {
        log("这振出不了阵 → 去「部隊員入替」换下一振（不计入刷完数）");
        if (!pick(core)) return false;
        int[] tr = readTeam(core);
        if (tr[0] < 0) {
            endReason = "换刀后读不出隊長位気力 → 停手（请把这次的图发我）";
            return false;
        }
        log("换上一振：" + teamDesc(tr) + "（" + progress() + "）");
        return true;
    }

    /* ================= 首轮准备 ================= */

    private static void prep(VdCore core) {
        log("首轮编队准备：切部队页签 → 刀装视图 → 部隊解散");
        tab(core, TEAM);
        sleep(700);
        if (!inSlotView(core)) {
            boolean ok = false;
            for (int i = 0; i < 3 && !ok; i++) {
                tapRatio(core, SWITCH_X, SWITCH_Y);
                sleep(700);
                ok = inSlotView(core);
                log("  切换显示第 " + (i + 1) + " 次 → " + (ok ? "已到刀装视图" : "还不是刀装视图"));
            }
            if (!ok) log("  ⚠ 转了 3 圈仍没认到刀装视图，先按刀装视图继续（装備/复核会再核一次）");
        } else {
            log("  已经是刀装视图");
        }

        tapRatio(core, DISBAND_X, DISBAND_Y);
        sleep(800);
        if (greenCount(grab(core), R_YESGREEN) >= 3000) {
            log("  弹出「部隊解散」确认框 → 点右绿「はい」");
            tapRatio(core, YES_X, YES_Y);
            sleep(1100);
        } else {
            log("  没弹解散确认框（队里只有隊長一振，按钮是灰的）→ 跳过解散");
        }
        if (!waitPage(core, Page.TEAM, 5, 400)) log("  ⚠ 準備完没认出部隊選択页（" + page(core) + "：" + pageDesc(core) + "）");
        else log("  準備完已回到部隊選択页");
        prepped = true;
    }

    static String lastPillFail = "-";

    /** 一次抓帧把 12 颗胶囊的黄绿像素都数出来（选中≈17000，没选≈0） */
    private static int[] pillCounts(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return null;
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        b.recycle();
        int hw = (int) Math.round(115 * W / BW), hh = (int) Math.round(55 * H / BH);
        int[] out = new int[F_PILL.length];
        for (int i = 0; i < F_PILL.length; i++) {
            int cx = (int) Math.round(F_PILL[i][0] * W), cy = (int) Math.round(F_PILL[i][1] * H);
            int n = 0;
            for (int y = Math.max(0, cy - hh); y < Math.min(H, cy + hh); y++) {
                for (int x = Math.max(0, cx - hw); x < Math.min(W, cx + hw); x++) {
                    int p = px[y * W + x];
                    int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                    if (gg - rr > 25 && gg - bb > 25 && gg > 100) n++;
                }
            }
            out[i] = n;
        }
        return out;
    }

    /** 把弹窗第 idx 项弄成想要的状态（亮/灭），点完回读确认，最多试 3 次 */
    private static boolean setPill(VdCore core, int idx, boolean want, String name) {
        for (int attempt = 0; attempt < 3; attempt++) {
            int[] c = pillCounts(core);
            if (c == null) { sleep(300); continue; }
            boolean now = c[idx] >= PILL_ON;
            if (now == want) return true;
            if (attempt > 0) log("  ↳「" + name + "」状态不对（绿像素 " + c[idx] + "）→ 再点一次");
            tapRatio(core, F_PILL[idx][0], F_PILL[idx][1]);
            sleep(500);
        }
        int[] c = pillCounts(core);
        boolean now = c != null && c[idx] >= PILL_ON;
        if (now == want) return true;
        lastPillFail = name + (want ? " 该亮却一直是灭的" : " 该灭却一直是亮的")
                + "（绿像素 " + (c == null ? -1 : c[idx]) + "）";
        log("  ⚠ " + lastPillFail);
        return false;
    }

    /** 出事存一屏图，方便事后核对 */
    private static void shoot(VdCore core, String tag) {
        try {
            Bitmap b = core.snapshot();
            if (b == null) return;
            String p = core.saveFrame(b, tag + "_"
                    + new SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new Date()));
            b.recycle();
            log("  ↳ 已存图：" + p);
        } catch (Throwable ignored) { }
    }

    private static void tab(VdCore core, int idx) {
        tapRatio(core, TAB_X[Math.max(0, Math.min(4, idx))], TAB_Y);
    }

    /* ================= 挑刀 ================= */

    /** 页面判据的读数，出错时写进日志，方便对着真机屏幕定位 */
    private static String pageDesc(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return "抓不到帧";
        int o = orangeCount(b, R_SORTIE), g = greenCount(b, R_OKGREEN);
        int f = darkCount(b, R_FILTER), m = darkCount(b, R_OMAKASE);
        int rd = redCount(b, R_TABS_RED), yg = greenCount(b, R_YESGREEN);
        b.recycle();
        return "红条=" + rd + " 橙=" + o + " 绿=" + g + "/" + yg + " 絞込暗=" + f + " おまかせ暗=" + m;
    }

    /** 在部隊選択页按黑块找最难位的「入替」按钮：入替是右列那块 97x129 的黑块，装備在它左边一列 */
    private static int[] findInBtn(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return null;
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        b.recycle();
        int x0 = (int) Math.round(2030 * W / BW), x1 = (int) Math.round(2145 * W / BW);
        int y0 = (int) Math.round(180 * H / BH), y1 = (int) Math.round(560 * H / BH);
        int[] cnt = new int[y1 - y0];
        for (int y = y0; y < y1; y++) {
            int n = 0;
            for (int x = x0; x < x1; x++) {
                int p = px[y * W + x];
                if (((p >> 16) & 0xFF) + ((p >> 8) & 0xFF) + (p & 0xFF) < 260) n++;
            }
            cnt[y - y0] = n;
        }
        int bestY0 = -1, bestY1 = -1;
        int start = -1;
        for (int i = 0; i <= cnt.length; i++) {
            boolean on = i < cnt.length && cnt[i] > 40;
            if (on && start < 0) start = i;
            if (!on && start >= 0) {
                int h = i - start;
                if (h >= 90 && bestY0 < 0) { bestY0 = y0 + start; bestY1 = y0 + i - 1; }
                start = -1;
            }
        }
        if (bestY0 < 0) return null;
        return new int[]{(x0 + x1) / 2, (bestY0 + bestY1) / 2, bestY1 - bestY0};
    }

    /** 队长位「入替」→ 部隊員入替 名单页：先按黑块定位按钮，点不进去再按固定点补点，每点完都回读页面 */
    private static boolean enterList(VdCore core) {
        /* 已经在「部隊員入替」名单页：直接挑刀，别再去乱点「入替」黑块
           （以前从「出不了阵」这条路进来时人已经在名单页，黑块扫到的是行里的黑按钮，一点就乱） */
        if (page(core) == Page.LIST) {
            log("  已经在「部隊員入替」名单页 → 直接按参数挑刀");
            return true;
        }
        /* 不在部隊選択页（还在过场/黑屏/别的页）就先等它稳下来再说 */
        if (!waitPage(core, Page.TEAM, 6, 400) && page(core) == Page.LIST) {
            log("  等到稳定时已经在「部隊員入替」名单页 → 直接按参数挑刀");
            return true;
        }
        log("  「入替」前页面=" + page(core) + "（" + pageDesc(core) + "）");
        int[] btn = findInBtn(core);
        if (btn != null) log("  在部隊選択页找到「入替」按钮中心（" + btn[0] + "," + btn[1] + "），高 " + btn[2]);
        else log("  ⚠ 没在部隊選択页找到「入替」黑块 → 退回固定坐标");

        int[][] points = new int[4][];
        points[0] = btn != null ? new int[]{btn[0], btn[1]} : null;
        points[1] = new int[]{(int) Math.round(ROW_IN_X * 2772), (int) Math.round(ROW1_Y * 1280)};
        points[2] = new int[]{2087, 272};
        points[3] = new int[]{2087, 322};

        for (int i = 0; i < points.length; i++) {
            if (points[i] == null) continue;
            log("  点隊長位「入替」第 " + (i + 1) + " 次（" + points[i][0] + "," + points[i][1] + "）");
            tap(core, points[i][0] * core.curWidth() / 2772, points[i][1] * core.curHeight() / 1280);
            if (waitPage(core, Page.LIST, 7, 400)) {
                log("  已进部隊員入替 名单页");
                return true;
            }
            log("    点完还在 " + page(core) + "（" + pageDesc(core) + "）");
            if (i == 0) {                     /* 第一下可能只把游戏窗口点醒，同一点再补一下 */
                tap(core, points[i][0] * core.curWidth() / 2772, points[i][1] * core.curHeight() / 1280);
                if (waitPage(core, Page.LIST, 7, 400)) {
                    log("  补一下之后已进部隊員入替 名单页");
                    return true;
                }
                log("    补点后仍在 " + page(core) + "（" + pageDesc(core) + "）");
            }
            sleep(300);
        }
        shoot(core, "flower_no_list");
        endReason = "队长位「入替」点了 3 种位置都没进「部隊員入替」名单页 → 停手（已存图，发我看看页面停在哪）";
        return false;
    }

    /** 隊長位「入替」→ 絞込 → 扫名单点「決定」→ 回部隊選択 → 装刀装 */
    private static boolean pick(VdCore core) {
        if (!enterList(core)) return false;
        log("  已进部隊員入替 → 点「絞込/並び」按参数筛刀");
        /* 弹窗开没开，用弹窗里那颗大绿「決定」来证：名单页上没有这么一大块绿。
           开不出来就连点 3 次，还开不出就停手，绝不在没弹窗的情况下乱点胶囊 */
        boolean dlg = false;
        int okGreen = 0;
        for (int i = 0; i < 3 && !dlg; i++) {
            tapRatio(core, LIST_FILTER_X, LIST_FILTER_Y);
            sleep(900);
            for (int w = 0; w < 4 && !dlg; w++) {
                Bitmap fb = grab(core);
                okGreen = greenCount(fb, R_OKGREEN);
                if (fb != null) fb.recycle();
                dlg = okGreen >= 3000;
                if (!dlg) sleep(350);
            }
            if (!dlg) log("  ↳ 点了「絞込/並び」但弹窗没开（決定绿块 " + okGreen + "）→ 再点一次");
        }
        if (!dlg) {
            shoot(core, "flower_no_filter_dialog");
            endReason = "「絞込/並び」点了 3 次弹窗都没开（決定绿块 " + okGreen
                    + "）→ 停手（已存图，请把这次的图发我）";
            return false;
        }
        if (!waitPage(core, Page.DIALOG, 4, 300)) log("  ↳ 弹窗已开（決定绿块 " + okGreen + "），页面判定没跟上，继续按弹窗处理");

        /* 弹窗里每一项都点一次 + 回读确认：全灭 → 按参数点亮 → 该灭的灭掉。
           任何一项点不亮就停手报错，绝不再拿着没筛过的名单往下挑。 */
        tapRatio(core, F_CLEAR_X, F_CLEAR_Y);
        sleep(500);
        boolean[] tp = {TP0, TP1, TP2, TP3, TP4, TP5, TP6, TP7};
        boolean okPick = true;
        for (int i = 0; i < 8 && okPick; i++) okPick = setPill(core, i, tp[i], tpName(i));
        if (okPick) okPick = setPill(core, PI_INIT, POL_INIT, "初");
        if (okPick) okPick = setPill(core, PI_KAI, POL_KAI, "極");
        if (okPick) okPick = setPill(core, PI_EQ_ON, EQ_EQUIP && !EQ_UNEQ, "装備");
        if (okPick) okPick = setPill(core, PI_EQ_OFF, EQ_UNEQ && !EQ_EQUIP, "未装備");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) if (tp[i]) sb.append(sb.length() == 0 ? "" : "/").append(tpName(i));
        if (!okPick) {
            shoot(core, "flower_filter_fail");
            endReason = "絞込弹窗里有一项点不亮（" + lastPillFail + "）→ 停手，没有硬着头皮挑";
            return false;
        }
        log("  絞込已点亮并回读确认：刀种 " + (sb.length() == 0 ? "不限" : sb)
                + "，极化 " + polText() + "，刀装 " + eqText());
        log("  絞込条件：刀种 " + (sb.length() == 0 ? "不限" : sb)
                + "，极化 " + (POL_KAI && !POL_INIT ? "極" : POL_INIT && !POL_KAI ? "初" : "不限")
                + "，刀装 " + (EQ_EQUIP && !EQ_UNEQ ? "装備" : EQ_UNEQ && !EQ_EQUIP ? "未装備" : "不限")
                + "，刀剑等级 ≥ " + LV);

        tapRatio(core, F_OK_X, F_OK_Y);
        sleep(1000);
        if (!waitPage(core, Page.LIST, 6, 400)) {
            endReason = "絞込弹窗点了「決定」没回名单页 → 停手";
            return false;
        }

        boolean arrived = false;
        for (int attempt = 0; attempt < 3 && !arrived; attempt++) {
            String tappedPrint = lastPickFinger;
            int tapped = scanAndDecide(core);
            if (tapped < 0) {
                /* 名单里挑不到能刷的刀：不在这页干停，先退回本丸主界面，再收工 */
                boolean home = backToHome(core);
                endReason = Flower.lastScanNote
                        + (home ? " → 已退回本丸主界面，停止任务" : " → 没能退回本丸（卡在 " + page(core) + "），停止任务");
                return false;
            }
            log("  已点第 " + tapped + " 行的「決定」→ 等回部隊選択");
            sleep(900);
            if (waitPage(core, Page.TEAM, 8, 400)) {
                arrived = true;
                break;
            }
            /* 页面判不准时先多等几拍：点在按钮边缘、或界面在过场，4 秒不够看 */
            Page now = page(core);
            for (int w = 0; w < 3 && now == Page.UNKNOWN; w++) {
                sleep(800);
                now = page(core);
            }
            if (now == Page.LIST) {
                /* 没回部隊選択：先原地补点一次这一振的「決定」，还不动才记成跳过 */
                log("  ↳ 点了「決定」没回部隊選択 → 原地再点一次同一振的「決定」");
                int again = scanAndDecide(core);
                if (again >= 0 && waitPage(core, Page.TEAM, 6, 400)) {
                    arrived = true;
                    break;
                }
                if (tappedPrint != null) GRAY.add(tappedPrint);
                graySkipped++;
                log("  ⚠ 这振「決定」补点也没反应（按远征/内番占用处理，记成跳过）→ 回名单再找下一振");
                continue;
            }
            if (now == Page.TEAM) { arrived = true; break; }
            shoot(core, "flower_after_decide_" + now);
            endReason = "名单页点了「決定」后既没回部隊選択、也不在名单页（当前判成 " + now
                    + "）→ 停手（图已存，请把这次的图发我）";
            return false;
        }
        if (!arrived) {
            backToHome(core);
            endReason = "连着 3 振「決定」都点不动（远征/内番占用）→ 本次没有能出陣的刀，已退回本丸主界面后停止";
            return false;
        }
        return equip(core);
    }

    static String lastScanNote = "没有满足刷花条件的刀";
    /* 这一遍扫描里累计有多少行因为気力读不出被跳过（>0 就再回扫一遍） */
    private static int kiriUnkTotal = 0;
    private static int badShots = 0;      /* 可疑读数存图次数（每次任务最多 12 张） */
    private static int sw = 2772, sh = 1280;
    static String lastPickFinger = null;

    /**
     * 扫名单找第一振可用的：每屏只认「完整可见」的行，滑动时留重叠，
     * 让每一振都有机会落在屏幕中部被看清；连续两屏内容一模一样就算到底。
     */
    /** 这一屏有没有可疑读数（读不出 / 数字跟条对不上）：返回一句说明，没有就 null */
    private static String suspect(List<IreiCore.Row> rows, int H) {
        for (IreiCore.Row r : rows) {
            int decY = r.y - (int) Math.round(DEC_OFF_Y * H / 1280f);
            if (decY < 0.22 * H || decY > 0.86 * H) continue;
            int i = rows.indexOf(r) + 1;
            if (r.kiri < 0) return "第 " + i + " 行 気力读不出（raw=" + r.raw + " 距离 " + r.kiriBest + "）";
            if (KR > 0 && r.kiri >= KR && r.barPct >= 0 && r.barPct <= KR - 10)
                return "第 " + i + " 行 数字 " + r.kiri + " 但条只有 " + r.barPct + "%";
        }
        return null;
    }

    /** 两帧同一屏的读数合起来：每一行都取「读得最全」的那次（気力/等级/按钮/刀装各字段单独挑） */
    private static List<IreiCore.Row> mergeRows(List<IreiCore.Row> a, List<IreiCore.Row> b) {
        List<IreiCore.Row> out = new ArrayList<>(a.size());
        for (int i = 0; i < a.size(); i++) {
            IreiCore.Row x = a.get(i), y = b.get(i);
            if (x.kiri < 0 && y.kiri >= 0) x.kiri = y.kiri;
            if (x.kiriLo < 0 && y.kiriLo >= 0) { x.kiriLo = y.kiriLo; x.kiriHi = y.kiriHi; }
            if (x.lv < 0 && y.lv >= 0) x.lv = y.lv;
            if (x.canPick == -1 && y.canPick != -1) x.canPick = y.canPick;
            if (x.filled == -1 && y.filled != -1) x.filled = y.filled;
            if (x.teamNo == -9 && y.teamNo != -9) x.teamNo = y.teamNo;
            out.add(x);
        }
        return out;
    }

    /** 这一屏里有几行的気力数字没读出来（用来决定要不要重抓一帧） */
    private static int countKiriUnk(List<IreiCore.Row> rows, int H) {
        int n = 0;
        for (IreiCore.Row r : rows) {
            int decY = r.y - (int) Math.round(DEC_OFF_Y * H / 1280f);
            if (decY < 0.22 * H || decY > 0.86 * H) continue;   /* 贴边那两行本来就不点，不重抓 */
            if (r.kiri < 0) n++;
        }
        return n;
    }

    private static int scanAndDecide(VdCore core) {
        kiriUnkTotal = 0;
        int r = scanOnce(core);
        if (r != -1) return r;
        /* 这一遍有行因为「気力数字读不出」被跳过：不能就这么当成没有刀，
           滑回名单顶部再扫一遍，给这些行第二次露脸的机会（同一行第二遍通常就读出来了）。 */
        if (kiriUnkTotal > 0) {
            log("↳ 这一遍有 " + kiriUnkTotal + " 行気力没读出来 → 滑回名单顶部再扫一遍，确认没漏刀");
            scrollToTop(core);
            r = scanOnce(core);
        }
        return r;
    }

    /** 一遍完整扫描（从上往下） */
    private static int scanOnce(VdCore core) {
        String prev = "";
        int screenNo = 0;
        boolean lowAtBottomSeen = false;   /* 上一屏底部出现过「等级不够」的刀：再滑一屏确认后就能收工 */
        for (int n = 0; n < 20; n++) {
            screenNo++;
            Bitmap f = core.snapshot();
            if (f == null) break;
            List<IreiCore.Row> rows = Irei.scan(f);
            int W = f.getWidth(), H = f.getHeight();
            sw = W; sh = H;
            f.recycle();
            /* 判定只认気力数字。有行读不出时不是参数问题，而是那一帧不干净：
               换个时间点重抓重读，最多读 3 帧，再把三帧里每一行「读得最全」的那次合起来用。 */
            for (int retry = 1; retry <= 2 && countKiriUnk(rows, H) > 0; retry++) {
                log("  这一屏有 " + countKiriUnk(rows, H) + " 行気力读不出 → 重抓一帧再读（第 " + (retry + 1) + " 次读）");
                sleep(120 + retry * 80);                            /* 换个时间点抓，躲开动画最花的那一瞬 */
                Bitmap f2 = core.snapshot();
                if (f2 == null) continue;
                List<IreiCore.Row> again = Irei.scan(f2);
                f2.recycle();
                if (again.size() == rows.size()) rows = mergeRows(rows, again);   /* 行数不一样就不合，免得错位 */
            }
            /* 诊断用：这一屏只要出现「读不出」或「数字跟条对不上」，就把整屏存一张图。
               下次把图发我，就能在真帧上复现，不用再猜是哪一帧出的问题。 */
            String susp = suspect(rows, H);
            if (susp != null && badShots < 12) {
                badShots++;
                Bitmap bb = core.snapshot();
                if (bb != null) {
                    String pth = core.saveFrame(bb, "flower_bad_s" + screenNo + "_"
                            + new SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new Date()));
                    bb.recycle();
                    log("  ↳ " + susp + " → 已存图：" + pth);
                }
            }
            String show = Irei.show(rows);
            log("  第 " + screenNo + " 屏（" + rows.size() + " 行）：" + show);

            int picked = -1;
            int sKr = 0, sLv = 0, sLvUnk = 0, sGray = 0, sNotSure = 0, sEdge = 0, sKiriUnk = 0;
            for (IreiCore.Row r : rows) {
                int decY = r.y - (int) Math.round(DEC_OFF_Y * H / 1280f);
                /* 只点「整行完整露出来」的：贴顶、以及最下面被裁掉的那一行都只读不点，
                   等它滑到中间再点（真机上点底部那行的「決定」经常没反应，会把好刀当成"点不动"丢掉） */
                if (decY < 0.22 * H || decY > 0.86 * H) { sEdge++; continue; }
                if (r.kiri < 0) {                                        /* 気力只看数字：三帧都没读全时，能定出区间就按区间判，定不出才跳过 */
                    if (r.kiriHi >= 0 && KR > 0 && r.kiriHi < KR) {
                        /* 数字只认出几位，但把没认出的位填满也到不了设定值 —— 这是确定的结论，不是猜 */
                        log("  → 第 " + (rows.indexOf(r) + 1) + " 行 気力只认出「" + r.raw + "」，"
                                + "不管缺的那位补几都最多 " + r.kiriHi + "，肯定没到 " + KR + " → 挑它");
                        r.kiri = r.kiriHi;
                    } else {
                        sKiriUnk++;
                        log("  → 第 " + (rows.indexOf(r) + 1) + " 行 気力三帧都没读全（raw=" + r.raw
                                + "，区间 " + (r.kiriHi < 0 ? "定不出" : r.kiriLo + "~" + r.kiriHi)
                                + "，条参考值 " + (r.barPct < 0 ? "看不全" : r.barPct + "%")
                                + "）→ 跳过这振（判定只认数字，不猜）");
                        continue;
                    }
                }
                /* 跟気力条对一遍：数字说「已经到设定值」，可条明显没满（差 10 个点以上）——
                   条满不满是一眼能看出来的，短了就是没满，说明这次数字读错了，
                   不能因为它把一振没刷够的刀漏掉，按没刷够照挑，日志留痕。 */
                if (KR > 0 && r.kiri >= KR && r.barPct >= 0 && r.barPct <= KR - 10) {
                    log("  → 第 " + (rows.indexOf(r) + 1) + " 行 数字读成 " + r.kiri + "，但条只填了 "
                            + r.barPct + "%、明显没到 " + KR + " → 这次数字读错了，按没刷够照挑它");
                    r.kiri = r.barPct;
                    r.kiriFromBar = true;
                }
                /* 左侧竖排标签只用来“说明这振在哪支部队”，挑不挑得动看按钮：
                   标签是别的部队但「決定」是红的（那支部队遠征已结束、待机）→ 照样可以挑；
                   「決定」灰 = 那支部队还在遠征/内番（或本部队队长位）→ 跳过 */
                if (r.teamNo == -2) { sNotSure++; continue; }           /* 标签格没进画面：判不准，不点 */
                if (r.teamNo > 0 && r.canPick != 1) { sNotSure++; continue; }   /* 带标签的行只认红的按钮，判不准就不冒险 */
                if (r.canPick == -1) { sNotSure++; continue; }
                if (r.canPick == 0) {                                  /* 标签空、但按钮是灰的：也点不动 */
                    sGray++;
                    String key = finger(r);
                    if (GRAY.add(key)) {
                        graySkipped++;
                        /* 认不得刀名，就把这一屏存下来，方便你事后一眼看出是哪一振 */
                        if (grayShots < 5) {
                            grayShots++;
                            Bitmap gs = core.snapshot();
                            if (gs != null) {
                                String p = core.saveFrame(gs, "flower_gray_"
                                        + new SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new Date()));
                                gs.recycle();
                                log("  ↳ 这振点不动，已存图：" + p);
                            }
                        }
                    }
                    log("  → 第 " + (rows.indexOf(r) + 1) + " 行 気力 " + r.kiri + "、Lv " + r.lv
                            + " 的「決定」是灰的（人在手入/内番等占用）→ 记住这振、跳过（本次已跳过 "
                            + graySkipped + " 振）");
                    continue;
                }
                if (r.lv < 0) { sLvUnk++; continue; }                  /* 等级读不出：不猜，跳过 */
                if (r.lv < LV) { sLv++; continue; }                    /* 等级不够（设定 ≥ LV） */
                if (KR > 0 && r.kiri >= KR) { sKr++; continue; }        /* 気力已经到设定值：这振不用刷了，别浪费轮次 */
                if (EQ_EQUIP && !EQ_UNEQ && r.filled != 1) continue;    /* 要求装備 */
                if (EQ_UNEQ && !EQ_EQUIP && r.filled != 0) continue;    /* 要求未装備 */
                picked = r.y;
                lastPickFinger = finger(r);
                log("  → 选这行：気力 " + r.kiri + (r.kiriFromBar ? "（条估）" : "")
                        + "（< " + KR + "）、Lv " + r.lv + "（≥ " + LV + " 达标）、"
                        + (r.filled == 1 ? "已装" : "空")
                        + "（" + (r.teamNo > 0 ? "标签 部隊" + cn(r.teamNo) + " 待机中、" : "标签空、")
                        + "按钮红的；距离 " + r.kiriBest + " 领先 " + r.kiriLead + "）");
                break;
            }
            kiriUnkTotal += sKiriUnk;
            log("  本屏筛掉：等级不足 " + sLv + " 行、等级读不出 " + sLvUnk + " 行、気力已达标 " + sKr
                    + " 行、按钮灰 " + sGray + " 行、判不准 " + sNotSure + " 行、贴边等滑动 " + sEdge
                    + " 行、気力读不出 " + sKiriUnk + " 行（门槛：Lv ≥ " + LV + "、気力 < " + KR + "）");
            /* 名单是按等级从高到低排的：滑着滑着本屏底部开始出现「等级不到门槛」的刀，
               说明再往下只剩等级不够的了 —— 下一屏要是也挑不到，就可以当成刷花结束条件。 */
            boolean lowNow = false;
            for (int i = Math.max(0, rows.size() - 2); i < rows.size(); i++) {
                IreiCore.Row r = rows.get(i);
                if (r.lv >= 0 && r.lv < LV) lowNow = true;
            }
            if (lowNow) {
                log("  ↳ 本屏底部出现等级不够的刀（Lv < " + LV + "）→ 再滑一屏确认，若也挑不到就结束刷花");
            }
            if (picked > 0) {
                tapDecide(core, picked, W, H);
                sleep(400);
                return screenNo;
            }

            if (lowAtBottomSeen) {
                /* 上一屏底部已经是「等级不够」的刀，这一屏也挑不到 → 当成刷花结束条件 */
                lastScanNote = "滑到只剩等级不够的刀（Lv < " + LV + "），没有满足刷花条件的刀（"
                        + progress() + "）";
                log("  " + lastScanNote);
                return -1;
            }

            /* 判到底：只认「这一滑画面到底动没动」，不比行文字（絞込 之后每行字都一样）。
               步长只走 3 行（约 522px），一屏 6 行 → 上下留 3 行重叠（半屏），
               万一某一下略滑过头一点，中间那几行也还在画面里，不会漏刀。 */
            int stepPx = (int) Math.round(3 * 174 * H / 1280f);
            Bitmap pre = core.snapshot();
            scrollBy(core, W, H, stepPx);
            waitStill(core, 1600);
            Bitmap nowF = core.snapshot();
            float diff = (pre != null && nowF != null) ? Ledger.frameDiff(pre, nowF) : 100f;
            if (pre != null) pre.recycle();
            if (nowF != null) nowF.recycle();
            log("  ↳ 第 " + screenNo + " 屏滑完：画面变化 " + String.format(Locale.US, "%.1f", diff)
                    + "%（步长 3 行 ≈ " + stepPx + "px，留 3 行重叠）");
            if (diff < 1.5f) {
                /* 这一滑没动：先换长手势再滑一次，仍不动才算到底 */
                log("  ↳ 这一滑没动 → 换长手势再滑一次，确认是不是到底了");
                Bitmap pre2 = core.snapshot();
                scrollBy(core, W, H, (int) Math.round(0.48 * H));
                waitStill(core, 1600);
                Bitmap now2 = core.snapshot();
                float diff2 = (pre2 != null && now2 != null) ? Ledger.frameDiff(pre2, now2) : 100f;
                if (pre2 != null) pre2.recycle();
                if (now2 != null) now2.recycle();
                log("  ↳ 再滑一次画面变化 " + String.format(Locale.US, "%.1f", diff2) + "%");
                if (diff2 < 1.5f) {
                    lastScanNote = "名单已经滑到底，没有满足刷花条件的刀（" + progress() + "）";
                    log("  " + lastScanNote);
                    return -1;
                }
            }
            lowAtBottomSeen = lowNow;
        }
        lastScanNote = "滑了 20 屏还没找到满足刷花条件的刀（" + progress() + "）";
        return -1;
    }

    /** 把名单滑回顶部：往下拖（内容往下走），拖到画面不再变化就认为到顶 */
    private static void scrollToTop(VdCore core) {
        for (int i = 0; i < 12; i++) {
            Bitmap pre = core.snapshot();
            core.scrollDrag((int) Math.round(0.45 * sw), (int) Math.round(0.20 * sh),
                    (int) Math.round(0.86 * sh), 6, 55, 150);
            waitStill(core, 1600);
            Bitmap now = core.snapshot();
            float diff = (pre != null && now != null) ? Ledger.frameDiff(pre, now) : 100f;
            if (pre != null) pre.recycle();
            if (now != null) now.recycle();
            if (diff < 1.5f) {
                log("  ↳ 已回到名单顶部（第 " + (i + 1) + " 次上滑画面没动）");
                return;
            }
        }
        log("  ↳ 上滑 12 次画面都还在动，就按当前这屏继续扫");
    }

    /** 名单往下滚一段：分步拖 + 抬手前停住（速度归零，不甩过头、到底也不回弹） */
    private static void scrollBy(VdCore core, int W, int H, int px) {
        int x = (int) Math.round(0.45 * W);
        int y1 = (int) Math.round(0.86 * H);
        int y2 = Math.max((int) Math.round(0.16 * H), y1 - px);
        core.scrollDrag(x, y1, y2, 6, 55, 150);
    }

    /**
     * 等画面真的停住再抓帧：连续两帧变化都 < 0.3% 才算稳（滑完那 0.3 秒画面还在自己滑/回弹，
     * 这时候抓到的行位置跟最终不一致，行距也乱）。稳了立刻返回，最多等 maxMs。
     */
    private static void waitStill(VdCore core, int maxMs) {
        long t0 = System.currentTimeMillis();
        Bitmap prev = core.snapshot();
        if (prev == null) {
            sleep(500);
            return;
        }
        int stable = 0;
        while (System.currentTimeMillis() - t0 < maxMs) {
            sleep(120);
            Bitmap now = core.snapshot();
            if (now == null) break;
            float d = Ledger.frameDiff(prev, now);
            prev.recycle();
            prev = now;
            if (d < 0.3f) {
                stable += 120;
                if (stable >= 240) break;
            } else {
                stable = 0;
            }
        }
        prev.recycle();
    }

    /**
     * 点这一行的「決定」：在右侧按钮那一竖条里找红色按钮块，点这块的中心。
     * 不按行高去推算 y —— 真机上贴边/被裁的行锚点会偏几十像素，推出来的点会落到两颗按钮中间的空隙上，
     * 表现为「点了没反应」，好刀就被当成点不动丢掉了。
     * 只认离本行应有位置 ±50px 以内、且够高的红块，宁可报可疑也不去点隔壁那一振。
     */
    private static void tapDecide(VdCore core, int rowY, int W, int H) {
        double want = rowY - DEC_OFF_Y * H / 1280.0;          /* 按钮中心应有位置 */
        int dx0 = (int) Math.round(2348.0 / 2772 * W), dx1 = (int) Math.round(2442.0 / 2772 * W);
        Bitmap f = core.snapshot();
        if (f != null && dx1 - dx0 > 20) {
            int w = dx1 - dx0;
            int[] col = new int[w * H];
            try {
                f.getPixels(col, 0, w, dx0, 0, w, H);
                int bestTop = -1, bestBot = -1;
                double bestD = 1e9;
                long bx0 = 0, bxn = 0;
                long sx = 0, sn = 0, st = -1;
                for (int y = 0; y <= H; y++) {
                    int n = 0;
                    long lx = 0;
                    if (y < H) {
                        for (int x = 0; x < w; x++) {
                            int p = col[y * w + x];
                            int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                            if (rr > 140 && gg < 95 && bb < 95) {
                                n++;
                                lx += x;
                            }
                        }
                    }
                    boolean on = n >= 40;
                    if (on) {
                        if (st < 0) {
                            st = y;
                            sx = 0;
                            sn = 0;
                        }
                        sx += lx;
                        sn += n;
                    } else if (st >= 0) {
                        int top = (int) st, bot = y - 1;
                        if (bot - top >= 60 && sn > 0) {          /* 够高的才算一颗完整按钮 */
                            double d = Math.abs((top + bot) / 2.0 - want);
                            if (d < bestD) {
                                bestD = d;
                                bestTop = top;
                                bestBot = bot;
                                bx0 = sx;
                                bxn = sn;
                            }
                        }
                        st = -1;
                    }
                }
                f.recycle();
                if (bestTop >= 0 && bxn > 0 && bestD <= 50) {
                    int cx = dx0 + (int) (bx0 / bxn), cy = (bestTop + bestBot) / 2;
                    if (bestD > 20) log("  ↳ 「決定」位置比推算的偏了 " + (int) bestD + "px → 按红块中心点 ("
                            + cx + "," + cy + ")");
                    tap(core, cx, cy);
                    return;
                }
                if (bestTop >= 0)
                    log("  ↳ 附近红块离本行太远（偏 " + (int) bestD + "px）→ 不赌，退回按行高推算");
            } catch (Throwable t) {
                try { f.recycle(); } catch (Throwable ig) { }
            }
        } else if (f != null) {
            f.recycle();
        }
        int decY2 = rowY - (int) Math.round(DEC_OFF_Y * H / 1280f);
        tap(core, (int) Math.round(0.8636 * W), decY2);
    }

    /** 「目録 → 本丸」要用的小模板（面板里那颗绿色「本丸」格），由 Pilot 传进来一次即可 */
    static android.content.Context CTX;

    /** 取「目録本丸」模板；取不到返回 null */
    private static Matcher.Tpl homeTile() {
        android.content.Context c = CTX;
        if (c == null) return null;
        try {
            for (Matcher.Tpl t : Matcher.loadAll(c, null)) if ("目録本丸".equals(t.name)) return t;
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * 挑不到刀时的收尾：把画面带回本丸主界面再停。
     *
     * 走的就是游戏里那颗固定按钮：右上「目録」(2676,64) → 面板里「本丸」。
     * 和以前不同的两点（都是真机上踩过的坑）：
     *   ① 绝不先点 (2470,62)：那颗在「部隊員入替」这种子页面上不是 ✕，是右上角的「設定」齿轮，
     *      一点就把设定菜单叫出来，后面几下全打在设定页上，永远回不去；
     *   ② 面板开了以后不是盲点死坐标，而是拿「目録本丸」小模板在画面里找那颗绿格，
     *      找到才点它中心（老坐标 2190,345 其实也落在格里，问题是前面那一下先把设定打开了）。
     */
    private static boolean backToHome(VdCore core) {
        log("  没有能刷的刀 → 回本丸主界面：点右上「目録」→ 面板里点「本丸」那颗绿格");
        Matcher.Tpl tile = homeTile();
        if (tile == null) log("  ↳ 包里没找到「目録本丸」模板 → 这一版只能停在这儿");
        for (int i = 1; i <= 4; i++) {
            if (Ledger.atHome(core)) {
                log("  已回到本丸主界面");
                return true;
            }
            if (tile == null) break;
            log("  第 " + i + " 次归位：点右上「目録」(2676,64) → 等 1000ms 看面板有没有开");
            tapRatio(core, MENU_X, MENU_Y);
            sleep(1000);
            Bitmap f = core.snapshot();
            if (f == null) continue;
            List<Matcher.Hit> hits = Matcher.all(f, java.util.Collections.singletonList(tile), 4);
            f.recycle();
            Matcher.Hit best = null;
            double top = 0;
            for (Matcher.Hit h : hits) {
                top = Math.max(top, h.score);
                if (h.score >= 0.80 && (best == null || h.score > best.score)) best = h;
            }
            if (best == null) {
                log("  ↳ 面板没认出来（「本丸」格最高 " + String.format(Locale.US, "%.3f", top)
                        + "）→ 再点一次目録");
                sleep(700);
                continue;
            }
            log("  ↳ 认出面板里的「本丸」格 " + String.format(Locale.US, "%.3f", best.score)
                    + " @" + best.x + "," + best.y + " → 点它中心 (" + best.cx() + "," + best.cy() + ")");
            core.tapAt(best.cx(), best.cy());
            sleep(1600);
            if (Ledger.atHome(core)) {
                log("  已回到本丸主界面");
                return true;
            }
            log("  ↳ 点了「本丸」还没回主界面 → 再来一轮");
        }
        if (Ledger.atHome(core)) {
            log("  已回到本丸主界面");
            return true;
        }
        log("  ⚠ 试了几次都没回到本丸主界面 → 就停在这儿了（图已存）");
        shoot(core, "flower_back_home_fail");
        return false;
    }

    private static String finger(IreiCore.Row r) {
        return r.lv + "/" + r.kiri + "/" + r.filled;
    }

    /** 部队番号写成汉字，日志用 */
    private static String cn(int n) {
        switch (n) {
            case 1: return "一";
            case 2: return "二";
            case 3: return "三";
            case 4: return "四";
            case 5: return "五";
            default: return "?";
        }
    }

    /* ================= 装刀装 ================= */

    private static boolean equip(VdCore core) {
        log("  隊長位点「装備」→「装備変更」");
        tapRatio(core, ROW_EQ_X, ROW1_Y);
        sleep(900);
        if (!waitPage(core, Page.EQUIP, 6, 400)) {
            endReason = "点了「装備」但没进「装備変更」页 → 停手";
            return false;
        }
        tapRatio(core, EQ_OMAKASE_X, EQ_OMAKASE_Y);
        sleep(1300);
        int tan = tanCount(grab(core), R_SLOT_EQ);
        if (tan < 1500) {
            log("  「刀装おまかせ」后第一格还是空的（tan=" + tan + "）→ 再点一次");
            tapRatio(core, EQ_OMAKASE_X, EQ_OMAKASE_Y);
            sleep(1300);
            tan = tanCount(grab(core), R_SLOT_EQ);
        }
        log("  装備変更页第一格 tan=" + tan + (tan >= 1500 ? "（已装上）" : "（仍空，回部隊選択再复核）"));
        tapRatio(core, EQ_BACK_X, EQ_BACK_Y);
        sleep(900);
        if (!waitPage(core, Page.TEAM, 8, 400)) {
            endReason = "装備変更页点返回后没回部隊選択 → 停手";
            return false;
        }
        return true;
    }

    /* ================= 自动卸装 ================= */

    /**
     * 队长这振気力已达标、要换掉了：进「装備変更」点「全て外す」把刀装全卸掉，再回部隊選択。
     * 只清刀装那几格，馬/守/宝 不管；「全て外す」按下没有确认弹窗。
     * 这是挂机时的收尾动作，卸不掉不拦流程，只记一行日志，照常去挑下一振。
     */
    private static void unequipCaptain(VdCore core) {
        log("  隊長位点「装備」→「装備変更」→「全て外す」");
        tapRatio(core, ROW_EQ_X, ROW1_Y);
        sleep(900);
        if (!waitPage(core, Page.EQUIP, 6, 400)) {
            log("  ⚠ 点了「装備」没进「装備変更」页 → 这次不卸装，照常去挑刀");
            return;
        }
        int before = tanCount(grab(core), R_SLOT_EQ);
        tapRatio(core, EQ_OFF_ALL_X, EQ_OFF_ALL_Y);
        sleep(900);
        int after = tanCount(grab(core), R_SLOT_EQ);
        log("  「全て外す」前第一格 tan=" + before + " → 后 tan=" + after
                + (after <= 500 ? "（刀装已清空）" : "（还没清空）"));
        if (after > 500 && before > 500) {
            log("  ↳ 再点一次「全て外す」");
            tapRatio(core, EQ_OFF_ALL_X, EQ_OFF_ALL_Y);
            sleep(900);
            after = tanCount(grab(core), R_SLOT_EQ);
            log("  再点后 tan=" + after + (after <= 500 ? "（已清空）" : "（仍没清空，照常去挑刀）"));
        }
        tapRatio(core, EQ_BACK_X, EQ_BACK_Y);
        sleep(900);
        if (!waitPage(core, Page.TEAM, 8, 400)) {
            log("  ⚠ 装備変更页点返回后没回部隊選択 → 再点一次左上返回");
            tapRatio(core, EQ_BACK_X, EQ_BACK_Y);
            sleep(900);
            if (waitPage(core, Page.TEAM, 6, 400)) log("  已回到部隊選択");
            else log("  ⚠ 仍没回部隊選択，交给外层逐页退出");
        } else {
            log("  已回到部隊選択");
        }
    }

    /* ================= 读部隊選択页 ================= */

    /** 读隊長位：{気力, 刀装第一格(1装/0空/-1判不准), tan, 0} */
    public static int[] readTeam(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return new int[]{-1, -1, 0, 0};
        int W = b.getWidth(), H = b.getHeight();
        /* 気力直接复用「自动换队长」那套 Fatigue 读数：同一页、同一行、同一种字号，
           真机上长期跑过，打出 100 也能读成 100。之前另写一套只看两位数字的模板，
           一遇到 100 就只剩下最后那个 0，才被读成 0。 */
        StringBuilder kr = new StringBuilder();
        int kiri = Fatigue.read(b, kr, Fatigue.MODE_MAIN)[0];
        lastKiriRaw = kr.toString();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        b.recycle();
        if (kiri < 0) log("  ⚠ 隊長位気力读数\"" + lastKiriRaw + "\" → 当读不出处理");
        int tan = tanCount(px, W, H, R_SLOT_TEAM);
        int filled = tan >= 2000 ? 1 : tan <= 500 ? 0 : -1;
        return new int[]{kiri, filled, tan, 0};
    }

    /** 上一次隊長位気力识别的六行原始串，日志用 */
    private static String lastKiriRaw = "";

    private static String teamDesc(int[] tr) {
        return "気力 " + (tr[0] < 0 ? "读不出" : String.valueOf(tr[0]))
                + "（原始 '" + lastKiriRaw + "'），刀装第一格 "
                + (tr[1] == 1 ? "已装" : tr[1] == 0 ? "空" : "判不准") + "（tan=" + tr[2] + "）";
    }

    /* ================= 页面判据（没有模板，全靠像素块） ================= */

    private static Page page(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return Page.UNKNOWN;
        /* 顺序：弹窗（两块绿）→ 部隊選択（顶部五条红页签 / 右下橙色いざ出陣）→ 名单页（絞込黑块）
           → 装備変更（刀装おまかせ黑块）。部队页签是最稳的身份证：实测红条 26000 上下，
           装備変更只有 3400、名单页和弹窗是 0。 */
        Page p;
        if (greenCount(b, R_OKGREEN) >= 2000 || greenCount(b, R_YESGREEN) >= 3000) p = Page.DIALOG;
        else if (redCount(b, R_TABS_RED) >= 12000 || orangeCount(b, R_SORTIE) >= 5000) p = Page.TEAM;
        else if (darkCount(b, R_FILTER) >= 5000) p = Page.LIST;
        else if (darkCount(b, R_OMAKASE) >= 4000) p = Page.EQUIP;
        else p = Page.UNKNOWN;
        b.recycle();
        return p;
    }

    /** 数偏红的像素（部隊選択顶部页签那种红） */
    private static int redCount(Bitmap b, int[] r) {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        int x0 = (int) Math.round(r[0] * W / BW), x1 = (int) Math.round(r[1] * W / BW);
        int y0 = (int) Math.round(r[2] * H / BH), y1 = (int) Math.round(r[3] * H / BH);
        int n = 0;
        for (int y = y0; y < y1 && y < H; y++) {
            for (int x = x0; x < x1 && x < W; x++) {
                int p = px[y * W + x];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                if (rr > 150 && gg < 95 && bb < 95) n++;
            }
        }
        return n;
    }

    private static boolean waitPage(VdCore core, Page want, int times, int gapMs) {
        for (int i = 0; i < times; i++) {
            if (page(core) == want) return true;
            sleep(gapMs);
        }
        return page(core) == want;
    }

    private static boolean inSlotView(VdCore core) {
        Bitmap b = core.snapshot();
        if (b == null) return false;
        int slots = darkCount(b, R_SLOT_TEAM);
        int eq = darkCount(b, R_EQUIPBTN);
        b.recycle();
        log("    刀装视图判据：刀装三格暗像素 " + slots + "，装備按钮暗像素 " + eq);
        return slots >= 2500 && slots <= 9000 && eq >= 8000;
    }

    /* ================= 像素工具 ================= */

    private static Bitmap grab(VdCore core) {
        Bitmap b = core.snapshot();
        return b == null ? Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) : b;
    }

    private static int darkCount(Bitmap b, int[] r) {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        return darkCount(px, W, H, r);
    }

    private static int darkCount(int[] px, int W, int H, int[] r) {
        int x0 = (int) Math.round(r[0] * W / BW), x1 = (int) Math.round(r[1] * W / BW);
        int y0 = (int) Math.round(r[2] * H / BH), y1 = (int) Math.round(r[3] * H / BH);
        int n = 0;
        for (int y = y0; y < y1 && y < H; y++) {
            for (int x = x0; x < x1 && x < W; x++) {
                int p = px[y * W + x];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                if (Math.max(rr, Math.max(gg, bb)) < 95) n++;
            }
        }
        return n;
    }

    private static int greenCount(Bitmap b, int[] r) {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        int x0 = (int) Math.round(r[0] * W / BW), x1 = (int) Math.round(r[1] * W / BW);
        int y0 = (int) Math.round(r[2] * H / BH), y1 = (int) Math.round(r[3] * H / BH);
        int n = 0;
        for (int y = y0; y < y1 && y < H; y++) {
            for (int x = x0; x < x1 && x < W; x++) {
                int p = px[y * W + x];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                if (gg > 130 && rr > 60 && rr < 175 && bb < 110) n++;
            }
        }
        return n;
    }

    private static int orangeCount(Bitmap b, int[] r) {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        int x0 = (int) Math.round(r[0] * W / BW), x1 = (int) Math.round(r[1] * W / BW);
        int y0 = (int) Math.round(r[2] * H / BH), y1 = (int) Math.round(r[3] * H / BH);
        int n = 0;
        for (int y = y0; y < y1 && y < H; y++) {
            for (int x = x0; x < x1 && x < W; x++) {
                int p = px[y * W + x];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                if (rr > 195 && gg > 85 && gg < 175 && bb < 85) n++;
            }
        }
        return n;
    }

    private static int tanCount(Bitmap b, int[] r) {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        return tanCount(px, W, H, r);
    }

    private static int tanCount(int[] px, int W, int H, int[] r) {
        int x0 = (int) Math.round(r[0] * W / BW), x1 = (int) Math.round(r[1] * W / BW);
        int y0 = (int) Math.round(r[2] * H / BH), y1 = (int) Math.round(r[3] * H / BH);
        int n = 0;
        for (int y = y0; y < y1 && y < H; y++) {
            for (int x = x0; x < x1 && x < W; x++) {
                int p = px[y * W + x];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                int mx = Math.max(rr, Math.max(gg, bb)), mn = Math.min(rr, Math.min(gg, bb));
                if (rr > 170 && gg > 130 && bb < 170 && mx - mn > 35) n++;
            }
        }
        return n;
    }

    /* ================= 杂项 ================= */

    static void tap(VdCore core, int x, int y) {
        core.tapAt(x, y);
    }

    static void tapRatio(VdCore core, double rx, double ry) {
        core.tapAt((int) Math.round(rx * core.curWidth()), (int) Math.round(ry * core.curHeight()));
    }

    static void sleep(int ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    private static String tpName(int i) {
        String[] n = {"短刀", "脇差", "打刀", "太刀", "大太刀", "槍", "薙刀", "剣"};
        return n[Math.max(0, Math.min(7, i))];
    }

    static void log(String s) {
        VdService.detail(s);
        /* 前台卡第三行：只留最新一条（紧凑卡），不滚历史 */
        VdService.cardCompact("flower", true);
        VdService.cardBrief("flower", s);
    }

    /** 第二行「目标 N 振，完成 n 振」：done 一变就刷新 */
    static void live() {
        String t = "目标 " + COUNT + " 振，完成 " + done + " 振";
        VdService.cardLive("flower", t);
        VdService.notifySub(t);
    }

    static String tpText() {
        boolean[] tp = {TP0, TP1, TP2, TP3, TP4, TP5, TP6, TP7};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) if (tp[i]) sb.append(sb.length() == 0 ? "" : "/").append(tpName(i));
        return sb.length() == 0 ? "不限" : sb.toString();
    }

    static String polText() {
        if (POL_INIT && POL_KAI) return "初＋極";
        if (POL_INIT) return "初";
        if (POL_KAI) return "極";
        return "不限";
    }

    static String eqText() {
        if (EQ_EQUIP && EQ_UNEQ) return "不限";
        if (EQ_EQUIP) return "装備";
        if (EQ_UNEQ) return "未装備";
        return "不限";
    }
}
