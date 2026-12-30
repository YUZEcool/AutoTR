package com.touken.vdtest;

import android.graphics.Bitmap;

import java.util.Locale;

/**
 * 部隊選択页「気力」数字识别（用于自动更换队长）。
 *
 * 只在「装备/刀装列」那种显示模式下有效：那一行文字是 刀剣 Lv. / 乱舞 Lv. / 生存 xx/xx / 気力 xx/100。
 * 切到「数值表」或「部隊総合力雷达图」时这一行字根本不存在，读出来全是 -1。
 *
 * 做法：把每把刀那一行「気力 xx/100」的数字区裁出来，按列切出单个数字，
 * 跟内置的 0~9 字形原型做逐像素比对（同一套字体同一号字，实测距离 20~40，
 * 不同数字之间至少差 70，所以阈值 55 很安全）。分母固定是 100，只用分子。
 */
public class Fatigue {

    public static final int N = 6;

    /** 六行立绘中心的 y 比例（2772x1280 实测：278/445/613/781/948/1116） */
    public static final double[] ROW_Y = {0.2172, 0.3477, 0.4789, 0.6102, 0.7406, 0.8719};
    /** 立绘横向中心比例 */
    public static final double PORTRAIT_X = 0.206;

    /** 気力数字区：x 845~985，第一行 y 从 343 起，行距 168（都是 2772x1280 下的像素） */
    private static final double KX0 = 0.304834, KX1 = 0.355339;
    /** 「部隊総合力」雷达页：每种数值右移一列，気力数字整体右移 244px（基准宽 2772） */
    private static final double KX0_RADAR = 0.394661, KX1_RADAR = 0.444084;
    /** 显示模式：0 = 装备/刀装列、数值表（同一处）；1 = 部隊総合力雷达页 */
    public static final int MODE_MAIN = 0, MODE_RADAR = 1;
    private static final double KY0 = 0.267969, KY_STEP = 0.131250, KH = 0.020313;

    private static final int MW = 20, MH = 24;
    /** 一个字能认下来的最大差异像素数；超过就当看不清 */
    private static final int MAX_DIFF = 55;

    /** 0~9 字形原型：每个 24 行，每行 20 位（左起第 1 列是最高位），1 = 有墨 */
    private static final int[][] PROTO = {
            /* 0 */ {0x0fe00, 0x1ff00, 0x3ef80, 0x783c0, 0x701c0, 0xf01c0, 0xe01c0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe01c0, 0xf01c0, 0x701c0, 0x78780, 0x3ff80, 0x1ff00, 0x00000},
            /* 1 */ {0xf8000, 0xfc000, 0xfc000, 0x1e000, 0x1e000, 0x1e000, 0x1e000, 0x1e000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x1c000, 0x00000},
            /* 2 */ {0x0fe00, 0x3ff00, 0x7cf80, 0x703c0, 0xf01c0, 0x601c0, 0x001c0, 0x001c0, 0x003c0, 0x00380, 0x00780, 0x00f00, 0x01e00, 0x03c00, 0x07800, 0x07000, 0x0e000, 0x1c000, 0x38000, 0x70000, 0xf0000, 0xfffc0, 0xfffc0, 0xfff80},
            /* 3 */ {0x07e00, 0x1ff80, 0x3ffc0, 0x381c0, 0x100e0, 0x000e0, 0x000e0, 0x001e0, 0x003c0, 0x03f80, 0x03f00, 0x01fc0, 0x001e0, 0x000e0, 0x00070, 0x00070, 0x00070, 0x00070, 0x600f0, 0xf00e0, 0x783e0, 0x7ffc0, 0x1ff80, 0x07e00},
            /* 4 */ {0x00380, 0x00780, 0x00f00, 0x00e00, 0x01c00, 0x03c00, 0x03800, 0x07000, 0x0e300, 0x1e300, 0x1c300, 0x38300, 0x70300, 0x70300, 0xe0300, 0xffff0, 0xffff0, 0x7fff0, 0x00300, 0x00300, 0x00300, 0x00300, 0x00300, 0x00000},
            /* 5 */ {0x1ffc0, 0x3ffc0, 0x3ff80, 0x38000, 0x38000, 0x38000, 0x70000, 0x70000, 0x70000, 0x7ff00, 0x7ff80, 0x7ffc0, 0x303e0, 0x001e0, 0x000e0, 0x000e0, 0x000e0, 0x000e0, 0x000e0, 0xe01c0, 0xf87c0, 0xfff80, 0x7ff00, 0x3fe00},
            /* 6 */ {0x00600, 0x00f00, 0x01e00, 0x03c00, 0x07800, 0x0f000, 0x0e000, 0x1c000, 0x38000, 0x38000, 0x73e00, 0x7ff80, 0x7ffc0, 0xf81c0, 0xf00e0, 0xe00e0, 0xe0060, 0xe0060, 0xe00e0, 0x600e0, 0x701e0, 0x3c3c0, 0x3ff80, 0x0ff00},
            /* 7 */ {0xfff80, 0xfffc0, 0xfffc0, 0x001c0, 0x001c0, 0x003c0, 0x00380, 0x00700, 0x00f00, 0x00e00, 0x01c00, 0x01c00, 0x03800, 0x07800, 0x07000, 0x0f000, 0x0e000, 0x1e000, 0x1c000, 0x3c000, 0x38000, 0x38000, 0x38000, 0x30000},
            /* 8 */ {0x07f00, 0x1ff80, 0x3ffc0, 0x381e0, 0x780e0, 0x700f0, 0x700f0, 0x780e0, 0x381e0, 0x3ffc0, 0x0ff80, 0x1ffc0, 0x3c3e0, 0x780f0, 0xf0070, 0xe0078, 0xe0078, 0xe0078, 0xe0078, 0xf0070, 0x780f0, 0x7ffe0, 0x1ffc0, 0x07f00},
            /* 9 */ {0x0fe00, 0x3ff00, 0x7ff80, 0x781c0, 0xf01c0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe00e0, 0xe01e0, 0xf03e0, 0x7c7e0, 0x3ffc0, 0x1ffc0, 0x033c0, 0x00380, 0x00780, 0x00f00, 0x01e00, 0x03e00, 0x07c00, 0x0f800, 0x1f000, 0x0e000},
    };

