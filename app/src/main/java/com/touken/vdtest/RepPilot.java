package com.touken.vdtest;

import android.graphics.Bitmap;

import java.util.Locale;

/**
 * 手入（修复）执行器。流程按用户口述写死，不读参数页以外的任何东西：
 *
 * 开关关 → 完全不进这条流程，出陣照旧。
 * 开关开 → 第 1 轮不修；从第 2 轮起，回到本丸后、选地图之前：
 *   目録 →「手入」→ 手入部屋 → 点一个空位 → 手入刀剣男士選択（选刀页）
 *   → 按伤情从重到轻挑一条（点整行即选中）→「手入開始」→ 回到手入部屋
 *   → 还有空位且没修够「手入几把刀」就继续；没空位 / 修够了 / 一把都没匹配 → 退出（由 Pilot 归位出陣）
 *
 * 判页判据（全部是固定位置 + 固定颜色，绝不用标题文字、横幅、活动名）：
 *   手入部屋：四个位的时间格（x1315-1448、y 位中心±40）黑占比都 ≥0.4
 *   选刀页：x=2100 这一列上能扫出 ≥2 条黑/灰按钮条（x2094-2191）
 *   空位：该位 x785-1255 / y 中心±86 的黑占比 >0.5（占位行这里是白底+头像，实测 0.01）
 *   选中成功：(2381,1114)「手入開始」变蓝 (23,85,180)
 *   伤情：行中心上方 x1408-1514 窗口取饱和像素众数色 —— 重傷(224,0,0)／中傷(240,112,0)／軽傷(224,192,0)
 */
public class RepPilot {

    private static final int BASE_W = 2772, BASE_H = 1280;

    /* 入口（实测） */
    private static final int MENU_X = 2676, MENU_Y = 64;          /* 右上「目録」 */
    private static final int REPAIR_MENU_X = 1160, REPAIR_MENU_Y = 722;  /* 目録面板里的「手入」 */

    /* 手入部屋四个位 */
    private static final int SLOT_X = 1020;
    private static final int[] SLOT_Y = {370, 610, 850, 1090};
    /** 补点空位时换三个落点（真机上有过一下没反应的情况） */
    private static final int[] ATTEMPT_X = {1060, 985};
    private static final int SLOT_BLOCK_X0 = 785, SLOT_BLOCK_X1 = 1255, SLOT_HALF = 86;
    private static final int TIME_X0 = 1315, TIME_X1 = 1448, TIME_HALF = 40;
    private static final double EMPTY_RATIO = 0.50;
    private static final double ROOM_RATIO = 0.40;

    /* 选刀页 */
    private static final int ROW_SCAN_X = 2100;
    private static final int ROW_DARK_LIMIT = 70;      /* 黑按钮 (43,43,43) */
    private static final int ROW_GRAY_LIMIT = 105;     /* 灰按钮 (105,105,105) = 参与其他事件，选不中 */
    private static final int ROW_TOP = 240, ROW_BOTTOM = 1230;
    private static final int ROW_MIN_H = 100;          /* 只认完整行，半截行不点 */
    private static final int ROW_TAP_X = 1700;         /* 点整行即可选中，不必点「選択」按钮 */
    private static final int STAMP_X0 = 1408, STAMP_X1 = 1514;
    private static final int STAMP_UP = 58, STAMP_DOWN = 8;
    private static final int START_X = 2381, START_Y = 1114;
    private static final int TICKET_X = 2327, TICKET_Y = 450;
    private static final int MAX_SWIPE = 10;           /* 一份名单最多滑这么多次，防止无限滑 */

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private static void dt(String s) { VdService.detail(s); }

    private static void tapB(VdCore core, int bx, int by) {
        /* 停手之后一下都不许再点：所有点击都走这里，统一闸门 */
        if (!Pilot.running) return;
        core.tapAt((int) Math.round(bx * core.curWidth() / (double) BASE_W),
                (int) Math.round(by * core.curHeight() / (double) BASE_H));
    }

    private static int px(Bitmap f, int bx, int by) {
        int w = f.getWidth(), h = f.getHeight();
        return f.getPixel((int) ((long) bx * w / BASE_W), (int) ((long) by * h / BASE_H));
    }

