package com.touken.vdtest;

import android.graphics.Bitmap;

/**
 * 「陣形選択」六卡页 —— 用户口径：这页在普通图（没开自動行軍时）或个别活动图里会弹出来，
 * 一旦出现就按参数「弹阵型选择时的默认阵型」（设置键 form，0~5）点对应的那张卡，
 * 而且一般要点两次，所以这里连续点到这页消失为止。
 *
 * 判页判据（固定位置 + 固定颜色，不看标题文字）：
 *   六块「上昇」深蓝标签 (26,106,254) + 六块「低下」红条，x 中心 665／1393／2121 各 ±18；
 *   蓝在 上排 y 265–390 / 下排 620–745，红在 上排 411–545 / 下排 765–899；
 *   每块占比 ≥0.40 算命中，12 个窗口全中才是这一页。用户给的这帧实测全是 0.77。
 *
 * 六卡点击点（2772×1280 实测，落在各自示意图网格里；整张卡都是按钮，点卡内任意处都能选中）：
 *   上排 魚鱗陣 (390,400)／橫隊陣 (1118,400)／雁行陣 (1846,400)
 *   下排 鶴翼陣 (390,752)／方陣 (1118,752)／逆行陣 (1846,752)
 *   顺序与 App 里「默认阵型」六个胶囊一一对应：0 鱼鳞 1 横队 2 雁行 3 鹤翼 4 方阵 5 逆行。
 */
public class FormSel {

    private static final int BASE_W = 2772, BASE_H = 1280;
    private static final int[] TAB_X = {665, 1393, 2121};
    /** 每列两块标签的纵向区间：上排 上昇蓝 265–390 / 低下红 411–545；下排 620–745 / 765–899 */
    private static final int[][] BANDS = {
            {265, 390, 1}, {411, 545, 0},
            {620, 745, 1}, {765, 899, 0}};
    private static final double BLUE_MIN = 0.40;
    private static final double RED_MIN = 0.40;
    private static final int TAB_HALF = 18;

    static final int[][] CARD = {
            {390, 400}, {1118, 400}, {1846, 400},
            {390, 752}, {1118, 752}, {1846, 752}};
    public static final String[] NAMES = {"魚鱗陣", "橫隊陣", "雁行陣", "鶴翼陣", "方陣", "逆行陣"};

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** 这一帧是不是「陣形選択」页 */
    static boolean isPage(Bitmap f) {
        int w = f.getWidth(), h = f.getHeight();
        for (int[] band : BANDS) {
            boolean blue = band[2] == 1;
            for (int xc : TAB_X) {
                int x0 = Math.max(0, (int) ((long) (xc - TAB_HALF) * w / BASE_W));
                int x1 = Math.min(w, (int) ((long) (xc + TAB_HALF) * w / BASE_W));
                int y0 = (int) ((long) band[0] * h / BASE_H);
                int y1 = (int) ((long) band[1] * h / BASE_H);
                int cnt = 0, tot = 0;
                for (int y = y0; y < y1; y += 2) {
                    for (int x = x0; x < x1; x += 2) {
                        int c = f.getPixel(x, y);
                        int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                        tot++;
                        if (blue ? (b > 200 && r < 80 && g > 70 && g < 150)
                                : (r > 180 && g < 80 && b < 80)) cnt++;
                    }
                }
                double ratio = tot == 0 ? 0 : (double) cnt / tot;
                if (ratio < (blue ? BLUE_MIN : RED_MIN)) return false;
            }
        }
        return true;
    }

    private static boolean isPageNow(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) return false;
        boolean ok = isPage(f);
        f.recycle();
        return ok;
    }

    private static void tapCard(VdCore core, int form) {
        int bx = CARD[form][0], by = CARD[form][1];
        core.tapAt((int) Math.round(bx * core.curWidth() / (double) BASE_W),
                (int) Math.round(by * core.curHeight() / (double) BASE_H));
    }

    /**
     * 认出这页就按参数点那张卡，一路点到这页消失（用户说一般要点两次）。
     * @return true = 这一次确实处理了这页（页已消失，或连点多次仍在页上）
     */
    static boolean handle(VdCore core, Pilot.Cb cb, int form, String tag) {
        int f6 = Math.max(0, Math.min(5, form));
        if (!isPageNow(core)) return false;
        if (cb != null) {
            VdService.detail("  ↳ 弹出「陣形選択」→ 按参数「默认阵型」点「" + NAMES[f6] + "」("
                    + CARD[f6][0] + "," + CARD[f6][1] + ")，连点到这页消失");
        }
        VdService.cardLine("sortie", "陣形選択 → 点「" + NAMES[f6] + "」");
        for (int i = 0; i < 5; i++) {
            if (!Pilot.running) {
                VdService.detail("  ↳ 你点了停止 → 「陣形選択」这页不再接着点");
                return true;
            }
            tapCard(core, f6);
            sleep(600);
            if (!isPageNow(core)) {
                VdService.detail("  ↳ 第 " + (i + 1) + " 下点完，「陣形選択」页已消失 ✔");
                return true;
            }
            VdService.detail("  ↳ 第 " + (i + 1) + " 下点完这页还在 → 接着点同一张卡");
        }
        VdService.detail("  ！连点 5 下还剩这页 → 交回主流程，下一帧再认一次");
        return true;
    }
}
