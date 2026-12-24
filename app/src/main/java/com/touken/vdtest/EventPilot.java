package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 限时活动「催物連隊戦」独立模块（一个活动一份，参数/模板/卡片全部私有，不跟别的活动共用）。
 *
 * 与其它模块的边界：
 *   · 参数键一律 ev0_*（旧 ev_* 只在第一次读的时候搬一次过来，之后不再读）；
 *   · 模板一律连_活动页 / 连_出陣框 / 连_補充页 / 连_清算（不借用部队出阵那套页面模板）；
 *   · 卡片键 ev0，跟部队出阵的 sortie 卡互不影响；
 *   · 只共享底座：建屏注入（VdCore）、模板匹配（Matcher）、通知与卡片（VdService）。
 *
 * 一轮 = 出陣 → 打完这一场 → 回到活动页。轮数、进度都由本模块自己数。
 */
public class EventPilot {

    /* ===== 本模块私有参数键 ===== */
    static final String K_DIFF = "ev0_diff", K_TEAM = "ev0_team", K_CHG = "ev0_chg_cap",
            K_CHG_EVERY = "ev0_chg_every", K_KASOU = "ev0_kasou", K_REST = "ev0_rest",
            K_LOOP = "ev0_loop", K_TICKET = "ev0_ticket_on", K_NUM = "ev0_ticket_num";

    static final String CARD = "ev0";
    static final String[] DIFF_NAME = {"易", "普", "難", "超難(乱)"};

    /* ===== 参数（开跑时读一次） ===== */
    static int DIFF = 3;          /* 0..3 */
    static int TEAM = 0;          /* 0..4 */
    static int CHG_EVERY = 1;
    static int KASOU = 1;         /* 0=照常出阵 1=取消并停手 */
    static int REST = 1;          /* 轮间休息秒 */
    static int LOOP = 2;          /* 0=一直刷 */
    static int TICKET_NUM = 99;   /* 补充到多少个（上限 99） */
    static boolean CHG_ON = true;
    static boolean TICKET_ON = false;

    /* ===== 坐标（2772x1280 实测，运行按当前屏比例换算） ===== */
    private static final int[] DIFF_X = {686, 1217, 1748, 2247};
    private static final int DIFF_Y = 560;
    private static final int CUIMONO_TAB_X = 50, CUIMONO_TAB_Y = 610;
    private static final int BTN_TEAM_SEL_X = 2382, BTN_TEAM_SEL_Y = 1127;   /* 活动页「部隊選択」 */
    private static final int IZA_X = 2382, IZA_Y = 1114;                     /* 部隊選択页「いざ出陣!!」 */
    private static final int DECIDE_X = 1385, DECIDE_Y = 1147;               /* 出陣框「決定」 */
    private static final int PLUS_TICKET_X = 1862, PLUS_TICKET_Y = 200;      /* 出陣框手形行绿色＋ */
    private static final int SUP_DECIDE_X = 1385, SUP_DECIDE_Y = 1071;       /* 補充页「決定」 */
    private static final int SUP_MINUS_X = 1030, SUP_MINUS_Y = 920;          /* 補充页滑条「−」 */
    private static final int SUP_PLUS_X = 1650, SUP_PLUS_Y = 918;            /* 補充页滑条「＋」 */
    private static final int SUP_YES_X = 1642, SUP_YES_Y = 1022;             /* 補充二次确认「はい」 */
    private static final int BATTLE_X = 2438, BATTLE_Y = 1035;               /* 行動選択「現部隊で戦闘」 */
    private static final int KASOU_YES_X = 1642, KASOU_YES_Y = 912;          /* 刀装警告「はい」 */
    private static final int KASOU_NO_X = 1122, KASOU_NO_Y = 911;            /* 刀装警告「いいえ」 */
    private static final int[] TAB_X = {532, 719, 921, 1105, 1296};          /* 部隊選択页五个页签 */
    private static final int TAB_Y = 178;
    /* 行動選択页四颗菱形键（本模块只点「現部隊で戦闘」，另三颗只用来判断页面在不在，绝不点） */
    private static final int[][] DIAMONDS = {{2295, 792}, {2584, 791}, {2089, 1051}, {2438, 1035}};