    private static double darkRatio(Bitmap f, int x0, int x1, int y0, int y1) {
        int w = f.getWidth(), h = f.getHeight();
        int cnt = 0, tot = 0;
        for (int y = y0; y < y1; y += 2) {
            int py = (int) ((long) y * h / BASE_H);
            for (int x = x0; x < x1; x += 2) {
                int c = f.getPixel((int) ((long) x * w / BASE_W), py);
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                tot++;
                if (r < 25 && g < 25 && b < 25) cnt++;
            }
        }
        return tot == 0 ? 0 : (double) cnt / tot;
    }

    /** 选刀页头顶那条「手入刀剣男士選択」黑条：真帧量下来黑占比 0.82，部屋同位置是 0.00 */
    private static double dark60Ratio(Bitmap f, int x0, int x1, int y0, int y1) {
        int w = f.getWidth(), h = f.getHeight();
        int cnt = 0, tot = 0;
        for (int y = y0; y < y1; y += 2) {
            int py = (int) ((long) y * h / BASE_H);
            for (int x = x0; x < x1; x += 2) {
                int c = f.getPixel((int) ((long) x * w / BASE_W), py);
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                tot++;
                if (r < 60 && g < 60 && b < 60) cnt++;
            }
        }
        return tot == 0 ? 0 : (double) cnt / tot;
    }

    /** 是不是「手入刀剣男士選択」这一页：头顶黑条为主判据，行按钮条作并集 */
    private static boolean isSelPage(Bitmap f) {
        return dark60Ratio(f, TITLE_BAR_X0, TITLE_BAR_X1, TITLE_BAR_Y0, TITLE_BAR_Y1) >= 0.45
                || findRows(f).length >= 2;
    }

    private static boolean isRoom(Bitmap f) {
        for (int yc : SLOT_Y) {
            if (darkRatio(f, TIME_X0, TIME_X1, yc - TIME_HALF, yc + TIME_HALF) < ROOM_RATIO) return false;
        }
        return true;
    }

    /** 一路等到手入部屋出现，最多 sec 秒 */
    private static boolean waitRoom(VdCore core, int sec) {
        long end = System.currentTimeMillis() + sec * 1000L;
        while (System.currentTimeMillis() < end) {
            if (!Pilot.running) return false;
            Bitmap f = core.snapshot();
            if (f != null) {
                boolean ok = isRoom(f);
                f.recycle();
                if (ok) return true;
            }
            sleep(400);
        }
        return false;
    }

    private static final int TITLE_BAR_X0 = 516, TITLE_BAR_X1 = 988;
    private static final int TITLE_BAR_Y0 = 216, TITLE_BAR_Y1 = 272;

    private static int[] findRows(Bitmap f) {
        int n = 0;
        int[] tmp = new int[8];
        int runStart = -1;
        for (int y = ROW_TOP; y <= ROW_BOTTOM; y += 4) {
            int c = px(f, ROW_SCAN_X, y);
            int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
            boolean dark = r < ROW_DARK_LIMIT && g < ROW_DARK_LIMIT && b < ROW_DARK_LIMIT;
            boolean gray = Math.abs(r - ROW_GRAY_LIMIT) < 14 && Math.abs(g - ROW_GRAY_LIMIT) < 14
                    && Math.abs(b - ROW_GRAY_LIMIT) < 14;
            if (dark || gray) {
                if (runStart < 0) runStart = y;
            } else if (runStart >= 0) {
                if (y - runStart >= ROW_MIN_H && n < tmp.length) tmp[n++] = (runStart + y) / 2;
                runStart = -1;
            }
        }
        if (runStart >= 0 && ROW_BOTTOM - runStart >= ROW_MIN_H && n < tmp.length) tmp[n++] = (runStart + ROW_BOTTOM) / 2;
        int[] out = new int[n];
        System.arraycopy(tmp, 0, out, 0, n);
        return out;
    }

    private static boolean isGrayRow(Bitmap f, int yc) {
        int c = px(f, ROW_SCAN_X, yc);
        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
        return Math.abs(r - ROW_GRAY_LIMIT) < 16 && Math.abs(g - ROW_GRAY_LIMIT) < 16 && Math.abs(b - ROW_GRAY_LIMIT) < 16;
    }

