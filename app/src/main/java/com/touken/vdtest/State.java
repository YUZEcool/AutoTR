package com.touken.vdtest;

import android.graphics.Bitmap;

/**
 * 开关类「状态」判定：这些地方不是页面，是两个互斥的状态，模板匹配帮不上忙
 * （灰度化之后「选中/未选中」只是底色明暗，NCC 减了均值就分不出来），
 * 所以直接采样像素颜色来判断。
 *
 * 全部坐标按基准 2772x1280 写，运行时按实际帧宽高等比缩放。
 *
 * 实测（截屏采样）：
 *   時代選択页 左侧竖排分类
 *     合戦場 选中 → RGB(201,201,201) 灰，r-g=0，亮度 201
 *     催物   选中 → RGB(183,55,55)  红，r-g=128，亮度 94
 *   時代選択页 右侧 過去/異去
 *     過去 选中 → 亮度 189（浅灰），異去 未选中 → 亮度 70（黑）
 *     地域页那张截图里 過去 169 / 異去 200 → 说明当时是「異去」，可见「谁亮谁是选中」
 */
public class State {

    static final int BW = 2772, BH = 1280;

    /** 分类：0=合戦場 1=催物 -1=看不准 */
    public static final int CAT_BATTLE = 0, CAT_EVENT = 1, CAT_UNKNOWN = -1;
    /** 时代模式：0=過去 1=異去 -1=看不准 */
    public static final int MODE_PAST = 0, MODE_IKO = 1, MODE_UNKNOWN = -1;

    /** 分类标签、過去/異去 按钮的基准坐标（点击用） */
    public static final int[] P_CAT_BATTLE = {39, 397};
    public static final int[] P_CAT_EVENT = {39, 615};
    public static final int[] P_PAST = {1805, 157};
    public static final int[] P_IKO = {1965, 157};

    static double[] avg(Bitmap f, int bx0, int by0, int bx1, int by1) {
        int w = f.getWidth(), h = f.getHeight();
        int x0 = bx0 * w / BW, x1 = bx1 * w / BW;
        int y0 = by0 * h / BH, y1 = by1 * h / BH;
        if (x1 <= x0) x1 = x0 + 1;
        if (y1 <= y0) y1 = y0 + 1;
        x0 = Math.max(0, x0); y0 = Math.max(0, y0);
        x1 = Math.min(w, x1); y1 = Math.min(h, y1);
        double r = 0, g = 0, b = 0;
        int n = 0;
        int[] px = new int[x1 - x0];
        for (int y = y0; y < y1; y++) {
            f.getPixels(px, 0, x1 - x0, x0, y, x1 - x0, 1);
            for (int i = 0; i < x1 - x0; i++) {
                int c = px[i];
                r += (c >> 16) & 255;
                g += (c >> 8) & 255;
                b += c & 255;
                n++;
            }
        }
        if (n == 0) return new double[]{0, 0, 0};
        return new double[]{r / n, g / n, b / n};
    }

    static double luma(double[] c) { return 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]; }

    /** 现在时代页左边选的是「合戦場」还是「催物」 */
    public static int cat(Bitmap f) {
        double[] a = avg(f, 5, 310, 70, 480);
        double rg = a[0] - a[1], l = luma(a);
        if (rg < 40 && l > 150) return CAT_BATTLE;   /* 灰底 = 合戦場选中 */
        if (rg > 60 || l < 120) return CAT_EVENT;    /* 红/暗 = 催物选中 */
        return CAT_UNKNOWN;
    }

    /** 现在时代页右边选的是「過去」还是「異去」 */
    public static int mode(Bitmap f) {
        double lp = luma(avg(f, 1740, 120, 1870, 195));
        double li = luma(avg(f, 1900, 120, 2030, 195));
        if (lp - li > 30) return MODE_PAST;
        if (li - lp > 30) return MODE_IKO;
        return MODE_UNKNOWN;
    }

    public static String catText(int c) {
        return c == CAT_BATTLE ? "合戦場" : c == CAT_EVENT ? "催物(活动)" : "看不准";
    }

    public static String modeText(int m) {
        return m == MODE_PAST ? "過去" : m == MODE_IKO ? "異去" : "看不准";
    }
}