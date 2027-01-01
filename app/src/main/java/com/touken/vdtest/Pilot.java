package com.touken.vdtest;

import android.content.Context;

import java.io.File;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 自动驾驶：看画面 → 判页面 → 按代码里写死的动作表执行 → 等到下一页 → 继续。
 *
 * 执行链路已经全部落在代码里（builtIn()），不再读 assets/flow.txt，也不再读
 * 任何 流程.txt（内置或外置）—— 那张流程表只用于早期试流程，已废弃。
 * 跑不跑由 App 里勾了哪几页决定：没勾「部队出阵」时，唤醒完就停，不点目録、不刷图。
 */
public class Pilot {

    public static volatile boolean running = false;
    private static final int S = 4;
    private static final double TH = 0.80;
    /* ===== 报酬领取（任務一覧）===== */
    /** 本丸右侧「任務」入口（2772x1280 实测：图块 2590~2735 / 610~775，中心 2662,692） */
    static final double P_TASK_X = 0.9604, P_TASK_Y = 0.5406;
    /** 任務一覧右下「一括受取」按钮中心（实测 2322,1100；可领=橙、没得领=灰） */
    static final double P_RW_X = 0.8377, P_RW_Y = 0.8594;
    /** 任務一覧右上关闭「X」（实测 2488,47） */
    static final double P_RW_CLOSE_X = 0.8976, P_RW_CLOSE_Y = 0.0367;
    /** 左列四个页签的取样横坐标与各行中心（实测 x≈305；日課 364 / 月課 604 / 主要 844 / 催物 1080） */
    static final double RW_COL_X = 0.1100;
    static final double[] RW_TAB_Y = {0.2844, 0.4719, 0.6594, 0.8438};
    static final String[] RW_NAMES = {"日課", "月課", "主要", "催物"};
    /** 四个分页要不要领（界面四颗开关：日課 / 月課 / 主線 / 活動，后两个对应游戏里的 主要 / 催物） */
    static final boolean[] RW = new boolean[4];
    /** 本轮已经领过报酬没有：一轮只领一次，领完就正常走目録出陣 */
    static boolean rwDoneRound = false;

    /** 勾选页：下标 1~7 对应「开始唤醒 / 部队出阵 / 限时活动 / 战场演练 / 远征内番 / 报酬领取 / 实时状态」 */
    public static final boolean[] CHK = new boolean[10];
    /** 时代选择页的页面名（用右下「決定」按钮认）。到这一页要先校正「合戦場/催物」和「過去/異去」两个开关 */
    public static final String ERA_PAGE = "決定";
    /** 伤情标签（不是页面，是队伍状态）。看到「重傷」一律停：绝不点いざ出陣、绝不让战斗继续 */
    public static final String INJ_HEAVY = "重傷", INJ_MID = "中傷", INJ_LIGHT = "軽傷";
    /** 重傷判定的保守阈值：比页面阈值 0.80 更低，宁可错停不可错放 */
    private static final double TH_HEAVY = 0.70;
    /** 軽傷/中傷 只做日志参考的“算数线”：真标签实测 0.89~0.96，低过这条就是背景蹭到的分数 */
    private static final double TH_INJ = 0.85;
    /** 启动阶段最多等多久（秒）：界面「开始唤醒」里可调，默认 5 分钟（300 秒） */
    public static volatile int BOOT_TIMEOUT_SEC = 300;
    /** 本次要执行的页（按界面列表拖拽顺序排好的页序号 0~7）；PLAN 就是勾了且有执行器的那些 */
    public static volatile int[] PLAN = new int[0];
    /** 每个页的名字（日志里给用户看，和界面上写的一致） */
    static final String[] PG_NAME = {"开始唤醒", "部队出阵", "限时活动", "战场演练", "远征内番", "报酬领取",
            "实时状态", "一振刷花", "习合搓糖"};
    /** 默认分页顺序：一振刷花、习合搓糖紧跟「报酬领取」 */
    private static final int[] DEFAULT_PAGES = {0, 1, 2, 3, 4, 5, 7, 8};
    /** 指针：本次计划正执行到第几项（0 开始，指 PLAN 的下标）；一项做完指针 +1，没有别的记账 */
    public static volatile int PLAN_POS = 0;
    /** 出陣前手入（用户口径）：开关 / 一次最多修几把 / 修哪几档伤（位 1=軽 2=中 4=重）/ 用不用加速符 */
    public static volatile boolean REP_ON = false;
    public static volatile int REP_COUNT = 1;
    public static volatile int REP_STATES = 4;
    public static volatile boolean REP_TICKET = false;
    /** 已经做过手入的轮次号：同一轮只做一次，避免停在本丸反复触发 */
    private static int REP_DONE_ROUND = -1;

    /** 限时活动选择的是不是「催物連隊戦」（0 号；本版只有它有独立执行模块 EventPilot） */
    public static volatile boolean EV_ON = false;

    /** 出阵前按気力换队长：开关 / 每刷几次图换一次 / 本次任务已经出阵几次 */
    public static volatile boolean CHG_ON = false;
    public static volatile int CHG_EVERY = 1;
    private static int SORTIE_CNT = 0;
    private static boolean battlePageDone = false;   /* 这一张结算页已经计过点了，离开前不再重复计 */

    /** 启动阶段是怎么结束的（超时 / 你点了停止） */
    public static volatile String BOOT_END_REASON = "";