    /** 0=无章/半截行 1=軽傷 2=中傷 4=重傷 */
    private static int rowState(Bitmap f, int yc) {
        int[] hist = new int[3];
        int n = 0;
        for (int y = yc - STAMP_UP; y < yc + STAMP_DOWN; y += 2) {
            for (int x = STAMP_X0; x < STAMP_X1; x += 2) {
                int c = px(f, x, y);
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                int mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b));
                if (mx - mn <= 60 || mx <= 120) continue;
                n++;
                if (r >= 190 && g <= 60 && b <= 60) hist[0]++;
                else if (r >= 190 && g > 60 && g < 160 && b <= 60) hist[1]++;
                else if (r >= 190 && g >= 160 && b <= 80) hist[2]++;
            }
        }
        if (n < 200 / 4) return 0;
        int best = 0, bi = -1;
        for (int i = 0; i < 3; i++) if (hist[i] > best) { best = hist[i]; bi = i; }
        if (bi == 0) return 4;   /* 红 = 重傷 */
        if (bi == 1) return 2;   /* 橙 = 中傷 */
        if (bi == 2) return 1;   /* 黄 = 軽傷 */
        return 0;
    }

    private static int level(int state) {
        if (state == 4) return 3;
        if (state == 2) return 2;
        if (state == 1) return 1;
        return 0;
    }

    private static String stateText(int s) {
        if (s == 4) return "重傷";
        if (s == 2) return "中傷";
        if (s == 1) return "軽傷";
        return "无章";
    }

    private static int minLevel(int mask) {
        if ((mask & 1) != 0) return 1;
        if ((mask & 2) != 0) return 2;
        if ((mask & 4) != 0) return 3;
        return 4;
    }

    private static String maskText(int mask) {
        StringBuilder sb = new StringBuilder();
        if ((mask & 1) != 0) sb.append("軽傷 ");
        if ((mask & 2) != 0) sb.append("中傷 ");
        if ((mask & 4) != 0) sb.append("重傷 ");
        return sb.length() == 0 ? "（一个都没勾）" : sb.toString().trim();
    }

    private static boolean isBlueStart(Bitmap f) {
        int c = px(f, START_X, START_Y);
        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
        return Math.abs(r - 23) < 18 && Math.abs(g - 85) < 22 && Math.abs(b - 180) < 26;
    }

    /** 勾/取消「使う」（用 1 张手伝い札 立刻修完） */
    private static void setTicket(VdCore core, boolean want) {
        Bitmap f = core.snapshot();
        if (f == null) return;
        int c = px(f, TICKET_X, TICKET_Y);
        f.recycle();
        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
        boolean on = r > 140 && g < 110 && b < 110;      /* 深红 ✓ = 已勾上 */
        if (on == want) {
            dt("  ↳ 加速符「使う」现在" + (on ? "已勾上" : "没勾")
                    + "，跟参数一致 → 不动它");
            return;
        }
        dt("  ↳ 加速符「使う」原来" + (on ? "已勾上" : "没勾") + " → 按参数改成"
                + (want ? "用加速" : "不用加速"));
        /* 那一小格真机上点一次经常没吃住，换三个落点补点到效果出来为止（最多 3 次） */
        int[][] tries = {{TICKET_X, TICKET_Y}, {TICKET_X + 6, TICKET_Y - 6}, {TICKET_X + 13, TICKET_Y + 2}};
        boolean now = on;
        for (int t = 0; t < tries.length; t++) {
            tapB(core, tries[t][0], tries[t][1]);
            sleep(800);
            Bitmap g2 = core.snapshot();
            if (g2 == null) { sleep(300); continue; }
            int c2 = px(g2, TICKET_X, TICKET_Y);
            g2.recycle();
            int r2 = (c2 >> 16) & 0xff, g3 = (c2 >> 8) & 0xff, b2 = c2 & 0xff;
            now = r2 > 140 && g3 < 110 && b2 < 110;
            dt(String.format(Locale.US,
                    "  ↳ 加速符第 %d 次点 (%d,%d) → 复测像素 (%d,%d,%d)，现在%s%s",
                    t + 1, tries[t][0], tries[t][1], r2, g3, b2,
                    now ? "已勾上" : "没勾", now == want ? " ✔" : ""));
            if (now == want) break;
        }
        if (now != want) dt("  ↳ ⚠ 加速符没勾成（参数要求" + (want ? "用" : "不用")
                + "加速）→ 这一把照不加速修，不中断手入");
    }

    /**
     * 选刀页里挑一条并点开修。
     * @return 1=已开修（手入開始 点过） 2=这份名单里没有匹配（或已滑过目标伤情） 0=操作失败
     */
    private static int pickOne(VdCore core, int mask, boolean ticket, int slotY) {
        /* 等选刀页：头顶黑条（主）＋行按钮条（辅）。没开就补点空位，最多点 3 次。
           真机上出现过「点了一下空位画面没反应」的情况，所以这里不再一点就放弃。 */
        boolean opened = false;
        double lastRatio = -1;
        for (int attempt = 1; attempt <= 3 && !opened; attempt++) {
            if (!Pilot.running) return 0;
            if (attempt > 1) {
                int tx = ATTEMPT_X[attempt - 2];
                dt("  ↳ 第 " + attempt + " 次点空位 (" + tx + "," + slotY + ") 进选刀页");
                tapB(core, tx, slotY);
            }
            long end = System.currentTimeMillis() + 4000;
            while (System.currentTimeMillis() < end) {
                if (!Pilot.running) return 0;
                Bitmap f = core.snapshot();
                if (f != null) {
                    boolean ok = isSelPage(f);
                    lastRatio = Math.round(dark60Ratio(f, TITLE_BAR_X0, TITLE_BAR_X1, TITLE_BAR_Y0, TITLE_BAR_Y1) * 100) / 100.0;
                    f.recycle();
                    if (ok) { opened = true; break; }
                }
                sleep(350);
            }
        }
        if (!opened) {
            dt("  ！连着 3 次点空位都没进「手入刀剣男士選択」（头顶黑条只到 " + lastRatio
                    + "）→ 这一把放弃，已存图");
            return 0;
        }
        dt("  ↳ 已进「手入刀剣男士選択」（加速符等选中这把刀之后再勾，未选中时那格点不动）");

        int ml = minLevel(mask);
        for (int round = 0; round <= MAX_SWIPE; round++) {
            if (!Pilot.running) return 0;
            Bitmap f = core.snapshot();
            if (f == null) { sleep(600); continue; }
            int[] rows = findRows(f);
            if (rows.length == 0) { f.recycle(); sleep(500); continue; }
            int pickY = -1, firstY = rows[0], lastY = rows[rows.length - 1];
            boolean pastTarget = false;
            StringBuilder line = new StringBuilder();
            for (int yc : rows) {
                boolean gray = isGrayRow(f, yc);
                int st = rowState(f, yc);
                line.append(" [y=").append(yc).append(gray ? " 灰" : " 黑")
                        .append(" ").append(stateText(st)).append("]");
                if (gray) continue;                 /* 参与其他事件，选不中，跳过 */
                if (st == 0) continue;              /* 半截行 / 没章 */
                if ((mask & st) != 0) { pickY = yc; break; }
                if (level(st) < ml) { pastTarget = true; break; }   /* 已经滑过目标那一段 */
            }
            f.recycle();
            dt("  ↳ 第 " + (round + 1) + " 屏：" + (rows.length == 0 ? "没扫到行" : line.toString()));
            if (pickY >= 0) {
                tapB(core, ROW_TAP_X, pickY);
                sleep(800);
                if (!blueStart(core)) {
                    dt("  ↳ 点整行后「手入開始」没变蓝 → 再点一次行内 (" + ROW_TAP_X + "," + pickY + ")");
                    tapB(core, ROW_TAP_X, pickY);
                    sleep(900);
                }
                if (!blueStart(core)) {
                    dt("  ！两下都没选中（手入開始 还是灰的）→ 这一把放弃");
                    return 0;
                }
                dt("  ↳ 选中了：手入開始 已变蓝 (23,85,180)");
                setTicket(core, ticket);
                dt("  ↳ 点「手入開始」(" + START_X + "," + START_Y + ")");
                tapB(core, START_X, START_Y);
                sleep(1600);
                return 1;
            }
            if (pastTarget) {
                dt("  ↳ 这一屏已经滑到比参数更轻伤情的刀了 → 按规则认定「没有可修的刀」，不再往下滑");
                return 2;
            }
            /* 固定手势：按住最后一行的行内点，慢拖到第一行的行内点，再松手 */
            int y1 = (int) Math.round(lastY * core.curHeight() / (double) BASE_H);
            int y2 = (int) Math.round(firstY * core.curHeight() / (double) BASE_H);
            int x = (int) Math.round(ROW_TAP_X * core.curWidth() / (double) BASE_W);
            if (!Pilot.running) return 2;
            dt("  ↳ 这一屏没有能修的 → 固定手势滑动：(" + x + "," + y1 + ") → (" + x + "," + y2 + ")，按住慢拖");
            core.dragAt(x, y1, x, y2, 700, 12, 45);
            sleep(900);
        }
        dt("  ↳ 滑了 " + MAX_SWIPE + " 次都没找到可修的刀 → 认定没有匹配");
        return 2;
    }

    private static boolean blueStart(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) return false;
        boolean b = isBlueStart(f);
        f.recycle();
        return b;
    }

    /**
     * 整段手入。返回 true = 已经停回手入部屋（交给 Pilot 归位出陣）；false = 中途失败（已存图）。
     */
    static boolean run(VdCore core, int need, int mask, boolean ticket) {
        dt("===== 手入开始：目标最多 " + need + " 把，伤情 " + maskText(mask)
                + "，加速符 " + (ticket ? "开" : "关") + " =====");
        if (mask == 0) {
            dt("  ↳ 三档伤情一个都没勾 → 没有可修的状态，整轮跳过手入");
            return true;
        }
        /* ① 目録 →「手入」 */
        tapB(core, MENU_X, MENU_Y);
        sleep(1000);
        tapB(core, REPAIR_MENU_X, REPAIR_MENU_Y);
        sleep(1400);
        if (!waitRoom(core, 6)) {
            dt("  ！点了「手入」没进手入部屋（四个位的时间格没识别到）→ 存图，手入放弃");
            shot(core);
            return false;
        }
        dt("  ↳ 已进「手入部屋」");

        int done = 0;
        while (done < need) {
            if (!Pilot.running) return false;
            Bitmap f = core.snapshot();
            if (f == null) { sleep(600); continue; }
            StringBuilder sb = new StringBuilder();
            int firstEmpty = -1;
            for (int i = 0; i < SLOT_Y.length; i++) {
                double r = darkRatio(f, SLOT_BLOCK_X0, SLOT_BLOCK_X1, SLOT_Y[i] - SLOT_HALF, SLOT_Y[i] + SLOT_HALF);
                boolean empty = r > EMPTY_RATIO;
                sb.append(" 位").append(i + 1).append(empty ? "空(" : "占(")
                        .append(String.format(Locale.US, "%.2f", r)).append(")");
                if (empty && firstEmpty < 0) firstEmpty = i;
            }
            f.recycle();
            dt("  ↳ 数空位：" + sb);
            if (firstEmpty < 0) {
                dt("  ↳ 四个位都被占了 → 没有空位，停止手入（不封顶，剩下的下次再说）");
                break;
            }
            dt("  ↳ 点第 " + (firstEmpty + 1) + " 位的空位 (" + SLOT_X + "," + SLOT_Y[firstEmpty] + ") 进选刀页");
            tapB(core, SLOT_X, SLOT_Y[firstEmpty]);
            sleep(1300);
            int r = pickOne(core, mask, ticket, SLOT_Y[firstEmpty]);
            if (r == 1) {
                done++;
                dt("  ↳ 第 " + done + "/" + need + " 把已开修");
                if (!waitRoom(core, 6)) {
                    dt("  ！点了「手入開始」没回手入部屋 → 存图，手入放弃");
                    shot(core);
                    return false;
                }
            } else if (r == 2) {
                dt("  ↳ 没有匹配的刀 → 停止手入，直接走出陣流程");
                break;
            } else {
                dt("  ↳ 选刀失败 → 停止手入，直接走出陣流程");
                shot(core);
                break;
            }
        }
        dt("===== 手入结束：本轮共开修 " + done + " 把 =====");
        VdService.cardLine("sortie", "手入：本轮开修 " + done + " 把（目标 " + need + " 把）");
        return true;
    }

    private static void shot(VdCore core) {
        Bitmap f = core.snapshot();
        if (f != null) dt("  ↳ 已存图：" + core.saveFrame(f, "rep_fail.jpg"));
    }
}
