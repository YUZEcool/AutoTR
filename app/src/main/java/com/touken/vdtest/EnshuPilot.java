package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 战场演练（演練）独立模块。
 *
 * 流程（一把 = 一场）：
 *   本丸 → 右上目録 → 目録里「演練」→ 演練相手表選択 → 点第一个还能申込的对手
 *   → 演練相手情報 → 部隊選択 → （按参数切部队 / 换队长）→ 演練開始!!
 *   → 战斗（演習不打伤，只推演出）→ 戦闘結果 → 回演練相手表選択 → 下一场
 *
 * 与别的模块的边界：参数键 ens_*、卡片键 ens、坐标与判定全部本模块私有；
 * 只共享底座（VdCore 建屏注入、Matcher 模板、VdService 卡片/通知、Fatigue 读気力）。
 */
public class EnshuPilot {

    static final String K_TEAM = "ens_team", K_CNT = "ens_cnt",
            K_CHG = "ens_chg_cap", K_EVERY = "ens_chg_every";
    static final String CARD = "ens";

    static int TEAM = 0;        /* 0..4 */
    static int CNT = 3;         /* 打几场 1..5 */
    static int EVERY = 1;       /* 每刷几次演练换一次 1..5 */
    static boolean CHG_ON = true;

    private static VdCore CORE;
    private static List<Matcher.Tpl> TPLS = new ArrayList<>();
    private static List<Matcher.Tpl> RESULT_TPL = new ArrayList<>();   /* 戦闘結果 */
    private static List<Matcher.Tpl> CONV_TPL = new ArrayList<>();     /* 会話 */
    private static List<Matcher.Tpl> OPP_TPL = new ArrayList<>();      /* 演練相手選択 标题横幅 */
    private static List<Matcher.Tpl> HOME_TPL = new ArrayList<>();     /* 目録面板里那颗「本丸」绿格 */
    private static List<Matcher.Tpl> APPLY_TPL = new ArrayList<>();    /* 相手表選択每行的「申込」按钮本体 */
    private static List<Matcher.Tpl> TEAM_TPL = new ArrayList<>();     /* 部隊選択页标题（红底白字） */
    private static List<Matcher.Tpl> OPPINFO_TPL = new ArrayList<>();  /* 「演練相手情報」标题 */
    private static int DONE = 0;                                       /* 已经打完几场，换队长按它算 */

    /* ===== 坐标（2772x1280 真机实测） ===== */
    private static final int MENU_X = 2676, MENU_Y = 38;               /* 本丸右上「目録」 */
    private static final int ENSHU_MENU_X = 640, ENSHU_MENU_Y = 706;    /* 目録里「演練」红字中心 */
    private static final int[] TAB_X = {532, 756, 972, 1188, 1404};     /* 部隊選択五个页签 */
    private static final int TAB_Y = 166;
    private static final int RED_X = 2382, RED_Y = 1114;                /* 相手情報「部隊選択」/ 部隊選択「演練開始!!」 */
    private static final int APPLY_X = 2432;                            /* 相手表選択每行右边「申込」按钮框中心 */
    private static final int[] ROW_Y = {306, 502, 698, 894, 1090};   /* 五行「申込」按钮中心（实测） */
    private static final int BACK_X = 250, BACK_Y = 55;                 /* 左上「戻る」 */
    private static final int SKIP_X = 1386, SKIP_Y = 780;               /* 戦闘結果页点屏幕跳过（屏幕中央偏上） */

    private static final int S = 4;
    private static final double TH = 0.62;
    private static final long WAIT_MS = 90_000;                          /* 一场最多等多久回到相手表選択 */