    /** 要不要推启动链（界面「登录本丸」）：false 时只按当前画面开始，不点任何启动按钮 */
    public static volatile boolean BOOT_PUSH = true;
    /** 认不出按钮时，点完等多久再看（毫秒）。要让按钮来得及显出来，又不能等到它又淡出 */
    private static final long BOOT_WAKE_GAP = 600;
    /**
     * 从黑屏一路推到本丸主界面。每轮只匹配「本丸」「标题」两个模板（约 160ms，比全扫快得多），
     * 先看按钮在不在再决定点哪 —— 这样既有 0.5 秒级的节奏，又不是闭着眼连点。
     *
     * @return true=已经在本丸主界面；false=点完 BOOT_MAX 轮还没进去（已存图，调用方应该停）
     */
    private static boolean bootPush(VdCore core, List<Matcher.Tpl> tpls, Cb cb) {
        List<Matcher.Tpl> bt = new ArrayList<>();
        for (Matcher.Tpl t : tpls) {
            if ("本丸".equals(t.name) || "标题".equals(t.name)) bt.add(t);
        }
        /* 标题页大「本丸」按钮实测外框 x 1087~1685、y 783~985（2772x1280），中心即此比例 */
        int bx = (int) Math.round(0.500 * core.curWidth());
        int by = (int) Math.round(0.691 * core.curHeight());
        if (bt.size() < 2) {
            dt(cb, "启动阶段：「本丸」/「标题」模板缺失（只剩 " + bt.size() + " 个），只能盲点按钮位置");
        }
        long deadline = System.currentTimeMillis() + Math.max(15, BOOT_TIMEOUT_SEC) * 1000L;
        int round = 0;
        int[] prevSign = null;
        int still = 0;
        boolean saidStill = false, saidBlack = false, useShellTap = false;
        /* 宿主/屏自愈：全是「不用用户动手」的兜底，不改任何一条既有判定与点击顺序 */
        int rebuilds = 0, shellTaps = 0, noFrameSamples = 0;
        int lastFrames = core.frameCount();
        while (running && System.currentTimeMillis() < deadline) {
            round++;
            /* ① 宿主进程没了：帧流和注入一起消失，点什么都白点 → 整块重建（最多 2 次） */
            if (!core.hostAlive() && rebuilds < 2) {
                rebuilds++;
                dt(cb, "启动阶段第 " + round + " 轮：宿主进程已经不在了（帧流/注入都没了，画面会停住甚至黑屏）→ 整块重建第 "
                        + rebuilds + " 次");
                core.rebuildNow("启动阶段宿主失效");
                lastFrames = core.frameCount();
                still = 0; noFrameSamples = 0;
                saidStill = false; saidBlack = false; useShellTap = false; shellTaps = 0;
                sleep(400);
                continue;
            }
            /* ② 屏不再吐新帧：先只唤醒虚拟屏；连着两轮都唤不回来就重建 */
            int fc = core.frameCount();
            if (fc == lastFrames) noFrameSamples++;
            else { noFrameSamples = 0; lastFrames = fc; }
            if (noFrameSamples >= 6 && rebuilds < 2) {
                if (noFrameSamples == 6) {
                    dt(cb, "启动阶段第 " + round + " 轮：虚拟屏连着 " + noFrameSamples + " 次采样没有新帧 → 先唤醒这块屏");
                    dt(cb, "  " + core.wakeDisplay());
                } else if (noFrameSamples >= 16) {
                    rebuilds++;
                    dt(cb, "启动阶段第 " + round + " 轮：唤醒也救不回来（" + noFrameSamples
                            + " 次采样无新帧）→ 整块重建第 " + rebuilds + " 次");
                    core.rebuildNow("启动阶段屏不出帧");
                    lastFrames = core.frameCount();
                    noFrameSamples = 0;
                    still = 0; saidStill = false; saidBlack = false; useShellTap = false; shellTaps = 0;
                    sleep(400);
                    continue;
                }
            }
            Bitmap f = core.snapshot();
            if (f == null) {
                dt(cb, "启动阶段第 " + round + " 轮：抓帧失败 → 点按钮位置 (" + bx + "," + by + ")");
                core.tapAt(bx, by);
                sleep(BOOT_WAKE_GAP);
                continue;
            }
            List<Matcher.Hit> hits = bt.isEmpty() ? new ArrayList<>() : Matcher.all(f, bt, 4);
            Matcher.Hit oni = pick(hits, "本丸"), ttl = pick(hits, "标题");

            if (oni != null && oni.score >= TH) {
                f.recycle();
                dt(cb, String.format(Locale.US, "启动阶段第 %d 轮：认出「本丸」%.3f → 已经进主界面", round, oni.score));
                return true;
            }
            if (ttl != null && ttl.score >= TH) {
                f.recycle();
                dt(cb, String.format(Locale.US,
                        "启动阶段第 %d 轮：本丸大按钮可见（标题 %.3f @%d,%d，模板中心 %d,%d）→ 点按钮实测中心 (%d,%d)",
                        round, ttl.score, ttl.x, ttl.y, ttl.cx(), ttl.cy(), bx, by));
                core.tapAt(bx, by);
                sleep(1200);
                continue;
            }
            /* 兜底：画面确实是本丸、标题页按钮也不在，只是分数被偏色/遮挡压到阈值以下。
               以前这种情况会一直在本丸里连点，永远进不去流程。点够 12 轮仍站在这就按本丸继续。 */
            if (oni != null && oni.score >= 0.60 && round >= 12
                    && (ttl == null || ttl.score < 0.60)) {
                f.recycle();
                dt(cb, String.format(Locale.US,
                        "启动阶段第 %d 轮：本丸只到 %.3f（阈值 %.2f，可能画面偏色或被遮挡），标题不在 → 按本丸画面继续",
                        round, oni.score, TH));
                return true;
            }
            /* 画面到底有没有在动：只看亮度均值/方差。一直不动就说明要么屏在睡（点不进去），
               要么宿主注入被吞 —— 这两种以前都只能瞎猜，现在日志里直接写出来。 */
            int[] sign = VdCore.frameSign(f);
            if (sign != null) {
                if (prevSign != null && Math.abs(sign[0] - prevSign[0]) <= 2
                        && Math.abs(sign[1] - prevSign[1]) <= 2) still++;
                else still = 0;
                if (sign[0] < 12 && sign[1] < 6 && !saidBlack) {
                    saidBlack = true;
                    dt(cb, String.format(Locale.US,
                            "启动阶段第 %d 轮：画面几乎全黑（亮度 %d，起伏 %d）→ 这块虚拟屏可能没在出图/在睡",
                            round, sign[0], sign[1]));
                }
                prevSign = sign;
                if (still >= 4 && !saidStill) {
                    saidStill = true;
                    dt(cb, String.format(Locale.US,
                            "启动阶段第 %d 轮：画面连续 %d 轮一模一样（亮度 %d，起伏 %d）→ 点击像是没落到游戏上",
                            round, still, sign[0], sign[1]));
                }
                if (still >= 6 && !useShellTap) {
                    useShellTap = true;
                    dt(cb, "  ↳ 改用 shell 直点对照（input -d），看是不是宿主注入被吞");
                }
            }
            f.recycle();
            /* 前几轮照旧点按钮位置；一直没进展（多半是公告/更新/活动弹窗盖住了画面）
               就改点屏幕最下方把它推掉 —— 全局规则「任何界面对话/演出点最下方」，比死点同一个点更容易过。 */
            boolean pushDown = round > 8 && (round % 3 == 0);
            int tx = pushDown ? (int) Math.round(0.5 * core.curWidth()) : bx;
            int ty = pushDown ? (int) Math.round(0.95 * core.curHeight()) : by;
            dt(cb, String.format(Locale.US,
                    "启动阶段第 %d 轮：按钮不在（标题 %s，本丸 %s）→ 点按钮位置 (%d,%d) 把它叫出来",
                    round, ttl == null ? "-" : String.format(Locale.US, "%.3f", ttl.score),
                    oni == null ? "-" : String.format(Locale.US, "%.3f", oni.score), bx, by)
                    + (pushDown ? "；这一轮点了 " + round + " 次还没进展 → 改点屏幕最下方 (" + tx + "," + ty + ") 推掉弹窗/演出" : ""));
            if (useShellTap && shellTaps < 2) {
                shellTaps++;
                core.tapAtShell(tx, ty);
            } else {
                if (useShellTap) {
                    useShellTap = false;
                    dt(cb, "  ↳ shell 直点在独立焦点的虚拟屏上不落地（对照过了）→ 收回，继续用宿主注入");
                }
                core.tapAt(tx, ty);
            }
            sleep(BOOT_WAKE_GAP);
        }
        if (!running) {
            dt(cb, "启动阶段第 " + round + " 轮：你点了停止 → 停在启动阶段，没再往下点");
            BOOT_END_REASON = "你点了停止（启动阶段第 " + round + " 轮，还没进本丸）";
            Bitmap k0 = core.snapshot();
            if (k0 != null) dt(cb, "  ↳ 已存图：" + core.saveFrame(k0, "停止时画面_"
                    + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
            return false;
        }
        dt(cb, "启动阶段等满 " + bootSecText(BOOT_TIMEOUT_SEC) + "（" + round + " 轮）还没进本丸 → 停下，把画面存下来");
        Bitmap k = core.snapshot();
        if (k != null) dt(cb, "  ↳ 已存图：" + core.saveFrame(k, "启动失败_"
                + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
        BOOT_END_REASON = "启动阶段等满 " + bootSecText(BOOT_TIMEOUT_SEC) + "还没进本丸（已存图）";
        return false;
    }

    /** “画面连续在动”多久算异常（毫秒）。正常战斗/行军动画 10~20 秒，40 秒还在动就是 PV 循环或动画卡死 */
    private static final long MOVING_LIMIT = 40_000;
    /** 连续认不出这么多次就停机存图，不再乱点（10 次 ≈ 20 秒，正常切页不会撑这么久） */
    private static final int MAX_UNKNOWN = 10;

    public interface Cb {
        void log(String s);
    }

    /* ===== 作战目标：时代 8 张卡 / 地图 4 张卡（坐标来自 2772x1280 实测，与 JS6 v3.219 一致） ===== */
    static final double[][] ERA_CARDS = {
            {0.248, 0.531}, {0.312, 0.706}, {0.378, 0.531}, {0.442, 0.706},
            {0.508, 0.531}, {0.571, 0.706}, {0.638, 0.531}, {0.701, 0.706}};
    static final double[][] MAP_CARDS = {
            {0.236, 0.402}, {0.427, 0.402}, {0.617, 0.402}, {0.808, 0.402}};
    /* 異去：时代只有 維新 / 江戸 两格；地图页顶部多一行帰り提灯，整排卡往下挪，y 用 0.512 */
    static final double[][] ERA_CARDS_IKYO = {{0.248, 0.531}, {0.316, 0.714}};
    static final double[][] MAP_CARDS_IKYO = {
            {0.236, 0.512}, {0.427, 0.512}, {0.617, 0.512}, {0.808, 0.512}};
    /** 当前选中的时代（0~7）/ 地图（0~3）；start() 时从 vd_pref 读一次，改了设置要重开自动驾驶 */
    public static int ERA = 0, MAP = 0;
    /** 设置里读到的原始下标（夹取前），只用于日志核对 */
    static int ERA_RAW = 0, MAP_RAW = 0;
    /** 出阵区域：0=過去（默认，点 過去 页签）、1=異去（点 異去 页签） */
    public static int MODE = 0;
    /** 战斗连点：开关 tap_auto、间隔 tap_gap（秒，界面 0.1~5）；认不出又画面在动时就按这个间隔点屏幕底部 */
    /** 流程三参数：经过战斗点次数、轮与轮之间休息（秒）、整套流程循环几次（0=一直刷） */
    /**
     * 战斗点判定用的地图节点表（阿津賀志山·原松山，2772x1280 实测，比例坐标）。
     * 第三列：2=红点(boss)、1=紫点(战斗)、0=绿/灰(不打架)。颜色每帧现场采样再确认，表里只作参考与节点索引。
     */
    static final double[][] MAP_AZ = {
            {0.7160, 0.3084, 0}, {0.7450, 0.3372, 1}, {0.7833, 0.2965, 1}, {0.7843, 0.3642, 1},
            {0.8287, 0.3394, 1}, {0.8373, 0.2887, 1}, {0.8965, 0.2735, 1}, {0.8748, 0.3318, 1},
            {0.9219, 0.3523, 0}, {0.8217, 0.4030, 1}, {0.8774, 0.4418, 1}, {0.8533, 0.3912, 2},
            {0.7824, 0.4452, 0}, {0.8262, 0.4785, 1}, {0.9114, 0.4769, 1}};
    /** 多尺度旗子模板：全屏地图用 旗_全屏 那套，小地图用 旗 那套（两屏旗子画法不同） */
    static java.util.List<Matcher.Tpl> FLAG_FULL = new ArrayList<>();

    /** 上一次旗子停靠的节点号、以及是否已经为它计过点（同一节点只计一次） */
    static int lastFlagNode = -1, countedNode = -1;
    static long flagLogAt = 0;
    /** 地图页日志节流：只在“在全屏地图上等自动行军”这句话上打点 */
    static long mapLogAt = 0;
    static long convLogAt = 0;
    static List<Matcher.Tpl> CONV_TPL = new ArrayList<>();
    static List<Matcher.Tpl> MARCH_TPL = new ArrayList<>();
    /** 「帰城」确认框标题模板（assets/tpl/帰城确认.png），只在回本丸路上用：认出就点「はい」 */
    static List<Matcher.Tpl> HOME_OK = new ArrayList<>();
    /** 旗子模板（assets/tpl/旗_全屏.png），loop 开始时填好，供 flagWatch 用 */
    static List<Matcher.Tpl> FLAG_TPL = new ArrayList<>();
    /** 本丸模板（start 时从模板表里挑出来）：flagWatch 里认到本丸就立刻退出「地图连采」 */
    static List<Matcher.Tpl> HOME_TPL = new ArrayList<>();
    static int flagOffFrame = 0;      /* 旗子坐标连续落在画面外的帧数 */
    /** 内番续番确认框点哪颗：true=はい（续番，默认，用户的设定） false=いいえ（不续番，刀直接空出来） */
    static boolean INNER_KEEP = true;
    static long innerLogAt = 0;
    static long mapWatchSince = 0;    /* 连当「全屏地图」的起点，超过 30 秒就放弃 */
    /** 旗子连续「在路上」的起始时间：久了就说明画面不在大地图上，回去重新认页面 */
    static long flagOnRoadSince = 0;

    /** 部隊選択页顶部五个部队标签（实测 2772x1280 的 部队标签条）：灰色=当前选中，红色=未选中 */
    static final double TEAM_TAB_Y = 0.1328;
    static final double[] TEAM_TAB_X = {0.1872, 0.2652, 0.3431, 0.4210, 0.4989};
    /** 参数「部队」：0~4 = 第 1~5 队 */
    static int TEAM = 0;

    /** 参数「弹阵型选择时的默认阵型」：0 鱼鳞 1 横队 2 雁行 3 鹤翼 4 方阵 5 逆行（设置键 form） */
    public static int FORM = 0;

    /** 行軍页右侧两个六边形按钮（实测 2772x1280）：本丸へ帰城、部隊を回復 */
    static final double[] P_HOME = {0.9531, 0.6203};
    static final double[] P_HEAL = {0.8484, 0.6203};
    static int PT_GOAL = 20, ROUND_REST = 1, LOOP_TIMES = 2;
    /* 用户口径：活动和刷图的循环不设时间上限，一直跑到「轮数跑满」或「你点停止」为止。
       以前这里有个 12 小时的保险丝，日志里会写「跑到 12 小时上限」，看着像程序自己乱停。 */
    static int PT_DONE = 0, ROUND_DONE = 0;
    /* 本轮交叉核对用：看到几次「戦闘結果」、计了哪些节点。两者差得多就说明有战斗没计到点。 */
    static int battleSeen = 0;
    static StringBuilder ptNodes = new StringBuilder();
    /* 上一次点「いざ出陣」的时间：刚点完的几秒里画面是过场，不能拿来读気力 */
    static long sortieTapAt = 0;
    /** 刀装不全警告：0=照常出阵（点右）、1=取消并暂停（点左后停机） */
    static int KASOU = 0;
    static boolean TAP_AUTO = true;
    static long TAP_GAP_MS = 500;
    static long lastTapBottom = 0;

    /* 给主界面状态卡看的实时字段（只读，不改任何流程逻辑） */
    public static volatile String LAST_PAGE = "-";
    public static volatile double LAST_SCORE = 0;
    public static volatile int LAST_STEP = 0;

    /** 一个动作 */
    static class Act {
        String kind;     /* tapc / ratio / tap / blind / stop / sleep / era / map */
        int x, y, ms;

        Act(String kind) { this.kind = kind; }

        /** 比例动作：x/y 传 0~1，内部存成万分之一整数 */
        Act(String kind, double rx, double ry, int ms) {
            this.kind = kind;
            this.x = (int) Math.round(rx * 10000);
            this.y = (int) Math.round(ry * 10000);
            this.ms = ms;
        }
    }

    /**
     * 读设置。
     * 界面里所有数值框都是按 float 存的（包括「战斗点次数」「循环几次」这种整数项），
     * 以前这里用 getInt 读，一个 ClassCastException 就把整个 try 块炸掉，
     * catch 又把 时代/地图 悄悄打回第 1 张 —— 结果就是你设了 8-4，跑的却是 1-1。
     * 所以统一走这三个容错函数：int / float / long / boolean / 字符串 都能读。
     */
    static int gi(android.content.SharedPreferences sp, String k, int def) {
        Object o;
        try { o = sp.getAll().get(k); } catch (Throwable t) { return def; }
        if (o == null) return def;
        if (o instanceof Integer) return (Integer) o;
        if (o instanceof Float) return Math.round((Float) o);
        if (o instanceof Long) return ((Long) o).intValue();
        if (o instanceof Boolean) return ((Boolean) o) ? 1 : 0;
        try { return (int) Math.round(Double.parseDouble(String.valueOf(o).trim())); } catch (Throwable t) { return def; }
    }

    static float gf(android.content.SharedPreferences sp, String k, float def) {
        Object o;
        try { o = sp.getAll().get(k); } catch (Throwable t) { return def; }
        if (o == null) return def;
        if (o instanceof Float) return (Float) o;
        if (o instanceof Integer) return (Integer) o;
        if (o instanceof Long) return ((Long) o).floatValue();
        if (o instanceof Boolean) return ((Boolean) o) ? 1f : 0f;
        try { return Float.parseFloat(String.valueOf(o).trim()); } catch (Throwable t) { return def; }
    }

    static boolean gb(android.content.SharedPreferences sp, String k, boolean def) {
        Object o;
        try { o = sp.getAll().get(k); } catch (Throwable t) { return def; }
        if (o == null) return def;
        if (o instanceof Boolean) return (Boolean) o;
        if (o instanceof Integer) return ((Integer) o) != 0;
        if (o instanceof Float) return ((Float) o) != 0f;
        String v = String.valueOf(o).trim();
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }

    public static void start(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Cb cb) {
        Flower.CTX = ctx;   /* 刷花收尾回本丸要用 assets/tpl 里的「目録本丸」小模板 */
        if (running) { dt(cb, "自动驾驶已经在跑了"); return; }
        if (core == null || core.getDisplayId() < 0) { dt(cb, "先建屏再开自动驾驶"); return; }
        VdService.onTaskStarted();   /* 停止任务时交还过屏幕常亮，这里重新接管 */
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("vd_pref", Context.MODE_PRIVATE);
            /* 出阵区域决定点 過去 还是 異去 页签，也决定时代/地图用哪一套卡坐标 */
            MODE = gi(sp, "mode", 0) == 1 ? 1 : 0;
            int rawEra = gi(sp, MODE == 1 ? "era_ikyo" : "era", 0);
            int rawMap = gi(sp, MODE == 1 ? "map_ikyo" : "map", 0);
            ERA_RAW = rawEra; MAP_RAW = rawMap;
            ERA = Math.max(0, Math.min(eraCards().length - 1, rawEra));
            MAP = Math.max(0, Math.min(mapCards().length - 1, rawMap));
            if (rawEra != ERA || rawMap != MAP) {
                dt(cb, "⚠ 时代/地图参数越界（era=" + rawEra + "、map=" + rawMap + "）→ 已夹到第 "
                        + (ERA + 1) + " 张 / 第 " + (MAP + 1) + " 张");
            }
            int[] WTS = {300, 600, 900, 1200};
            BOOT_TIMEOUT_SEC = WTS[Math.max(0, Math.min(WTS.length - 1, gi(sp, "wake_timeout", 0)))];
            /* 唤醒方式：0=启动游戏（只打开），1=登录本丸（打开并推到本丸） */
            int wm = gi(sp, "wake_mode", 1);
            BOOT_PUSH = gb(sp, "wake_on", true) && (wm != 0);
            /* 勾选键跟界面一致按「页序号」存：0=开始唤醒（wake_on）、1=部队出阵 … 7=一振刷花、8=习合搓糖。 */
            CHK[0] = gb(sp, "wake_on", true);
            for (int i = 1; i < PG_NAME.length; i++) CHK[i] = gb(sp, MainActivity.chkKey(i), false);
            TEAM = Math.max(0, Math.min(4, gi(sp, "team", 0)));
            FORM = Math.max(0, Math.min(5, gi(sp, "form", 0)));
            CHG_ON = gb(sp, "chg_cap", true);
            CHG_EVERY = Math.max(1, Math.min(99, gi(sp, "chg_every", 1)));
            KASOU = gi(sp, "kasou_policy", 0) == 1 ? 1 : 0;
            REP_ON = gb(sp, "rep_on", false);
            REP_COUNT = Math.max(1, Math.min(6, gi(sp, "rep_count", 1)));
            REP_STATES = gi(sp, "rep_states", 4);
            REP_TICKET = gb(sp, "rep_ticket", false);
            PT_GOAL = Math.max(1, Math.min(200, gi(sp, "battle_points", 20)));
            ROUND_REST = Math.max(0, Math.min(60, gi(sp, "round_rest", 1)));
            LOOP_TIMES = Math.max(0, Math.min(999, gi(sp, "loop_times", 2)));
            TAP_AUTO = gb(sp, "tap_auto", true);
            long gapMs = Math.round(gf(sp, "tap_gap", 0.5f) * 1000);
            TAP_GAP_MS = Math.max(100, Math.min(5000, gapMs));
            MAP_DUMP = gb(sp, "map_dump", true);
            EV_ON = gi(sp, "ev_kind", 0) == 0;
            RW[0] = gb(sp, "rw_daily", true);    /* 日課 */
            RW[1] = gb(sp, "rw_month", true);    /* 月課 */
            RW[2] = gb(sp, "rw_main", false);    /* 主線 → 游戏页签「主要」 */
            RW[3] = gb(sp, "rw_event", true);    /* 活動 → 游戏页签「催物」 */
        } catch (Throwable t) {
            dt(cb, "⚠ 读设置出错：" + t + " → 全部按默认值跑（这时请把日志发我，不要直接开刷）");
            MODE = 0; ERA = 0; MAP = 0;
        }
        /* 每次开跑都把节点表清空、重试次数归零：
           否则同一进程里连着跑第二次（或换了时代/地图）会拿上一张图的旧节点表硬算，
           计点会偏；而且之前那 5 次重试次数不清零，失败过一次就再也不会标定。 */
        NODES_FULL = null;
        NODES_BY_PRESET = false;
        CALIB_TRIES = 0;
        NODES_LOOSE = false;
        NEWMAP_DUMPED = false;
        CALIB_FAIL_SHOT = 0;
        SORTIE_CNT = 0;
        REP_DONE_ROUND = -1;
        PTS_TOTAL = 0;
        PT_DONE = 0;
        battleSeen = 0;
        ptNodes.setLength(0);
        ROUND_DONE = 0;
        rwDoneRound = false;
        PLAN_POS = 0;
        /* ===== 一振刷花（勾了第 8 项就整趟按刷花跑） =====
           出陣段按用户口径固定死：過去 → 时代第一张 → 地図第一张（1-1）→ 部隊選択，
           部队、刀种、极化、刀装、等级、気力、刷几把刀 全部走刷花自己的参数，不跟「部队出阵」共用。 */
        android.content.SharedPreferences fsp = ctx.getSharedPreferences("vd_pref", Context.MODE_PRIVATE);
        INNER_KEEP = gb(fsp, "naiban_yes", true);
        Flower.ON = gb(fsp, "chk_flower", false);
        if (Flower.ON) {
            Flower.TEAM = Math.max(0, Math.min(4, gi(fsp, "flo_team", 0)));
            Flower.COUNT = Math.max(1, Math.min(100, gi(fsp, "flo_count", 12)));
            Flower.LV = Math.max(1, Math.min(199, gi(fsp, "flo_lv", 5)));
            Flower.KR = Math.max(0, Math.min(100, gi(fsp, "flo_kr", 100)));
            Flower.REST = Math.max(0, Math.min(60, gi(fsp, "flo_rest", 0)));
            Flower.UNEQ = gb(fsp, "flo_uneq", false);
            Flower.TP0 = gb(fsp, "flo_tp0", true);
            Flower.TP1 = gb(fsp, "flo_tp1", false);
            Flower.TP2 = gb(fsp, "flo_tp2", false);
            Flower.TP3 = gb(fsp, "flo_tp3", false);
            Flower.TP4 = gb(fsp, "flo_tp4", false);
            Flower.TP5 = gb(fsp, "flo_tp5", false);
            Flower.TP6 = gb(fsp, "flo_tp6", false);
            Flower.TP7 = gb(fsp, "flo_tp7", false);
            Flower.EQ_UNEQ = gb(fsp, "flo_eq_une", true);
            Flower.EQ_EQUIP = gb(fsp, "flo_eq_equip", false);
            Flower.POL_INIT = gb(fsp, "flo_pol_init", true);
            Flower.POL_KAI = gb(fsp, "flo_pol_kai", false);
            Flower.done = 0;
            Flower.rounds = 0;
            Flower.prepped = false;
            Flower.pickedFirst = false;
            Flower.endReason = null;
            /* 出陣路径固定 1-1 + 参数里的部队；换队长交给刷花自己、循环不限轮 */
            MODE = 0;
            ERA = 0;
            MAP = 0;
            TEAM = Flower.TEAM;
            CHG_ON = false;
            LOOP_TIMES = 0;
            /* 借用「部队出阵」的执行器走 目録→出陣→合戦場→過去→时代卡→地図卡→部隊選択 这一段 */
            CHK[1] = true;
            CHK[7] = false;
            dt(cb, "一振刷花：已接管本次任务 —— 固定 1-1、部队第 " + (Flower.TEAM + 1) + " 队、"
                    + "刷 " + Flower.COUNT + " 把刀、刀剑等级 ≥ " + Flower.LV + "、気力 ≥ " + Flower.KR
                    + "、刀种 " + flowerTpText() + "、极化 " + flowerPolText()
                    + "、刀装 " + flowerEqText() + "（刷花模块独占本次任务，其余页本次不跑）");
            /* 刷花卡不在这里开：等真的进到刷花那一步（部隊選択页）才开，
               免得唤醒来还没走到刷花，卡上就先挂着刷花的参数 */
        }
        String[] pg = PG_NAME;
        StringBuilder ck = new StringBuilder();
        for (int i = 0; i < pg.length; i++) if (CHK[i]) ck.append(ck.length() == 0 ? "" : " / ").append(pg[i]);
        if (Flower.ON) {
            dt(cb, "勾选页：开始唤醒 / 一振刷花　→　刷花独占本次任务，其它页一律不跑");
        } else {
            dt(cb, "勾选页：" + (ck.length() == 0 ? "一个都没勾" : ck.toString())
                    + (CHK[1] ? "" : "　→ 没勾「部队出阵」：只跑本丸级任务，做完就停"));
        }

        /* 执行顺序 = 界面列表拖拽出来的顺序（pages_<配置号>），不是代码里写死的顺序。
           只在「勾了」且「有执行器」的页里排；现在有执行器的只有部队出阵，其余页会在日志里标成跳过。 */
        java.util.List<Integer> order = pageOrder(ctx);
        java.util.List<Integer> plan = new java.util.ArrayList<>();
        StringBuilder ord = new StringBuilder(), skip = new StringBuilder();
        StringBuilder pre = new StringBuilder();
        for (int idx : order) {
            if (idx < 0 || idx >= pg.length) continue;
            ord.append(ord.length() == 0 ? "" : " → ").append(pg[idx]);
            if (!CHK[idx]) continue;
            if (idx == 0) {   /* 开始唤醒是前置步骤，不算任务、也不会出现在「跳过」里 */
                pre.append(pre.length() == 0 ? "" : "、").append(pg[idx]);
                continue;
            }
            if (hasRunner(idx)) plan.add(idx);
            else skip.append(skip.length() == 0 ? "" : "、").append(pg[idx]);
        }
        VdService.TASK_TOTAL = plan.size();
        VdService.TASK_NOW = 0;
        PLAN = new int[plan.size()];
        for (int i = 0; i < PLAN.length; i++) PLAN[i] = plan.get(i);
        StringBuilder pl = new StringBuilder();
        for (int idx : PLAN) pl.append(pl.length() == 0 ? "" : " → ").append(pg[idx]);
        dt(cb, "列表顺序（可拖拽调整）：" + (ord.length() == 0 ? "-" : ord.toString()));
        StringBuilder ho = new StringBuilder();
        for (int idx : PLAN) {
            if (ho.length() == 0) ho.append("执行顺序（勾选列表从上到下）：");
            else ho.append(" → ");
            ho.append(pg[idx]).append("（第 ").append(taskIndexInPlan(idx)).append(" 项）");
        }
        dt(cb, ho.length() == 0 ? "执行顺序：无" : (ho + "　｜　一项做完自动接着下一项"));
        dt(cb, "本次执行计划：" + (Flower.ON ? "一振刷花" : pl.length() == 0 ? "无（没有可执行的页）" : pl.toString())
                + (pre.length() == 0 ? "" : "　｜　前置步骤：" + pre)
                + (skip.length() == 0 ? "" : "　｜　勾了但还没做执行器、本次跳过：" + skip));
        if (!Flower.ON) {
            dt(cb, "本次流程顺序：归位（不管在哪一屏 → 右上角目録 → 出陣）→ 合戦場 → 過去/異去 → 时代卡 → 決定 → 地域卡"
                    + " → 部隊選択 → 编成（换队长）→ いざ出陣 → 行軍 → 陣形選択 → 战斗 → 回城 → 轮间休息");
            dt(cb, "作战目标：出阵区域「" + (MODE == 1 ? "異去" : "過去") + "」／时代第 " + (ERA + 1)
                    + " 张卡 / 地图第 " + (MAP + 1) + " 张卡 / 部队第 " + (TEAM + 1) + " 队"
                    + "（设置里读到的原始值 era=" + ERA_RAW + "、map=" + MAP_RAW + "）"
                    + "（在 App 界面「作战目标」里改，改完重开自动驾驶才生效）");
            dt(cb, CHG_ON
                    ? "换队长：出阵前按気力换（每 " + CHG_EVERY + " 次出阵换一次，第 1 次出阵必换）"
                    : "换队长：开关关着，出阵前不做这一步");
            dt(cb, "流程：轮数按「回到本丸」算，每轮打满 " + PT_GOAL + " 个战斗点就点本丸へ帰城；"
                    + (LOOP_TIMES == 0 ? "一直循环到你点停止" : "循环 " + LOOP_TIMES + " 轮")
                    + (ROUND_REST > 0 ? "，轮间休息 " + ROUND_REST + " 秒" : ""));
            dt(cb, KASOU == 0
                    ? "刀装不全警告：照常出阵 → 点右边那颗 (1639,911)"
                    : "刀装不全警告：取消并暂停 → 点左边那颗 (1129,912) 后停机");
        } else {
            dt(cb, "本次流程顺序：唤起到本丸 → 出陣（固定 1-1）→ 部隊選択 → 首轮编队准备（页签/刀装视图/部隊解散）"
                    + " → 首轮挑刀（絞込 + 決定按钮）→ 刀装おまかせ → いざ出陣 → 行軍 → 战斗 → 回本丸 → 下一振");
        }
        dt(cb, TAP_AUTO
                ? "战斗连点：开，每 " + TAP_GAP_MS + " 毫秒点屏幕底部一次（把演出推过去）"
                : "战斗连点：关，战斗动画只等不点");
        dt(cb, "伤害规则：普通图（含過去 / 異去）一律按真伤害处理 —— 出现重傷立刻停机，绝不点いざ出陣"
                + "（连队战那种回城全恢复的虚拟伤害图不在这条线上，要跑请提前说，单独接）");
        /* 旗子模板必须在这里建一次：v0.232 改流程时把这一句弄丢了，
           FLAG_FULL 一直是空表 → flagWatch 每帧都在空表上匹配、永远判不出旗子，
           所以「战斗点」从头到尾一次都没计过（日志里从来见不到「戦闘点判定」）。 */
        buildFlagMulti(ctx, cb);
        HOME_TPL.clear();
        for (Matcher.Tpl t : tpls) if (t.name.startsWith("本丸")) HOME_TPL.add(t);
        running = true;
        new Thread(() -> loop(core, ctx, tpls, cb), "pilot").start();
    }

    public static void stop() {
        running = false;
        /* 一按停止就把卡片收掉：卡片上是「已停止」，不会再让人看到明明停了还写「运行中」 */
        try {
            synchronized (VdService.CARDS) {
                for (VdService.TaskCard c : VdService.CARDS) {
                    if (c.done) continue;
                    c.done = true;
                    c.status = "已停止：你点了停止";
                    c.t1 = System.currentTimeMillis();
                }
                VdService.CARDS_VER++;
            }
            VdService.notifySub("已停止：你点了停止");
        } catch (Throwable ignored) { }
        /* 停止任务就把屏幕还给系统：否则自动锁屏一直是「永不」，手机待机时不会自己熄屏 */
        VdService.onTaskStopped();
    }

    /**
     * 内置动作表：页面 → 动作。全部写死在代码里，不再读任何流程文件。
     *
     * ratio 的 x/y 用「万分之一比例」存（0.8615 → 8615），执行时再乘屏幕宽高；
     * era / map 表示「点 App 里选中的那张时代卡 / 地图卡」，坐标执行时按设置取。
     */
    static Map<String, List<Act>> builtIn() {
        Map<String, List<Act>> m = new LinkedHashMap<>();
        /* 顺序 = 识别优先级：排前面的先认（白框弹窗必须压在编成页上面） */
        m.put("加载中", acts(tapc()));
        m.put("警告_重傷", acts(ratio(0.407, 0.713), halt()));
        m.put("警告_刀装", acts(new Act("kasou")));
        m.put("編成", acts(blind(0.862, 0.836, 4000)));
        m.put("陣形選択", acts(new Act("form")));
        m.put("戦闘結果", acts(ratio(0.5, 0.95)));
        m.put("会話", acts(ratio(0.5, 0.95)));
        m.put("行軍", acts(tapc()));
        m.put("決定", acts(new Act("era"), ratio(0.8615, 0.8922)));
        m.put("部隊選択", acts(new Act("map"), tapc()));
        m.put("出陣", acts(tapc()));
        m.put("標題", acts(tapc()));
        m.put("公告", acts(tapc()));
        m.put("本丸", acts(ratio(0.9668, 0.0508)));
        m.put("陌生", acts(ratio(0.5, 0.12)));
        return m;
    }

    private static List<Act> acts(Act... arr) {
        List<Act> l = new ArrayList<>();
        for (Act a : arr) if (a != null) l.add(a);
        return l;
    }

    private static Act tapc() { return new Act("tapc"); }

    private static Act ratio(double x, double y) { return new Act("ratio", x, y, 0); }

    private static Act blind(double x, double y, int ms) { return new Act("blind", x, y, ms); }

    private static Act halt() { return new Act("stop"); }

    /* ===== 画面是否在动：32x18 个采样点的灰度平均差 =====
       用来区分“过场动画（小旗子沿行军路线走、战斗动作、转场特效）”和“真卡住（画面一动不动）”。
       过场动画本来就不该点，等它演完就行；真卡住才要停。 */
    private static final int[] SAMPLE = new int[32 * 18];
    private static boolean hasSample = false;

    private static double sampleDiff(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        if (w <= 0 || h <= 0) return 1.0;
        int[] cur = new int[32 * 18];
        int changed = 0;
        for (int j = 0; j < 18; j++) {
            int y = Math.min(h - 1, j * h / 18);
            for (int i = 0; i < 32; i++) {
                int x = Math.min(w - 1, i * w / 32);
                int p = f.getPixel(x, y);
                int g = (((p >> 16) & 255) * 77 + ((p >> 8) & 255) * 150 + (p & 255) * 29) >> 8;
                cur[j * 32 + i] = g;
                /* 单个采样点灰度变化超过 8 才算“变了”，滤掉压缩噪点；
                   用“变化点的比例”而不是平均差 —— 小旗子在整屏地图上只占几个点，
                   平均差会被稀释到接近 0，但变化点的存在已经足以证明画面在动 */
                if (hasSample && Math.abs(g - SAMPLE[j * 32 + i]) > 8) changed++;
            }
        }
        System.arraycopy(cur, 0, SAMPLE, 0, cur.length);
        boolean had = hasSample;
        hasSample = true;
        /* 第一帧没有参照物，算“在动”，宁可多等一拍也不要乱点 */
        return had ? (double) changed / (32 * 18) : 1.0;
    }

    private static String desc(List<Act> acts) {
        StringBuilder sb = new StringBuilder();
        for (Act a : acts) {
            if (sb.length() > 0) sb.append(" → ");
            sb.append(a.kind);
        }
        return sb.toString();
    }

    /** 读界面「编辑任务」拖出来的页顺序；没存过就按默认 0~7 */
    private static java.util.List<Integer> pageOrder(Context ctx) {
        java.util.List<Integer> out = new java.util.ArrayList<>();
        try {
            android.content.SharedPreferences sp = ctx.getSharedPreferences("vd_pref", Context.MODE_PRIVATE);
            int cur = sp.getInt("cfg_cur", 0);
            String raw = sp.getString("pages_" + cur, "");
            if (raw == null || raw.trim().isEmpty()) raw = sp.getString("order_" + cur, "");
            if (raw != null && !raw.trim().isEmpty()) {
                for (String x : raw.split(",")) {
                    String t = x.trim();
                    if (t.isEmpty()) continue;
                    int v = -1;
                    if (t.matches("\\d+")) {
                        try { v = Integer.parseInt(t); } catch (Throwable ignored) {}
                        if (v < 0 || v >= PG_NAME.length) v = -1;
                    } else {
                        v = MainActivity.pageIdxOf(t);
                    }
                    if (v >= 0 && !MainActivity.pageGone(v) && !out.contains(v)) out.add(v);
                }
            }
        } catch (Throwable ignored) {}
        /* 存过就完全照用户的顺序来，不再自动补页（补页会让删掉的模块自己长回来） */
        if (out.isEmpty()) for (int v : DEFAULT_PAGES) out.add(v);
        return out;
    }

    /** 这一页有没有执行器。现在只有 1=部队出阵；其余页等各自的流程接上后再返回 true */
    private static boolean hasRunner(int pageIdx) {
        if (pageIdx == 1) return true;
        /* 限时活动：本版只接了「催物連隊戦」这一个活动（独立模块 EventPilot），其余活动还是占位 */
        if (pageIdx == 2) return EV_ON;
        /* 报酬领取：任務一覧里按四个页签点「一括受取」 */
        if (pageIdx == 5) return RW[0] || RW[1] || RW[2] || RW[3];
        return false;
    }


    /** 指针当前指着哪一项；指针走完就是全部做完，返回 -1 */
    static int dueModule() {
        return PLAN_POS >= 0 && PLAN_POS < PLAN.length ? PLAN[PLAN_POS] : -1;
    }

    static String planName(int idx) {
        return (idx >= 0 && idx < PG_NAME.length) ? PG_NAME[idx] : ("第 " + idx + " 项");
    }

    /**
     * 本丸级模块（不用出陣、站在本丸就能做完的）：游标轮到它就整段跑完，跑完打勾，
     * 流程自然回到主循环，去处理列表里的下一项。现在有 2 项：
     *   5 报酬领取 —— 任務一覧四页签按一括受取颜色领
     *   2 限时活动 —— 催物連隊戦有自己完整的独立模块 EventPilot
     */
    private static void runDueHomeModule(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Cb cb, int due) {
        int pos = taskIndexInPlan(due);
        dt(cb, "===== 任务 " + (pos > 0 ? pos : 1) + "/" + PLAN.length + "：" + planName(due)
                + "（站在本丸就能做完，出陣不用先跑）=====");
        if (pos > 0) VdService.TASK_NOW = pos;
        PLAN_POS++;                      /* 这一项做完，指针移到下一项；跑不通也不卡在这一项上无限重试 */
        if (due == 5) {
            rwDoneRound = true;
            rewardClaim(core, cb);
        } else if (due == 2) {
            try {
                EventPilot.run(core, ctx, tpls, cb);
            } catch (Throwable t) {
                dt(cb, "限时活动模块出错：" + t);
            }
        }
    }

    /** 站不站在本丸主界面：只认「本丸」模板，分数放宽到 0.60（偏色/遮挡时也能过） */
    private static boolean isHomePage(Bitmap f, List<Matcher.Tpl> tpls) {
        List<Matcher.Tpl> h = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if ("本丸".equals(t.name)) h.add(t);
        if (h.isEmpty()) return false;
        Matcher.Hit x = pick(Matcher.all(f, h, S), "本丸");
        return x != null && x.score >= 0.60;
    }

    /* ======================= 报酬领取（任務一覧） ======================= */

    private static int pxColor(Bitmap f, double rx, double ry) {
        int x = (int) Math.round(rx * f.getWidth());
        int y = (int) Math.round(ry * f.getHeight());
        x = Math.max(0, Math.min(f.getWidth() - 1, x));
        y = Math.max(0, Math.min(f.getHeight() - 1, y));
        return f.getPixel(x, y);
    }

    /** 「一括受取」可领 = 橙（实测 210,117,8）；没得领 = 灰（190,190,190） */
    private static boolean isOrange(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return r > 165 && g > 55 && g < 190 && b < 100 && (r - b) > 90;
    }

    private static boolean isGrayish(int c) {
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        return Math.abs(r - g) < 22 && Math.abs(g - b) < 22 && r > 135;
    }

    /** 页签状态：0=看不到，1=橙色（未选中），2=灰色（已选中） */
    private static int tabState(Bitmap f, int i) {
        int c = pxColor(f, RW_COL_X, RW_TAB_Y[i]);
        if (isGrayish(c)) return 2;
        if (isOrange(c)) return 1;
        return 0;
    }

    /** 是不是站在「任務一覧」上：左列四个页签都在（橙的或灰的都行） */
    private static boolean onMissionPage(Bitmap f) {
        if (f == null) return false;
        for (int i = 0; i < 4; i++) if (tabState(f, i) == 0) return false;
        return true;
    }

    /** 「一括受取」现在可不可领：站在任務一覧上，且那颗按钮是橙的 */
    private static boolean allClaimReady(Bitmap f) {
        if (f == null || !onMissionPage(f)) return false;
        return isOrange(pxColor(f, P_RW_X, P_RW_Y));
    }

    private static Bitmap shot(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) sleep(300);
        return f;
    }

    /**
     * 报酬领取：本丸右侧「任務」→ 任務一覧 → 四个页签依次（默认停在日課）
     * 每个页签：一括受取橙色就点（点了确认变成灰色才算成功）／灰色就跳过，接着下一项；
     * 全部走完点右上 X 退回本丸，继续原来的出陣流程。
     */
    private static boolean rewardClaim(VdCore core, Cb cb) {
        int w = core.curWidth(), h = core.curHeight();
        int tx = (int) Math.round(P_TASK_X * w), ty = (int) Math.round(P_TASK_Y * h);
        int ax = (int) Math.round(P_RW_X * w), ay = (int) Math.round(P_RW_Y * h);
        int cx = (int) Math.round(P_RW_CLOSE_X * w), cy = (int) Math.round(P_RW_CLOSE_Y * h);
        dt(cb, "报酬领取：点本丸右侧「任務」(" + tx + "," + ty + ")");
        VdService.cardOpen("rw", "报酬领取 · 任务报酬");
        VdService.cardLine("rw", "正在进「任務一覧」");
        core.tapAt(tx, ty);
        sleep(1000);

        Bitmap f = shot(core);
        if (f == null || !onMissionPage(f)) {
            sleep(700);
            if (f != null) f.recycle();
            f = shot(core);
        }
        if (f == null) { VdService.cardDone("rw", "没抓到画面，这次不领"); return false; }
        if (!onMissionPage(f)) {
            dt(cb, "  ↳ 没进到「任務一覧」（四个页签没认全）→ 这次不领，退回本丸继续");
            VdService.cardDone("rw", "没进到任務一覧，这次跳过");
            /* 兜底：按一下 X 的位置退出去，免得停在半路 */
            core.tapAt(cx, cy);
            f.recycle();
            sleep(600);
            return false;
        }

        int claimed = 0, skipped = 0;
        for (int i = 0; i < 4; i++) {
            if (!RW[i]) { dt(cb, "  ↳ " + RW_NAMES[i] + "：界面里没勾这一项，直接跳过"); continue; }
            if (!running) break;

            /* 1) 先切到这一页：已经是灰（选中）就不点，省一下 */
            int st = tabState(f, i);
            if (st != 2) {
                int gx = (int) Math.round(RW_COL_X * w), gy = (int) Math.round(RW_TAB_Y[i] * h);
                dt(cb, "  ↳ 切到「" + RW_NAMES[i] + "」页签 (" + gx + "," + gy + ")");
                core.tapAt(gx, gy);
                sleep(500);
                f.recycle();
                f = shot(core);
                if (f == null) break;
                if (tabState(f, i) != 2) {
                    /* 没切过去就再点一次（点偏了/动画没走完都常见） */
                    core.tapAt(gx, gy);
                    sleep(700);
                    f.recycle();
                    f = shot(core);
                    if (f == null) break;
                    if (tabState(f, i) != 2) {
                        dt(cb, "  ↳ 「" + RW_NAMES[i] + "」页签切不过去（点了两次还是没选中）→ 跳过这一页");
                        skipped++;
                        continue;
                    }
                }
            }

            /* 2) 看「一括受取」的颜色：灰色=这一页没得领，直接下一项 */
            if (!isOrange(pxColor(f, P_RW_X, P_RW_Y))) {
                dt(cb, "  ↳ " + RW_NAMES[i] + "：「一括受取」是灰色 → 没有可领的，下一项");
                skipped++;
                continue;
            }

            /* 3) 橙色就点，点完要看到它变灰（或弹出领取结果）才算成功；没吃住就补点 */
            boolean ok = false;
            for (int tryNo = 1; tryNo <= 3 && running; tryNo++) {
                dt(cb, "  ↳ " + RW_NAMES[i] + "：「一括受取」橙色 → 点 (" + ax + "," + ay + ")"
                        + (tryNo > 1 ? "（第 " + tryNo + " 次，前面那下没吃住）" : ""));
                core.tapAt(ax, ay);
                sleep(1200);
                f.recycle();
                f = shot(core);
                if (f == null) break;
                /* 还站在任務一覧：看按钮是不是变灰了 → 变灰就是领到了 */
                if (onMissionPage(f)) {
                    if (!isOrange(pxColor(f, P_RW_X, P_RW_Y))) { ok = true; break; }
                } else {
                    /* 领完会弹「领取成功的报酬」一览，必须点一下才消失 → 点掉它再确认回到任務一覧。
                       弹窗里任意位置点一下都会关，所以按「底部 → 中央 → 中下」几个位置轮着点，
                       每点一下重新抓帧看是否回到任務一覧。 */
                    dt(cb, "  ↳ 弹出「领取成功的报酬」一览 → 点一下把它关掉（第 " + tryNo + " 轮）");
                    for (int k = 0; k < 4 && running; k++) {
                        double ty2 = (k == 0) ? 0.93 : (k == 1 ? 0.50 : (k == 2 ? 0.80 : 0.93));
                        core.tapAt((int) Math.round(0.5 * w), (int) Math.round(ty2 * h));
                        sleep(850);
                        f.recycle();
                        f = shot(core);
                        if (f == null) break;
                        if (onMissionPage(f)) { ok = true; break; }
                        dt(cb, "  ↳ 报酬一览还没关掉 → 换个位置再点（第 " + (k + 2) + " 下）");
                    }
                    if (ok) break;
                }
            }
            if (ok) {
                claimed++;
                dt(cb, "  ↳ " + RW_NAMES[i] + "：领取成功（「一括受取」已变灰）");
                VdService.cardLine("rw", "已领 " + claimed + " 页（" + RW_NAMES[i] + "）");
            } else {
                skipped++;
                dt(cb, "  ↳ " + RW_NAMES[i] + "：点了 3 下还是没变成灰色 → 这页先放下（不影响后面）");
            }
        }

        /* 4) 不管领到几页、还是一页都没领，都要把任務页关掉、回到本丸再继续流程。
               X 点不出去就补点，最多 5 下；仍然关不掉才记一条警告交回主循环（绝不把任务页留在屏幕上）。 */
        f.recycle();
        boolean closed = false;
        for (int k = 0; k < 5 && running; k++) {
            dt(cb, "  ↳ 领取结束 → 点右上关闭 (" + cx + "," + cy + ") 退回本丸"
                    + (k > 0 ? "（第 " + (k + 1) + " 下，前面没关掉）" : ""));
            core.tapAt(cx, cy);
            sleep(900);
            Bitmap g = shot(core);
            if (g == null) continue;
            closed = !onMissionPage(g);
            g.recycle();
            if (closed) break;
        }
        if (!closed) {
            dt(cb, "⚠ 任務页按了 5 下 X 还没关掉 → 记一条警告，交回主流程处理（不会停在任务页不动）");
            VdService.cardLine("rw", "任务页没关掉，交回主流程");
        } else {
            dt(cb, "  ↳ 已离开任務一覧，回到本丸继续");
        }
        VdService.cardDone("rw", "已领 " + claimed + " 页，跳过 " + skipped + " 页");
        dt(cb, "报酬领取结束：领到 " + claimed + " 页，跳过 " + skipped + " 页 → 回本丸继续出陣");
        return claimed > 0;
    }

    private static void loop(VdCore core, Context ctx, List<Matcher.Tpl> tpls, Cb cb) {
        long t0 = System.currentTimeMillis();
        long lastCapture = 0;
        int step = 0, fails = 0;
        String lastPage = "";
        int pageHits = 0;
        long lastHitAt = 0;
        long movingSince = 0;    /* “画面在动”是从什么时候开始的：用来掐死循环播放的 PV / 卡住的动画 */
        /* 启动阶段标记：从开跑一直到第一次认出已入库的页面为止。
           这段时间里的画面（黑屏、全体刀剑男士立绘墙、开场 PV、各种过渡）都不靠模板认——
           立绘墙每个版本人员会变，模板早晚失配；只认“能认出来就转入正常流程”，认不出就直接点屏幕往前推。 */
        boolean booting = BOOT_PUSH;
        if (booting) {
            VdService.cardOpen("wake", "开始唤醒 · 进入本丸");
            VdService.cardLine("wake", "游戏已打开，正在推进到本丸（最多等 " + bootSecText(BOOT_TIMEOUT_SEC) + "）");
            VdService.notifySub("正在推进到本丸 · 最多等 " + bootSecText(BOOT_TIMEOUT_SEC));
        }
        boolean homing = false;        /* 是否刚点了「本丸へ帰城」正在回本丸（路上可能弹「遠征終了」，连点画面即可回本丸） */
        long homingAt = 0;
        boolean teamReady = false;     /* 这一次出陣前是不是已经在「部隊選択」进入时就切好部队了 */
        boolean marchTapped = false;   /* 这一次停在行軍页有没有已经点过行軍 */
        int marchTaps = 0;             /* 这一轮点了多少次行軍：用来发现“一个战斗点都没判到” */
        boolean noPointWarned = false; /* 这轮已经提醒过一次“没判到战斗点” */
        long marchTapAt = 0;           /* 上一次点行軍的时间：没开自動行軍时每一步都要重按 */
        boolean armRound = false;      /* 本轮是否已完成过一次出陣：只有出陣过再回本丸才算一轮，回本丸后立刻解除，绝不重复计数 */
        boolean homed = false;         /* 出陣前归位做没做过：做一次就够，之后按逐页识别走 */
        long rwOnlyAt = -1;            /* 只勾报酬领取时，开始等本丸画面的时间（20 秒兜底） */
        boolean inBattle = false;      /* 是否已经在出陣后的战斗段里（行軍/陣形選択/戦闘結果/会話）；
                                          陣形選択只在这一段处理：进战斗点之后、部队行军之前 */
        String endReason = null;       /* 循环靠 break 退出时记下真正原因，别再套用「12 小时上限」 */
        if (!booting) {
            dt(cb, "未勾选「登录本丸」→ 不推启动链，按当前画面直接开始"
                    + (LAST_PAGE.isEmpty() ? "" : "（当前看向：" + LAST_PAGE + "）"));
        }
        Map<String, List<Act>> flow = builtIn();
        /* 战斗链优先集合：这几张一命中就直接用结果，不再跑全套 17 张（每张一次全图匹配）。
           目的是让「行軍」这类一出现就点的按钮，识别→点击的间隔尽量短。 */
        java.util.Set<String> PRIO = new java.util.HashSet<>(java.util.Arrays.asList(
                "行軍", "陣形選択", "戦闘結果", "会話", "警告_重傷", "重傷", "警告_刀装"));
        List<Matcher.Tpl> prioTpls = new ArrayList<>();
        /* 快路径集合：行軍（要抢 3 秒倒计时）+ 伤情（重傷/警告_重傷，安全线不能漏）+ 刀装警告 */
        java.util.Set<String> CORE = new java.util.HashSet<>(java.util.Arrays.asList(
                "行軍", "重傷", "警告_重傷", "警告_刀装", "軽傷", "中傷"));
        List<Matcher.Tpl> coreTpls = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if (CORE.contains(t.name)) coreTpls.add(t);
        CONV_TPL = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if ("会話".equals(t.name)) CONV_TPL.add(t);
        MARCH_TPL = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if ("行軍".equals(t.name)) MARCH_TPL.add(t);
        HOME_OK = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if ("帰城确认".equals(t.name)) HOME_OK.add(t);
        List<Matcher.Tpl> marchCore = new ArrayList<>();
        List<Matcher.Tpl> injTpls = new ArrayList<>();
        for (Matcher.Tpl t : tpls) {
            if ("行軍".equals(t.name) || "警告_刀装".equals(t.name)) marchCore.add(t);
            if ("重傷".equals(t.name) || "軽傷".equals(t.name) || "中傷".equals(t.name)) injTpls.add(t);
        }
        for (Matcher.Tpl t : tpls) if (PRIO.contains(t.name)) prioTpls.add(t);
        /* 页面识别用的模板：剔掉「旗」「旗_全屏」。旗子是地图上的标记，不是页面，
           留在页面集合里会出现“旗子认出来了但流程表没动作 → 停机”这种情况（v0.241 实测踩过）。 */
        List<Matcher.Tpl> pageTpls = new ArrayList<>();
        for (Matcher.Tpl t : tpls) if (!t.name.startsWith("旗") && !t.name.startsWith("连_")
                && !"帰城确认".equals(t.name)) pageTpls.add(t);
        dt(cb, "快速识别：战斗链 " + prioTpls.size() + " 张优先匹配，不够再跑全套 " + pageTpls.size() + " 张");
        dt(cb, "自动驾驶开始：模板 " + tpls.size() + " 个，阈值 " + TH
                    + "，不限时（跑到设定轮数或你点停止为止）");
        /* 来源水印：官方包只多这一行字，不改变任何流程；被重新打包的包会在这里露出来 */
        try {
            dt(cb, Official.stamp(ctx));
        } catch (Throwable ignored) {}
        /* 卡片在开跑的时候就开好：只勾「部队出阵」不勾「开始唤醒」时，以前这张卡永远不会出现 */
        if (CHK[1] && !booting) openSortieCard();
        try {
            while (running) {
                /* 停手闸门：这一轮开始前先看一眼，停止后绝不再开新一轮去点页签/卡片 */
                if (!running) {
                    dt(cb, "  ↳ 你点了停止 → 这一轮不再有任何点击");
                    break;
                }
                /* 勾选闸门：没勾「部队出阵」就只做唤醒，唤醒完成立刻停下。
                   v0.479：但如果勾了「报酬领取」这类「在本丸就能做完」的任务，要先把它们跑掉再停，
                   不能一进本丸就 break（那样勾了报酬领取也永远不会领）。 */
                /* 每次勾选都按列表顺序跑：先在本丸把「本丸级任务」做完，再决定要不要出陣。
                   没勾「部队出阵」不等于什么都不做 —— 只要还有本丸级任务没做完，就继续做，
                   全部做完才停（以前这里一进本丸就 break，把报酬领取一起挡死了）。 */
                /* 任务游标：勾选列表从上到下，一项做完才轮到下一项。
                   轮到出陣（1）→ 走原来的出陣流程；
                   轮到本丸级模块（2 限时活动 / 5 报酬领取）→ 在本丸做完、打勾、回来接着下一项；
                   全部打完 → 自动结束。不再用「有没有勾部队出阵」当总闸。 */
                if (!booting) {
                    int due = dueModule();
                    if (due < 0) {
                        dt(cb, "勾选的任务都跑完了（按列表顺序，一项没剩） → 自动结束");
                        endReason = "勾选的任务都做完了";
                        break;
                    }
                    if (due != 1) {
                        if (rwOnlyAt < 0) rwOnlyAt = System.currentTimeMillis();
                        Bitmap gf = core.snapshot();
                        boolean atHome = gf != null && isHomePage(gf, tpls);
                        if (gf != null) gf.recycle();
                        if (atHome) {
                            rwOnlyAt = -1;
                            runDueHomeModule(core, ctx, tpls, cb, due);
                            sleep(400);
                            continue;
                        }
                        if (System.currentTimeMillis() - rwOnlyAt > 20000) {
                            dt(cb, "轮到「" + planName(due) + "」等本丸画面超过 20 秒还没认到 → 这一项做不了，直接停");
                            endReason = "没认到本丸画面，「" + planName(due) + "」做不了 → 停手";
                            break;
                        }
                        sleep(500);
                        continue;
                    }
                    rwOnlyAt = -1;
                }
                /* 归位：只要不是还在推启动链，就不管当前停在哪一屏，先点右上角「目録」再点「出陣」 */
                if (!homed && !booting && CHK[1]) {
                    homed = true;
                    dt(cb, "出陣前归位：不管当前停在哪一屏 → 点右上角「目録」→ 点「出陣」");
                    homeToSortie(core, tpls, cb);
                    continue;
                }
                step++;
                Bitmap f = core.snapshot();
                if (f == null) {
                    /* 抓不到帧就静默转圈的话，界面上看就是“点了没反应”，所以每 10 次必须留一行 */
                    if (step % 10 == 1) dt(cb, "第 " + step + " 步：抓不到虚拟屏画面（屏还没出图 / 游戏没在虚拟屏上）→ 等 800ms 再抓");
                    sleep(800);
                    continue;
                }
                /* 陣形選択（六卡）页：用户定的时机是「进入战斗点之后、部队行军之前」这一段，
                   所以只在战斗段（inBattle：行軍/陣形選択/戦闘結果/会話）里处理，别的时候不碰。
                   这页按六块深蓝+六块红条判，不看模板、不看标题文字；
                   认出就按参数「默认阵型」点同一张卡，连点到这页消失（用户说一般要点两次）。 */
                if (inBattle && FormSel.isPage(f)) {
                    FormSel.handle(core, cb, FORM, "陣形選択");
                    f.recycle();
                    continue;
                }
                /* 不再按「键盘弹着」整轮停手：注入只打到虚拟屏，干扰最多是焦点层面，
                   而停手会让你切去用手机时整场不动（v0.268/0.269 的教训）。
                   现在一律照跑：该点就点、该计数就计数。 */
                /* 回本丸路上会弹「帰城（本丸へ帰城しますか？）」确认框：いいえ / はい 两个按钮。
                   这一框盖在行軍页上，行軍按钮还在画面右下能认出来，旧逻辑会一直去点行軍（被弹窗吞掉），
                   90 秒后按「回本丸超时」停机。所以先专门认这框，认出就点「はい」。
                   放在 skipDialog 之前：这一框点「点屏幕最下方」没用（最下方在弹窗外，会被挡住）。 */
                /* 内番续番确认框：登录本丸/回本丸时，如果内番刚好结束，会先放「内番終了」→「内番終了報告」两屏
                   （这两屏点屏幕最下方就能过），最后停在这个弹窗——
                   「同じ当番で続けて内番を開始しますか？」＋いいえ/はい，是全屏弹窗里唯一必须按下按钮的一步，
                   不点就永远卡在本丸外，进不了主界面。 */
                int nb = innerDialog(f);
                if (nb != 0) {
                    long nowNb = System.currentTimeMillis();
                    boolean tapYes = INNER_KEEP;
                    int bx = (int) Math.round((tapYes ? 0.5863 : 0.4149) * core.curWidth());
                    int by = (int) Math.round(0.8750 * core.curHeight());
                    core.tapAt(bx, by);
                    if (nowNb - innerLogAt > 1200) {
                        innerLogAt = nowNb;
                        dt(cb, "  ↳ 认出内番续番确认框（同じ当番で続けて内番を開始しますか？）→ 点「"
                                + (tapYes ? "はい」：接着派同一批刀续番" : "いいえ」：不续番，刀直接空出来")
                                + " (" + bx + "," + by + ")"
                                + (tapYes ? "" : "；想续番去「设置 → 运行 → 内番结束后自动续番」打开"));
                    }
                    f.recycle();
                    sleep(900);
                    continue;
                }
                if (homing && !HOME_OK.isEmpty()) {
                    Matcher.Hit hc = pick(Matcher.allIn(f, HOME_OK, S, 0.36, 0.14, 0.64, 0.34), "帰城确认");
                    if (hc != null && hc.score >= TH) {
                        int hx = (int) Math.round(0.5924 * core.curWidth());
                        int hy = (int) Math.round(0.7125 * core.curHeight());
                        dt(cb, String.format(Locale.US,
                                "  ↳ 回本丸路上认出「帰城」确认框 %.3f → 点「はい」(%d,%d)", hc.score, hx, hy));
                        core.tapAt(hx, hy);
                        f.recycle();
                        sleep(1500);
                        continue;
                    }
                }
                /* 对话框/演出优先跳过：本丸、行軍页、活动页，只要出现对话就把屏幕最下方点掉（用户规则，恒定生效） */
                if (skipDialog(f, core, cb)) {
                    f.recycle();
                    sleep(260);
                    continue;
                }
                /* 每帧都判一次战斗点：不看这一屏是不是「自動行軍中」，只要看得到旗子就判 */
                boolean onMap = flagWatch(core, f, ctx, cb);
                if (onMap) mapWatchSince = (mapWatchSince == 0 ? System.currentTimeMillis() : mapWatchSince);
                else mapWatchSince = 0;
                List<Matcher.Hit> all = null;
                if (!prioTpls.isEmpty()) {
                    /* 快路径：只运行軍 + 伤情 + 刀装这几张。行軍按钮带 3 秒倒计时，越早点到越省时间；
                       伤情必须在这一步一起查，否则快路径命中时会把重傷漏掉（绝不允许）。 */
                    /* 区域快路径：行軍按钮固定在右下（宽 0.60~1.0、高 0.35~1.0），
                       伤情标签在左侧阵容（宽 0~0.35），两块分开扫，比整屏快 5~6 倍。 */
                    List<Matcher.Hit> mHits = Matcher.allIn(f, marchCore, S, 0.60, 0.35, 1.0, 1.0);
                    double mb = -2;
                    for (Matcher.Hit h : mHits) if (h.score > mb) mb = h.score;
                    if (mb >= TH) {
                        all = new ArrayList<>(mHits);
                        all.addAll(Matcher.allIn(f, injTpls, S, 0.0, 0.08, 0.35, 0.98));
                    } else {
                    List<Matcher.Hit> fast = Matcher.all(f, prioTpls, S);
                    double fb = -2;
                    for (Matcher.Hit h : fast) if (h.score > fb) fb = h.score;
                    if (fb >= TH) all = fast;   /* 战斗链页面：直接拿去用 */
                    }
                }
                if (all == null) all = Matcher.all(f, pageTpls, S);
                if (all.isEmpty()) { f.recycle(); dt(cb, "没有模板可用"); break; }

                /* 多命中时按流程表顺序优先：目録面板打开后「本丸」和「出陣」都命中，出陣排前面才对 */
                Matcher.Hit hit = null, top = null;
                for (Matcher.Hit h : all) if (top == null || h.score > top.score) top = h;
                for (String page : flow.keySet()) {
                    for (Matcher.Hit h : all) {
                        if (h.name.equals(page) && h.score >= TH) { hit = h; break; }
                    }
                    if (hit != null) break;
                }
                if (hit == null) hit = top;
                LAST_PAGE = hit.name;
                LAST_SCORE = hit.score;
                LAST_STEP = step;
                pushState(hit.name);
                if ("本丸".equals(hit.name) || "出陣".equals(hit.name)) {
                    inBattle = false;
                } else if ("行軍".equals(hit.name) || "陣形選択".equals(hit.name)
                        || "戦闘結果".equals(hit.name) || "会話".equals(hit.name)) {
                    inBattle = true;
                }

                /* ===== 伤情检查：每一帧都看，任何页面都生效 ===== */
                Matcher.Hit hHeavy = pick(all, INJ_HEAVY);
                if (hHeavy != null && hHeavy.score >= TH_HEAVY) {
                    dt(cb, String.format(Locale.US,
                            "!!!! 第 %d 步：检出「%s」%.3f @(%d,%d)（阈值 %.2f）→ 立即停止，绝不点いざ出陣、绝不继续",
                            step, INJ_HEAVY, hHeavy.score, hHeavy.x, hHeavy.y, TH_HEAVY));
                    String nm = "重伤停止_"
                            + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                    dt(cb, "  ↳ 已存图：" + core.saveFrame(f, nm));
                    endReason = "队伍里有重傷 → 按规则停手，没有继续出陣";
                    VdService.cardLine("sortie", "⚠ 检出「重傷」→ 停手，不再继续出陣");
                    f.recycle();
                    break;
                }
                Matcher.Hit hMid = pick(all, INJ_MID), hLight = pick(all, INJ_LIGHT);
                String injLine = String.format(Locale.US, "伤情：軽傷 %s，中傷 %s，重傷 无",
                        injTxt(hLight), injTxt(hMid));

                if (booting) {
                    /* 启动链：黑屏 / 开场 PV / 立绘墙 / 公告页 / 登录页，一路推到本丸主界面。
                       这一段不认全屏模板，只盯两个东西：
                         「本丸」——认出就说明已经进主界面，启动结束
                         「标题」——登录页那个本丸大按钮
                       那个按钮是"点一下隐藏、刚点完又会淡出"的切换式：
                         隔好几秒才点一次，按钮早淡出了 → 永远认不到（v0.051 就是这么卡的）
                         闭着眼连点，又会把按钮一路点成隐藏态 → 也认不到
                       所以每一轮都先抓帧看按钮在不在，再决定点哪：
                         在  → 点按钮中心，这一下就是"进入本丸"
                         不在 → 点按钮所在的位置把它叫出来，0.6 秒后立刻再看 */
                    boolean ok = bootPush(core, tpls, cb);
                    if (!ok) {
                        endReason = BOOT_END_REASON.isEmpty()
                                ? "启动阶段没进本丸（已存图）" : BOOT_END_REASON;
                        VdService.cardDone("wake", running ? ("没进本丸：等满 "
                                + bootSecText(BOOT_TIMEOUT_SEC) + " 就停了") : "已停止：启动阶段还没进本丸");
                        break;
                    }
                    booting = false;
                    dt(cb, "启动阶段结束 → 已进入游戏主界面，转入正常流程");
                    VdService.cardDone("wake", "已登录本丸 · 任务结束（用时 "
                            + ((System.currentTimeMillis() - t0) / 1000) + " 秒）");
                    if (CHK[1]) openSortieCard();
                    f.recycle();
                    continue;
                }

                if (hit.score >= TH) mapWatchSince = 0;
                if (hit.score < TH) {
                    /* 地图页：只要能看到旗子，就说明人在全屏地图上（自动行军会自己推进）。
                       这种页没有模板、也不该点东西 —— 之前在这里会盲点屏幕最下方，既会把行军路线点歪，
                       又把“连动 40 秒”的计时耗光，表现出来就是“过了几个战斗点莫名停了”。 */
                    if (onMap) {
                        long nowMap = System.currentTimeMillis();
                        /* 兜底：万一旗子模板在某张非大地图的页面上一直误命中，
                           这里最多当 30 秒地图，超了就放弃「地图连采」交回普通页面逻辑，
                           不再无限空转（v0.586 日志里那串几万行的「在路上」就是这么来的） */
                        if (mapWatchSince == 0) mapWatchSince = nowMap;
                        if (nowMap - mapWatchSince > 30000) {
                            mapWatchSince = 0;
                            onMap = false;
                            dt(cb, "  ↳ 已经连当 30 秒「全屏地图」还没回到正常流程 → 不再当地图，按普通页面重新认");
                        }
                        if (nowMap - mapLogAt > 1500) {
                            mapLogAt = nowMap;
                            dt(cb, "  ↳ 在全屏地图上（看到旗子）→ 紧贴画面判点，不乱点");
                        }
                        f.recycle();
                        /* 贴帧判点：小旗子在节点上只停很短一瞬，之前一轮要跑完整套模板匹配才回来看一眼
                           （约 0.5 秒），旗子刚压上节点就被战斗画面顶掉，那个点就漏了。
                           现在只要还在全屏地图上，就在这里按 120ms 连采，直到画面离开地图再回主流程。 */
                        long mapT0 = System.currentTimeMillis();
                        while (running && System.currentTimeMillis() - mapT0 < 120000) {
                            Bitmap g = core.snapshot();
                            if (g == null) { sleep(120); continue; }
                            boolean stillMap = flagWatch(core, g, ctx, cb);
                            g.recycle();
                            if (!stillMap) break;   /* 进战斗/弹对话/演出 → 交回主流程处理 */
                            sleep(120);
                        }
                        continue;
                    }
                    /* 先看画面是不是在动：行军动画（全屏地图 + 小旗子走点）、战斗动画、各种过场，
                       这些页面本来就不需要点，等它自己演完。画面在动就一直等，不算“卡住”，
                       绝对不会因为它没模板就点屏幕中央把行军路线点歪。 */
                    double diff = sampleDiff(f);
                    boolean moving = diff >= 0.01;
                    if (moving) {
                        /* 关键：画面动过 = 已经离开过刚才那一页。
                           行军页 / 本丸 / 编成页在一轮刷图里会反复出现，中间隔着一整段战斗动画，
                           如果不清零，“行軍”第二次出现就会被当成“点了没反应”而停机 —— v0.042 就是这么停的。 */
                        if (pageHits > 0 || !lastPage.isEmpty()) {
                            dt(cb, "  ↳ 画面动过，清掉「" + lastPage + "」的连续命中计数（" + pageHits + " → 0）");
                            pageHits = 0;
                            lastPage = "";
                        }
                        if (movingSince == 0) movingSince = System.currentTimeMillis();
                        long movingMs = System.currentTimeMillis() - movingSince;
                        dt(cb, String.format(Locale.US,
                                "第 %d 步：认不出（最高 %s %.3f），但画面在动（变化点 %.1f%%，已连动 %d 秒）→ 判定为过场动画，只等不点",
                                step, hit.name, hit.score, diff * 100, movingMs / 1000));
                        /* 战斗连点：认不出页面但画面在动（= 战斗演出/推进动画），按界面「连点间隔」点屏幕底部。
                           行军、陣形選択、戦闘結果、会話 这些都有自己的模板动作，不会走到这里。 */
                        /* 演出/对话一律点最下方跳过：不受「战斗连点」开关影响，间隔取 400ms 与参数里较小的那个 */
                        long now = System.currentTimeMillis();
                        long gap = TAP_AUTO ? Math.min(TAP_GAP_MS, 400) : 400;
                        if (now - lastTapBottom >= gap) {
                            /* 点下方之前先看一眼行軍按钮在不在（行軍页有 3 秒倒计时）：
                               在就别点屏幕下方了，直接回主流程点行軍 —— 少点一下、也快半秒 */
                            List<Matcher.Hit> mNow = Matcher.allIn(f, marchCore, S, 0.60, 0.35, 1.0, 1.0);
                            double mNowBest = -2;
                            for (Matcher.Hit h : mNow) if (h.score > mNowBest) mNowBest = h.score;
                            if (mNowBest >= TH) {
                                dt(cb, String.format(Locale.US,
                                        "  ↳ 画面在动，但行軍按钮已经在了（%.3f）→ 不点屏幕下方，直接去点行軍",
                                        mNowBest));
                                f.recycle();
                                sleep(60);
                                continue;
                            }
                            int tx = (int) Math.round(0.5 * core.curWidth());
                            int ty = (int) Math.round(0.95 * core.curHeight());
                            lastTapBottom = now;
                            core.tapAt(tx, ty);
                            dt(cb, "  ↳ 演出/对话：点屏幕最下方 (" + tx + "," + ty + ") 快速跳过，间隔 " + gap + "ms");
                            f.recycle();
                            sleep(120);
                            continue;
                        }
                        /* 兜底：真正的战斗/行军动画都是十几秒的事。连续动过 MOVING_LIMIT 还认不出，
                           多半是开场 PV 在循环播、或者动画卡住了 —— 这时候干等就永远等下去，
                           必须点一下把它推过去（点本丸按钮的位置：PV 上点了就是跳过，没有副作用） */
                        if (movingMs > MOVING_LIMIT) {
                            int bx = (int) Math.round(0.496 * core.curWidth());
                            int by = (int) Math.round(0.723 * core.curHeight());
                            dt(cb, "  ↳ 连动超过 " + (MOVING_LIMIT / 1000) + " 秒还认不出：正常动画没这么长，"
                                    + "判断是循环播放的 PV 或卡住的动画 → 点 (" + bx + "," + by + ") 把它推过去");
                            byte[] keep = null;
                            String nm = "长动画_"
                                    + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                            dt(cb, "  ↳ 已存图：" + core.saveFrame(f, nm));
                            core.tapAt(bx, by);
                            movingSince = System.currentTimeMillis();
                            f.recycle();
                            sleep(2000);
                            continue;
                        }
                        f.recycle();
                        sleep(120);   /* 快速轮询：画面在动说明马上要换页，别一次睡掉一整秒 */
                        continue;
                    }
                    movingSince = 0;   /* 画面停下来了，重新开始计时 */

                    /* 回本丸路上（刚点了本丸へ帰城）：可能出现「遠征終了」这类弹窗画面，认不出时按规则连点画面推进 */
                    if (homing) {
                        if (System.currentTimeMillis() - homingAt > 90_000) {
                            dt(cb, "  ↳ 回本丸路上已经 90 秒还没回到本丸 → 不猜了，停下存图（可能碰上没做过的画面）");
                            dt(cb, "  ↳ 已存图：" + core.saveFrame(f, "回本丸超时_"
                                    + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png"));
                            f.recycle();
                            break;
                        }
                        int tx = (int) Math.round(0.5 * core.curWidth());
                        int ty = (int) Math.round(0.5 * core.curHeight());
                        core.tapAt(tx, ty);
                        dt(cb, "  ↳ 回本丸路上：认不出的画面（多为「遠征終了」等弹窗）→ 连点画面中央 (" + tx + "," + ty + ") 回到本丸");
                        f.recycle();
                        sleep(600);
                        continue;
                    }

                    fails++;

                    /* 认不出的页面：第一次马上存（带毫秒），之后 30 秒最多一张，免得把存储刷爆 */
                    if (fails == 1 || System.currentTimeMillis() - lastCapture > 30_000) {
                        lastCapture = System.currentTimeMillis();
                        String name = "未认出_"
                                + new SimpleDateFormat("HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                        dt(cb, "  ↳ 认不出第 " + fails + " 次，画面静止（变化点 "
                                + String.format(Locale.US, "%.1f%%", diff * 100) + "），存图：" + core.saveFrame(f, name));
                    }
                    /* 连续认不出太多次：按约定停在当前画面，存图等人确认，不再乱点
                       （标题页本丸按钮被隐藏、或真碰上没做模板的新页面时，就是靠这条兜住） */
                    if (fails >= MAX_UNKNOWN) {
                        String nm = "认不出停机_"
                                + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                        dt(cb, "连续 " + fails + " 次认不出（最高 " + hit.name + " "
                                + String.format(Locale.US, "%.3f", hit.score) + "，阈值 " + String.format(Locale.US, "%.2f", TH)
                                + "）→ 停在当前画面，不再乱点");
                        dt(cb, "  ↳ 已存图：" + core.saveFrame(f, nm) + "（把这张发我，我裁模板接上）");
                        f.recycle();
                        break;
                    }
                    /* 流程表里配了「陌生=…」就给个兜底点（第 1 次和之后每 3 次点一下），没配就还是点中央 */
                    List<Act> unk = flow.get("陌生");
                    Act a0 = (unk == null || unk.isEmpty()) ? null : unk.get(0);
                    boolean useUnk = a0 != null && (fails == 1 || fails % 3 == 0);
                    dt(cb, String.format(Locale.US, "第 %d 步：不认识（最高 %s %.3f，连续 %d 次）→ %s",
                            step, hit.name, hit.score, fails,
                            useUnk ? "走「陌生」兜底" : "点中央继续"));
                    if (fails % 3 == 0) core.verifyDisplay();
                    f.recycle();
                    if (useUnk) {
                        int ux = "tap".equals(a0.kind) ? a0.x : (int) Math.round(a0.x / 10000.0 * core.curWidth());
                        int uy = "tap".equals(a0.kind) ? a0.y : (int) Math.round(a0.y / 10000.0 * core.curHeight());
                        dt(cb, "  ↳ 兜底点击 (" + ux + "," + uy + ")");
                        core.tapAt(ux, uy);
                    } else {
                        /* 认不出的静态画面（内番終了、内番終了報告这类的动画收尾）：
                           用户口径是「点屏幕最下方就能跳过」，所以点最下方而不是正中 */
                        core.tapAt((int) Math.round(core.curWidth() * 0.5),
                                (int) Math.round(core.curHeight() * 0.95));
                    }
                    sleep(700);
                    continue;
                }

                fails = 0;
                String page = hit.name;
                String prevPage = lastPage;
                /* “连续命中”必须带时间窗：行军页一场战斗后（30 秒以上）会再出现一次，
                   那是正常循环，不是“点了没反应”。8 秒内重复出现才算真卡住。 */
                long nowMs = System.currentTimeMillis();
                if (page.equals(lastPage) && nowMs - lastHitAt < 8000) pageHits++;
                else { pageHits = 1; lastPage = page; }
                lastHitAt = nowMs;
                /* 战斗点口径（换图通用）：每经过一个战斗点，游戏必出一次「戦闘結果」结算页，
                   所以直接拿结算页计点；不再依赖某一张图标定出来的节点表和旗子阈值
                   （1-1 这种小图的节点根本不聚簇、旗子也只有 0.5x，换图就一个点都不计）。
                   pageHits==1 保证同一页连点上不会重复 +1。 */
                if (!"戦闘結果".equals(page)) battlePageDone = false;
                if ("戦闘結果".equals(page) && pageHits == 1 && !battlePageDone) {
                    battlePageDone = true;
                    battleSeen++;
                    /* 战斗点的主判据仍然是「旗子停到节点上」（每进一张新图自己标定节点）。
                       只有这张图标定失败（节点表没建出来）时，才退一步用结算页计点，
                       保证换到任何图都不至于一个点都不计。 */
                    /* 计点口径回到你定的那套：只认「旗子停到节点上」，结算页只做核对。
                       这里不 +1。 */
                    dt(cb, "  ↳ 结算页核对：看到第 " + battleSeen + " 次「戦闘結果」，"
                            + "战斗点仍按旗子落点计（当前已计 " + PT_DONE + " 个）"
                            + (lastFlagNode >= 0 ? "，旗子在第 " + lastFlagNode + " 号节点" : ""));
                }

                /* 游戏机制：队长在战斗中被判重傷，会直接强制撤退回本丸，不经过帰城结算页。
                   所以“战斗链上的页 → 本丸”既可能是刷完一轮正常回城，也可能是被踢回来，两者目前分不开，
                   先只记一行日志解释现象；真正的安全网在编队页的伤情检查（那里一定会看到重傷标签）。 */
                if ("本丸".equals(page) && inBattleChain(prevPage)) {
                    dt(cb, "  ↳ 从「" + prevPage + "」直接回到本丸：可能队长重傷被游戏强制撤退，也可能刷完一轮正常回城"
                            + "（队伍若仍有重傷，下次到编队页会被伤情检查拦住）");
                }

                /* 有些页面本来就会连续出现好几次：掉刀对话可能连着三段、结算页一场一张、行军页每场都来。
                   这些页面给更高的停机门槛，别把“正常的连续出现”当成“点了没反应” */
                int hitLimit = 3;
                if ("会話".equals(page) || "戦闘結果".equals(page) || "行軍".equals(page)) hitLimit = 8;
                if (!"行軍".equals(page)) marchTapped = false;
                if ("行軍".equals(page)) {
                    /* 行軍页的处理：每帧都在整块小地图上找旗子 → 旗子第一次压到紫点/红点就立刻计一个战斗点。
                       点过行軍之后就不再重复点（这一页要等旗子走位和 3 秒倒计时），只继续盯旗子；
                       点数打满就点「本丸へ帰城」。 */
                    if (PT_DONE >= PT_GOAL) {
                        int hx = (int) Math.round(P_HOME[0] * core.curWidth());
                        int hy = (int) Math.round(P_HOME[1] * core.curHeight());
                        dt(cb, "本轮打满 " + PT_GOAL + " 个战斗点 → 点「本丸へ帰城」(" + hx + "," + hy + ")");
                        homing = true;
                        homingAt = System.currentTimeMillis();
                        core.tapAt(hx, hy);
                        f.recycle();
                        sleep(1500);
                        continue;
                    }
                    boolean retap = marchTapped && System.currentTimeMillis() - marchTapAt > 6000;
                    if (hit.score >= TH && (!marchTapped || retap)) {
                        core.tapAt(hit.cx(), hit.cy());
                        marchTapped = true;
                        marchTapAt = System.currentTimeMillis();
                        marchTaps++;
                        /* 点了好几次行軍却一个点都没计到 → 旗子判定没工作。不改变任何流程，只喊一声，
                           否则这一轮永远打不满「经过战斗点次数」，也就永远不会自动回城，看着像“一直在打不结束”。 */
                        if (marchTaps >= 4 && PT_DONE == 0 && !noPointWarned) {
                            noPointWarned = true;
                            dt(cb, "⚠ 已经点了 " + marchTaps + " 次行軍，但一个战斗点都没判到 —— 旗子判定没工作，"
                                    + "本轮不会按「打满 " + PT_GOAL + " 点」自动回城（去看上面的「地图标定 / 疑似旗子」日志）");
                        }
                        dt(cb, "  ↳ 行軍页：伤情 " + injLine + " → 无重傷，点行軍 (" + hit.cx() + "," + hit.cy() + ")"
                                + (retap ? "（停了 6 秒没走，没开自動行軍时每一步都得点）" : ""));
                    }
                    f.recycle();
                    sleep(marchTapped ? 250 : 60);
                    continue;
                }
                if (pageHits >= hitLimit) {
                    dt(cb, "「" + page + "」连续 " + pageHits + " 次没变化（" + String.format(Locale.US, "%.3f", hit.score)
                            + "）→ 不再重复点，可能是弹了面板/子菜单，先存图停下");
                    endReason = "「" + page + "」连续 " + pageHits + " 次点了没变化（可能弹了面板/子菜单）";
                    String nm = "面板_"
                            + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                    dt(cb, "  ↳ 已存图：" + core.saveFrame(f, nm) + "（把这张发我，我裁模板接下一步）");
                    f.recycle();
                    break;
                }
                /* 结算页特殊：点最下方是常规推进方式，但它偶尔会“吃”第一下（动画没走完 / 点击被吞）。
                   同一页第 2 次还停着就换位置试 —— 先右下角（那里的“继续”提示），再正中。 */
                if ("戦闘結果".equals(page) && pageHits >= 2) {
                    int w = core.curWidth(), h = core.curHeight();
                    int tx, ty;
                    String where;
                    if (pageHits == 2) { tx = (int) (0.90 * w); ty = (int) (0.93 * h); where = "右下角"; }
                    else { tx = w / 2; ty = h / 2; where = "屏幕正中"; }
                    dt(cb, String.format(Locale.US,
                            "结算页第 %d 次命中还没推进（%.3f）→ 点最下方这次没吃住，改点%s (%d,%d)",
                            pageHits, hit.score, where, tx, ty));
                    core.tapAt(tx, ty);
                    sleep(1500);
                    f.recycle();
                    continue;
                }
                /* 刷花：点了「いざ出陣!!」画面还在「編成」——第一下可能被出陣过场/黑屏吞掉，
                   先原地补点一次；还不动才认定这振出不了阵。 */
                if (Flower.ON && "編成".equals(page) && pageHits == 2) {
                    if (Flower.mostlyDark(f)) {
                        dt(cb, "  ↳ 画面基本全黑（出陣过场/加载中）→ 这一下不算没进图，先等");
                        f.recycle();
                        sleep(1200);
                        continue;
                    }
                    dt(cb, "  ↳ 还在「編成」页 → 补点一次「いざ出陣!!」（第一下可能被过场吞掉）");
                    Flower.tapSortieAgain(core);
                    sleep(1500);
                    f.recycle();
                    continue;
                }
                /* 补点后仍没进图 → 这振真的出不了阵（重伤/被拦）：换下一振，不算刷完 */
                if (Flower.ON && "編成".equals(page) && pageHits >= 3) {
                    dt(cb, "  ↳ 补点后仍没进图（这振出不了阵）→ 换下一振");
                    boolean ok;
                    try {
                        ok = Flower.swapAfterBlocked(core);
                    } catch (Throwable t) {
                        ok = false;
                        Flower.endReason = "换刀出错：" + t;
                    }
                    if (!ok) {
                        endReason = Flower.endReason == null ? "换刀失败" : Flower.endReason;
                        dt(cb, "■ 刷花收工：" + endReason + "（" + Flower.progress() + "）");
                        VdService.cardDone("flower", Flower.progress() + " · " + endReason);
                        f.recycle();
                        break;
                    }
                    f.recycle();
                    continue;
                }
                if (pageHits == 2) {
                    /* 刀装警告有“能出阵”和“不让出阵”两种结果：第一次点右边「はい」，画面没走
                       说明这次游戏不放行（或按钮文字/位置不同），改点左边「いいえ」退出并停下，
                       绝不在这上面反复点右边，免得哪一下蒙对了就带着没刀的队伍出阵。 */
                    if ("警告_刀装".equals(page)) {
                        int bx = (int) Math.round(0.407 * core.curWidth());
                        int by = (int) Math.round(0.713 * core.curHeight());
                        dt(cb, "  ↳ 刀装警告第 2 次出现：上次点「はい」没能出阵（游戏这次不放行）"
                                + " → 改点左边「いいえ」(" + bx + "," + by + ") 退出出陣，自动驾驶停下");
                        core.tapAt(bx, by);
                        sleep(1200);
                        String nm = "刀装未放行_" + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                        Bitmap keep2 = core.snapshot();
                        if (keep2 != null) dt(cb, "  ↳ 已存图：" + core.saveFrame(keep2, nm));
                        f.recycle();
                        break;
                    }
                    /* 第 2 次命中同一页、画面又一直没动：说明上一次点没被游戏接住
                       （点太早，页面还在淡入；或按钮正在淡出）。
                       不再干等，直接照流程表再点一遍 —— 还不走第 3 次就停。
                       本丸页点目録 8 次里有 1 次落空，就是这么自愈的。 */
                    dt(cb, "第 " + step + " 步：还停在「" + page + "」（" + String.format(Locale.US, "%.3f", hit.score)
                            + "），上一次点完画面没变 → 照流程表再点一遍，还不走就停");
                }

                /* 编成页第一次命中（= 这一轮出阵前真正能读気力、能拖头像的页面）：
                   按开关和次数决定要不要先换队长。注意「部隊選択」那个模板是地域選択页右下角的红按钮，
                   那一页没有気力数字、右上也不是 ⇄，所以换队长必须挂在「編成」这一页。 */
                if ("編成".equals(page) && pageHits == 1) {
                    if (Flower.ON) {
                        /* 一振刷花：挑刀 / 装刀装 / 复核都在这里一次做完，做完就点いざ出陣!!（下面的流程动作） */
                        boolean go;
                        try {
                            go = Flower.step(core);
                        } catch (Throwable t) {
                            go = false;
                            Flower.endReason = "刷花模块出错：" + t;
                        }
                        if (!go) {
                            endReason = Flower.endReason == null ? "刷花流程结束" : Flower.endReason;
                            dt(cb, "■ 刷花收工：" + endReason + "（" + Flower.progress() + "）");
                            VdService.cardDone("flower", Flower.progress() + " · " + endReason);
                            f.recycle();
                            break;
                        }
                        if (Flower.busy) {          /* 不在部隊選択页（多半在图里/过场）：这一拍不点出陣，接着抽帧 */
                            f.recycle();
                            continue;
                        }
                    } else {
                        /* 出陣前先把六行気力读一遍：换队长开关关着也要读，卡片上要显示这一队的气力 */
                        FAT_ROW = readFatigueRow(core, cb);
                        FAT_MIN = FAT_ROW == null ? -1 : minOf(FAT_ROW);
                        if (!teamReady) {
                            dt(cb, "  ↳ 部队确认：进「部隊選択」那一步没切成功，这里补切一次");
                            ensureTeam(core, cb);
                        }
                        maybeSwapLeader(core, cb);
                    }
                }
                if ("出陣".equals(page)) teamReady = false;
                if ("本丸".equals(page)) Flower.sortied = false;   /* 回到本丸：刷花重新接管 */
                if ("本丸".equals(page) && homing) {
                    homing = false;
                    dt(cb, "  ↳ 已回到本丸界面（回城耗时 " + ((System.currentTimeMillis() - homingAt) / 1000) + " 秒）");
                }

                List<Act> acts = flow.get(page);
                int cx = hit.cx(), cy = hit.cy();
                if ("編成".equals(page)) dt(cb, "  ↳ 出陣前检查 " + injLine.replace("，", "，") + " → 无重傷才点いざ出陣");
                dt(cb, String.format(Locale.US, "第 %d 步：识别到「%s」%.3f @(%d,%d) %dms → 动作 %s",
                        step, page, hit.score, hit.x, hit.y, hit.ms,
                        acts == null ? "未配置" : desc(acts)));
                f.recycle();

                /* 时代选择页：先看分类开关和過去/異去 是不是我要的，不对就先切过来，再走流程动作 */
                if (ERA_PAGE.equals(page)) ensureEra(core, cb);

                if (acts == null || acts.isEmpty()) {
                    String nm = "未配置_" + new SimpleDateFormat("MMdd_HHmmss_SSS", Locale.US).format(new Date()) + ".png";
                    Bitmap keep = core.snapshot();
                    if (keep != null) dt(cb, "  ↳ 已存图：" + core.saveFrame(keep, nm));
                    dt(cb, "  ↳ 「" + page + "」在流程表里没有动作，先停下并把画面存下来");
                    break;
                }

                /* 轮数口径（用户定）：不看战斗点，出陣过、回到本丸就算一轮。
                   但「出陣过」不能只靠认到「出陣」页：归位经常直接落到出陣/合戦場，
                   主循环那一屏认不出出陣，armRound 就不会置位，整轮丢计数（手入、
                   卡片上的第几轮、「跑满 N 轮就停」全跟着偏）。
                   所以按「已出陣次数」兜底：roundNow = max(计过的 + 这次回城算的, 实际出陣次数)。 */
                int roundNow = Math.max(ROUND_DONE + (armRound ? 1 : 0), SORTIE_CNT);
                boolean lastRoundHere = "本丸".equals(page) && LOOP_TIMES > 0
                        && roundNow >= LOOP_TIMES;
                if (lastRoundHere) {
                    dt(cb, "  ↳ 这是最后一轮（第 " + roundNow + "/" + LOOP_TIMES
                            + " 轮）回到本丸 → 不点目録，直接停在这一屏");
                }
                if ("本丸".equals(page)) {
                    if (roundNow > ROUND_DONE) {
                        armRound = false;   /* 计完立刻解除：停在本丸再被认到也不会重复 +1 */
                        ROUND_DONE = roundNow;
                        int ptsThisRound = PT_DONE;
                        int battlesThisRound = battleSeen;
                        String nodesThisRound = ptNodes.toString();
                        PTS_TOTAL += ptsThisRound;
                        PT_DONE = 0;
                        battleSeen = 0;
                        ptNodes.setLength(0);
                        marchTaps = 0;
                        noPointWarned = false;
                        lastFlagNode = -1;
                        countedNode = -1;
                        dt(cb, "===== 第 " + ROUND_DONE + " 轮完成（回到本丸，本轮共走过 "
                                + ptsThisRound + " 个战斗点，上限 " + PT_GOAL + "）====="
                                + (LOOP_TIMES == 0 ? "（一直刷）" : "（计划 " + LOOP_TIMES + " 轮）"));

                        ky("第 " + ROUND_DONE + " 轮完成 → 回到本丸");
                        VdService.cardLine("sortie", "第 " + ROUND_DONE + " 轮完成：走过 "
                                + ptsThisRound + " 个战斗点 · 用时 "
                                + ((System.currentTimeMillis() - roundT0) / 1000) + " 秒");
                        dt(cb, "  ↳ 本轮核对：看到「戦闘結果」" + battlesThisRound + " 次，计了 "
                                + ptsThisRound + " 个战斗点（节点 " + (nodesThisRound.isEmpty() ? "无" : nodesThisRound) + "）");
                        if (battlesThisRound > ptsThisRound) {
                            dt(cb, "  ↳ ⚠ 有 " + (battlesThisRound - ptsThisRound) + " 次战斗没计到点：旗子停在那几帧没盯住"
                                    + "（战斗点会偏低，把这段日志发我，我按帧补）");
                        }
                        if (ptsThisRound < PT_GOAL) {
                            dt(cb, "  ↳ 没打满是正常的：这张图有沟率，可能走岔到别的分支、也可能没走到 boss 就走到底，"
                                    + "游戏都会自动回本丸；轮数只按「回到本丸」算，不看战斗点数");
                        }
                        /* 检查点 3：每轮轻量核对一次，只在非官方包里多打一行，官方包不占日志 */
                        try {
                            if (!Official.round(ctx)) dt(cb, Official.warning());
                        } catch (Throwable ignored) {}
                        if (LOOP_TIMES > 0 && ROUND_DONE >= LOOP_TIMES) {
                            PLAN_POS++;              /* 部队出阵这一项做完了 → 指针移到下一项 */
                            dt(cb, "部队出阵：已跑满 " + LOOP_TIMES + " 轮 → 这一项完成");
                            int nd = dueModule();
                            if (nd < 0) {
                                dt(cb, "勾选的任务都做完了 → 自动驾驶结束");
                                endReason = "已跑满 " + LOOP_TIMES + " 轮（勾选的任务都做完了）";
                                break;
                            }
                            dt(cb, "  ↳ 按勾选顺序继续下一项：" + planName(nd));
                            continue;
                        }
                        /* 轮间休息：刷花用刷花自己那份（参数页最下方），部队出阵用「流程」里那份 */
                        int rest = Flower.ON ? Flower.REST : ROUND_REST;
                        if (rest > 0) {
                            dt(cb, "  ↳ 轮间休息 " + rest + " 秒"
                                    + (Flower.ON ? "（刷花参数）" : ""));
                            sleep(rest * 1000L);
                        }
                    } else {
                        dt(cb, "  ↳ 本丸（还没出陣过或本轮已计过）→ 不加轮数，等下一次出陣后再算");
                    }
                }
                /* 手入（用户口径）：第 1 轮不修；从第 2 轮起，回到本丸后、选地图之前插进来。
                   手入自己会走到「目録 → 手入 → 部屋 → 选刀 → 手入開始」再退回部屋，
                   这里接手后直接归位出陣，不再走本丸原来的「点目録」那一下。 */
                /* 手入（用户口径）：第 1 轮不修，从第 2 轮起「每次出陣前」修一次。
                   计次不靠轮数：轮数按「回到本丸」算，而本丸/出陣都靠模板认，
                   归位直接进了出陣页却没再认出来时这一轮就不计数，手入也就永远不触发。
                   所以直接用「已经出陣过几次」（編成页点いざ出陣那一下 +1）：
                   SORTIE_CNT >= 1 说明至少出陣过一次，下一次出陣前（本丸或出陣页、还没选图）就修。 */
                if (("本丸".equals(page) || "出陣".equals(page)) && !lastRoundHere && REP_ON
                        && SORTIE_CNT >= 1 && REP_DONE_ROUND != SORTIE_CNT) {
                    REP_DONE_ROUND = SORTIE_CNT;
                    dt(cb, "  ↳ 第 " + (SORTIE_CNT + 1) + " 次出陣前插手入（已出陣 " + SORTIE_CNT
                            + " 次，" + ("本丸".equals(page) ? "回到本丸这一刻、还没点目録" : "停在「" + page + "」")
                            + "）→ 先修，修完再出陣");
                    VdService.cardLine("sortie", "第 " + (SORTIE_CNT + 1) + " 次出陣前手入");
                    boolean repOk = RepPilot.run(core, REP_COUNT, REP_STATES, REP_TICKET);
                    if (!running) {
                        dt(cb, "  ↳ 手入途中你点了停止 → 不再归位、不再出陣");
                        break;
                    }
                    if (!repOk) {
                        /* 手入没跑通（没进部屋、识别不到等，画面已存图）：按规则停手，绝不当作修完接着出陣 */
                        dt(cb, "  ↳ 手入没跑通（已存图）→ 停在这里等你确认，不接着出陣");
                        VdService.cardLine("sortie", "手入没跑通 → 停手");
                        endReason = "手入没跑通（已存图），先停下";
                        break;
                    }
                    dt(cb, "  ↳ 手入已完成 → 归位（目録 → 出陣），接原来的选时代/选地图流程");
                    homeToSortie(core, tpls, cb);
                    continue;
                }
                if ("編成".equals(page) && sortieTapAt > 0
                        && System.currentTimeMillis() - sortieTapAt < 12000) {
                    dt(cb, "  ↳ 刚点过いざ出陣（" + ((System.currentTimeMillis() - sortieTapAt) / 1000)
                            + " 秒前），这页还在过场 → 不再补点，等画面自己走过去");
                    continue;
                }
                boolean quit = false;
                for (int i = 0; i < acts.size() && !lastRoundHere; i++) {
                    Act act = acts.get(i);
                    if (!running) break;
                    if ("stop".equals(act.kind)) {
                        if ("警告_重傷".equals(page))
                            dt(cb, "  ↳ 出陣被拦下：队伍里有「重傷」刀剑，已点「戻る」退回，自动驾驶在这里停下"
                                    + "（下次进编队页还会再做一次伤情检查）");
                        else dt(cb, "  ↳ 「" + page + "」配置了 stop，自动驾驶在这里停下");
                        quit = true;
                        break;
                    } else if ("sleep".equals(act.kind)) {
                        sleep(act.ms);
                        continue;
                    } else if ("kasou".equals(act.kind)) {
                        if (KASOU == 0) {
                            int x = (int) Math.round(0.5913 * core.curWidth());
                            int y = (int) Math.round(0.7117 * core.curHeight());
                            core.tapAt(x, y);
                            dt(cb, "  ↳ 第 " + (i + 1) + " 下：刀装不全 → 按参数「照常出阵」点右 (" + x + "," + y + ")");
                        } else {
                            int x = (int) Math.round(0.4073 * core.curWidth());
                            int y = (int) Math.round(0.7125 * core.curHeight());
                            core.tapAt(x, y);
                            dt(cb, "  ↳ 第 " + (i + 1) + " 下：刀装不全 → 按参数「取消并暂停」点左 (" + x + "," + y + ")，随后停机");
                            quit = true;
                        }
                    } else if ("tapc".equals(act.kind)) {
                        /* 行军前先看一眼：进战斗点后会弹陣形選択，先把阵型按参数点掉，这一下不去点行軍，
                           省掉一次被这页吞掉的点击，也避免在没选阵型时把行军推过去 */
                        if ("行軍".equals(page) && FormSel.handle(core, cb, FORM, "行軍前")) {
                            sleep(300);
                            continue;
                        }
                        core.tapAt(cx, cy);
                        dt(cb, "  ↳ 第 " + (i + 1) + " 下：点模板中心 (" + cx + "," + cy + ")");
                    } else if ("blind".equals(act.kind)) {
                        int x = (int) Math.round(act.x / 10000.0 * core.curWidth());
                        int y = (int) Math.round(act.y / 10000.0 * core.curHeight());
                        dt(cb, "  ↳ 第 " + (i + 1) + " 下：先等 " + act.ms + "ms，再盲点 (" + x + "," + y + ")"
                                + "（这页没模板，按 JS6 的 sortieGo 坐标点「いざ出陣」）");
                        int left = act.ms;
                        while (left > 0 && running) {
                            int seg = Math.min(200, left);
                            sleep(seg);
                            left -= seg;
                        }
                        if (!running) {
                            dt(cb, "  ↳ 等这 " + act.ms + "ms 期间你点了停止 → 这一下不点了");
                            quit = true;
                            break;
                        }
                        core.tapAt(x, y);
                        if ("編成".equals(page)) {
                            sortieTapAt = System.currentTimeMillis();
                            armRound = true;   /* 真点了いざ出陣：回本丸时一定算一轮 */
                            if (Flower.ON) Flower.markSortied();   /* 刷花：这一振交给出陣/战斗，别再来插手 */
                            SORTIE_CNT++;
                            dt(cb, "  ↳ 已出阵第 " + SORTIE_CNT + " 次"
                                    + (CHG_ON ? "，下次出阵" + ((SORTIE_CNT % CHG_EVERY == 0) ? "要" : "不要")
                                    + "换队长" : ""));
                        }
                    } else if (false) {
                    } else if ("form".equals(act.kind)) {
                        FormSel.handle(core, cb, FORM, "陣形選択");
                    } else if ("era".equals(act.kind)) {
                        tapTarget(core, cb, true);
                    } else if ("map".equals(act.kind)) {
                        tapTarget(core, cb, false);
                    } else if ("ratio".equals(act.kind)) {
                        int x = (int) Math.round(act.x / 10000.0 * core.curWidth());
                        int y = (int) Math.round(act.y / 10000.0 * core.curHeight());
                        core.tapAt(x, y);
                        dt(cb, "  ↳ 第 " + (i + 1) + " 下：按比例点 (" + x + "," + y + ")");
                    } else {
                        core.tapAt(act.x, act.y);
                        dt(cb, "  ↳ 第 " + (i + 1) + " 下：点 (" + act.x + "," + act.y + ")");
                    }
                    /* 点完就赶紧回去认下一页：固定睡 2.5 秒是“行軍按钮反应慢”的主要来源 */
                    sleep(i == acts.size() - 1 ? 700 : 900);
                }
                /* 部队切换时机：点「部隊選択」进到选部队那一屏就开始切，不等走到编成页 */
                if ("部隊選択".equals(page) && !quit) {
                    sleep(800);
                    dt(cb, "  ↳ 已点「部隊選択」进入选部队页 → 现在按参数切部队（第 " + (TEAM + 1) + " 队）");
                    ensureTeam(core, cb);
                    teamReady = true;
                }
                if (quit) break;
                /* 编成页的动作跑完就是点了「いざ出陣」，出阵计数 +1（决定下一轮要不要换队长） */
                /* 轮数口径（用户定）：不看战斗点，只要回到本丸就算一轮。
                   开跑时本来就在本丸，那次不算；离开本丸之后再回来才 +1。 */
                /* 只有真的出陣了，才允许下一次回到本丸时 +1 */
                if ("出陣".equals(page)) {
                    armRound = true;
                    roundT0 = System.currentTimeMillis();
                    ky("第 " + (ROUND_DONE + 1) + " 轮出发");
                    VdService.cardLine("sortie", "第 " + (ROUND_DONE + 1) + " 轮出发（第 "
                            + (TEAM + 1) + " 队 · 気力 "
                            + (FAT_ROW == null ? "没读出来" : Fatigue.show(FAT_ROW)) + "）");
                }

            }
        } catch (Throwable t) {
            dt(cb, "自动驾驶出错：" + t);
        } finally {
            /* 限时活动（催物連隊戦）：部队出阵这一轮跑完（或本来就没勾）之后，交给自己那个独立模块跑 */
            /* 活动模块要是在计划里已经轮过（指针走过去了），这里就不重复跑 */
            boolean evPassed = taskIndexInPlan(2) > 0 && taskIndexInPlan(2) <= PLAN_POS;
            if (CHK[2] && running && !evPassed) {
                try {
                    EventPilot.run(core, ctx, tpls, cb);
                } catch (Throwable t) {
                    dt(cb, "限时活动模块出错：" + t);
                }
            }
            /* 卡片收尾：唤醒没走完的也收掉；部队出阵卡按真正原因折叠成两行 */
            try {
                java.util.List<VdService.TaskCard> cs = new java.util.ArrayList<>();
                synchronized (VdService.CARDS) { cs.addAll(VdService.CARDS); }
                long used = (System.currentTimeMillis() - t0) / 1000;
                String usedTxt = used >= 60 ? ((used / 60) + " 分 " + (used % 60) + " 秒") : (used + " 秒");
                String tail = " · 完成 " + ROUND_DONE + " 轮 · 走过 " + PTS_TOTAL + " 个战斗点 · 用时 " + usedTxt;
                for (VdService.TaskCard cc : cs) {
                    if (cc.done) continue;
                    if ("wake".equals(cc.key)) { VdService.cardDone("wake", "未完成：流程提前停止"); continue; }
                    String head;
                    if (endReason != null && endReason.contains("跑满")) head = "已跑满 " + LOOP_TIMES + " 轮";
                    else if (endReason != null) head = "已停止：" + endReason;
                    else if (running) head = "已停止：流程中断";
                    else head = "你点了停止";
                    if ("sortie".equals(cc.key)) VdService.cardTitle(cc.key, sortieTitleFinal());
                    VdService.cardDone(cc.key, head + tail);
                }
            } catch (Throwable ignored) {}
            /* 任务完成提醒（设置页「提醒」卡最下面那颗）：只有自己跑完才弹，
               你点停止、或按规则主动停机时都不打扰 */
            try {
                if (running) {
                    Realtime.taskDone(ctx, (endReason != null && endReason.contains("跑满"))
                            ? ("任务完成：跑满 " + LOOP_TIMES + " 轮 · 共 " + PTS_TOTAL + " 个战斗点")
                            : "任务完成：流程已走完");
                }
            } catch (Throwable ignored) {}
            VdService.setState("");
            ky(endReason != null ? ("跑图结束：" + endReason)
                    : (running ? "跑图结束：流程中断（上面最后一条日志就是原因）" : "跑图结束：你点了停止"));
            if (running) {
                dt(cb, "自动驾驶结束：" + (endReason != null ? endReason
                        : "流程中断（上面最后一条日志就是原因）"));
            } else {
                dt(cb, "自动驾驶已停止（点了停止、或已跑满设定轮数、或按规则主动停机 —— 上面最后一条日志就是原因）");
            }
            running = false;
        }
    }

    /** 出陣之后的页面（用于识别“突然回到本丸”这种现象） */
    private static boolean inBattleChain(String page) {
        return "編成".equals(page) || "行軍".equals(page)
                || "陣形選択".equals(page) || "戦闘結果".equals(page) || "会話".equals(page);
    }

    /** 从全部命中里挑某个模板的最高分 */
    /**
     * 傷情日志文字。軽傷/中傷 从来不触发任何动作（只有重傷停），
     * 所以低过 TH_INJ 的分数要明确标成“忽略”，免得 0.77 这种背景蹭分看着像真检出了。
     */
    private static String injTxt(Matcher.Hit h) {
        if (h == null) return "无";
        if (h.score >= TH_INJ) return String.format(Locale.US, "%.3f ✔", h.score);
        return String.format(Locale.US, "%.3f（未达 %.2f，忽略）", h.score, TH_INJ);
    }

    private static Matcher.Hit pick(List<Matcher.Hit> all, String name) {
        Matcher.Hit best = null;
        for (Matcher.Hit h : all) {
            if (h.name.equals(name) && (best == null || h.score > best.score)) best = h;
        }
        return best;
    }

    /**
     * 出陣前归位：不管当前停在哪一屏，直接点右上角「目録」，等面板出来再点「出陣」。
     * 连点 3 次都没叫出「出陣」就返回 false，交给后面的逐页识别兜底（绝不盲点别的按钮）。
     */
    static boolean homeToSortie(VdCore core, List<Matcher.Tpl> tpls, Cb cb) {
        Matcher.Tpl tOut = null;
        for (Matcher.Tpl t : tpls) if ("出陣".equals(t.name)) tOut = t;
        for (int i = 1; i <= 3; i++) {
            if (!running) { dt(cb, "  ↳ 归位途中你点了停止 → 不再点目録"); return false; }
            int mx = (int) Math.round(0.9668 * core.curWidth());
            int my = (int) Math.round(0.0508 * core.curHeight());
            core.tapAt(mx, my);
            dt(cb, "  ↳ 归位第 " + i + " 次：点右上角「目録」(" + mx + "," + my + ") → 等 900ms 看「出陣」有没有出来");
            sleep(900);
            if (tOut == null) {
                dt(cb, "  ↳ 模板里没有「出陣」，归位放弃，按逐页识别走");
                return false;
            }
            Bitmap f = core.snapshot();
            if (f == null) continue;
            List<Matcher.Hit> hits = Matcher.all(f, java.util.Collections.singletonList(tOut), S);
            f.recycle();
            Matcher.Hit h = pick(hits, "出陣");
            if (h != null && h.score >= TH) {
                core.tapAt(h.cx(), h.cy());
                dt(cb, String.format(Locale.US,
                        "  ↳ 归位成功：认出「出陣」%.3f @(%d,%d) → 点它进合戦場", h.score, h.x, h.y));
                sleep(600);
                return true;
            }
            dt(cb, "  ↳ 这次没叫出「出陣」" + (h == null ? "" : String.format(Locale.US, "（最高 %.3f）", h.score))
                    + " → 再点一次目録");
        }
        return false;
    }

    /** 按基准 2772x1280 的坐标点一下 */
    private static void tapB(VdCore core, int bx, int by) {
        core.tapAt((int) Math.round(bx * core.curWidth() / 2772.0),
                (int) Math.round(by * core.curHeight() / 1280.0));
    }

    /**
     * 点「设置里选中的那张卡」。era=true 走时代页 8 张卡，false 走地域页 4 张卡。
     * 日志把选的是第几张、点到哪、以及卡片坐标一起打出来，方便对着游戏核对。
     */
    private static double[][] eraCards() { return MODE == 1 ? ERA_CARDS_IKYO : ERA_CARDS; }

    private static double[][] mapCards() { return MODE == 1 ? MAP_CARDS_IKYO : MAP_CARDS; }

    private static void tapTarget(VdCore core, Cb cb, boolean isEra) {
        double[][] cards = isEra ? eraCards() : mapCards();
        int idx = isEra ? ERA : MAP;
        idx = Math.max(0, Math.min(cards.length - 1, idx));
        double[] p = cards[idx];
        int x = (int) Math.round(p[0] * core.curWidth());
        int y = (int) Math.round(p[1] * core.curHeight());
        dt(cb, String.format(Locale.US, "  ↳ %s目标 = 第 %d 张（共 %d 张，比例 %.3f/%.3f）→ 点 (%d,%d)",
                isEra ? "时代" : "地图", idx + 1, cards.length, p[0], p[1], x, y));
        core.tapAt(x, y);
    }

    /**
     * 时代选择页的两个页签。
     * ① 合戦場：先判断当前是合戦場还是催物(活动)，然后把「合戦場」点一次 —— 因为画面可能是活动页，
     *    判错就会一直停在活动页，所以判断只用来记日志，落点一定要点到合戦場；点完复测一次。
     * ② 過去 / 異去：按「出阵区域」参数点对应那颗。
     */
    private static void ensureEra(VdCore core, Cb cb) {
        Bitmap f = core.snapshot();
        if (f != null) {
            int c = State.cat(f);
            f.recycle();
            dt(cb, "  ↳ 页签①：判断当前是" + State.catText(c) + " → 点一次「合戦場」保证在普通图 ("
                    + State.P_CAT_BATTLE[0] + "," + State.P_CAT_BATTLE[1] + ")");
        } else {
            dt(cb, "  ↳ 页签①：抓帧失败 → 直接点「合戦場」(" + State.P_CAT_BATTLE[0] + "," + State.P_CAT_BATTLE[1] + ")");
        }
        if (!running) { dt(cb, "  ↳ 你点了停止 → 页签①不点了"); return; }
        tapB(core, State.P_CAT_BATTLE[0], State.P_CAT_BATTLE[1]);
        sleep(1500);

        /* 复测：还在活动页就再点一次，避免卡在催物页往前走 */
        Bitmap g = core.snapshot();
        if (g != null) {
            int c2 = State.cat(g);
            g.recycle();
            if (c2 != State.CAT_BATTLE) {
                dt(cb, "  ↳ 页签①复测：" + State.catText(c2) + " → 再点一次「合戦場」");
                if (!running) { dt(cb, "  ↳ 你点了停止 → 复测这一下不点了"); return; }
                tapB(core, State.P_CAT_BATTLE[0], State.P_CAT_BATTLE[1]);
                sleep(1500);
            } else {
                dt(cb, "  ↳ 页签①复测：已在「合戦場」✔");
            }
        }

        boolean iko = MODE == 1;
        int[] p = iko ? State.P_IKO : State.P_PAST;
        dt(cb, "  ↳ 页签②：出阵区域=" + (iko ? "異去" : "過去") + " → 点对应按钮 (" + p[0] + "," + p[1] + ")");
        if (!running) { dt(cb, "  ↳ 你点了停止 → 页签②不点了"); return; }
        tapB(core, p[0], p[1]);
        sleep(1500);
    }

    /** 这一帧是不是有对话框/演出：认到「会話」就点屏幕最下方跳过，返回 true 表示已处理 */
    private static boolean skipDialog(Bitmap f, VdCore core, Cb cb) {
        if (CONV_TPL.isEmpty()) return false;
        /* 行軍页有 3 秒倒计时，不能被当成对话跳过：行軍按钮在就直接交回主流程 */
        if (!MARCH_TPL.isEmpty()) {
            Matcher.Hit mb = bestHit(Matcher.allIn(f, MARCH_TPL, S, 0.60, 0.60, 1.0, 1.0));
            if (mb != null && mb.score >= TH) return false;
        }
        List<Matcher.Hit> hs = Matcher.allIn(f, CONV_TPL, S, 0.0, 0.55, 1.0, 1.0);
        Matcher.Hit h = null;
        for (Matcher.Hit t : hs) if (h == null || t.score > h.score) h = t;
        if (h == null || h.score < 0.70) return false;
        int tx = (int) Math.round(0.5 * core.curWidth());
        int ty = (int) Math.round(0.95 * core.curHeight());
        core.tapAt(tx, ty);
        long now = System.currentTimeMillis();
        if (now - convLogAt > 1500) {
            convLogAt = now;
            dt(cb, String.format(Locale.US, "  \u21b3 对话框/演出（会話 %.3f）→ 点屏幕最下方 (%d,%d) 快速跳过", h.score, tx, ty));
        }
        return true;
    }

    /* ===== 战斗点判定：旗子站在哪个节点上（全屏地图 / 小地图两套表） =====
       用户口径：不管这一屏是不是「自動行軍中」（有的图/条件开不了自動行軍），
       只要画面上能看到旗子就按节点判一次；自動行軍不参与判定、也不挡判定。 */

    /** 全屏地图的节点表（85x44 横放圆角菱形）与小地图的节点表（28x30 圆形）；null = 还没标定 */
    static double[][] NODES_FULL = null;
    static int CALIB_TRIES = 0;
    /** 这张图的节点表是不是靠「小图放宽」标出来的（小图旗子更小，旗子阈值要跟着降） */
    static boolean NODES_LOOSE = false;
    /** 节点表来自每图预设（类型已量死）：判点以预设计为准，实时取色只做日志 */
    static boolean NODES_BY_PRESET = false;
    /** 这张图是否已经存过「进图首帧原图」 */
    static boolean NEWMAP_DUMPED = false;
    /** 这张图标定失败已经存了几张原图（最多 2 张，避免刷屏） */
    static int CALIB_FAIL_SHOT = 0;

    private static String stampNow() {
        return new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
                .format(new java.util.Date());
    }

    /** 把一帧原样存到 maps/（原生分辨率，只压 JPEG），返回路径；失败返回 null */
    private static String dumpFrame(Bitmap f, String name) {
        if (f == null) return null;
        String dir = VdCore.OUT_DIR + "/maps";
        String path = dir + "/" + name + ".jpg";
        try {
            new File(dir).mkdirs();
            java.io.FileOutputStream fo = new java.io.FileOutputStream(path);
            f.compress(Bitmap.CompressFormat.JPEG, 95, fo);
            fo.close();
            pruneMapDumps(dir, null);
            return path;
        } catch (Throwable t) {
            return null;
        }
    }
    /** 本轮出陣的时刻，卡片上算「这一轮用了多久」 */
    static long roundT0 = 0;
    /** 出陣前读到的最低気力（读不出就是 -1），卡片上用「气力最低 X」显示 */
    static int FAT_MIN = -1;
    /** 出陣前这一屏读到的六行気力（读不出就是 null） */
    static int[] FAT_ROW = null;
    /** 整场累计走过的战斗点（结束卡片汇总用） */
    static int PTS_TOTAL = 0;
    /** 标定成功了要不要把整屏地图存到 maps/（设置页「保存地图标定图」，默认开） */
    static boolean MAP_DUMP = true;

    /* ===== 日志两条通道 =====
       dt(...) = 详细日志：逐步识别、模板分数、注入耗时全写进去，只在 log/ 的文件里，发给豆包排查用；
       ky(...) = 关键日志：同时显示在界面「运行日志」面板，客户要看的就这几件事。 */
    private static void dt(Cb cb, String s) { VdService.detail(s); }

    /* ===== 刷花参数在日志里的中文摘要 ===== */
    private static String flowerTpText() {
        boolean[] tp = {Flower.TP0, Flower.TP1, Flower.TP2, Flower.TP3, Flower.TP4, Flower.TP5, Flower.TP6, Flower.TP7};
        String[] nm = {"短刀", "脇差", "打刀", "太刀", "大太刀", "槍", "薙刀", "剣"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) if (tp[i]) sb.append(sb.length() == 0 ? "" : "/").append(nm[i]);
        return sb.length() == 0 ? "不限" : sb.toString();
    }

    private static String flowerPolText() {
        if (Flower.POL_INIT && Flower.POL_KAI) return "初＋極";
        if (Flower.POL_INIT) return "初";
        if (Flower.POL_KAI) return "極";
        return "不限";
    }

    private static String flowerEqText() {
        if (Flower.EQ_EQUIP && Flower.EQ_UNEQ) return "不限";
        if (Flower.EQ_EQUIP) return "装備";
        if (Flower.EQ_UNEQ) return "未装備";
        return "不限";
    }

    private static void ky(String s) { VdService.status(s); }

    /**
     * 勾了「部队出阵」就把跑图卡片开出来、把这次设定摊在卡上。
     * 以前这段只在「开始唤醒」跑完那一下执行 —— 不勾唤醒、只勾部队出阵时，
     * 这张卡从来不会出现，卡上的行也没地方落（cardLine 找不到卡就静默丢掉），
     * 界面上看就是「什么都没显示」。现在开跑就开卡，跟勾不勾唤醒无关。
     */
    private static void openSortieCard() {
        /* 刷花自己有一张三行紧凑卡，不再另开这张滚日志的「部队出阵」卡 */
        if (Flower.ON) return;
        VdService.TASK_NOW = taskIndexInPlan(1);
        VdService.cardOpen("sortie", sortieTitle());
        VdService.notifySub((ERA + 1) + "-" + (MAP + 1)
                + (MODE == 1 ? "（異去）" : "（過去）")
                + " · " + (LOOP_TIMES <= 0 ? "一直刷" : "第 1/" + LOOP_TIMES + " 轮"));
        VdService.cardLine("sortie", "队伍 第 " + (TEAM + 1) + " 队"
                + " · 每轮战斗点上限 " + PT_GOAL
                + " · 轮间休息 " + ROUND_REST + " 秒");
        VdService.cardLine("sortie", "点间隔 " + TAP_GAP_MS + "ms");
        VdService.cardLine("sortie", "换队长 " + (CHG_ON
                ? "开（每 " + CHG_EVERY + " 次出陣，把気力最低的拖到队长位）" : "关")
                + " · 刀装不全 " + (KASOU == 0 ? "照常出陣" : "取消并暂停"));
        VdService.cardLine("sortie", "出陣前查伤 + 读気力，有重傷立即停手");
        VdService.cardLine("sortie", "弹陣形選択 → 点「" + FormSel.NAMES[FORM] + "」");
        VdService.cardLine("sortie", "手入 " + (REP_ON
                ? "开（第 2 轮起，回本丸后修最多 " + REP_COUNT + " 把，加速符 "
                        + (REP_TICKET ? "开" : "关") + "）"
                : "关"));
        ky("部队出阵开始：" + (ERA + 1) + "-" + (MAP + 1)
                + (MODE == 1 ? "（異去）" : "（過去）") + " · 第 " + (TEAM + 1) + " 队");
    }

    /** 面板顶部状态行用的阶段中文名 */
    static String stageCn(String page) {
        if (page == null) return "等待";
        if (page.startsWith("标题")) return "启动中";
        if (page.startsWith("加载中")) return "启动中";
        if (page.startsWith("本丸")) return "本丸";
        if (page.startsWith("出陣")) return "出陣";
        if (page.startsWith("編成")) return "编成";
        if (page.startsWith("部隊選択")) return "选部队";
        if (page.startsWith("行軍")) return "行军中";
        if (page.startsWith("陣形選択")) return "选阵型";
        if (page.startsWith("戦闘結果")) return "结算";
        if (page.startsWith("会話")) return "剧情";
        if (page.startsWith("帰城确认")) return "回本丸";
        return page;
    }

    /** 进度行：只写进「部队出阵」卡片里（第 N/共 M 轮 · 阶段 · 过了几个点）；唤醒阶段不显示 */
    /** 某页在执行计划里排第几（1 起）；没勾或没有执行器就返回 0（通知标题右边那个 1/3 用） */
    static int taskIndexInPlan(int page) {
        for (int i = 0; i < PLAN.length; i++) if (PLAN[i] == page) return i + 1;
        return 0;
    }

    /** 出陣卡第一行：任务名 + 图号（過去/異去）+ 第几/共几轮（随轮数实时更新） */
    /** 收卡片时用的标题：轮数和「完成 N 轮」用同一个计数器，避免上面写 1/2、下面写完成 2 轮 */
    static String sortieTitleFinal() {
        String t = "部队出阵 · " + (ERA + 1) + "-" + (MAP + 1) + (MODE == 1 ? "（異去）" : "（過去）");
        if (LOOP_TIMES <= 0) return t + " · 已刷 " + ROUND_DONE + " 轮";
        return t + " · 第 " + Math.min(ROUND_DONE, LOOP_TIMES) + "/" + LOOP_TIMES + " 轮";
    }

    static String sortieTitle() {
        String t = "部队出阵 · " + (ERA + 1) + "-" + (MAP + 1) + (MODE == 1 ? "（異去）" : "（過去）");
        if (LOOP_TIMES <= 0) return t + " · 一直刷";
        return t + " · 第 " + Math.min(ROUND_DONE + 1, LOOP_TIMES) + "/" + LOOP_TIMES + " 轮";
    }

    static void pushState(String page) {
        if (!VdService.cardExists("sortie")) return;
        VdService.cardTitle("sortie", sortieTitle());
        String stage = VdService.STALLED ? "等待执行任务" : (running ? stageCn(page) : "已停止");
        VdService.cardLive("sortie", stage + " · 已过 " + PT_DONE + " 个战斗点（上限 " + PT_GOAL + "）");
        /* 通知栏第二行：只放地图名 + 轮数（阶段和战斗点交给第三行最新的那条日志） */
        String round = LOOP_TIMES <= 0 ? "一直刷" : ("第 " + Math.min(ROUND_DONE + 1, LOOP_TIMES) + "/" + LOOP_TIMES + " 轮");
        VdService.notifySub((ERA + 1) + "-" + (MAP + 1) + (MODE == 1 ? "（異去）" : "（過去）")
                + " · " + round);
    }

    /**
     * 每帧都跑一次：整屏找旗子 → 反算回它站的全屏地图节点 → 紫点/红点计 1 点（同一节点只计一次）。
     * 只用全屏大地图判点：行軍页右上那张小地图又小又滞后，同一个位置在两张图上对不上，
     * 拿它判会数错、还会晚一步，所以小地图那套整套删掉，不参与任何判定。
     * 找不到旗子、旗子在路上、节点认不出，都只留日志不计点。
     */
    /**
     * 内番续番确认框识别：0=不是这框，1=是（默认点いいえ），2=是（也可点はい）。
     * 不讲模板，直接数三块像素（都在画面偏下那一排）：右边绿色「はい」、左边深灰「いいえ」、
     * 两颗中间那条米白底。内番那两屏演出（藍色卷轴「内番終了」、半透明「内番終了報告」）
     * 这两块都是 0，所以不会误判。
     */
    private static int innerDialog(Bitmap f) {
        if (f == null) return 0;
        int w = f.getWidth(), h = f.getHeight();
        if (w < 320 || h < 160) return 0;
        double sx = w / 2772.0, sy = h / 1280.0;
        int y0 = (int) Math.round(1065 * sy), y1 = (int) Math.round(1175 * sy);
        int gx0 = (int) Math.round(1445 * sx), gx1 = (int) Math.round(1810 * sx);
        int dx0 = (int) Math.round(975 * sx), dx1 = (int) Math.round(1325 * sx);
        int bx0 = (int) Math.round(1340 * sx), bx1 = (int) Math.round(1440 * sx);
        if (y1 <= y0 || gx1 <= gx0 || dx1 <= dx0 || bx1 <= bx0) return 0;
        int green = 0, dark = 0, beige = 0;
        for (int y = y0; y < y1; y += 2) {
            for (int x = gx0; x < gx1; x += 2) {
                int p = f.getPixel(x, y);
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                if (g - r > 20 && g - b > 45 && g > 100 && g < 185) green++;
            }
            for (int x = dx0; x < dx1; x += 2) {
                int p = f.getPixel(x, y);
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                if (Math.max(Math.max(r, g), b) < 105) dark++;
            }
            for (int x = bx0; x < bx1; x += 2) {
                int p = f.getPixel(x, y);
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                if (Math.abs(r - 233) < 16 && Math.abs(g - 232) < 16 && Math.abs(b - 224) < 18) beige++;
            }
        }
        /* 第四道：两颗按钮正上方那一大条几乎是纯白/米白（弹窗面板），
           地图、战斗、部隊選択这些页面这条都是深色画，防止别处一颗绿按钮被误认成这框 */
        int by0 = (int) Math.round(950 * sy), by1 = (int) Math.round(1030 * sy);
        int bandX0 = (int) Math.round(400 * sx), bandX1 = (int) Math.round(2300 * sx);
        int lightN = 0, lightAll = 0;
        for (int y = by0; y < by1; y += 4) {
            for (int x = bandX0; x < bandX1; x += 4) {
                int p = f.getPixel(x, y);
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                lightAll++;
                if (r > 200 && g > 200 && b > 190) lightN++;
            }
        }
        if (lightAll == 0 || lightN / (double) lightAll < 0.85) return 0;
        double ga = ((gx1 - gx0) / 2.0) * ((y1 - y0) / 2.0);
        double da = ((dx1 - dx0) / 2.0) * ((y1 - y0) / 2.0);
        double ba = ((bx1 - bx0) / 2.0) * ((y1 - y0) / 2.0);
        if (ga <= 0 || da <= 0 || ba <= 0) return 0;
        if (green / ga >= 0.45 && dark / da >= 0.45 && beige / ba >= 0.35) return 1;
        return 0;
    }

    private static boolean flagWatch(VdCore core, Bitmap f, Context ctx, Cb cb) {
        if (f == null) return false;
        /* 先认本丸：回到本丸就说明早就离开大地图了，立刻退出「地图连采」交回主流程。
           以前只看旗子，本丸背景偶尔被当成旗子（0.7+）、坐标又落在节点外，
           这一等就无限循环——日志里那串「旗子站在 (0.683,1.007)…在路上」就是这么来的。 */
        if (!HOME_TPL.isEmpty()) {
            Matcher.Hit hh = bestHit(Matcher.allIn(f, HOME_TPL, S, 0, 0, 1, 1));
            /* 阈值不能定高：本丸页全屏匹配常只有 0.45~0.55（模板是全屏小图），
               以前用 0.85 等于永远退不出去，才出现「人在本丸、地图连采一直判在路上」的死循环 */
            if (hh != null && hh.score >= 0.50) {
                flagOnRoadSince = 0;
                return false;
            }
        }
        Matcher.Hit h = bestHit(Matcher.allIn(f, FLAG_FULL, S, 0, 0, 1, 1));
        double score = h == null ? -1 : h.score;
        /* 小图（节点是放宽尺寸标出来的）旗子画得更小、匹配分天然偏低，阈值跟着放到 0.60 */
        double th = NODES_LOOSE ? 0.60 : 0.75;
        if (h == null || score < th) {
            long nowF = System.currentTimeMillis();
            if (score >= 0.55 && nowF - flagLogAt > 2000) {
                flagLogAt = nowF;
                dt(cb, String.format(Locale.US,
                        "  ↳ 地图：看到疑似旗子 %.3f（未达 %.2f，先不判战斗点）@(%d,%d)",
                        score, th, h == null ? -1 : h.cx(), h == null ? -1 : h.cy()));
            }
            return false;
        }
        double[][] tab = NODES_FULL;
        if (tab == null) {
            if (!calibrate(core, f, cb)) return true;
            tab = NODES_FULL;
            if (tab == null) return true;
        }
        /* 旗面画在节点左上方：实测偏移（以旗子模板宽 60、高 92 为单位）
           起点帧 48px/72px、紫点帧 46px/73px → 0.79 宽 / 0.79 高 */
        /* 旗子→节点偏移按图取：1-1（過去 第1时代 第1张）实测 (0.53 宽, 0.86 高)；
           8-4 实测 (0.80 宽, 0.79 高)，其它图先沿用 0.79/0.79，量到再补。 */
        double[] off = flagOffset();
        double kx = off[0], ky = off[1];
        double nx = (h.cx() + kx * h.tw) / (double) f.getWidth();
        double ny = (h.cy() + ky * h.th) / (double) f.getHeight();
        int best = -1;
        double bd = 9;
        for (int i = 0; i < tab.length; i++) {
            double d = Math.hypot(tab[i][0] - nx, tab[i][1] - ny);
            if (d < bd) { bd = d; best = i; }
        }
        String where = "全屏地图";
        long now = System.currentTimeMillis();
        boolean nodeChanged = best != lastFlagNode;
        boolean mayLog = nodeChanged || now - flagLogAt > 3000;
        /* 预设图的节点彼此隔得远（1-1 相邻约 0.15 屏宽），容差放宽到 0.020，
           旗子走位有一点点抖也不会漏点；现场扫出来的图仍用紧容差 0.0120。 */
        double tol = (NODES_BY_PRESET && tab.length <= 8) ? 0.020 : 0.0120;
        if (best < 0 || bd > tol) {
            /* 旗子算出来的节点位置跑到画面外（y>1.02 等）→ 这一帧根本不是大地图，
               连撞 3 帧就直接退出连采，别拿一个假旗子耗上分钟 */
            if (nx < -0.02 || nx > 1.02 || ny < -0.02 || ny > 1.02) {
                if (++flagOffFrame >= 3) {
                    flagOffFrame = 0;
                    flagOnRoadSince = 0;
                    dt(cb, "  ↳ 旗子位置落在画面外 (" + String.format(Locale.US, "%.3f,%.3f", nx, ny)
                            + ")，连撞 3 帧 → 判定这不是全屏大地图，回去重新认页面");
                    return false;
                }
            } else {
                flagOffFrame = 0;
            }
            if (mayLog) {
                flagLogAt = now;
                dt(cb, String.format(Locale.US,
                        "  ↳ 战斗点判定（%s）：旗子站在 (%.3f,%.3f)，离最近节点还差 %.3f → 在路上，不计点",
                        where, nx, ny, bd));
            }
            /* 一直在「在路上」超过 20 秒：多半是画面其实已经不在大地图上（本丸/过场被当成旗子），
               别再死等，退出连采让主流程重新认页面 */
            if (flagOnRoadSince == 0) {
                flagOnRoadSince = now;
            } else if (now - flagOnRoadSince > 5000) {
                flagOnRoadSince = 0;
                dt(cb, "  ↳ 旗子连着 5 秒都没压到任何节点 → 判定画面已不在大地图上，回去重新认页面");
                return false;
            }
            return true;
        }
        flagOnRoadSince = 0;
        int col;
        String cn;
        if (NODES_BY_PRESET && tab[best].length > 2 && tab[best][2] >= 1 && tab[best][2] <= 4) {
            /* 预设图的每个节点类型是量帧量死的（紫/红/绿/白），判点只认预设计：
               旗面压住节点、boss 演出、闪光都会让实时取色读不准，不能因此漏点。 */
            col = (int) tab[best][2];
            cn = colorName(col);
            int live = nodeColor(f, tab, best);
            if (live != col) dt(cb, "  ↳ 取色核对：第 " + (best + 1) + " 号节点预设计 " + cn
                    + "，实时取到 " + colorName(live) + "（旗面/演出遮挡就读不准）→ 按预设计");
        } else {
            col = nodeColor(f, tab, best);
            cn = colorName(col);
        }
        if ((col == 1 || col == 2) && best != countedNode) {
            countedNode = best;
            PT_DONE++;
            ptNodes.append(ptNodes.length() == 0 ? "" : ",").append(best + 1);
            dt(cb, String.format(Locale.US,
                    "  ↳ 战斗点判定（%s）：旗子停在第 %d 号节点 (%.3f,%.3f)，%s（距 %.3f）→ 计 1 个战斗点（本轮第 %d 个）",
                    where, best + 1, tab[best][0], tab[best][1], cn, bd, PT_DONE));
        } else if (col == 1 || col == 2) {
            if (mayLog) { flagLogAt = now;
                dt(cb, "  ↳ 走位核对（" + where + "）：旗子仍停在第 " + (best + 1) + " 号节点（" + cn + "），位置没变"); }
        } else if (col == 4) {
            if (mayLog) { flagLogAt = now;
                dt(cb, "  ↳ 战斗点判定（" + where + "）：旗子在第 " + (best + 1) + " 号节点，还是白点（没经过）→ 等下一帧看它变什么色，本帧不计"); }
        } else {
            if (mayLog) { flagLogAt = now;
                dt(cb, "  ↳ 战斗点判定（" + where + "）：旗子停在第 " + (best + 1) + " 号节点，" + cn + " → 不计点"); }
        }
        lastFlagNode = best;
        return true;
    }

    /** 每张图各自的一份预设：节点表 + 旗子→节点偏移 */
    static class MapPreset {
        final double[][] nodes;   /* 节点表：[x/W, y/H, 1紫 2红 3绿 4白] */
        final double kx, ky;      /* 旗子→节点偏移（以旗子模板宽 60、高 92 为单位） */
        MapPreset(double[][] nodes, double kx, double ky) {
            this.nodes = nodes; this.kx = kx; this.ky = ky;
        }
    }

    /**
     * 预设按「来源｜区域｜编号」分开存，互不套用：
     *   部队出阵：部隊｜過去｜1-1 ／ 部隊｜異去｜1-1（同名地图也不共用一份）
     *   限时活动：活動｜陸地連隊戦｜超難｜4（活动图另有自己一套，现在按残敵数计，不走这张表）
     */
    static java.util.Map<String, MapPreset> PRESETS = new java.util.HashMap<>();

    static {
        /* 1-1 函館（過去）：两帧真帧量出来的 3 个战斗点（2 紫 + 1 红），旗子偏移 (0.53 宽, 0.86 高) */
        PRESETS.put("部隊|過去|1-1", new MapPreset(new double[][]{
                {1210.0 / 2772, 746.0 / 1280, 1},
                {1625.0 / 2772, 936.0 / 1280, 1},
                {1939.0 / 2772, 531.0 / 1280, 2},
        }, 0.53, 0.86));
    }

    /** 部队出阵这张图的键：部隊｜過去/異去｜时代-地图 */
    static String sortieKey() {
        return "部隊|" + (MODE == 1 ? "異去" : "過去") + "|" + (ERA + 1) + "-" + (MAP + 1);
    }

    /** 活动图的键：活動｜活动名｜难度｜第几张（活动模块自己用，跟部队出阵的表分开） */
    static String eventKey(String act, String diff, int stage) {
        return "活動|" + act + "|" + diff + "|" + stage;
    }

    static MapPreset preset() {
        return PRESETS.get(sortieKey());
    }

    static double[] flagOffset() {
        MapPreset p = preset();
        return p == null ? new double[]{0.79, 0.79} : new double[]{p.kx, p.ky};
    }

    private static Matcher.Hit bestHit(List<Matcher.Hit> hs) {
        Matcher.Hit b = null;
        for (Matcher.Hit t : hs) if (b == null || t.score > b.score) b = t;
        return b;
    }

    /**
     * 用当前这一帧直接标定节点表（不再额外连拍、不等横幅）：只标定全屏大地图。
     * 每次运行只尝试有限次数，失败就留日志，绝不拿错表硬算。
     */
    private static boolean calibrate(VdCore core, Bitmap f, Cb cb) {
        if (CALIB_TRIES >= 5) return false;
        CALIB_TRIES++;
        MapPreset pre = preset();
        if (pre != null && pre.nodes != null && pre.nodes.length >= 3) {
            NODES_FULL = pre.nodes;
            NODES_LOOSE = true;
            NODES_BY_PRESET = true;
            int np = 0, nr = 0;
            for (double[] d : pre.nodes) { if (d[2] == 1) np++; else if (d[2] == 2) nr++; }
            dt(cb, "===== 地图标定：这张图用预设 " + sortieKey() + "（" + pre.nodes.length + " 个战斗点：紫 " + np + "、红 " + nr
                    + "；旗子偏移 " + String.format(Locale.US, "%.2f/%.2f", pre.kx, pre.ky) + "），不现场扫");
            if (MAP_DUMP && !NEWMAP_DUMPED) {
                NEWMAP_DUMPED = true;
                String p0 = dumpFrame(f, "map_" + stampNow());
                if (p0 != null) dt(cb, "  ↳ 进图首帧已存：" + p0);
            }
            return true;
        }
        Object[] r = detectNodes(f);
        double[][] nd = (double[][]) r[0];
        String desc = (String) r[1];
        NODES_LOOSE = desc != null && desc.contains("小图自适应标定");
        NODES_BY_PRESET = false;
        if (MAP_DUMP && !NEWMAP_DUMPED) {
            NEWMAP_DUMPED = true;
            String p0 = dumpFrame(f, "map_" + stampNow());
            if (p0 != null) dt(cb, "  ↳ 进图首帧已存：" + p0);
        }
        dt(cb, "===== 地图标定（全屏地图，第 " + CALIB_TRIES + " 次尝试）：" + desc);
        if (nd == null || nd.length < 5) {
            dt(cb, "  ↳ 标定失败：这一帧没认出足够节点 → 本次不判点（重试上限 5 次）");
            /* 标不出节点就把这一帧原样存下来（原生分辨率、只压 JPEG），
               你把这批图发给我，我就按图给这张图写好节点预设，下次进图不用再猜。 */
            if (MAP_DUMP && CALIB_FAIL_SHOT < 2) {
                CALIB_FAIL_SHOT++;
                String p = dumpFrame(f, "map_nofit_" + stampNow());
                if (p != null) dt(cb, "  ↳ 这张图标不出来，已存原图：" + p + "（发给我就能给这张图做预设）");
            }
            return false;
        }
        NODES_FULL = nd;

        /* 节点计数（不管存不存图都要先算出来，后面「本图战斗点上限」用得到） */
        int np = 0, nr = 0, ng = 0, nw = 0;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < nd.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(String.format(Locale.US, "{\"x\":%.4f,\"y\":%.4f,\"c\":%d}",
                    nd[i][0], nd[i][1], (int) nd[i][2]));
            if (nd[i][2] == 1) np++;
            else if (nd[i][2] == 2) nr++;
            else if (nd[i][2] == 3) ng++;
            else nw++;
        }
        sb.append("]");
        dt(cb, "  ↳ 标定成功：" + nd.length + " 个节点（紫/战斗 " + np + "、红/boss " + nr
                + "、绿/资源 " + ng + "、白/没经过 " + nw + "）");

        /* 标定图存在输出目录下的 maps/（跟着「输出目录」走，不再写死成 /storage/emulated/0/AutoTR/maps）；
           只留最近 KEEP_MAP_DUMPS 组，不会越堆越多；设置里能关掉。 */
        if (!MAP_DUMP) {
            dt(cb, "  ↳ 这次的标定图没存（设置里关了「保存地图标定图」），节点表只用内存里的这份");
        } else {
            String dir = VdCore.OUT_DIR + "/maps";
            java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US);
            String stamp = fmt.format(new java.util.Date());
            String png = dir + "/map_full_" + stamp + ".png";
            String json = dir + "/map_full_" + stamp + ".json";
            try {
                new File(dir).mkdirs();
                java.io.FileOutputStream fo = new java.io.FileOutputStream(png);
                f.compress(Bitmap.CompressFormat.PNG, 100, fo);
                fo.close();
                java.io.FileWriter fw = new java.io.FileWriter(json);
                fw.write("{\"source\":\"" + png + "\",\"legend\":\"purple=battle,red=boss,green=resource,white=unvisited\",\"nodes\":" + sb + "}");
                fw.close();
                dt(cb, "  ↳ 已存标定图 " + png + " ；节点表 " + json);
                pruneMapDumps(dir, cb);
            } catch (Throwable t) {
                dt(cb, "  ↳ 标定存盘失败（不影响判定）：" + t);
            }
        }

        /* 一张图能走到的战斗点，最多就是「紫 + 红 + 白」这些节点（白点是还没走到的，走上去可能变紫）。
           地图是「起点 + 连线 + 若干分支，走到尽头自动回本丸」这种结构，各图都一样，
           所以这里只做一件事：如果点数目标比这张图最多的战斗点还大，提前告诉你“打满回城”不会触发。 */
        int maxPts = np + nr + nw - 1;   /* 减掉起点的灰/白点 */
        if (PT_GOAL > maxPts) {
            dt(cb, "  ⚠ 战斗点目标 " + PT_GOAL + " 超过本图最多可能的战斗点（约 " + maxPts
                    + " 个）→ 「打满战斗点回本丸」这条不会触发，只能等走到分支尽头由游戏送回本丸");
        } else {
            dt(cb, "  ↳ 本图战斗点上限约 " + maxPts + " 个，战斗点目标 " + PT_GOAL + " 在范围内");
        }
        return true;
    }

    /** maps/ 里最多留多少组标定图（一组 = 一张 png + 一份 json）；超了从最旧的开始删 */
    static final int KEEP_MAP_DUMPS = 12;

    private static void pruneMapDumps(String dir, Cb cb) {
        try {
            File[] all = new File(dir).listFiles();
            if (all == null) return;
            java.util.List<String> stamps = new ArrayList<>();
            for (File x : all) {
                String n = x.getName();
                if (!n.startsWith("map_full_") || !n.endsWith(".png")) continue;
                String s = n.substring("map_full_".length(), n.length() - 4);
                if (!stamps.contains(s)) stamps.add(s);
            }
            if (stamps.size() <= KEEP_MAP_DUMPS) return;
            java.util.Collections.sort(stamps);            /* 时间戳前缀，字符串序 = 时间序 */
            int del = stamps.size() - KEEP_MAP_DUMPS;
            int gone = 0;
            for (int i = 0; i < del; i++) {
                String s = stamps.get(i);
                if (new File(dir, "map_full_" + s + ".png").delete()) gone++;
                new File(dir, "map_full_" + s + ".json").delete();
            }
            dt(cb, "  ↳ maps/ 只保留最近 " + KEEP_MAP_DUMPS + " 组，删掉最早 " + del + " 组（" + gone + " 张图）");
        } catch (Throwable t) {
            dt(cb, "  ↳ maps/ 清理旧图失败（不影响判定）：" + t);
        }
    }

    /** 按全屏地图的尺寸，把旗子模板放成几个比例，供 Matcher 多尺度找旗 */
    private static void buildFlagMulti(Context ctx, Cb cb) {
        FLAG_FULL = scaleFlag(ctx, "tpl/旗_全屏.png", new double[]{0.95, 1.00, 1.05}, cb);
        dt(cb, "  ↳ 旗子模板：" + FLAG_FULL.size() + " 份（只在全屏大地图上判点）");
    }

    private static java.util.List<Matcher.Tpl> scaleFlag(Context ctx, String asset, double[] sc, Cb cb) {
        java.util.List<Matcher.Tpl> list = new ArrayList<>();
        Bitmap bm = null;
        try {
            bm = BitmapFactory.decodeStream(ctx.getAssets().open(asset));
        } catch (Throwable t) {
            dt(cb, "  ↳ 旗子模板读不出来（" + asset + "）：" + t);
        }
        if (bm == null) { dt(cb, "  ↳ 旗子模板缺失：" + asset); return list; }
        for (double k : sc) {
            try {
                int w = Math.max(8, (int) Math.round(bm.getWidth() * k));
                int h = Math.max(8, (int) Math.round(bm.getHeight() * k));
                Bitmap sb = Bitmap.createScaledBitmap(bm, w, h, true);
                int[] pa = new int[w * h];
                sb.getPixels(pa, 0, w, 0, 0, w, h);
                Matcher.Tpl t = new Matcher.Tpl();
                t.name = String.format(Locale.US, "旗x%.2f", k);
                t.w = w; t.h = h; t.g = Matcher.gray(pa, w, h);
                list.add(t);
                /* 缩放到正好 1.00 倍时，createScaledBitmap 会把原图原样返回；
                   这时候再 recycle 就把原图废了，下一档立刻报 “cannot use a recycled source”，
                   整组旗子模板全空、战斗点永远判不出来（v0.247 真机日志就是这么报的）。 */
                if (sb != bm) sb.recycle();
            } catch (Throwable t) {
                dt(cb, "  ↳ 旗子模板这一档缩放失败（" + asset + " x" + k + "）：" + t);
            }
        }
        try { bm.recycle(); } catch (Throwable ignored) {}
        return list;
    }

    /** 像素 → 节点颜色（1=紫战斗 2=红boss 3=绿资源 4=白没经过 0=其它） */
    private static byte clsOf(int c) {
        int R = (c >> 16) & 0xFF, G = (c >> 8) & 0xFF, B = c & 0xFF;
        if (B > 100 && B - R > 25 && B - G > 55) return 1;
        if (R > 130 && G < 70 && B < 80) return 2;
        if (G > 90 && G - R > 40 && G - B > 40) return 3;
        int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
        if (mx > 195 && mx - mn < 30) return 4;
        return 0;
    }

    private static String colorName(int c) {
        switch (c) {
            case 1: return "紫点(战斗)";
            case 2: return "红点(boss)";
            case 3: return "绿点(资源)";
            case 4: return "白点(没经过)";
            default: return "看不准";
        }
    }

    /** 找圆形色块：按颜色分类 → 连通域 → 尺寸/圆度/填充率过滤；visited 用 255 标记，白点不受第一轮影响 */
    private static void scanBlobs(byte[] cls, int W, int H, int loW, int hiW, int loH, int hiH,
                                  double arMin, double arMax, double fillMin,
                                  int[] stack, List<double[]> out, boolean colored,
                                  int bx0, int by0, int bx1, int by1) {
        for (int y = Math.max(0, by0); y < Math.min(H, by1); y++) {
            int row = y * W;
            for (int x = Math.max(0, bx0); x < Math.min(W, bx1); x++) {
                int i = row + x;
                byte color = cls[i];
                if (color == 0 || color == (byte) 255) continue;
                if (colored ? color == 4 : color != 4) continue;
                int sp = 0;
                stack[sp++] = i;
                cls[i] = (byte) 255;
                int cnt = 0, minx = x, maxx = x, miny = y, maxy = y;
                boolean big = false;
                while (sp > 0) {
                    int q = stack[--sp];
                    int qx = q % W, qy = q / W;
                    cnt++;
                    if (qx < minx) minx = qx;
                    if (qx > maxx) maxx = qx;
                    if (qy < miny) miny = qy;
                    if (qy > maxy) maxy = qy;
                    if (cnt > 60000) { big = true; break; }
                    if (qx > 0 && cls[q - 1] == color) { cls[q - 1] = (byte) 255; if (sp < stack.length) stack[sp++] = q - 1; }
                    if (qx < W - 1 && cls[q + 1] == color) { cls[q + 1] = (byte) 255; if (sp < stack.length) stack[sp++] = q + 1; }
                    if (qy > 0 && cls[q - W] == color) { cls[q - W] = (byte) 255; if (sp < stack.length) stack[sp++] = q - W; }
                    if (qy < H - 1 && cls[q + W] == color) { cls[q + W] = (byte) 255; if (sp < stack.length) stack[sp++] = q + W; }
                }
                if (big) continue;
                int w = maxx - minx + 1, h = maxy - miny + 1;
                if (w < loW || w > hiW || h < loH || h > hiH) continue;
                double ar = w / (double) h;
                if (ar < arMin || ar > arMax) continue;
                if (cnt / (double) (w * h) < fillMin) continue;
                out.add(new double[]{(minx + maxx) / 2.0 / W, (miny + maxy) / 2.0 / H, color});
            }
        }
    }

    /**
     * 在一帧上找地图节点：只认全屏大地图。
     * 节点是 86x44 横放圆角菱形，整屏找，再在最密的一簇范围里补白点。
     * 小地图（行軍页右上那块）只在战斗结束后才出现、位置又滞后，不参与任何判定，这里不做。
     * 返回 {double[][]{x,y,色}, 说明}；依次按尺寸、长宽比、填充率过滤，避免把按钮/文字/徽标当节点。
     */
    /* 每进一张新图都自己标一次：先按「大图」那套尺寸找节点；找不到（小图节点小、间距宽）
       就自动放宽尺寸和聚簇半径再标一次，标出来的节点表只用内存里这份，不写死任何一张图。 */
    private static Object[] detectNodes(Bitmap f) {
        /* 8-4 那种大地图：节点大、铺满整屏，用原来那套尺寸 */
        Object[] strict = detectNodesTuned(f, 0.0180, 0.0450, 0.0090, 0.0260, 1.20, 2.80, 0.45, 0.12, 5, 0.22, 0.15);
        if (strict[0] != null) return strict;
        /* 1-1 这种小图：节点少（四五个）、间距宽，尺寸放到 0.006~0.070W，聚簇半径放到 0.45，
           数量门槛降到 3、覆盖范围门槛降到 0.12×0.10 —— 否则整张图永远「聚不成一片」 */
        /* 真帧对比过：1-1 和 8-4 的节点都是 85×44 px，尺寸窗口不用改；差的是「间距」（8-4 相邻
           0.05~0.09W，1-1 相邻约 0.15W）和「数量」（8-4 二十多个，1-1 只有四个）。
           所以这一档只把聚簇半径 0.12 → 0.45、数量门槛 5 → 3、覆盖范围 0.22×0.15 → 0.12×0.10。 */
        Object[] auto = detectNodesTuned(f, 0.0170, 0.0460, 0.0085, 0.0270, 1.10, 3.00, 0.40, 0.45, 3, 0.12, 0.10);
        if (auto[0] != null) return new Object[]{auto[0], "小图自适应标定：" + auto[1]};
        return new Object[]{null, "两套尺寸都没标出节点（" + strict[1] + " ／ " + auto[1] + "）"};
    }

    private static Object[] detectNodesTuned(Bitmap f, double szLo, double szHi, double thLo, double thHi,
                                            double arLo, double arHi, double fill, double link, int minCnt,
                                            double spanX, double spanY) {
        int W = f.getWidth(), H = f.getHeight(), total = W * H;
        int[] px = new int[total];
        f.getPixels(px, 0, W, 0, 0, W, H);
        byte[] cls = new byte[total];
        for (int i = 0; i < total; i++) cls[i] = clsOf(px[i]);
        int loW = (int) Math.round(szLo * W), hiW = (int) Math.round(szHi * W);
        int loH = (int) Math.round(thLo * W), hiH = (int) Math.round(thHi * W);
        double arMin = arLo, arMax = arHi, fillMin = fill;
        int rx0 = 0, ry0 = 0, rx1 = W, ry1 = H;
        int[] stack = new int[1 << 20];
        List<double[]> cand = new ArrayList<>();
        scanBlobs(cls, W, H, loW, hiW, loH, hiH, arMin, arMax, fillMin, stack, cand, true, rx0, ry0, rx1, ry1);
        List<double[]> keep = cand;
        if (keep.size() < minCnt) {
            return new Object[]{null, "彩色节点太少（" + keep.size() + " 个），不像一张完整地图"};
        }
        /* 全屏地图：单链聚合，取最密的一簇（排掉界面上的彩色按钮/文字） */
        int n = keep.size();
        int[] grp = new int[n];
        for (int i = 0; i < n; i++) grp[i] = i;
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                if (Math.hypot(keep.get(i)[0] - keep.get(j)[0], keep.get(i)[1] - keep.get(j)[1]) < link) {
                    int a = i, b = j;
                    while (grp[a] != a) a = grp[a];
                    while (grp[b] != b) b = grp[b];
                    if (a != b) grp[a] = b;
                }
            }
        }
        java.util.Map<Integer, List<double[]>> gs = new java.util.HashMap<>();
        for (int i = 0; i < n; i++) {
            int a = i;
            while (grp[a] != a) a = grp[a];
            gs.computeIfAbsent(a, k -> new ArrayList<>()).add(keep.get(i));
        }
        List<double[]> best = null;
        for (List<double[]> g : gs.values()) if (best == null || g.size() > best.size()) best = g;
        if (best == null || best.size() < minCnt) {
            return new Object[]{null, "节点没聚成一片（最大一簇 " + (best == null ? 0 : best.size()) + " 个）"};
        }
        double x0 = 1, y0 = 1, x1 = 0, y1 = 0;
        for (double[] d : best) {
            x0 = Math.min(x0, d[0]); x1 = Math.max(x1, d[0]);
            y0 = Math.min(y0, d[1]); y1 = Math.max(y1, d[1]);
        }
        if ((x1 - x0) < spanX || (y1 - y0) < spanY) {
            return new Object[]{null, String.format(Locale.US,
                    "最大一簇只有 %d 个点、范围 %.2f×%.2f，不像整张地图", best.size(), x1 - x0, y1 - y0)};
        }
        /* 补白点：只在这一簇围出的范围（外扩一点）里找 */
        byte[] cls2 = new byte[total];
        for (int i = 0; i < total; i++) cls2[i] = clsOf(px[i]);
        int m = (int) Math.round(0.04 * W);
        List<double[]> whis = new ArrayList<>();
        int[] stack2 = new int[1 << 20];
        scanBlobs(cls2, W, H, loW, hiW, loH, hiH, arMin, arMax, fillMin, stack2, whis, false,
                (int) Math.round(x0 * W) - m, (int) Math.round(y0 * H) - m,
                (int) Math.round(x1 * W) + m, (int) Math.round(y1 * H) + m);
        List<double[]> wkeep = whis;
        List<double[]> all = new ArrayList<>(best);
        int dup = 0;
        for (double[] d : wkeep) {
            boolean near = false;
            for (double[] e : all) if (Math.hypot(d[0] - e[0], d[1] - e[1]) < 0.012) { near = true; break; }
            if (near) { dup++; continue; }
            all.add(d);
        }
        double[][] nd = new double[all.size()][3];
        int np = 0, nr = 0, ng = 0, nw = 0;
        for (int i = 0; i < nd.length; i++) {
            nd[i][0] = all.get(i)[0]; nd[i][1] = all.get(i)[1]; nd[i][2] = all.get(i)[2];
            if (nd[i][2] == 1) np++; else if (nd[i][2] == 2) nr++; else if (nd[i][2] == 3) ng++; else nw++;
        }
        return new Object[]{nd, String.format(Locale.US,
                "全屏节点 %d 个（紫/战斗 %d、红/boss %d、绿/资源 %d、白/没经过 %d；重码 %d），范围 x %.2f~%.2f y %.2f~%.2f",
                nd.length, np, nr, ng, nw, dup, x0, x1, y0, y1)};
    }