    private static final double TH = 0.80;
    private static final long ROUND_LIMIT_MS = 20L * 60_000L;   /* 单轮上限 20 分钟 */

    /* ===== 运行状态 ===== */
    static int ROUND_DONE = 0, BATTLE_DONE = 0;
    private static List<Matcher.Tpl> EV = new ArrayList<>();
    private static VdCore CORE;

    public static void run(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        CORE = core;
        readParams(ctx, cb);
        EV = new ArrayList<>();
        for (Matcher.Tpl t : tpls) {
            if (t.name.startsWith("连_") || "警告_刀装".equals(t.name)) EV.add(t);
        }
        int has = 0;
        for (Matcher.Tpl t : EV) if (t.name.startsWith("连_")) has++;
        if (has < 4) {
            VdService.detail("催物連隊戦：活动模板不全（只有 " + has + "/4 张）→ 先把图发我，模板补齐再跑");
            return;
        }
        ROUND_DONE = 0;
        BATTLE_DONE = 0;
        VdService.cardOpen(CARD, "催物連隊戦 · " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))] + " · 第 1 戦");
        VdService.cardLine(CARD, "部队 第 " + (TEAM + 1) + " 队 · 循环 "
                + (LOOP <= 0 ? "一直刷" : LOOP + " 轮") + " · 轮间休息 " + REST + " 秒");
        VdService.cardLine(CARD, "换队长 " + (CHG_ON ? "开（第 1 轮必换，之后每 " + CHG_EVERY + " 轮）" : "关")
                + " · 刀装警告 " + (KASOU == 0 ? "照常出阵" : "取消并停手"));
        VdService.cardLine(CARD, "手形自动补充 " + (TICKET_ON ? "开（补到 " + TICKET_NUM + " 个）" : "关")
                + " · 虚拟战斗，不读伤情");
        VdService.notifySub("催物連隊戦 · " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))] + " · 准备出陣");
        VdService.detail("催物連隊戦开始：難易度 " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))]
                + "｜部队 第 " + (TEAM + 1) + " 队｜循环 " + (LOOP <= 0 ? "一直刷" : LOOP + " 轮")
                + "｜伤情：虚拟战斗，不做伤情判定，不因伤停机");

        String end = null;
        try {
            while (Pilot.running) {
                if (LOOP > 0 && ROUND_DONE >= LOOP) break;
                int round = ROUND_DONE + 1;
                VdService.notifySub("催物連隊戦 · 第 " + round + "/" + (LOOP <= 0 ? "-" : LOOP) + " 轮 · 归位准备出陣");
                VdService.detail("===== 催物連隊戦 第 " + round + " 轮开始 =====");

                /* ① 归位：不管在哪一屏 → 目録 → 出陣 */
                Pilot.homeToSortie(CORE, tpls, cb);
                sleep(600);

                /* ② 点「催物」页签：活动是你在参数里选好的，不认横幅、不做「是不是活动页」的判定 */
                tapN(CUIMONO_TAB_X, CUIMONO_TAB_Y);
                VdService.detail("  ↳ 点左侧「催物」页签 → 进活动页（按参数执行，不认横幅）");
                sleep(950);

                /* ③ 難易度：按位置点第 DIFF 格（超難和乱同格，只按位置） */
                tapN(DIFF_X[Math.max(0, Math.min(3, DIFF))], DIFF_Y);
                VdService.detail("  ↳ 難易度：按位置点第 " + (DIFF + 1) + " 格（" + DIFF_NAME[DIFF] + "）");
                sleep(500);

                /* ④ 部隊選択红钮 → 部隊選択页，核对页签（看不清也照样按参数点过去，不停） */
                tapN(BTN_TEAM_SEL_X, BTN_TEAM_SEL_Y);
                VdService.detail("  ↳ 点活动页「部隊選択」红钮 (" + BTN_TEAM_SEL_X + "," + BTN_TEAM_SEL_Y + ")");
                sleep(1000);
                ensureTeam(cb);
                maybeChangeLeader(cb);

                /* ⑤ いざ出陣 → 出陣框 */
                tapN(IZA_X, IZA_Y);
                sleep(1300);
                if (!sortieDialog(cb)) { end = "出陣框「決定」一直是灰的（手形补不上或小判不够）"; break; }

                /* ⑥ 连战直到回到活动页 */
                boolean done = battleLoop(cb);
                if (!done) { end = "这场没打完（战斗阶段超时或中途停下）"; break; }
                ROUND_DONE++;
                VdService.cardDone(CARD, "第 " + ROUND_DONE + " 轮完成 · 累计 " + BATTLE_DONE + " 戦");
                VdService.detail("===== 催物連隊戦 第 " + ROUND_DONE + " 轮完成（回到活动页）=====");
                VdService.notifySub("催物連隊戦 · 第 " + ROUND_DONE + " 轮完成 · 累计 " + BATTLE_DONE + " 戦");
                if (LOOP > 0 && ROUND_DONE >= LOOP) {
                    end = "已跑满 " + LOOP + " 轮";
                    break;
                }
                if (REST > 0) {
                    VdService.detail("  ↳ 轮间休息 " + REST + " 秒");
                    sleep(REST * 1000L);
                }
            }
        } catch (Throwable t) {
            VdService.detail("催物連隊戦出错：" + t);
        } finally {
            String head;
            if (end != null) head = "已停止：" + end;
            else if (Pilot.running) head = "已停止：跑到时间上限";
            else head = "你点了停止";
            VdService.cardDone(CARD, head + " · 完成 " + ROUND_DONE + " 轮 · 累计 " + BATTLE_DONE + " 戦");
            VdService.notifySub("催物連隊戦 " + head);
            VdService.detail("催物連隊戦结束：" + head + "（完成 " + ROUND_DONE + " 轮、累计 " + BATTLE_DONE + " 戦）");
        }
    }

    /* ================= 各阶段 ================= */

    /** 部隊選択页：先确认页面真的到了（橙色いざ出陣在），再看哪个页签是灰底选中态 */
    private static boolean toTeamPage(Pilot.Cb cb) {
        for (int i = 1; i <= 3 && Pilot.running; i++) {
            Pg p = look(cb);
            if (p != null && "部隊選択页".equals(p.name)) {
                VdService.detail("  ↳ 已在部隊選択页");
                return true;
            }
            tapN(BTN_TEAM_SEL_X, BTN_TEAM_SEL_Y);
            VdService.detail("  ↳ 第 " + i + " 次点活动页「部隊選択」红钮 (" + BTN_TEAM_SEL_X + "," + BTN_TEAM_SEL_Y + ")");
            sleep(900);
        }
        Pg p = look(cb);
        if (p != null && "部隊選択页".equals(p.name)) { VdService.detail("  ↳ 已在部隊選択页"); return true; }
        Bitmap f = norm(CORE.snapshot());
        if (f != null) VdService.detail("  ↳ 已存图：" + CORE.saveFrame(f, "没到部队页_"
                + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
        f = null;
        return false;
    }

    /**
     * 出陣前的自动更换队长：跟「部队出阵」同一套口径。
     * 参数判定：开关关着 → 不换；开着 → 第 1 轮必定换一次，之后每 CHG_EVERY 轮换一次。
     * 换的标准也同部队出阵：读六行気力，把気力最低（最累）的那把拖到队长位；读不到就跳过，绝不乱拖。
     */
    private static void maybeChangeLeader(Pilot.Cb cb) {
        if (!CHG_ON) {
            VdService.detail("  ↳ 换队长：参数「开启自动更换」是关的 → 不换");
            return;
        }
        int round = ROUND_DONE + 1;
        boolean due = (round == 1) || (CHG_EVERY > 0 && ((round - 1) % CHG_EVERY == 0));
        if (!due) {
            VdService.detail("  ↳ 换队长：本轮是第 " + round + " 轮，按参数每 " + CHG_EVERY
                    + " 轮换一次 → 本轮不换");
            return;
        }
        VdService.detail("  ↳ 换队长：第 " + round + " 轮到了该换的时候（第 1 轮必换，之后每 "
                + CHG_EVERY + " 轮）→ 读気力");
        sleep(500);
        Bitmap b = norm(CORE.snapshot());
        if (b == null) { VdService.detail("  ↳ 换队长：抓帧失败，本次跳过"); return; }
        int[] v = null;
        StringBuilder d = new StringBuilder();
        int[] a = Fatigue.read(b, d, Fatigue.MODE_MAIN);
        int un = 0;
        for (int x : a) if (x < 0) un++;
        if (un < 3) {
            v = a;
            VdService.detail("  ↳ 六行気力：" + Fatigue.show(a));
        } else {
            StringBuilder d2 = new StringBuilder();
            int[] c = Fatigue.read(b, d2, Fatigue.MODE_RADAR);
            int un2 = 0;
            for (int x : c) if (x < 0) un2++;
            if (un2 < 3) {
                v = c;
                VdService.detail("  ↳ 六行気力（雷达页几何）：" + Fatigue.show(c));
            } else {
                VdService.detail("  ↳ 换队长：两种几何都读不出気力（" + Fatigue.show(a) + " ｜ "
                        + Fatigue.show(c) + "）→ 本次不换，不乱拖");
            }
        }
        b.recycle();
        if (v == null) return;
        int best = -1, bv = Integer.MAX_VALUE;
        for (int i = 0; i < 6; i++) if (v[i] >= 0 && v[i] < bv) { bv = v[i]; best = i; }
        if (best < 0) { VdService.detail("  ↳ 换队长：一把都没读出来 → 本次不换"); return; }
        if (best == 0) { VdService.detail("  ↳ 换队长：気力最低的已经是队长位，不用换"); return; }
        int sx = X((int) Math.round(Fatigue.PORTRAIT_X * 2772.0));
        int sy = Y((int) Math.round(Fatigue.ROW_Y[best] * 1280.0));
        int dy = Y((int) Math.round(Fatigue.ROW_Y[0] * 1280.0));
        VdService.detail("  ↳ 换队长：把第 " + (best + 1) + " 行（気力 " + bv + "）拖到队长位 (" + sx + "," + sy + ")→(" + sx + "," + dy + ")");
        CORE.dragAt(sx, sy, sx, dy, 700, 12, 45);
        sleep(1500);
        Bitmap b2 = norm(CORE.snapshot());
        if (b2 == null) return;
        StringBuilder d3 = new StringBuilder();
        int[] v2 = Fatigue.read(b2, d3, Fatigue.MODE_MAIN);
        if (v2[0] < 0) {
            StringBuilder d4 = new StringBuilder();
            v2 = Fatigue.read(b2, d4, Fatigue.MODE_RADAR);
        }
        b2.recycle();
        if (v2[0] >= 0 && v2[0] == bv)
            VdService.detail("  ↳ ✔ 换队长成功：队长位现在是気力 " + bv + " 的那把");
        else
            VdService.detail("  ↳ 换队长复查：队长位读数是 " + (v2[0] < 0 ? "读不出" : String.valueOf(v2[0]))
                    + "（目标 " + bv + "），按结果继续，不重试");
    }

    /** 部隊選択页：先看哪个页签是灰底选中态，不是参数里的队就点过去 */
    private static void ensureTeam(Pilot.Cb cb) {
        int sel = selectedTeam(cb);
        String selTxt = sel < 0 ? "看不准" : ("第 " + (sel + 1) + " 队");
        if (sel == TEAM) {
            VdService.detail("  ↳ 部队核对：当前选中的就是" + selTxt + "，不乱点");
            return;
        }
        tapN(TAB_X[Math.max(0, Math.min(4, TEAM))], TAB_Y);
        VdService.detail("  ↳ 部队核对：当前是" + selTxt + "，参数要第 " + (TEAM + 1)
                + " 队 → 点页签 (" + TAB_X[TEAM] + "," + TAB_Y + ")");
        sleep(800);
        int after = selectedTeam(cb);
        VdService.detail("  ↳ 部队核对结果：" + (after == TEAM ? "已经切到第 " + (TEAM + 1) + " 队"
                : "还是没切过去（页签 " + (after < 0 ? "看不准" : "第 " + (after + 1) + " 队") + "）"));
    }

    /** 扫页签条：选中态是灰底（低饱和 150~235），未选中是红底；返回 0..4 或 -1 */
    private static int selectedTeam(Pilot.Cb cb) {
        Bitmap f = CORE.snapshot();
        if (f == null) return -1;
        int y = Y(TAB_Y);
        int x0 = X(380), x1 = X(1600);
        int bestLen = 0, bestCenter = -1;
        int runStart = -1;
        for (int x = x0; x < x1; x++) {
            int c = f.getPixel(x, y);
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            boolean gray = Math.abs(r - g) < 16 && Math.abs(g - b) < 16 && r > 150 && r < 236;
            if (gray) {
                if (runStart < 0) runStart = x;
            } else {
                if (runStart >= 0) {
                    int len = x - runStart;
                    if (len > bestLen) { bestLen = len; bestCenter = (runStart + x) / 2; }
                    runStart = -1;
                }
            }
        }
        if (runStart >= 0) {
            int len = x1 - runStart;
            if (len > bestLen) { bestLen = len; bestCenter = (runStart + x1) / 2; }
        }
        f.recycle();
        if (bestLen < X(80)) {
            VdService.detail("  ↳ 部队核对：页签条上没找到灰底选中态（最长灰块 " + bestLen + "px）");
            return -1;
        }
        int idx = -1;
        int bestD = Integer.MAX_VALUE;
        for (int i = 0; i < TAB_X.length; i++) {
            int d = Math.abs(X(TAB_X[i]) - bestCenter);
            if (d < bestD) { bestD = d; idx = i; }
        }
        if (bestD > X(160)) {
            VdService.detail("  ↳ 部队核对：灰底位置 " + bestCenter + " 离五个页签都太远，判不出是第几队");
            return -1;
        }
        return idx;
    }

    /**
     * 出陣框：看「決定」绿/灰。
     * 绿 = 有手形，直接点进图；灰 = 手形不足，按参数去补充页补到 TICKET_NUM 个再回来。
     */
    private static boolean sortieDialog(Pilot.Cb cb) {
        int topUpTries = 0;
        int miss = 0, izaRetry = 0;
        for (int i = 0; i < 40 && Pilot.running; i++) {
            Pg p = look(cb);
            if (p != null && "警告_刀装".equals(p.name)) {
                if (KASOU == 0) {
                    tapN(KASOU_YES_X, KASOU_YES_Y);
                    VdService.detail("  ↳ 刀装不全警告：按参数「照常出阵」点「はい」");
                    sleep(1200);
                    continue;
                }
                tapN(KASOU_NO_X, KASOU_NO_Y);
                VdService.detail("  ↳ 刀装不全警告：按参数「取消并停手」点「いいえ」，停机");
                return false;
            }
            if (p != null && "出陣框".equals(p.name)) {
                boolean green = isGreen(px(DECIDE_X, DECIDE_Y));
                if (green) {
                    VdService.detail("  ↳ 出陣框「決定」是绿色（手形够）→ 直接点「決定」出陣，不做补充");
                    tapN(DECIDE_X, DECIDE_Y);
                    sleep(1200);
                    return true;
                }
                VdService.detail("  ↳ 出陣框「決定」是灰色（手形不足）@(" + X(DECIDE_X) + "," + Y(DECIDE_Y) + ")");
                if (!TICKET_ON) {
                    VdService.detail("  ↳ 「开启自动补充」是关的 → 停手，不进补充页（手形不够请手动补或改参数）");
                    return false;
                }
                if (topUpTries >= 2) {
                    VdService.detail("  ↳ 已经补过 2 次「決定」还是灰的（可能小判不够 / 到了上限）→ 停手存图");
                    Bitmap k = CORE.snapshot();
                    if (k != null) VdService.detail("  ↳ 已存图：" + CORE.saveFrame(k, "手形补不上_"
                            + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
                    return false;
                }
                topUpTries++;
                tapN(PLUS_TICKET_X, PLUS_TICKET_Y);
                VdService.detail("  ↳ 点出陣框手形行的绿色＋ (" + X(PLUS_TICKET_X) + "," + Y(PLUS_TICKET_Y) + ") 进补充页");
                sleep(1000);
                if (!topUp(cb)) return false;
                sleep(400);
                continue;
            }
            /* 没看到出陣框：多半是「いざ出陣」没点上，再补点几次，不直接停 */
            if (++miss >= 8 && izaRetry < 3) {
                izaRetry++;
                miss = 0;
                tapN(IZA_X, IZA_Y);
                VdService.detail("  ↳ 还没看到出陣框 → 第 " + izaRetry + " 次补点「いざ出陣」(" + IZA_X + "," + IZA_Y + ")");
                sleep(1200);
                continue;
            }
            sleep(350);
        }
        VdService.detail("  ↳ 等出陣框超时（没看到出陣框，补点了 3 次「いざ出陣」）→ 停手存图");
        Bitmap f = CORE.snapshot();
        if (f != null) VdService.detail("  ↳ 已存图：" + CORE.saveFrame(f, "没有出陣框_"
                + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
        return false;
    }

    /**
     * 补充页：把「補充数」设成 TICKET_NUM，点「決定」→ 二次确认「はい」→ 回出陣框。
     * 设数量用「先拖到最小 → 再点 ＋ (N-1) 次」：点击次数由自己数，不依赖读数字，落点一定准。
     */
    private static boolean topUp(Pilot.Cb cb) {
        boolean onPage = false;
        for (int i = 0; i < 12 && Pilot.running; i++) {
            Pg p = look(cb);
            if (p != null && ("補充页".equals(p.name) || "補充確認".equals(p.name))) { onPage = true; break; }
            sleep(400);
        }
        if (!onPage) {
            VdService.detail("  ↳ 没认出「通行手形補充」页 → 停手存图");
            Bitmap f = CORE.snapshot();
            if (f != null) VdService.detail("  ↳ 已存图：" + CORE.saveFrame(f, "补充页没认出_"
                    + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
            return false;
        }
        int target = Math.max(1, Math.min(99, TICKET_NUM));
        /* ① 按住滑条往左拖到最小（拖到底就是 1），再补几下「−」确保已经在 1 */
        CORE.dragAt(X(SUP_PLUS_X), Y(SUP_PLUS_Y), X(SUP_MINUS_X) - 40, Y(SUP_MINUS_Y), 260, 6, 40);
        sleep(300);
        for (int i = 0; i < 4; i++) { tapN(SUP_MINUS_X, SUP_MINUS_Y); sleep(140); }
        VdService.detail("  ↳ 补充数：先拖到最小（1），准备点 ＋ " + (target - 1) + " 次到 " + target);
        /* ② 一下一个点上去：点的次数就是数量，不需要读数字 */
        for (int i = 0; i < target - 1 && Pilot.running; i++) {
            tapN(SUP_PLUS_X, SUP_PLUS_Y);
            sleep(110);
        }
        VdService.detail("  ↳ 补充数已点到 " + target + "（" + (target - 1) + " 下 ＋）→ 点補充页「決定」");
        sleep(300);
        tapN(SUP_DECIDE_X, SUP_DECIDE_Y);
        sleep(900);
        tapN(SUP_YES_X, SUP_YES_Y);
        VdService.detail("  ↳ 二次确认「はい」→ 等补充完成回出陣框");
        sleep(1600);
        return true;
    }

    /** 连战：行動選択点「現部隊で戦闘」，结算页间隔点下方跳过，回到活动页算这一轮结束 */
    private static boolean battleLoop(Pilot.Cb cb) {
        long t0 = System.currentTimeMillis();
        long lastBottom = 0, lastBattle = 0;
        while (Pilot.running && System.currentTimeMillis() - t0 < ROUND_LIMIT_MS) {
            Bitmap f = CORE.snapshot();
            if (f == null) { sleep(300); continue; }
            String pg = null;
            Pg p = lookOn(f, cb);
            if (p != null) pg = p.name;
            if ("清算".equals(pg)) {
                if (System.currentTimeMillis() - lastBottom > 800) {
                    lastBottom = System.currentTimeMillis();
                    tapN((int) (0.5 * 2772), (int) (0.95 * 1280));
                    VdService.detail("  ↳ 结算页（連隊戦クリア）→ 间隔点下方加快跳过");
                }
                f.recycle();
                sleep(150);
                continue;
            }
            if ("活动页".equals(pg)) {
                f.recycle();
                VdService.detail("  ↳ 已回到活动页 → 这一轮打完");
                return true;
            }
            if ("出陣框".equals(pg)) {
                f.recycle();
                VdService.detail("  ↳ 战斗阶段又看到出陣框（多半是游戏回到活动页前的残留）→ 等它自己收");
                sleep(500);
                continue;
            }
            /* 行動選択：四颗菱形都在（深色），点右下「現部隊で戦闘」，3 秒倒计时别犹豫 */
            if (diamondsDark(f) && System.currentTimeMillis() - lastBattle > 1000) {
                lastBattle = System.currentTimeMillis();
                BATTLE_DONE++;
                VdService.cardLive(CARD, "第 " + (ROUND_DONE + 1) + " 轮 · 已打 " + BATTLE_DONE + " 戦");
                VdService.notifySub("催物連隊戦 · 第 " + (ROUND_DONE + 1) + " 轮 · 第 " + BATTLE_DONE + " 戦");
                tapN(BATTLE_X, BATTLE_Y);
                VdService.detail("  ↳ 行動選択 → 点「現部隊で戦闘」(" + X(BATTLE_X) + "," + Y(BATTLE_Y) + ")，累计 "
                        + BATTLE_DONE + " 戦");
                f.recycle();
                sleep(300);
                continue;
            }
            f.recycle();
            /* 战斗演出/会話/戦闘結果：点屏幕下方推进，节奏比参数里略慢，避免点飞 */
            if (System.currentTimeMillis() - lastBottom > 900) {
                lastBottom = System.currentTimeMillis();
                tapN((int) (0.5 * 2772), (int) (0.95 * 1280));
            }
            sleep(180);
        }
        VdService.detail("  ↳ 战斗阶段超时 " + (ROUND_LIMIT_MS / 60000) + " 分钟还没回到活动页 → 停手存图");
        Bitmap k = CORE.snapshot();
        if (k != null) VdService.detail("  ↳ 已存图：" + CORE.saveFrame(k, "战斗超时_"
                + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
        return false;
    }

    /* ================= 识别 ================= */

    static class Pg {
        String name;
        double score;
    }

    private static final int BASE_W = 2772, BASE_H = 1280;

    /** 模板是按 2772x1280 裁的：别的分辨率一律先等比缩放回基准再认，避免整屏认不出 */
    private static Bitmap norm(Bitmap f) {
        if (f == null) return null;
        int w = f.getWidth(), h = f.getHeight();
        if (w == BASE_W && h == BASE_H) return f;
        try {
            Bitmap o = Bitmap.createScaledBitmap(f, BASE_W, BASE_H, true);
            if (o != null && o != f) { f.recycle(); return o; }
        } catch (Throwable ignored) {}
        return f;
    }

    private static Pg look(Pilot.Cb cb) {
        Bitmap f = norm(CORE.snapshot());
        if (f == null) return null;
        Pg p = lookOn(f, cb);
        f.recycle();
        return p;
    }

    /** 认屏幕：只用「结构探针」（几个固定坐标的颜色），不看任何文字/横幅/模板 */
    private static Pg lookOn(Bitmap f, Pilot.Cb cb) {
        return probePage(f);
    }

    /**
     * 结构探针：弹窗会把页面压暗（外圈 (84,82,81)），据此先分「亮页 / 暗页 / 暗幕弹窗」三档，
     * 再按几个固定坐标的按钮颜色区分是哪一个界面。所有阈值都取自 2772×1280 的实测帧。
     */
    private static Pg probePage(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return null;
        int out = at(f, w, h, 200, 300);          /* 页面左上角：没弹窗时是米色，弹窗时被压暗 */
        int lum = ((out >> 16) & 255) * 3 + ((out >> 8) & 255) * 3 + (out & 255) * 3;
        lum /= 3;
        int btn = at(f, w, h, 2382, 1114);        /* 活动页红钮 / 部隊選択页橙钮 同一个点 */
        int r = (btn >> 16) & 255, g = (btn >> 8) & 255, b = btn & 255;
        if (lum >= 170) {                          /* 亮页 */
            if (r > 135 && g < 70 && b < 70) return pg("活动页", 0.50);
            if (r > 190 && g > 75 && g < 145 && b < 70) return pg("部隊選択页", 0.50);
            return null;
        }
        if (lum <= 60) {                           /* 全暗：清算页 / 战斗演出 / 行動選択 */
            int s = at(f, w, h, 1385, 300);
            int sl = (((s >> 16) & 255) + ((s >> 8) & 255) + (s & 255)) / 3;
            if (sl > 235) return pg("清算", 0.50);
            return null;
        }
        /* 中间档 = 页面被压暗的弹窗 */
        if (isGreen(at(f, w, h, 1642, 1022))) return pg("補充確認", 0.50);   /* 「はい」 */
        if (isGreen(at(f, w, h, 1385, 1071))) return pg("補充页", 0.50);      /* 補充页「決定」 */
        if (isGreen(at(f, w, h, 1650, 918))) return pg("警告_刀装", 0.50);    /* 刀装警告「はい」 */
        int edge = at(f, w, h, 2460, 1150);
        if ((((edge >> 16) & 255) + ((edge >> 8) & 255) + (edge & 255)) / 3 > 200)
            return pg("出陣框", 0.50);                                        /* 出陣框面板比補充页宽 */
        return null;
    }

    private static Pg pg(String name, double score) {
        Pg p = new Pg();
        p.name = name;
        p.score = score;
        return p;
    }

    private static int at(Bitmap f, int w, int h, int nx, int ny) {
        int x = (int) Math.round(nx * w / 2772.0);
        int y = (int) Math.round(ny * h / 1280.0);
        if (x < 0 || y < 0 || x >= w || y >= h) return 0;
        try { return f.getPixel(x, y); } catch (Throwable t) { return 0; }
    }

    /** 四颗菱形键是否都在（深色六边形按钮，战斗中只有行動選択页会同时出现） */
    private static boolean diamondsDark(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return false;
        int dark = 0;
        for (int[] d : DIAMONDS) {
            int x = (int) Math.round(d[0] * w / 2772.0);
            int y = (int) Math.round(d[1] * h / 1280.0);
            if (x < 0 || y < 0 || x >= w || y >= h) continue;
            int c = f.getPixel(x, y);
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            if (r < 90 && g < 90 && b < 90) dark++;
        }
        return dark >= 3;
    }

    /** 取当前屏上某个基准点（2772x1280 坐标）的颜色 */
    private static int px(int nx, int ny) {
        Bitmap f = CORE.snapshot();
        if (f == null) return 0;
        int x = X(nx), y = Y(ny);
        int c = 0;
        try {
            if (x >= 0 && y >= 0 && x < f.getWidth() && y < f.getHeight()) c = f.getPixel(x, y);
        } catch (Throwable ignored) {}
        f.recycle();
        return c;
    }

    private static boolean isGreen(int c) {
        if (c == 0) return false;
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return g > 110 && (g - b) > 60 && r < 180;   /* 実測 決定 (130,170,20)、刀装警告はい (131,161,44) */
    }

    /* ================= 工具 ================= */

    private static int X(int nx) { return (int) Math.round(nx * CORE.curWidth() / 2772.0); }

    private static int Y(int ny) { return (int) Math.round(ny * CORE.curHeight() / 1280.0); }

    private static void tapN(int nx, int ny) { CORE.tapAt(X(nx), Y(ny)); }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static void readParams(Context ctx, Pilot.Cb cb) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences("vd_pref", Context.MODE_PRIVATE);
        DIFF = clamp(Pilot.gi(sp, K_DIFF, legacy(sp, "ev_diff", 3)), 0, 3);
        TEAM = clamp(Pilot.gi(sp, K_TEAM, legacy(sp, "ev_team", 0)), 0, 4);
        CHG_ON = Pilot.gb(sp, K_CHG, true);
        CHG_EVERY = clamp(Pilot.gi(sp, K_CHG_EVERY, legacy(sp, "ev_chg_every", 1)), 1, 99);
        KASOU = clamp(Pilot.gi(sp, K_KASOU, legacy(sp, "ev_kasou", 1)), 0, 1);
        REST = clamp(Pilot.gi(sp, K_REST, legacy(sp, "ev_rest", 1)), 0, 60);
        LOOP = clamp(Pilot.gi(sp, K_LOOP, legacy(sp, "ev_loop", 2)), 0, 999);
        TICKET_ON = Pilot.gb(sp, K_TICKET, false);
        TICKET_NUM = clamp(Pilot.gi(sp, K_NUM, legacy(sp, "ev_ticket_num", 99)), 1, 99);
    }

    /** 老键只当第一次的默认值用（旧版本四活动共用 ev_*，现在按活动拆开，值搬一次） */
    private static int legacy(android.content.SharedPreferences sp, String k, int def) {
        return Pilot.gi(sp, k, def);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