    public static void run(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Pilot.Cb cb) {
        CORE = core;
        TPLS = tpls;
        RESULT_TPL.clear();
        CONV_TPL.clear();
        OPP_TPL.clear();
        HOME_TPL.clear();
        APPLY_TPL.clear();
        TEAM_TPL.clear();
        OPPINFO_TPL.clear();
        for (Matcher.Tpl t : tpls) {
            if ("戦闘結果".equals(t.name)) RESULT_TPL.add(t);
            if ("会話".equals(t.name)) CONV_TPL.add(t);
            if ("演練相手選択".equals(t.name)) OPP_TPL.add(t);
            if ("目録本丸".equals(t.name)) HOME_TPL.add(t);
            if ("申込按钮".equals(t.name)) APPLY_TPL.add(t);
            if ("部隊選択".equals(t.name)) TEAM_TPL.add(t);
            if ("演練相手情報".equals(t.name)) OPPINFO_TPL.add(t);
        }
        readParams(ctx);

        VdService.cardOpen(CARD, "战场演练 · 准备出击");
        VdService.cardLine(CARD, "部队 第 " + (TEAM + 1) + " 队 · 打 " + CNT + " 场");
        VdService.cardLine(CARD, "自动更换队长 " + (CHG_ON ? "开（每 " + EVERY + " 次演练换一次）" : "关"));
        VdService.notifySub("战场演练 · 准备出击");
        VdService.detail("战场演练开始：部队 第 " + (TEAM + 1) + " 队｜打 " + CNT + " 场｜换队长 "
                + (CHG_ON ? "开（每 " + EVERY + " 次换）" : "关"));

        int done = 0;
        DONE = 0;
        String end = null;
        boolean goHome = false;
        try {
            int retry = 0;
            while (Pilot.running && done < CNT) {
                int round = done + 1;
                VdService.cardReopen(CARD, "第 " + round + "/" + CNT + " 场 · 选对手");
                VdService.detail("===== 战场演练 第 " + round + "/" + CNT + " 场 =====");

                if (!gotoOpponentList(cb)) {
                    end = "回不到「演練相手表選択」（已存图）";
                    break;
                }
                int row = pickOpponent(cb);
                if (row < 0) {                 /* 有可能是这一屏还没画完，等一下再看一次 */
                    sleep(800);
                    row = pickOpponent(cb);
                }
                if (row < 0) {
                    end = "五个对手都已经打过（找不到还能申込的）";
                    goHome = true;                 /* 申込都没有了 → 收尾回本丸主界面 */
                    break;
                }
                tap(TAP_X, TAP_Y);
                sleep(1200);

                if (!toTeamPage(cb)) {
                    /* 有时点了申込会莫名回到本丸/别的页：再回列表重来这一场，最多两次 */
                    if (retry < 2) {
                        retry++;
                        VdService.detail("  ↳ 点了申込没进相手情報（当前 " + pageName()
                                + "）→ 回列表重试，第 " + retry + " 次");
                        continue;
                    }
                    end = "点了「申込」没进「演練相手情報 / 部隊選択」（已存图）";
                    break;
                }
                retry = 0;
                ensureTeam(cb);
                maybeChangeLeader(cb);

                if (!startDrill(cb)) {
                    end = "「演練開始!!」点不动或页面认不出（已存图）";
                    break;
                }
                if (!waitBackToList(cb)) {
                    if (!Pilot.running) break;
                    end = "这一场打完没回到相手表選択（等 " + (WAIT_MS / 1000) + " 秒超时，已存图）";
                    break;
                }
                done++;
                DONE = done;
                VdService.cardDone(CARD, "第 " + done + "/" + CNT + " 场完成");
                VdService.detail("===== 第 " + done + " 场完成 =====");
                VdService.notifySub("战场演练 · 第 " + done + "/" + CNT + " 场完成");
                if (done < CNT) sleep(600);
            }
        } catch (Throwable t) {
            VdService.detail("战场演练出错：" + t);
        } finally {
            String head;
            if (end != null) head = "已停止：" + end;
            else if (done >= CNT) head = "已完成：打满 " + CNT + " 场";
            else head = "你点了停止";
            if (done >= CNT) goHome = true;        /* 打满设定场次 → 收尾回本丸主界面 */
            VdService.cardDone(CARD, head + " · 完成 " + done + " 场");
            VdService.notifySub("战场演练 " + head);
            VdService.detail("战场演练结束：" + head + "（完成 " + done + " 场）");
            if (goHome) backHome();
        }
    }

