package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 限时活动「陸地連隊戦」独立模块（一个活动一份，参数/模板/卡片全部私有，不跟别的活动共用）。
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
    private static final int CUIMONO_TAB_X = 50, CUIMONO_TAB_Y = 610;   /* 出陣页左侧竖排「催物」 */
    private static final int BTN_TEAM_SEL_X = 2382, BTN_TEAM_SEL_Y = 1127;   /* 活动页「部隊選択」 */
    private static final int IZA_X = 2382, IZA_Y = 1114;                     /* 部隊選択页「いざ出陣!!」 */
    private static final int DECIDE_X = 1385, DECIDE_Y = 1147;               /* 出陣框「決定」 */
    private static final int PLUS_TICKET_X = 1877, PLUS_TICKET_Y = 211;      /* 出陣框手形行绿色＋（绿圈实测 x1852-1903 y192-231） */
    private static final int SUP_DECIDE_X = 1385, SUP_DECIDE_Y = 1071;       /* 補充页「決定」 */
    private static final int SUP_MINUS_X = 1018, SUP_MINUS_Y = 915;          /* 補充页滑条「−」（实测方块 975-1060 / y 880-950） */
    private static final int SUP_PLUS_X = 1755, SUP_PLUS_Y = 915;            /* 補充页滑条「＋」（实测方块 1715-1795，1650 落在滑轨上） */
    private static final int SUP_YES_X = 1642, SUP_YES_Y = 1022;             /* 補充二次确认「はい」 */
    private static final int BATTLE_X = 2438, BATTLE_Y = 1035;               /* 行動選択「現部隊で戦闘」 */
    private static final int KASOU_YES_X = 1642, KASOU_YES_Y = 912;          /* 刀装警告「はい」 */
    private static final int KASOU_NO_X = 1122, KASOU_NO_Y = 911;            /* 刀装警告「いいえ」 */
    private static final int[] TAB_X = {505, 721, 937, 1153, 1369};          /* 部隊選択页五个页签 */
    private static final int TAB_Y = 185;
    /* 行動選択页四颗菱形键（本模块只点「現部隊で戦闘」，另三颗只用来判断页面在不在，绝不点） */
    private static final int[][] DIAMONDS = {{2295, 792}, {2584, 791}, {2089, 1051}, {2438, 1035}};

    /* 左上「残敵数」数字框（基准 2772x1280）：深色小板里的白色数字，只把数字这一小段切进去读 */
    private static final int[] ENEMY_WIN = {146, 284, 58, 98};
    /* 同一块数字板的放宽版：原窗口读不出时依次退让，只为把两位数的「10」完整框进来 */
    private static final int[][] ENEMY_WINS = {
            ENEMY_WIN, {120, 278, 112, 112}, {134, 268, 92, 124}};
    /** 后台日志用：最近一次读到的原始串和窗口，读错时能一眼看出来 */
    static String LAST_LEFT_RAW = "";

    private static final double TH = 0.80;
    /* 不是「单轮最多跑多久」的时间上限（活动/刷图的循环不限时，用户口径），
       而是「卡住了多久」的保险丝：20 分钟既不记新场次、画面也不换，才算卡死。 */
    private static final long STALL_LIMIT_MS = 20L * 60_000L;
    private static final int MAX_BATTLES = 10;                  /* 超難/乱 固定 10 場，多认的只点不计 */


    /* ===== 运行状态 ===== */
    static int ROUND_DONE = 0, BATTLE_DONE = 0;
    static String EV_NAME = "陸地連隊戦";   /* 活动名直接取参数页里那个下拉选项，两处永远一致 */
    private static VdCore CORE;
    private static Context CTX;      /* 读数字要拿 assets 里的字形模板 */

    public static void run(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        CORE = core;
        CTX = ctx;
        try { Ledger.Glyph.load(ctx); } catch (Throwable ignored) {}
        readParams(ctx, cb);
        ROUND_DONE = 0;
        BATTLE_DONE = 0;
        VdService.cardOpen(CARD, EV_NAME + " · " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))] + " · 等待出陣");
        VdService.cardLine(CARD, "部队 第 " + (TEAM + 1) + " 队 · 循环 "
                + (LOOP <= 0 ? "一直刷" : LOOP + " 轮") + " · 轮间休息 " + REST + " 秒");
        VdService.cardLine(CARD, "换队长 " + (CHG_ON ? "开（第 1 轮必换，之后每 " + CHG_EVERY + " 轮）" : "关")
                + " · 刀装警告 " + (KASOU == 0 ? "照常出阵" : "取消并停手"));
        VdService.cardLine(CARD, "手形自动补充 " + (TICKET_ON ? "开（补到 " + TICKET_NUM + " 个）" : "关")
                + " · 虚拟战斗，不读伤情");
        VdService.notifySub(EV_NAME + " · " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))] + " · 准备出陣");
        VdService.detail(EV_NAME + "开始：難易度 " + DIFF_NAME[Math.max(0, Math.min(3, DIFF))]
                + "｜部队 第 " + (TEAM + 1) + " 队｜循环 " + (LOOP <= 0 ? "一直刷" : LOOP + " 轮")
                + "｜伤情：虚拟战斗，不做伤情判定，不因伤停机");

        String end = null;
        try {
            while (Pilot.running) {
                if (LOOP > 0 && ROUND_DONE >= LOOP) break;
                int round = ROUND_DONE + 1;
                VdService.notifySub(EV_NAME + " · 第 " + round + "/" + (LOOP <= 0 ? "-" : LOOP) + " 轮 · 归位准备出陣");
                /* 新一轮开始：上一轮结束时卡片被折叠成「第 N 轮完成」，这里要先把它重新打开，
                   不然第 2 轮已经在打，卡片还挂着「第 1 轮完成 · 累计 xx 戦」 */
                VdService.cardReopen(CARD, "第 " + round + " 轮 · 等待出陣");
                VdService.detail("===== " + EV_NAME + " 第 " + round + " 轮开始 =====");

                /* ① 归位：不管在哪一屏 → 目録 → 出陣 */
                Pilot.homeToSortie(CORE, tpls, cb);
                sleep(600);

                /* ② 认左侧页签：催物灰 = 活动页。先等页面稳定（淡入时整屏颜色都在变，不能这时点）再动手 */
                boolean onEvent = false;
                for (int cyc = 1; cyc <= 4 && Pilot.running; cyc++) {
                    String w = waitStable(cb, 5);            /* 最多等 5 秒，等到能明确读出页面 */
                    VdService.detail("  ↳ 第 " + cyc + " 轮：页面稳定为「" + w + "」");
                    if ("活动页".equals(w)) {
                        onEvent = true;
                        VdService.detail("  ↳ 已在活动页（左侧「催物」页签是灰底选中态）");
                        break;
                    }
                    if ("合戦場页".equals(w)) {
                        tapN(CUIMONO_TAB_X, CUIMONO_TAB_Y);
                        VdService.detail("  ↳ 点左侧「催物」页签 (" + CUIMONO_TAB_X + "," + CUIMONO_TAB_Y + ")");
                        sleep(800);
                    } else if ("部隊選択页".equals(w)) {
                        VdService.detail("  ↳ 现在停在部隊選択页 → 不点页签，先归位");
                        Pilot.homeToSortie(CORE, tpls, cb);
                        sleep(500);
                    } else {
                        VdService.detail("  ↳ 读不准页面（" + w + "）→ 重新归位（目録 → 出陣）再来");
                        Pilot.homeToSortie(CORE, tpls, cb);
                        sleep(500);
                    }
                }
                if (!onEvent) {
                    saveShot("进不了催物页");
                    end = "进不了催物页（左侧页签没切过去，没敢往下点）";
                    break;
                }

                /* ③ 難易度：第 DIFF 格（超難/乱同格）。点完再看一眼还在不在活动页 */
                tapN(DIFF_X[Math.max(0, Math.min(3, DIFF))], DIFF_Y);
                VdService.detail("  ↳ 難易度：按位置点第 " + (DIFF + 1) + " 格（" + DIFF_NAME[DIFF] + "）");
                sleep(700);
                VdService.detail("  ↳ 点完難易度，当前界面：" + whereNow(cb));

                /* ④ 部隊選択红钮：只有确认在活动页才点；每点一次看结果；不在活动页就先退回催物 */
                boolean onTeam = false;
                for (int i = 1; i <= 4 && Pilot.running; i++) {
                    String b4 = whereNow(cb);
                    if ("部隊選択页".equals(b4)) { onTeam = true; break; }
                    if (!"活动页".equals(b4)) {
                        VdService.detail("  ↳ 当前是「" + b4 + "」不是活动页 → 不乱点，先点回催物页签");
                        tapN(CUIMONO_TAB_X, CUIMONO_TAB_Y);
                        sleep(900);
                        continue;
                    }
                    tapN(BTN_TEAM_SEL_X, BTN_TEAM_SEL_Y);
                    sleep(1100);
                    String af = whereNow(cb);
                    VdService.detail("  ↳ 第 " + i + " 次点「部隊選択」红钮 (" + BTN_TEAM_SEL_X + ","
                            + BTN_TEAM_SEL_Y + ")：点前 活动页 → 点后 " + af);
                    if ("部隊選択页".equals(af)) { onTeam = true; break; }
                }
                if (!onTeam) {
                    saveShot("进不了部隊選択页");
                    end = "进不了部隊選択页（红钮点了页面没切过去，没敢往下点）";
                    break;
                }
                ensureTeam(cb);
                maybeChangeLeader(cb);

                /* ⑤ いざ出陣：只在部隊選択页点。换队长后页面会刷新一下（按钮会短暂变灰），先等它稳定 */
                boolean dlg = false;
                String settled = null;
                for (int i = 0; i < 4 && Pilot.running; i++) {          /* 最多等 2 秒让页面刷完 */
                    settled = whereNow(cb);
                    if ("部隊選択页".equals(settled)) break;
                    sleep(500);
                }
                if (!"部隊選択页".equals(settled)) {
                    Bitmap f0 = CORE.snapshot();
                    if (f0 != null) {
                        VdService.detail("  ↳ 换队长后等了 2 秒还是「" + settled + "」，取样 " + sampleHex(f0, f0.getWidth(), f0.getHeight()));
                        f0.recycle();
                    }
                }
                boolean tried = false;
                for (int i = 1; i <= 3 && Pilot.running; i++) {
                    String b4 = whereNow(cb);
                    if (!"部隊選択页".equals(b4)) {
                        VdService.detail("  ↳ 想点いざ出陣，但当前是「" + b4 + "」→ 不盲点，停手");
                        Bitmap f1 = CORE.snapshot();
                        if (f1 != null) { VdService.detail("  ↳ 取样 " + sampleHex(f1, f1.getWidth(), f1.getHeight())); f1.recycle(); }
                        break;
                    }
                    tried = true;
                    tapN(IZA_X, IZA_Y);
                    VdService.detail("  ↳ 第 " + i + " 次点「いざ出陣」(" + IZA_X + "," + IZA_Y + ")");
                    sleep(1400);
                    String af = whereNow(cb);
                    VdService.detail("  ↳ 点后当前界面：" + af);
                    if ("出陣框".equals(af) || "補充页".equals(af) || "補充確認".equals(af)
                            || "警告_刀装".equals(af)) { dlg = true; break; }
                }
                if (!dlg) {
                    if (!Pilot.running) break;      /* 你点了停止：收尾写「你点了停止」，别栽到流程头上 */
                    saveShot("没有出陣框");
                    end = tried ? "点了いざ出陣也没出出陣框"
                                : "换队长后页面认不出（" + settled + "）→ 没敢点いざ出陣，停手";
                    break;
                }
                if (!sortieDialog(cb)) { end = "出陣框「決定」一直是灰的（手形补不上或小判不够）"; break; }

                /* ⑥ 连战直到回到活动页 */
                boolean done = battleLoop(cb);
                if (!done) {
                    if (!Pilot.running) break;      /* 你点了停止：不写成超时/流程失败 */
                    end = "这场没打完（战斗阶段超时或中途停下）";
                    break;
                }
                ROUND_DONE++;
                VdService.cardDone(CARD, "第 " + ROUND_DONE + " 轮完成 · 累计 " + BATTLE_DONE + " 戦");
                VdService.detail("===== " + EV_NAME + " 第 " + ROUND_DONE + " 轮完成（回到活动页）=====");
                VdService.notifySub(EV_NAME + " · 第 " + ROUND_DONE + " 轮完成 · 累计 " + BATTLE_DONE + " 戦");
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
            VdService.detail(EV_NAME + "出错：" + t);
        } finally {
            String head;
            if (end != null) head = "已停止：" + end;
            else if (Pilot.running) head = "已停止：流程中断";
            else head = "你点了停止";
            VdService.cardDone(CARD, head + " · 完成 " + ROUND_DONE + " 轮 · 累计 " + BATTLE_DONE + " 戦");
            VdService.notifySub(EV_NAME + " " + head);
            VdService.detail(EV_NAME + "结束：" + head + "（完成 " + ROUND_DONE + " 轮、累计 " + BATTLE_DONE + " 戦）");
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
        /* 队伍不满六把时，空位那几行本来就没有気力字，读成 -1 是正常的。
           只要真正在场的刀里读出 ≥2 行，就算这份気力可用。 */
        if (un <= 4) {
            v = a;
            VdService.detail("  ↳ 六行気力：" + Fatigue.show(a));
        } else {
            StringBuilder d2 = new StringBuilder();
            int[] c = Fatigue.read(b, d2, Fatigue.MODE_RADAR);
            int un2 = 0;
            for (int x : c) if (x < 0) un2++;
            if (un2 <= 4) {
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

    /** 存一张现场截图（名字带原因），失败不影响流程 */
    private static void saveShot(String why) {
        try {
            Bitmap f = CORE.snapshot();
            CORE.saveFrame(f, why);
            VdService.detail("  ↳ 已存图：" + why);
        } catch (Throwable ignored) {}
    }

    /** 等页面稳定：连续两次读到同一个明确页面才算稳定；最多等 sec 秒，读不准就返回「未知」 */
    private static String waitStable(Pilot.Cb cb, int sec) {
        String last = null;
        int same = 0;
        long t0 = System.currentTimeMillis();
        while (Pilot.running && System.currentTimeMillis() - t0 < sec * 1000L) {
            Pg p = look(cb);
            String w = p == null ? null : p.name;
            if (w != null) {
                if (w.equals(last)) { if (++same >= 2) return w; }
                else { last = w; same = 1; }
            } else { last = null; same = 0; }
            sleep(350);
        }
        return last == null ? "未知" : last;
    }

    /** 当前界面叫什么（读不到就是「未知」），只用来写日志定位 */
    private static String whereNow(Pilot.Cb cb) {
        Pg p = look(cb);
        return p == null ? "未知" : p.name;
    }

    /** 五个页签中心直接取色：选中态是灰 (189,189,189)，未选中是红 (172,25,22)；返回 0..4 或 -1 */
    private static int selectedTeam(Pilot.Cb cb) {
        Bitmap f = norm(CORE.snapshot());
        if (f == null) return -1;
        int sel = -1, red = 0;
        for (int i = 0; i < TAB_X.length; i++) {
            int c = at(f, f.getWidth(), f.getHeight(), TAB_X[i], TAB_Y);
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            boolean grey = Math.abs(r - g) < 12 && Math.abs(g - b) < 12 && r > 160 && r < 215;
            boolean isRed = r > 140 && g < 70 && b < 70;
            if (grey) sel = i;
            if (isRed) red++;
        }
        f.recycle();
        if (red < 3) {
            VdService.detail("  ↳ 部队核对：只数到 " + red + " 个红色页签（应在 4 个）→ 大概率不在部隊選択页");
            return -1;
        }
        return sel;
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
        CORE.dragAt(X(1140), Y(915), X(985), Y(915), 260, 6, 40);   /* 按住滑条圆钮往左拖到最小 */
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
        long lastBottom = 0, lastTap = 0;
        long lastProgress = System.currentTimeMillis();   /* 上一次有进展（记到场次/画面换页）的时间 */
        String lastSig = null, tappedSig = null;
        String lastPg = null;                  /* 只用于后台日志：画面切换时记一行 */
        int battleNo = 0;                      /* 本轮第几场 */
        boolean atAction = false;              /* 旧判据用：已经站在行动選択屏上（还没离开） */
        long actPageSince = 0;                 /* 活动页连续出现的起点，用来二次确认 */
        boolean useLeft = false;               /* 一旦读通过「残敵数」，就只认它，不再退回旧判据 */
        long lastCount = 0;                     /* 上一次计场次的时间，防止同一场被连计 */
        boolean clearSeen = false;             /* 见过结算页：之后的活动页才算真收尾 */
        int tappedNo = -1, tappedTimes = 0;    /* 这一场已经点过「現部隊で戦闘」几次 */
        int baseLeft = -1;                     /* 本轮「残敵数」开局的基数（不写死 10：不同的图场数不一样） */
        int pendLeft = -1, pendHits = 0;        /* 同一个数字连着读到几帧：去噪，单帧误读不采信 */
        while (Pilot.running && System.currentTimeMillis() - lastProgress < STALL_LIMIT_MS) {
            Bitmap f = CORE.snapshot();
            if (f == null) { sleep(250); continue; }
            /* 残敵数：先读原始值，连续两帧读到同一个数才认（一帧抖动会把场次带跑） */
            int leftRaw = battleLeft(f);
            if (leftRaw > 0) {
                if (leftRaw == pendLeft) pendHits++; else { pendLeft = leftRaw; pendHits = 1; }
            } else { pendHits = 0; }
            int left = pendHits >= 2 ? pendLeft : -1;
            String pg = null;
            Pg p = lookOn(f, cb);
            if (p != null) pg = p.name;
            if (pg != null && !pg.equals(lastPg)) {
                lastPg = pg;
                lastProgress = System.currentTimeMillis();
                VdService.detail("  · 画面：" + pg);
            }

            if ("清算".equals(pg)) {
                clearSeen = true;
                if (System.currentTimeMillis() - lastBottom > 800) {
                    lastBottom = System.currentTimeMillis();
                    tapN((int) (0.5 * 2772), (int) (0.95 * 1280));
                    VdService.detail("  ↳ 结算页（連隊戦クリア）→ 间隔点下方加快跳过");
                }
                f.recycle();
                sleep(150);
                continue;
            }
            /* 战斗中「活动页」会闪一帧，单帧认到就结束本轮，卡片就会在还在打的时候先报「本轮完成」。
               这里再加一道正面证据：左上「残敵数」面板已经不在（left<0）或已经见过结算页，
               才允许把这一屏当活动页；两个证据都对不上就继续按战斗处理。 */
            if ("活动页".equals(pg)) {
                f.recycle();
                long nowA = System.currentTimeMillis();
                boolean strong = left < 0 || clearSeen;   /* 残敵面板没了 / 已经过结算页 */
                if (actPageSince == 0) {
                    actPageSince = nowA;
                    sleep(300);
                    continue;
                }
                if (strong && nowA - actPageSince >= 1500) {
                    VdService.detail("  ↳ 已回到活动页（连认两次）→ 这一轮打完（本轮共 " + battleNo + " 场）");
                    return true;
                }
                /* 兜底：活动页一直挂着 6 秒还没走、只是残敵数没读成 -1（换了界面数字位置有字），
                   也按真收尾处理，别为了等证据把整轮拖到 20 分钟超时 */
                if (nowA - actPageSince >= 6000) {
                    VdService.detail("  ↳ 活动页连续 6 秒 → 按收尾处理（残敵数读数 " + left + "，当误读）");
                    return true;
                }
                sleep(300);
                continue;
            }
            actPageSince = 0;
            if ("出陣框".equals(pg) || "補充页".equals(pg) || "補充確認".equals(pg)) {
                f.recycle();
                VdService.detail("  ↳ 战斗阶段又冒出「" + pg + "」→ 等它自己收");
                sleep(500);
                continue;
            }
            /* 出陣確認点下去后如果队伍里有刀没装刀装，游戏会弹出「出陣警告」弹窗。
               这一屏按钮在中间（y≈912），底下 (0.5W, 0.95H) 那一下是点空的 ——
               以前没接这一屏，就会一直点屏幕底部，直到战斗阶段超时才停手。 */
            if ("警告_刀装".equals(pg)) {
                f.recycle();
                if (KASOU == 0) {
                    tapN(KASOU_YES_X, KASOU_YES_Y);
                    VdService.detail("  ↳ 刀装不全警告：按参数「照常出阵」点「はい」(" + X(KASOU_YES_X) + ","
                            + Y(KASOU_YES_Y) + ")");
                    sleep(1200);
                    continue;
                }
                tapN(KASOU_NO_X, KASOU_NO_Y);
                VdService.detail("  ↳ 刀装不全警告：按参数「取消并停手」点「いいえ」，本轮停机");
                return false;
            }

            /* 场次口径（用户定）：左上「残敵数」= 还剩几场，打完一场 −1。
               真值取游戏自己写的这个数：场次 = 基数 + 1 − 残敵数，基数取本轮第一次读到的值
               （以前写死 10，遇到不是 10 場的图（難/普 等）整轮场次全错）。
               读得通就只认它，读不通才退回旧的「离开行动選択屏再进来」判据。 */
            if (left > 0) {
                if (!useLeft) VdService.detail("  ↳ 残敵数首次读通 " + left + " → 场次按「基数 + 1 − 残敵数」算，不再写死 10");
                useLeft = true;
                if (baseLeft < 0) {
                    baseLeft = left;
                    VdService.detail("  ↳ 残敵数基数 = " + baseLeft + "（本轮这张图共 " + baseLeft + " 場）");
                } else if (left > baseLeft) {
                    VdService.detail("  ↳ 残敵数比基数还大（" + left + " > " + baseLeft + "）→ 基数改为 " + left);
                    baseLeft = left;
                }
                int no = baseLeft + 1 - left;
                long nowA = System.currentTimeMillis();
                if (no > battleNo && no <= baseLeft && nowA - lastCount > 2500) {
                    if (no - battleNo > 1) {
                        VdService.detail("  ↳ 跳场：第 " + battleNo + " → 第 " + no + "（中间 "
                                + (no - battleNo - 1) + " 場的数字没读到，按残敵数一次补上）");
                    }
                    BATTLE_DONE += (no - battleNo);
                    battleNo = no;
                    lastCount = nowA;
                    lastProgress = nowA;
                    VdService.cardLive(CARD, "第 " + (ROUND_DONE + 1) + " 轮 · 第 " + battleNo
                            + " 戦 · 累计 " + BATTLE_DONE + " 戦");
                    VdService.notifySub(EV_NAME + " · 第 " + (ROUND_DONE + 1) + " 轮 · 第 " + battleNo + " 戦");
                    VdService.detail("  ↳ 残敵数 " + left + "（原始读数 " + LAST_LEFT_RAW + "）→ 第 " + battleNo + " 戦，点「現部隊で戦闘」("
                            + X(BATTLE_X) + "," + Y(BATTLE_Y) + ")，累计 " + BATTLE_DONE + " 戦");
                }
            }

            boolean actionUp = diamondsDark(f);
            String sig = enemySig(f);
            if (!actionUp) atAction = false;
            if (actionUp && left < 0 && !useLeft && sig != null) {
                /* 旧判据兜底：只在「这一轮一次都没读通过残敵数」时才用 */
                long nowA = System.currentTimeMillis();
                if (!atAction) {
                    atAction = true;
                    tappedSig = sig;
                    /* 兜底判据本来就会「同一场闪一下再记一场」，再加一道 3 秒闸门压一压 */
                    if (nowA - lastCount > 3000 && battleNo < (baseLeft > 0 ? baseLeft : MAX_BATTLES)) {
                        battleNo++;
                        BATTLE_DONE++;
                        lastProgress = nowA;
                        VdService.cardLive(CARD, "第 " + (ROUND_DONE + 1) + " 轮 · 第 " + battleNo
                                + " 戦 · 累计 " + BATTLE_DONE + " 戦");
                        VdService.notifySub(EV_NAME + " · 第 " + (ROUND_DONE + 1) + " 轮 · 第 " + battleNo + " 戦");
                        VdService.detail("  ↳ 行動選択（残敵数读不出，按画面判）→ 第 " + battleNo + " 戦，累计 "
                                + BATTLE_DONE + " 戦");
                    }
                }
            }
            /* 点「現部隊で戦闘」：每场只点几下就停手（以前一直点，战斗演出里也在点，
               既刷日志又可能点到别的按钮）。到 10 场之后一律不再点这一屏。 */
            if (actionUp && battleNo >= 1 && battleNo <= (baseLeft > 0 ? baseLeft : MAX_BATTLES)) {
                long nowA = System.currentTimeMillis();
                if (tappedNo != battleNo) {
                    tappedNo = battleNo;
                    tappedTimes = 1;
                    lastTap = nowA;
                    tapN(BATTLE_X, BATTLE_Y);
                } else if (tappedTimes < 4 && nowA - lastTap > 1200) {
                    tappedTimes++;
                    lastTap = nowA;
                    tapN(BATTLE_X, BATTLE_Y);
                }
                f.recycle();
                sleep(300);
                continue;
            }
            f.recycle();
            if (System.currentTimeMillis() - lastBottom > 900) {
                lastBottom = System.currentTimeMillis();
                tapN((int) (0.5 * 2772), (int) (0.95 * 1280));
            }
            sleep(180);
        }
        if (!Pilot.running) {
            VdService.detail("  ↳ 收到停止 → 本轮中断（不是超时，不存超时图）");
            return false;
        }
        VdService.detail("  ↳ 本轮卡住 " + (STALL_LIMIT_MS / 60000) + " 分钟（没记到新场次、画面也没换）→ 停手存图");
        saveShot("战斗超时");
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
    /** 只看左侧竖排页签：合戦場灰=合戦場页，催物灰=催物（活动）页。这是唯一可信的判据。 */
    private static Pg probePage(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return null;
        boolean gA = tabGrey(f, w, h, 370), rA = tabRed(f, w, h, 370);
        boolean gB = tabGrey(f, w, h, 610), rB = tabRed(f, w, h, 610);
        if (gA && rB) return pg("合戦場页", 0.60);      /* 合戦場选中、催物红 */
        if (rA && gB) return pg("活动页", 0.60);        /* 催物选中 → 活动页 */
        if (orangeNear(f, w, h)) return pg("部隊選択页", 0.60);
        if (isGreen(at(f, w, h, DECIDE_X, DECIDE_Y))) return pg("出陣框", 0.60);
        if (isGreen(at(f, w, h, SUP_YES_X, SUP_YES_Y))) return pg("補充確認", 0.55);
        if (isGreen(at(f, w, h, SUP_DECIDE_X, SUP_DECIDE_Y))) return pg("補充页", 0.55);
        if (isGreen(at(f, w, h, KASOU_YES_X, KASOU_YES_Y))) return pg("警告_刀装", 0.55);
        int out = at(f, w, h, 200, 300);
        int lum = (((out >> 16) & 255) + ((out >> 8) & 255) + (out & 255)) / 3;
        if (lum <= 60) {
            int c = at(f, w, h, 1385, 300);
            if (((((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255)) / 3) > 235) return pg("清算", 0.55);
        }
        return null;
    }

    private static final int[] BAND_X = {32, 42, 58, 70, 82};   /* 页签带横向取样点 */

    /** 页签带（y 那一行、x 32..82）是不是灰底：5 个取样点里至少 3 个是灰（避开白色竖排字和边缘高光） */
    private static boolean tabGrey(Bitmap f, int w, int h, int y) {
        int n = 0;
        for (int x : BAND_X) if (isTabGrey(at(f, w, h, x, y))) n++;
        return n >= 3;
    }

    /** 页签带是不是红底：同样 5 取 3 */
    private static boolean tabRed(Bitmap f, int w, int h, int y) {
        int n = 0;
        for (int x : BAND_X) if (isTabRed(at(f, w, h, x, y))) n++;
        return n >= 3;
    }

    private static boolean isTabGrey(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return Math.abs(r - g) < 12 && Math.abs(g - b) < 14 && r > 178 && r < 218;
    }

    private static boolean isTabRed(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 150 && g < 60 && b < 60;
    }

    /** いざ出陣 橙色键实测范围 x2262-2502 / y1015-1214，扫 3x3 小网格，容忍偏移和刷新态 */
    private static boolean orangeNear(Bitmap f, int w, int h) {
        int[] xs = {2300, 2382, 2470}, ys = {1045, 1114, 1190};
        for (int y : ys) for (int x : xs) if (isOrange(at(f, w, h, x, y))) return true;
        return false;
    }

    private static String hex(int c) {
        return String.format("#%06X", c & 0xFFFFFF);
    }

    /** 未知界面时把几个关键点的颜色写进日志，下次不用看图就能定位 */
    private static String sampleHex(Bitmap f, int w, int h) {
        return "页签A(80,370)=" + hex(at(f, w, h, 80, 370))
                + " 页签B(80,610)=" + hex(at(f, w, h, 80, 610))
                + " いざ(2382,1114)=" + hex(at(f, w, h, IZA_X, IZA_Y))
                + " 決定(1385,1147)=" + hex(at(f, w, h, DECIDE_X, DECIDE_Y))
                + " 補充決定(1385,1071)=" + hex(at(f, w, h, SUP_DECIDE_X, SUP_DECIDE_Y))
                + " 左上(200,300)=" + hex(at(f, w, h, 200, 300));
    }

    /**
     * 读左上「残敵数」= 本场轮到第几场（用户定的口径：开局 10，打完一场 −1，场次 = 11 − 残敵数）。
     * 读不出返回 -1；不猜数，猜错会把场次带跑。
     */
    private static int battleLeft(Bitmap f) {
        if (f == null || CTX == null) return -1;
        /* 三块窗口依次试：原窗口最紧、读得最干净；读不出再放宽一点，防止两位数的
           「10」被切掉一位（那会把场次直接算成名次上限，一路错到底）。 */
        for (int[] win : ENEMY_WINS) {
            String s;
            try {
                s = Ledger.readDigits(f, win, true, "残敵数", false, true);
            } catch (Throwable t) {
                continue;
            }
            int v = parseLeft(s);
            if (v > 0) { LAST_LEFT_RAW = s + "@" + win[0] + "," + win[2]; return v; }
        }
        return -1;
    }

    /** 把读到的字符串转成残敵数；只认 1~2 位、1..上限 的数（不猜） */
    private static int parseLeft(String s) {
        if (s == null) return -1;
        if (s.length() < 1 || s.length() > 2) return -1;
        int v;
        try { v = Integer.parseInt(s); } catch (Throwable t) { return -1; }
        return (v >= 1 && v <= 99) ? v : -1;
    }

    /**
     * 左上「残敵数」数字的墨迹签名：一变化就说明进入了下一场战斗。
     * 不认字形（这页字体是窄高体，跟部队页那套字形对不上），只比较墨迹——
     * 残敵数每场固定 −1，同一场内字形完全一样，所以签名变化 = 新的一场。
     */
    private static String enemySig(Bitmap f) {
        if (f == null) return null;
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return null;
        int x0 = X(195), x1 = X(270), y0 = Y(62), y1 = Y(115);
        if (x0 < 0 || y0 < 0 || x1 >= w || y1 >= h) return null;
        StringBuilder sb = new StringBuilder(1200);
        int ink = 0;
        for (int y = y0; y < y1; y += 2) {
            for (int x = x0; x < x1; x += 2) {
                int c = f.getPixel(x, y);
                int lum = (((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255)) / 3;
                boolean on = lum > 150;
                if (on) ink++;
                sb.append(on ? '1' : '0');
            }
        }
        if (ink < 20) return null;                 /* 数字没出来（加载/被挡）就不算 */
        return ink + ":" + sb.toString().hashCode();
    }

    private static boolean isOrange(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 195 && g > 85 && g < 140 && b < 45;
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
        int kind = clamp(Pilot.gi(sp, "ev_kind", 0), 0, MainActivity.EV_KINDS.length - 1);
        EV_NAME = MainActivity.EV_KINDS[kind];
    }

    /** 老键只当第一次的默认值用（旧版本四活动共用 ev_*，现在按活动拆开，值搬一次） */
    private static int legacy(android.content.SharedPreferences sp, String k, int def) {
        return Pilot.gi(sp, k, def);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