    /** 读节点当下的颜色：中心周围取 8 个点（躲开旗杆），按多数判定；1紫 2红 3绿 4白，0=看不准 */
    private static int nodeColor(Bitmap f, double[][] tab, int idx) {
        int cx = (int) Math.round(tab[idx][0] * f.getWidth());
        int cy = (int) Math.round(tab[idx][1] * f.getHeight());
        int r1 = Math.max(5, (int) Math.round(0.0040 * f.getWidth()));
        int r2 = Math.max(8, (int) Math.round(0.0065 * f.getWidth()));
        int[] votes = new int[5];
        for (int ring = 0; ring < 2; ring++) {
            int r = ring == 0 ? r1 : r2;
            for (int k = 0; k < 8; k++) {
                double ang = k * Math.PI / 4 + (ring == 1 ? Math.PI / 8 : 0);
                int x = cx + (int) Math.round(Math.cos(ang) * r);
                int y = cy + (int) Math.round(Math.sin(ang) * r);
                if (x < 0 || y < 0 || x >= f.getWidth() || y >= f.getHeight()) continue;
                byte c = clsOf(f.getPixel(x, y));
                if (c > 0) votes[c]++;
            }
        }
        int bi = 0, bn = 0;
        for (int i = 1; i <= 4; i++) if (votes[i] > bn) { bn = votes[i]; bi = i; }
        return bn >= 3 ? bi : 0;   /* 16 个取样点里至少 3 点同色才算认得 */
    }