    /**
     * 读六行的気力。返回长度 6，读不出的位置是 -1。
     * dbg 里会写上每行原始识别结果（例如 "100/100 100/100 ... 85/100"），方便日志对照。
     */
    public static int[] read(Bitmap b, StringBuilder dbg) {
        return read(b, dbg, MODE_MAIN);
    }

    public static int[] read(Bitmap b, StringBuilder dbg, int mode) {
        int[] out = new int[N];
        java.util.Arrays.fill(out, -1);
        if (b == null || b.isRecycled()) return out;

        int W = b.getWidth(), H = b.getHeight();
        double kx0 = (mode == MODE_RADAR) ? KX0_RADAR : KX0;
        double kx1 = (mode == MODE_RADAR) ? KX1_RADAR : KX1;
        int x0 = (int) Math.round(kx0 * W), x1 = (int) Math.round(kx1 * W);
        int bh = Math.max(12, (int) Math.round(KH * H));

        for (int k = 0; k < N; k++) {
            int y0 = (int) Math.round((KY0 + KY_STEP * k) * H);
            String raw = readLine(b, x0, x1, y0, y0 + bh);
            if (dbg != null) dbg.append(k == 0 ? "" : " ").append(raw);
            int v = num(raw);
            out[k] = v;
        }
        return out;
    }

    /** 识别一行「気力 xx/100」，返回原始串；看不出来的字写 ? */
    private static String readLine(Bitmap b, int x0, int x1, int y0, int y1) {
        int w = x1 - x0, h = y1 - y0;
        if (w < 40 || h < 10) return "-";
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, x0, y0, w, h);