    /**
     * 收尾：把画面送回本丸主界面（打满设定场次、或对手列表里已经没有「申込」时都走这里）。
     * 走法：点右上「目録」→ 面板里用「目録本丸」模板找那颗「本丸」绿格 → 点它中心 → 确认回到本丸。
     * 不盲点死坐标：面板没认出来就再点一次目録，最多试 4 次，认不出就停手留证。
     */
    private static void backHome() {
        VdService.detail("  ↳ 收尾：点右上「目録」→「本丸」回本丸主界面");
        if (HOME_TPL.isEmpty()) {
            VdService.detail("  ↳ 包里没找到「目録本丸」模板 → 这一版只能停在这儿");
            return;
        }
        for (int i = 1; i <= 4; i++) {
            try {
                if (Ledger.atHome(CORE)) { VdService.detail("  ↳ 已回到本丸主界面"); return; }
            } catch (Throwable ignored) {}
            tap(MENU_X, MENU_Y);
            VdService.detail("  ↳ 第 " + i + " 次点「目録」(" + MENU_X + "," + MENU_Y + ")");
            sleep(1000);
            Bitmap f = norm(CORE.snapshot());
            if (f == null) continue;
            Matcher.Hit best = null;
            double top = 0;
            try {
                for (Matcher.Hit h : Matcher.all(f, HOME_TPL, S)) {
                    if (h.score > top) top = h.score;
                    if (h.score >= 0.80 && (best == null || h.score > best.score)) best = h;
                }
            } catch (Throwable ignored) {}
            f.recycle();
            if (best == null) {
                VdService.detail("  ↳ 面板里的「本丸」格没认出来（最高 "
                        + String.format(Locale.US, "%.3f", top) + "）→ 再点一次目録");
                sleep(700);
                continue;
            }
            VdService.detail("  ↳ 认出「本丸」格 " + String.format(Locale.US, "%.3f", best.score)
                    + " → 点它中心 (" + best.cx() + "," + best.cy() + ")");
            CORE.tapAt(best.cx(), best.cy());
            sleep(1600);
            boolean ok = false;
            try { ok = Ledger.atHome(CORE); } catch (Throwable ignored) {}
            if (ok) { VdService.detail("  ↳ 已回到本丸主界面"); return; }
            /* 注入偶尔会掉一下：这个格还在就再点一次同一个点 */
            VdService.detail("  ↳ 点了「本丸」格没落地 → 原地再点一次");
            CORE.tapAt(best.cx(), best.cy());
            sleep(1600);
        }
        boolean home = false;
        try { home = Ledger.atHome(CORE); } catch (Throwable ignored) {}
        if (home) {
            VdService.detail("  ↳ 已回到本丸主界面");
            VdService.cardBrief(CARD, "已回本丸主界面");
        } else {
            VdService.detail("  ↳ 试了几次都没回到本丸主界面 → 就停在这儿（图已存）");
            saveShot("演练收尾回本丸失败");
        }
    }

    /* ================= 各阶段 ================= */