    /* ===== 出阵前确认部队（顶部五个标签，灰色=当前选中） ===== */

    /** 读当前选中（灰底）的是第几队：返回 0~4，读不准返回 -1 */
    private static int readTeam(VdCore core, Cb cb) {
        Bitmap f = core.snapshot();
        if (f == null) { dt(cb, "  ↳ 部队标签：抓帧失败，读不了当前选中"); return -1; }
        try {
            int W = f.getWidth(), H = f.getHeight();
            int cy = (int) Math.round(TEAM_TAB_Y * H);
            int grayTeam = -1, seen = 0;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < TEAM_TAB_X.length; i++) {
                int cx = (int) Math.round(TEAM_TAB_X[i] * W);
                int dx1 = (int) Math.round(0.0162 * W), dx2 = (int) Math.round(0.0253 * W);
                int dy = (int) Math.round(0.0156 * H);
                int[] g = new int[1], r = new int[1], other = new int[1];
                int[][] pts = {{cx - dx2, cy}, {cx + dx2, cy}, {cx - dx1, cy}, {cx + dx1, cy},
                        {cx - dx1, cy - dy}, {cx + dx1, cy - dy}, {cx - dx1, cy + dy}, {cx + dx1, cy + dy}};
                for (int[] pt : pts) {
                    int x = pt[0], y = pt[1];
                    if (x < 0 || y < 0 || x >= W || y >= H) continue;
                    int c = f.getPixel(x, y);
                    int R = (c >> 16) & 0xFF, G = (c >> 8) & 0xFF, B = c & 0xFF;
                    int mx = Math.max(R, Math.max(G, B)), mn = Math.min(R, Math.min(G, B));
                    if (mx - mn < 40 && R > 140) g[0]++;                 /* 灰底 = 选中 */
                    else if (R > 110 && G < 90 && B < 90) r[0]++;         /* 红底 = 未选中 */
                    else other[0]++;
                }
                String tag = g[0] >= 4 ? "灰(选中)" : r[0] >= 4 ? "红" : "看不清";
                sb.append("第").append(i + 1).append("队 ").append(tag)
                        .append("(灰").append(g[0]).append("/红").append(r[0]).append("/其它").append(other[0]).append(") ");
                if (g[0] >= 4 && g[0] > r[0]) { if (grayTeam < 0) grayTeam = i; seen++; }
            }
            dt(cb, "  ↳ 部队标签：" + sb.toString().trim());
            if (seen > 1) {
                dt(cb, "  ↳ 部队标签：同时读到 " + seen + " 个灰底（灰 " + grayTeam + "），按第一个灰底算");
            }
            return grayTeam;
        } catch (Throwable t) {
            dt(cb, "  ↳ 部队标签读取出错：" + t);
            return -1;
        } finally {
            f.recycle();
        }
    }

    /** 出阵前把部队切到参数选的那一队：读灰标 → 不是就点那一队的标签 → 复测确认 */
    private static void ensureTeam(VdCore core, Cb cb) {
        int cur = readTeam(core, cb);
        if (cur == TEAM) {
            dt(cb, "  ↳ 部队确认：当前就是第 " + (TEAM + 1) + " 队 ✔（点いざ出陣前不再切换）");
            return;
        }
        if (cur < 0) {
            dt(cb, "  ↳ 部队确认：读不出当前选中（可能不在部队页），按参数点第 " + (TEAM + 1) + " 队标签");
        } else {
            dt(cb, "  ↳ 部队确认：当前第 " + (cur + 1) + " 队 ≠ 参数第 " + (TEAM + 1) + " 队 → 点标签切换");
        }
        int x = (int) Math.round(TEAM_TAB_X[TEAM] * core.curWidth());
        int y = (int) Math.round(TEAM_TAB_Y * core.curHeight());
        core.tapAt(x, y);
        dt(cb, "  ↳ 点第 " + (TEAM + 1) + " 队标签 (" + x + "," + y + ")");
        sleep(700);
        int after = readTeam(core, cb);
        if (after == TEAM) {
            dt(cb, "  ↳ 部队确认：已切到第 " + (TEAM + 1) + " 队 ✔");
        } else {
            dt(cb, "  ↳ 部队确认：点完再读是第 " + (after < 0 ? "?" : (after + 1)) + " 队，和参数的 "
                    + (TEAM + 1) + " 队不一致 → 再点一次");
            core.tapAt(x, y);
            sleep(700);
            int a2 = readTeam(core, cb);
            dt(cb, "  ↳ 部队确认：第二次点完读到第 " + (a2 < 0 ? "?" : (a2 + 1)) + " 队"
                    + (a2 == TEAM ? " ✔" : "（仍不一致，先继续，日志留证）"));
        }
    }

    /* ===== 出阵前按気力换队长 ===== */

    /** 到部队编成页时调用：开关关着跳过；开着则按「每 N 次出阵换一次」判断，第 1 次出阵必换 */
    private static void maybeSwapLeader(VdCore core, Cb cb) {
        if (!CHG_ON) return;
        if (SORTIE_CNT % CHG_EVERY != 0) {
            dt(cb, "  ↳ 换队长：这是第 " + (SORTIE_CNT + 1) + " 次出阵（每 " + CHG_EVERY + " 次换一次），本次不换");
            return;
        }
        long sinceTap = System.currentTimeMillis() - sortieTapAt;
        if (sinceTap < 8000) {
            dt(cb, "  ↳ 换队长：刚点过いざ出陣（" + (sinceTap / 1000) + " 秒前），这一帧还是过场，跳过本次读取");
            return;
        }
        dt(cb, "===== 出阵前换队长（第 " + (SORTIE_CNT + 1) + " 次出阵）=====");
        swapLeader(core, cb);
    }

    /**
     * 读六行気力 → 按「気力最低 = 最累，并列取最上面」把那把拖到队长位 → 再读一遍复查。
     * 三种显示模式都认：装备/刀装列、数值表用主几何，部隊総合力雷达页数字整体右移，用第二套几何；
     * 两套都读不出才点右上 ⇄ 换模式再试（最多 3 轮）。读不到就放弃本次换人，绝不乱拖。
     */
    private static boolean swapLeader(VdCore core, Cb cb) {
        if (core == null || core.getDisplayId() < 0) { dt(cb, "  ↳ 换队长：虚拟屏没起来，跳过"); return false; }
        int[] v = null;
        boolean radar = false;
        /* 刚切到编成页时数字还没画出来，先等一帧再读 */
        sleep(700);
        for (int attempt = 1; attempt <= 3; attempt++) {
            Bitmap b = core.snapshot();
            if (b == null) { dt(cb, "  ↳ 换队长：抓帧失败，跳过"); return false; }
            StringBuilder d0 = new StringBuilder();
            int[] a = Fatigue.read(b, d0, Fatigue.MODE_MAIN);
            int u0 = 0;
            for (int x : a) if (x < 0) u0++;
            if (u0 < 3) {
                b.recycle();
                v = a;
                radar = false;
                dt(cb, "  ↳ 六行気力：" + Fatigue.show(a));
                FAT_MIN = minOf(a);
                break;
            }
            /* 只带 1 把：主几何只读出 1 行是正常的，没有别人可换，别再去切模式来回空等 3 轮 */
            if (goodRows(a) == 1 && a[0] >= 0) {
                b.recycle();
                dt(cb, "  ↳ 换队长：这一队只有 1 把（" + Fatigue.show(a) + "），没有别人可换 → 跳过本次换队长");
                FAT_MIN = a[0];
                return false;
            }
            StringBuilder d1 = new StringBuilder();
            int[] c = Fatigue.read(b, d1, Fatigue.MODE_RADAR);
            int u1 = 0;
            for (int x : c) if (x < 0) u1++;
            b.recycle();
            if (u1 < 3) {
                v = c;
                radar = true;
                dt(cb, "  ↳ 六行気力（雷达页几何）：" + Fatigue.show(c));
                FAT_MIN = minOf(c);
                break;
            }
            dt(cb, "  ↳ 第 " + attempt + " 次读：两种几何都读不出（" + Fatigue.show(a) + " ｜ " + Fatigue.show(c) + "）");
            if (attempt == 3) {
                /* 不点右上 ⇄：这一帧很可能只是过场/别的页，盲点会把界面点乱 */
                dt(cb, "  ↳ 换队长：这一帧读不到気力（画面还没画出来或不在编成页），"
                        + "不切显示模式、不乱点，本次跳过");
                return false;
            }
            sleep(700);   /* 等画面把数字画出来再读一遍，比盲切显示模式安全 */
        }
        if (v == null) return false;

        int best = -1, bv = Integer.MAX_VALUE;
        for (int i = 0; i < 6; i++) if (v[i] >= 0 && v[i] < bv) { bv = v[i]; best = i; }
        if (best < 0) { dt(cb, "  ↳ 换队长：一把都没读出来，跳过"); return false; }
        dt(cb, String.format(Locale.US, "  ↳ 気力最低（最累）= 第 %d 行（%d）", best + 1, bv));
        if (best == 0) { dt(cb, "  ↳ 已经是队长位，不用换"); return false; }

        int sx = (int) Math.round(Fatigue.PORTRAIT_X * core.curWidth());
        int sy = (int) Math.round(Fatigue.ROW_Y[best] * core.curHeight());
        int dy = (int) Math.round(Fatigue.ROW_Y[0] * core.curHeight());
        dt(cb, String.format(Locale.US, "  ↳ 拖拽：第 %d 行立绘 (%d,%d) → 队长位 (%d,%d)",
                best + 1, sx, sy, sx, dy));
        core.capture("chg_before.png");
        core.dragAt(sx, sy, sx, dy, 700, 12, 45);
        sleep(1600);
        core.capture("chg_after.png");

        Bitmap b2 = core.snapshot();
        if (b2 == null) { dt(cb, "  ↳ 换完抓帧失败"); return false; }
        StringBuilder d2 = new StringBuilder();
        int[] v2 = Fatigue.read(b2, d2, radar ? Fatigue.MODE_RADAR : Fatigue.MODE_MAIN);
        if (v2[0] < 0) {
            StringBuilder d3 = new StringBuilder();
            int[] alt = Fatigue.read(b2, d3, radar ? Fatigue.MODE_MAIN : Fatigue.MODE_RADAR);
            if (alt[0] >= 0) { v2 = alt; d2 = d3; }
        }
        b2.recycle();
        if (v2[0] >= 0 && v2[0] == bv) {
            dt(cb, "  ↳ ✔ 队长位已经是気力 " + bv + " 的那把，换成功");
            VdService.cardLine("sortie", "换队长：抽到気力最低 " + bv + " 的那把拖到队长位");
            return true;
        }
        dt(cb, "  ✘ 队长位気力 = " + (v2[0] < 0 ? "读不出" : String.valueOf(v2[0]))
                + "，没换成（看 chg_before / chg_after 两张图）");
        return false;
    }

    /** 可中断的等待：点「停止」后最多 100ms 就退出 */
    private static void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (running && System.currentTimeMillis() < end) {
            try { Thread.sleep(100); } catch (Throwable ignored) {}
        }
    }

    /** 这一行数组里有几行读出了有效気力（<0 视为读不出） */
    private static int goodRows(int[] v) {
        int n = 0;
        for (int x : v) if (x >= 0) n++;
        return n;
    }

    /** 出陣前读一遍六行気力：主几何不行就换雷达几何；两次都读不出返回 null（绝不拿半份数据充数） */
    private static int[] readFatigueRow(VdCore core, Cb cb) {
        try {
            Bitmap b = core.snapshot();
            if (b == null) { dt(cb, "  ↳ 出陣前读気力：抓帧失败"); return null; }
            int[] a = Fatigue.read(b, new StringBuilder(), Fatigue.MODE_MAIN);
            int un = 0;
            for (int x : a) if (x < 0) un++;
            if (un >= 3) {
                int[] c = Fatigue.read(b, new StringBuilder(), Fatigue.MODE_RADAR);
                int un2 = 0;
                for (int x : c) if (x < 0) un2++;
                if (un2 < un) a = c;
            }
            b.recycle();
            int bad = 0;
            for (int x : a) if (x < 0) bad++;
            dt(cb, "  ↳ 出陣前気力：" + Fatigue.show(a)
                    + (bad > 0 ? "（" + bad + " 行没读出来）" : ""));
            /* 只带 1 把时，界面上本来就只有 1 行気力：这不是读失败，不能当异常丢掉整份数据 */
            if (bad >= 3 && bad <= 5 && goodRows(a) == 1) {
                dt(cb, "    （这一队只有 " + goodRows(a) + " 把：其余 " + bad + " 行没有数字是正常的，按单人部队处理）");
                return a;
            }
            return bad >= 3 ? null : a;
        } catch (Throwable t) {
            dt(cb, "  ↳ 出陣前读気力出错（不影响出陣）：" + t);
            return null;
        }
    }

    /** 六行気力里最小的那个（读不出的 -1 不参与比较）；全读不出返回 -1 */
    private static int minOf(int[] a) {
        int m = -1;
        for (int x : a) if (x >= 0 && (m < 0 || x < m)) m = x;
        return m;
    }

    /** 秒数写成日志里好读的样子：整分钟的写「5 分钟（300 秒）」，其余照写秒 */
    private static String bootSecText(int s) {
        if (s >= 60 && s % 60 == 0) return (s / 60) + " 分钟（" + s + " 秒）";
        return s + " 秒";
    }
}