        boolean[][] ink = new boolean[h][w];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                int p = px[r * w + c];
                int g = (((p >> 16) & 0xFF) * 299 + ((p >> 8) & 0xFF) * 587 + (p & 0xFF) * 114) / 1000;
                ink[r][c] = g < 120;
            }
        }

        /* 按列切字 */
        int[] col = new int[w];
        for (int c = 0; c < w; c++) {
            int s = 0;
            for (int r = 0; r < h; r++) if (ink[r][c]) s++;
            col[c] = s;
        }
        StringBuilder sb = new StringBuilder();
        int st = -1;
        for (int c = 0; c <= w; c++) {
            boolean on = c < w && col[c] > 0;
            if (on && st < 0) st = c;
            if (!on && st >= 0) {
                int segW = c - st;
                if (segW >= 3) sb.append(glyph(ink, st, c, h));
                st = -1;
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /** 单字判定：/ 当成分隔（宽 8~13 且很窄的那条斜线），其余按原型比对 */
    private static String glyph(boolean[][] ink, int cs, int ce, int h) {
        int segW = ce - cs;
        /* 竖直范围 */
        int r0 = h, r1 = -1;
        for (int r = 0; r < h; r++)
            for (int c = cs; c < ce; c++)
                if (ink[r][c]) { if (r < r0) r0 = r; if (r > r1) r1 = r; }
        if (r1 < 0) return "";
        int segH = r1 - r0 + 1;
        if (segW >= 8 && segW <= 13) return "/";     /* 斜杠 */
        if (segH < 8) return "?";

        int[] rows = new int[MH];
        for (int r = 0; r < MH; r++) {
            int src = r0 + r;
            int bits = 0;
            for (int c = 0; c < MW; c++) {
                boolean on = src <= r1 && (cs + c) < ce && ink[src][cs + c];
                bits = (bits << 1) | (on ? 1 : 0);
            }
            rows[r] = bits;
        }
        int best = -1, bd = Integer.MAX_VALUE;
        for (int d = 0; d < 10; d++) {
            int dist = 0;
            for (int r = 0; r < MH; r++) dist += Integer.bitCount(PROTO[d][r] ^ rows[r]);
            if (dist < bd) { bd = dist; best = d; }
        }
        if (best < 0 || bd > MAX_DIFF) return "?";
        return String.valueOf(best);
    }

    /**
     * 复用给别的页面（例如「部隊員入替」名单）：字形已经按列切好，直接比对。
     * 与 read() 的区别是只比前 w 列（字形实际宽度），因为那页数字比这边窄，
     * 补零到 20 列会把距离抬到 130 上下；按实宽比就回到 20~90。
     *
     * @param ink 整块墨迹矩阵（行 0 是字形顶）
     * @param r0  字形第一行
     * @param cs  字形左列、ce 字形右列（不含）
     * @return {最优数字, 最优距离, 次优距离}；一个都不像时数字给 -1
     */
    static int[] matchDigit(boolean[][] ink, int r0, int cs, int ce) {
        int w = Math.min(MW, ce - cs);
        int h = Math.min(MH, ink.length - r0);
        if (w < 3 || h < MH) return new int[]{-1, 999, 999};
        int b1 = -1, d1 = Integer.MAX_VALUE, d2 = Integer.MAX_VALUE;
        for (int d = 0; d < 10; d++) {
            int dist = 0;
            for (int r = 0; r < MH; r++) {
                int bits = 0;
                for (int c = 0; c < w; c++) {
                    boolean on = (cs + c) < ce && ink[r0 + r][cs + c];
                    bits = (bits << 1) | (on ? 1 : 0);
                }
                int pr = PROTO[d][r] >>> (MW - w);
                dist += Integer.bitCount(pr ^ bits);
            }
            if (dist < d1) { d2 = d1; d1 = dist; b1 = d; }
            else if (dist < d2) d2 = dist;
        }
        return new int[]{b1, d1, d2};
    }

    /** 从 "85/100" 这种串里取分子；有 ? 或没数字就 -1 */
    private static int num(String raw) {
        if (raw == null) return -1;
        int cut = raw.indexOf('/');
        String n = cut > 0 ? raw.substring(0, cut) : raw;
        if (n.isEmpty() || n.contains("?") || n.contains("-")) return -1;
        for (int i = 0; i < n.length(); i++) if (!Character.isDigit(n.charAt(i))) return -1;
        try {
            int v = Integer.parseInt(n);
            return (v >= 0 && v <= 100) ? v : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 日志用：把六行数值排成一行 */
    public static String show(int[] v) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < v.length; i++) {
            if (i > 0) sb.append(" / ");
            sb.append(v[i] < 0 ? "读不出" : String.format(Locale.US, "%d", v[i]));
        }
        return sb.toString();
    }
}