    /** 把画面弄到「演練相手表選択」：本丸→目録→演練；认不出来就停手存图，绝不盲点一大堆 */
    /** 反复看页面，直到出现想要的那几页之一（或超时），返回最后看到的页面名 */
    private static String waitPage(long ms, String... want) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end && Pilot.running) {
            String p = pageName();
            if ("黑屏".equals(p)) { sleep(350); continue; }   /* 黑屏是切场面，接着等 */
            for (String w : want) if (w.equals(p)) return p;
            sleep(350);
        }
        return pageName();
    }

    /**
     * 走到「演練相手表選択」。
     * 关键：点完「演練」不要立刻判页——那一屏常常还在切场景，直接判会认成未知页；
     * 等它真画出来（最多 5 秒）再判。认不出的屏也不盲点屏幕下方（那里可能是别的按钮），
     * 改成点右上「目録」重新定位。
     */
    private static boolean gotoOpponentList(Pilot.Cb cb) {
        int unknown = 0;
        int blankMs = 0;
        for (int i = 0; i < 40 && Pilot.running; i++) {
            String p = pageName();
            if ("相手選択".equals(p)) {
                VdService.detail("  ↳ 当前页面：相手選択");
                return true;
            }
            if ("黑屏".equals(p)) {
                /* 切场面的黑屏：只等，不点，也不记作认不出 */
                blankMs += 700;
                if (blankMs > 20000) {
                    VdService.detail("  ↳ 屏黑着等 " + (blankMs / 1000) + " 秒还没出画面 → 停手存图");
                    saveShot("演练黑屏");
                    return false;
                }
                sleep(700);
                continue;
            }
            blankMs = 0;
            VdService.detail("  ↳ 当前页面：" + p);
            if ("本丸".equals(p)) {
                unknown = 0;
                tap(MENU_X, MENU_Y);
                sleep(900);
                /* 点完确认面板真开了，没开就再点一次目録（最多两次） */
                if (!"目録".equals(pageName())) {
                    VdService.detail("  ↳ 点了目録但没认出面板 → 再点一次");
                    tap(MENU_X, MENU_Y);
                    sleep(900);
                }
                continue;
            }
            if ("目録".equals(p)) {
                unknown = 0;
                tap(ENSHU_MENU_X, ENSHU_MENU_Y);
                VdService.detail("  ↳ 点「演練」(" + ENSHU_MENU_X + "," + ENSHU_MENU_Y + ")，等这一屏画出来");
                String after = waitPage(10000, "相手選択", "本丸");
                VdService.detail("  ↳ 点完演練：" + after);
                continue;
            }
            if ("相手情報".equals(p) || "部隊選択".equals(p)) {
                tap(BACK_X, BACK_Y);
                VdService.detail("  ↳ 点左上「戻る」");
                waitPage(2500, "相手選択");     /* 等真翻页了再动，别一秒连点一串 */
                continue;
            }
            if ("戦闘結果".equals(p)) {
                tap(SKIP_X, SKIP_Y);
                VdService.detail("  ↳ 点屏跳过结算");
                waitPage(3500, "相手選択", "会話");
                continue;
            }
            if ("会話".equals(p)) {
                tapBottom();
                VdService.detail("  ↳ 点屏过对话");
                waitPage(2500, "相手選択", "戦闘結果");
                continue;
            }
            /* 未知页：先等它画完；还认不出就点右上「目録」重新定位 */
            unknown++;
            if (unknown >= 4) {
                VdService.detail("  ↳ 连续 " + unknown + " 次认不出这一屏 → 停手存图");
                saveShot("演练回不到对手列表");
                return false;
            }
            String again = waitPage(1600, "相手選択", "本丸", "目録");
            if (!again.equals(p)) {
                VdService.detail("  ↳ 等了一下变成：" + again);
                continue;
            }
            VdService.detail("  ↳ 这一屏认不出 → 点右上「目録」重新定位");
            tap(MENU_X, MENU_Y);
            sleep(900);
        }
        saveShot("回不到相手表選択");
        return false;
    }

    /**
     * 选对手：用「申込按钮」模板在右列找按钮本体，从上往下第一个找到的那行就点进去。
     * 不用取色判：打过的那行会盖一枚「完全勝利」印章，印章里也有深色像素，取色会误判成按钮还在。
     */
    private static int pickOpponent(Pilot.Cb cb) {
        Bitmap f = norm(CORE.snapshot());
        if (f == null) return -1;
        if (APPLY_TPL.isEmpty()) {
            f.recycle();
            return -1;
        }
        /* 一行一行地扫：每行只在自己那条带子里找按钮。
           （不能整屏找一遍——整屏匹配只会返回分数最高的那一个位置，
             并不等于从上往下第一个，所以之前会莫名其妙点在第 4 行。） */
        for (int i = 0; i < ROW_Y.length; i++) {
            Matcher.Hit bh = null;
            try {
                for (Matcher.Hit h : Matcher.allIn(f, APPLY_TPL, 2,
                        (APPLY_X - 95) / (double) BASE_W, (ROW_Y[i] - 70) / (double) BASE_H,
                        (APPLY_X + 95) / (double) BASE_W, (ROW_Y[i] + 70) / (double) BASE_H)) {
                    if (bh == null || h.score > bh.score) bh = h;
                }
            } catch (Throwable ignored) {}
            double sc = bh == null ? -1 : bh.score;
            VdService.detail("  ↳ 第 " + (i + 1) + " 行「申込」："
                    + (sc < 0 ? "找不到" : String.format(Locale.US, "%.3f", sc)));
            if (bh != null && bh.score >= 0.70) {
                TAP_X = bh.cx();
                TAP_Y = bh.cy();
                VdService.detail("  ↳ 选对手：第 " + (i + 1) + " 行（从上往下第一个有申込的，点 "
                        + TAP_X + "," + TAP_Y + "）");
                f.recycle();
                return i;
            }
        }
        f.recycle();
        VdService.detail("  ↳ 五行都没有「申込」按钮 → 全都打过了");
        return -1;
    }

    /** 这一场要点的「申込」位置（模板匹配到的按钮中心） */
    private static int TAP_X = APPLY_X, TAP_Y = ROW_Y[0];

    /** 某一行「申込」按钮还在不在：按钮框内 3x3 取点，5 个以上深色算在 */
    private static boolean hasApply(Bitmap f, int rowY) {
        int dark = 0;
        for (int dx = -44; dx <= 44; dx += 40) {
            for (int dy = -26; dy <= 26; dy += 26) {
                int c = at(f, APPLY_X + dx, rowY + dy);
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                if (r < 80 && g < 80 && b < 80) dark++;
            }
        }
        return dark >= 5;
    }

    /** 相手情報 → 点红色「部隊選択」，确认真的到了部隊選択页 */
    private static boolean toTeamPage(Pilot.Cb cb) {
        /* 点完申込后可能出现两页：演練相手情報（还要再点右下红钮）或直接是部隊選択。
           用「部隊選択」标题模板分清楚，谁先出现就走谁。 */
        String p = waitPage(6000, "相手情報", "部隊選択");
        VdService.detail("  ↳ 点完申込：" + p);
        if ("部隊選択".equals(p)) {
            VdService.detail("  ↳ 申込直接到了「部隊選択」→ 不用再点红钮");
            return true;
        }
        if ("相手選択".equals(p)) {
            /* 申込这一下偶尔点空，页面还在就直接补点一次 */
            tap(TAP_X, TAP_Y);
            VdService.detail("  ↳ 还停在相手選択 → 补点一次申込 (" + TAP_X + "," + TAP_Y + ")");
            p = waitPage(6000, "相手情報", "部隊選択");
            VdService.detail("  ↳ 补点后：" + p);
            if ("部隊選択".equals(p)) return true;
        }
        if (!"相手情報".equals(p)) return false;
        tap(RED_X, RED_Y);
        VdService.detail("  ↳ 点「部隊選択」(" + RED_X + "," + RED_Y + ")");
        p = waitPage(5000, "部隊選択");
        if ("部隊選択".equals(p)) return true;
        /* 只点这一下：那颗红钮在部隊選択页上就是「演練開始!!」，补点会把演练直接开出去 */
        VdService.detail("  ↳ 没翻到部隊選択（当前 " + p + "）→ 不再补点，等它");
        for (int i = 0; i < 6 && Pilot.running; i++) {
            sleep(700);
            p = pageName();
            if ("部隊選択".equals(p)) return true;
        }
        saveShot("没到部队页");
        return false;
    }

    /** 部隊選択页：页签不是参数那一队就点过去 */
    private static void ensureTeam(Pilot.Cb cb) {
        int sel = selectedTab();
        if (sel < 0) {
            VdService.detail("  ↳ 部队核对：看不准当前选中哪一队 → 不乱点页签");
            return;
        }
        if (sel == TEAM) {
            VdService.detail("  ↳ 部队核对：当前就是第 " + (sel + 1) + " 队");
            return;
        }
        tap(TAB_X[TEAM], TAB_Y);
        VdService.detail("  ↳ 部队核对：当前第 " + (sel + 1) + " 队 → 点第 " + (TEAM + 1)
                + " 队页签 (" + TAB_X[TEAM] + "," + TAB_Y + ")");
        sleep(800);
        int after = selectedTab();
        VdService.detail("  ↳ 部队核对结果：" + (after == TEAM ? "已切到第 " + (TEAM + 1) + " 队"
                : "还是第 " + (after < 0 ? "看不准" : String.valueOf(after + 1)) + " 队"));
    }

    /**
     * 五个页签判定：选中的那一个是灰底，其余是红底。
     * 按每个页签的方块数像素（单点取色会落在「部隊二」的白色字上，不可靠）。
     * 返回选中下标，看不准返回 -1。
     */
    private static int selectedTab() {
        Bitmap f = norm(CORE.snapshot());
        if (f == null) return -1;
        int sel = -1;
        int redTabs = 0;
        for (int i = 0; i < TAB_X.length; i++) {
            int x0 = TAB_X[i] - 60, x1 = TAB_X[i] + 60;
            int y0 = 140, y1 = 196;
            int red = 0, grey = 0;
            for (int y = y0; y < y1; y += 3) {
                for (int x = x0; x < x1; x += 3) {
                    int c = at(f, x, y);
                    int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                    if (r > 140 && g < 90 && b < 90) red++;
                    else if (Math.abs(r - g) < 20 && Math.abs(g - b) < 20 && r > 160 && r < 240) grey++;
                }
            }
            boolean isRedTab = red > grey;
            if (isRedTab) redTabs++;
            else if (grey > 20) sel = i;
        }
        f.recycle();
        if (redTabs < 3) return -1;
        return sel;
    }

    /**
     * 自动更换队长：参数开着才做；第 1 次必换，之后每 EVERY 次换一次。
     * 口径同部队出阵：读六行気力，把気力最低（最累）的拖到队长位；读不出就跳过，绝不乱拖。
     */
    private static void maybeChangeLeader(Pilot.Cb cb) {
        if (!CHG_ON) {
            VdService.detail("  ↳ 换队长：开关关着 → 不换");
            return;
        }
        int round = doneCount() + 1;
        boolean due = (round == 1) || (EVERY > 0 && (round - 1) % EVERY == 0);
        if (!due) {
            VdService.detail("  ↳ 换队长：这次是第 " + round + " 次，按参数每 " + EVERY + " 次换一次 → 本次不换");
            return;
        }
        sleep(400);
        Bitmap b = norm(CORE.snapshot());
        if (b == null) { VdService.detail("  ↳ 换队长：抓帧失败，跳过"); return; }
        StringBuilder d = new StringBuilder();
        int[] v = Fatigue.read(b, d, Fatigue.MODE_MAIN);
        int unread = 0;
        for (int x : v) if (x < 0) unread++;
        if (unread > 4) {
            StringBuilder d2 = new StringBuilder();
            int[] v2 = Fatigue.read(b, d2, Fatigue.MODE_RADAR);
            int un2 = 0;
            for (int x : v2) if (x < 0) un2++;
            if (un2 <= 4) { v = v2; VdService.detail("  ↳ 六行気力（雷达页几何）：" + Fatigue.show(v2)); }
        } else {
            VdService.detail("  ↳ 六行気力：" + Fatigue.show(v));
        }
        b.recycle();
        if (v == null) return;
        int best = -1, bv = Integer.MAX_VALUE;
        for (int i = 0; i < v.length; i++) if (v[i] >= 0 && v[i] < bv) { bv = v[i]; best = i; }
        if (best < 0) { VdService.detail("  ↳ 换队长：一把気力都没读出来 → 本次不换"); return; }
        if (best == 0) { VdService.detail("  ↳ 换队长：気力最低的已经在队长位（" + bv + "），不用换"); return; }
        int x = (int) Math.round(Fatigue.PORTRAIT_X * 2772.0);
        int sy = (int) Math.round(Fatigue.ROW_Y[best] * 1280.0);
        int dy = (int) Math.round(Fatigue.ROW_Y[0] * 1280.0);
        VdService.detail("  ↳ 换队长：把第 " + (best + 1) + " 行（気力 " + bv + "）拖到队长位");
        CORE.dragAt(X(x), Y(sy), X(x), Y(dy), 700, 12, 45);
        sleep(1400);
    }

    private static int doneCount() { return DONE; }

    /** 点「演練開始!!」红钮：确认是红的才点，点完页面必须真的换页 */
    private static boolean startDrill(Pilot.Cb cb) {
        sleep(1500);                 /* 换队长是拖拽，刚拖完立刻点容易点空，先停一下 */
        for (int i = 1; i <= 3 && Pilot.running; i++) {
            String page = pageName();
            if (!"部隊選択".equals(page)) {
                VdService.detail("  ↳ 现在不是「部隊選択」页（" + page + "）→ 不点开始，停手存图");
                saveShot("演练开始前页不对");
                return false;
            }
            Bitmap f = norm(CORE.snapshot());
            if (f == null) { sleep(500); continue; }
            int c = at(f, RED_X, RED_Y);
            f.recycle();
            int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
            if (!(r > 140 && g < 90 && b < 90)) {
                VdService.detail("  ↳ 「演練開始!!」不是红底（" + hex(c) + "）→ 不点，存图停手");
                saveShot("演练开始按钮不红");
                return false;
            }
            tap(RED_X, RED_Y);
            VdService.detail("  ↳ 第 " + i + " 次点「演練開始!!」(" + RED_X + "," + RED_Y + ")");
            String p = waitPage(5000, "会話", "戦闘結果", "相手選択");
            VdService.detail("  ↳ 点后页面：" + p);
            if (!"部隊選択".equals(p)) return true;         /* 已经开出去了 */
            /* 还停在部隊選択页：多半是这一下点空了（跟选行那次一样），再点一次。
               只在确认仍是部隊選択页时才补点，所以不会开成两场。 */
        }
        saveShot("演练开始没反应");
        return false;
    }

    /**
     * 战斗段：推演出直到回到相手表選択（连续两次确认），超时算失败。
     * 演習输赢都不影响流程（赢输都由系统自动结算），所以这里只做两件事：
     *   1) 认出「戦闘結果」就点一下屏幕把它跳过；
     *   2) 其余页面（行軍/戦闘）轻点下方把演出推过去。
     */
    private static boolean waitBackToList(Pilot.Cb cb) {
        long t0 = System.currentTimeMillis();
        long lastTap = 0;
        long seenSince = 0, lastLog = 0;
        boolean resultSeen = false, skipLogged = false;
        while (Pilot.running && System.currentTimeMillis() - t0 < WAIT_MS) {
            Bitmap f = norm(CORE.snapshot());
            if (f == null) { sleep(300); continue; }
            String p = pageOf(f);
            if ("相手選択".equals(p)) {
                f.recycle();
                if (seenSince == 0) { seenSince = System.currentTimeMillis(); sleep(300); continue; }
                if (System.currentTimeMillis() - seenSince >= 1200 && resultSeen) {
                    VdService.detail("  ↳ 已回到相手表選択（连看两次）→ 这一场打完");
                    return true;
                }
                if (System.currentTimeMillis() - seenSince >= 6000) {
                    VdService.detail("  ↳ 相手表選択连续 6 秒 → 按收尾处理");
                    return true;
                }
                sleep(300);
                continue;
            }
            seenSince = 0;
            long now = System.currentTimeMillis();
            if ("戦闘結果".equals(p)) {
                resultSeen = true;
                if (!skipLogged) {
                    skipLogged = true;
                    VdService.detail("  ↳ 戦闘結果：点一下屏幕跳过（不计输赢）");
                }
                if (now - lastTap > 900) {
                    lastTap = now;
                    tap(SKIP_X, SKIP_Y);
                }
                sleep(250);
                continue;
            }
            f.recycle();
            /* 每 6 秒把看到的页面写一行，卡在哪一屏一眼就能看出来 */
            if (now - lastLog > 6000) {
                lastLog = now;
                VdService.detail("  ↳ 等这场结束（" + ((now - t0) / 1000) + " 秒）：当前页面 " + p);
            }
            if (now - lastTap > 900) {
                lastTap = now;
                tapBottom();
            }
            sleep(200);
        }
        saveShot("演练战斗超时");
        return false;
    }

    /* ================= 识别 ================= */

    private static final int BASE_W = 2772, BASE_H = 1280;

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

    private static String pageName() {
        Bitmap f = norm(CORE.snapshot());
        if (f == null) return "未知";
        String p = pageOf(f);
        if ("未知".equals(p)) diag(f);
        f.recycle();
        return p;
    }

    /** 认不出的屏：把最接近的模板分数和几个判页取色点写进日志，方便下一版对着改 */
    private static void diag(Bitmap f) {
        long now = System.currentTimeMillis();
        if (now - lastDiag < 1500) return;      /* 同一屏别刷日志 */
        lastDiag = now;
        double opp = topScore(f, OPP_TPL), apply = topScore(f, APPLY_TPL),
                res = topScore(f, RESULT_TPL), conv = topScore(f, CONV_TPL);
        VdService.detail(String.format(Locale.US,
                "    参考：相手選択 %.3f｜申込按钮 %.3f｜戦闘結果 %.3f｜会話 %.3f", opp, apply, res, conv));
        VdService.detail(String.format(Locale.US,
                "    取色：目録块 %06X｜面板米白 %06X｜右下红钮 %06X｜页签 %06X",
                at(f, MENU_X, MENU_Y) & 0xFFFFFF, at(f, 1000, 120) & 0xFFFFFF,
                at(f, RED_X, RED_Y) & 0xFFFFFF, at(f, TAB_X[0], TAB_Y) & 0xFFFFFF));
    }

    private static long lastDiag = 0;

    private static double topScore(Bitmap f, List<Matcher.Tpl> tpls) {
        if (tpls.isEmpty()) return -1;
        double best = -1;
        try {
            for (Matcher.Hit h : Matcher.all(f, tpls, S)) if (h.score > best) best = h.score;
        } catch (Throwable ignored) {}
        return best;
    }

    /** 页面判定：只看固定坐标的颜色，不看文字、不用模板（模板只用来认 戦闘結果/会話） */
    /** 整屏是不是黑的（切场景那几秒会全黑，这时候千万别点，一点就点到别的按钮上） */
    private static boolean blankFrame(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return true;
        int max = 0;
        for (int gy = 1; gy <= 4; gy++) {
            for (int gx = 1; gx <= 6; gx++) {
                int c = at(f, BASE_W * gx / 7, BASE_H * gy / 5);
                int lum = (((c >> 16) & 0xFF) * 77 + ((c >> 8) & 0xFF) * 150 + (c & 0xFF) * 29) >> 8;
                if (lum > max) max = lum;
            }
        }
        return max < 24;
    }

    private static String pageOf(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return "未知";
        if (blankFrame(f)) return "黑屏";
        /* 部隊選択：页签带（x300-1150, y80-150）五颗页签是大片红/灰，别的页面这里没有红。
           必须排在「相手選択」之前：这页每行还有黑色「装備」「入替」小按钮，整屏比对会被当成「申込」。 */
        if (redBoxCount(f, 300, 80, 1150, 150) >= 400) return "部隊選択";
        /* 相手表選択：必须先于「本丸」判——这一页右上角也有那颗绿色「目録」按钮，
           先判本丸会把对手列表当成主界面，然后一直点目録，永远进不去。 */
        if (matchAny(f, OPP_TPL)) return "相手選択";
        if (matchAnyRight(f, APPLY_TPL)) return "相手選択";
        /* 目録弹窗：面板大面积米白 + 「演練」按钮那片红字（按红像素数判，单点会落在字缝上取到粉边） */
        if (lum(at(f, 1000, 120)) > 225 && redBoxCount(f, 440, 640, 840, 775) >= 500) return "目録";
        /* 相手情報：认页面标题「演練相手情報」 */
        if (matchAny(f, OPPINFO_TPL)) return "相手情報";
        /* 兜底：右下那颗红钮（部隊選択页也有红钮，但它已由上面的页签带判掉了） */
        if (matchAny(f, TEAM_TPL)) return "部隊選択";
        /* 部队页 / 相手情報：右下红钮都在，用页签带区分。
           必须排在「本丸」之前——这几页右上角都有那颗绿「目録」，先判本丸会把它们全当主界面。 */
        if (isRed(at(f, RED_X, RED_Y))) {
            int redTabs = 0;
            for (int x : TAB_X) if (isRed(at(f, x, TAB_Y))) redTabs++;
            int greyTabs = 0;
            for (int x : TAB_X) if (isGrey(at(f, x, TAB_Y))) greyTabs++;
            if (redTabs + greyTabs >= 3) return "部隊選択";
            return "相手情報";
        }
        /* 本丸：右上「目録」绿块（最泛的特征，放最后） */
        if (isGreen(at(f, MENU_X, MENU_Y)) && isGreen(at(f, MENU_X - 60, MENU_Y))
                && isGreen(at(f, MENU_X + 60, MENU_Y))) return "本丸";
        /* 战斗结算 / 会话：这两页只靠模板（各自页面特征不明显） */
        if (matchAny(f, RESULT_TPL)) return "戦闘結果";
        if (matchAny(f, CONV_TPL)) return "会話";
        return "未知";
    }

    /** 只在画面右侧那一列找模板（避免把部队页左边那些黑色小按钮当成「申込」） */
    private static boolean matchAnyRight(Bitmap f, List<Matcher.Tpl> tpls) {
        if (tpls.isEmpty()) return false;
        try {
            for (Matcher.Hit h : Matcher.allIn(f, tpls, S, 0.78, 0.15, 1.0, 1.0)) {
                if (h.score >= TH) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static boolean matchAny(Bitmap f, List<Matcher.Tpl> tpls) {
        if (tpls.isEmpty()) return false;
        try {
            List<Matcher.Hit> hits = Matcher.all(f, tpls, S);
            for (Matcher.Hit h : hits) if (h.score >= TH) return true;
        } catch (Throwable ignored) {}
        return false;
    }

    private static int at(Bitmap f, int nx, int ny) {
        int w = f.getWidth(), h = f.getHeight();
        int x = (int) Math.round(nx * w / (double) BASE_W);
        int y = (int) Math.round(ny * h / (double) BASE_H);
        if (x < 0 || y < 0 || x >= w || y >= h) return 0;
        try { return f.getPixel(x, y); } catch (Throwable t) { return 0; }
    }

    /** 一块区域里「红字」像素的个数（行长、按钮判读都用得上，比单点取色稳） */
    private static int redBoxCount(Bitmap f, int x0, int y0, int x1, int y1) {
        int n = 0;
        int w = f.getWidth(), h = f.getHeight();
        for (int y = y0; y < y1; y += 3) {
            int py = (int) Math.round(y * h / (double) BASE_H);
            if (py < 0 || py >= h) continue;
            for (int x = x0; x < x1; x += 3) {
                int px = (int) Math.round(x * w / (double) BASE_W);
                if (px < 0 || px >= w) continue;
                int c;
                try { c = f.getPixel(px, py); } catch (Throwable t) { continue; }
                int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
                if (r > 150 && g < 130 && b < 130) n++;
            }
        }
        return n;
    }

    private static int lum(int c) { return (((c >> 16) & 255) + ((c >> 8) & 255) + (c & 255)) / 3; }

    private static boolean isRed(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r > 140 && g < 90 && b < 90;
    }

    private static boolean isGreen(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return g > 110 && (g - b) > 50 && r < 190;
    }

    private static boolean isDark(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return r < 80 && g < 80 && b < 80;
    }

    private static boolean isGrey(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        return Math.abs(r - g) < 16 && Math.abs(g - b) < 20 && r > 160 && r < 225;
    }

    private static String hex(int c) { return String.format(Locale.US, "#%06X", c & 0xFFFFFF); }

    /* ================= 工具 ================= */

    private static int X(int nx) { return (int) Math.round(nx * CORE.curWidth() / (double) BASE_W); }

    private static int Y(int ny) { return (int) Math.round(ny * CORE.curHeight() / (double) BASE_H); }

    private static void tap(int nx, int ny) { CORE.tapAt(X(nx), Y(ny)); }

    private static void tapBottom() { tap((int) (0.5 * BASE_W), (int) (0.93 * BASE_H)); }

    private static void saveShot(String why) {
        try {
            Bitmap f = CORE.snapshot();
            if (f == null) return;
            String nm = "enshu_" + new SimpleDateFormat("MMdd_HHmmss", Locale.US).format(new Date()) + ".jpg";
            VdService.detail("  ↳ 已存图：" + CORE.saveFrame(f, why));
        } catch (Throwable ignored) {}
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
    }

    private static void readParams(Context ctx) {
        android.content.SharedPreferences sp = ctx.getSharedPreferences("vd_pref", Context.MODE_PRIVATE);
        TEAM = Math.max(0, Math.min(4, Pilot.gi(sp, K_TEAM, 0)));
        CNT = Math.max(1, Math.min(5, Pilot.gi(sp, K_CNT, 1)));   /* 默认与参数页显示一致：1 场 */
        CHG_ON = Pilot.gb(sp, K_CHG, true);
        EVERY = Math.max(1, Math.min(5, Pilot.gi(sp, K_EVERY, 1)));
    }
}
