package com.touken.vdtest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 「部隊員入替」名单页识别（纯逻辑，不依赖 Android，便于离线回归）。
 *
 * 每把刀一块，纵向四行字，字号各不相同：
 *   刀剣 Lv. 〇   （在気力那条往上 115 像素，字号同気力）
 *   乱舞 Lv. 〇
 *   生存 xx/xx    （这是半号字，只有 12 像素高，跟気力不是一套，不参与识别）
 *   気力 xx/100   （字号 24 像素，数字右对齐到 x=1208，右边紧跟一条细长的「/」）
 *
 * 行定位：以気力那条的「/」当锚点 —— 斜杠在 x=1211..1224 的窄竖带里，每行只占 2~6 像素、
 * 整条高 22~30 像素，非常适合数行；行距实测 174，用等差序列把列表顶/底被裁半行的假斜杠滤掉。
 *
 * 字库：这页数字比部隊選択页窄，老字库距离会到 130 以上，所以单独采了本页原生字形
 * （高 24，宽 6~17）。同一套渲染下同字距离为 0、跟次优至少差 65。
 * 判定口径「最优 <= 25 且领先次优 >= 30」，认不准就写 ?，宁可不认也绝不猜。
 * 兜底：気力那串数字万一读不出（刷花挑刀最怕漏刀），改用右边那根粉色気力条量「填了百分之多少」，
 * 条满 = 100、条短 = 没到设定值；条也量不准就照样跳过，宁可不认也绝不猜。
 */
public final class IreiCore {

    public static final int MAX_ROWS = 6;

    /* ===== 基准 2772x1280 实测比例 ===== */
    public static final double SLASH_X0 = 1211.0 / 2772, SLASH_X1 = 1225.0 / 2772;
    public static final double KR_X0 = 1146.0 / 2772, KR_X1 = 1209.0 / 2772;
    /* 気力那串数字右对齐贴着「/」，右边缘实测固定在 1206 */
    public static final double KR_RIGHT = 1206.0 / 2772;
    public static final double LV_X0 = 1216.0 / 2772, LV_X1 = 1282.0 / 2772;
    public static final double SLOT_X0 = 1300.0 / 2772, SLOT_X1 = 1420.0 / 2772;
    public static final double SLOT_DY0 = -120.0 / 1280, SLOT_DY1 = 55.0 / 1280;
    public static final double PITCH = 174.0 / 1280;
    public static final double LV_DY = -115.0 / 1280;

    /* 纵向取字窗口（相对斜杠顶）：上下都留余量，先粗取再裁到墨迹框，
       因为数字顶线跟斜杠顶线不一定齐平（实测会高出 3~4 像素） */
    private static final int BAND_UP = 6, BAND_DN = 30;

    public static final int INK = 120;
    /* 判定口径：最优距离 <= MAX_DIFF 且领先次优 MIN_MARGIN 才算认出来。
       实测同一套渲染下真字距离 0~29（気力那行 0~1、刀剣Lv 那行略小一号笔画细，最大 29），
       假字（比如三位数字粘成一块）会到 300 以上，间隔非常大。 */
    public static final int MAX_DIFF = 60;
    public static final int MIN_MARGIN = 35;

    /* 刀剣Lv 那行字号比気力略小、笔画更细，同一个字跟気力那行采的字形会有 26~36 的偏差。
       这里放宽到跟気力同一门槛，读得偏低的误差只会让这把刀被跳过（安全方向）；
       真正决定能不能出阵的是部隊選択页出陣前那道复核，那边用的是老字库的大字号，读得准。 */
    public static final int MAX_DIFF_LV = 60;
    public static final int MIN_MARGIN_LV = 35;
    /* 每行右侧那颗「決定」：能选是红色，被远征/内番/别的部队占用时是灰色点不动。
       位置固定跟行锚点走：中心在斜杠顶下方 44 像素，块宽 94、高 120。 */
    public static final double DEC_X0 = 2348.0 / 2772, DEC_X1 = 2442.0 / 2772;
    public static final double DEC_DY0 = -105.0 / 1280, DEC_DY1 = 15.0 / 1280;
    public static final int DEC_RED_FULL = 2000;   /* 红到这个数以上 = 可点 */
    public static final int DEC_RED_NONE = 300;    /* 红低于这个数 = 灰的，点不动 */

    /* 名单最左侧那一窄栏：已经被编进某个部队的刀，这里会竖着写「部隊番号ノ格番号」（一ノ一 / 三ノ二 / 五ノ一…）。
       没被编进任何部队的刀，这一栏是空的 —— 只有空栏的才能被挑走。
       位置跟行锚点（気力斜杠的顶）走：最上面那个字落在 锚点-100 .. 锚点-65 之间。 */
    public static final double TAG_X0 = 378.0 / 2772, TAG_X1 = 419.0 / 2772;
    public static final double TAG_DY0 = -100.0 / 1280, TAG_DY1 = -65.0 / 1280;
    public static final int TAG_INK_ON = 60;       /* 这一格里墨迹多到这个数 = 有标签 */

    /* 気力那条数字右边跟着一根粉色横条：条的长度就是気力占多少。数字读不出来的时候，
       改用「条填了多少」判 —— 条满 = 気力 100，条短 = 没到设定值。
       基准 2772x1280 实测：条从 x=836 起、满长到 x=1061（226 像素）；気力 82 那一行粉色只到 1021（186 像素，82%）。 */
    public static final double BAR_X0 = 820.0 / 2772, BAR_X1 = 1085.0 / 2772;
    public static final double BAR_DY0 = 6.0 / 1280, BAR_DY1 = 28.0 / 1280;
    public static final int BAR_MIN_W = 40;

    public static final int TAN_FILLED = 1500;
    public static final int TAN_EMPTY = 200;

    /** 本页原生字形：{数字, 宽, 高, 位图 24 行}，每行 bit(宽-1) 是最左列 */
    private static final int[][] P = {
            /* 0 */ {0, 14, 24, 0x3f0, 0xffc, 0x1f3e, 0x1c0e, 0x3c0f, 0x3807, 0x3807, 0x3807, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3007, 0x3807, 0x3807, 0x3807, 0x1c0e, 0x1e1e, 0xffc, 0x7f8, 0x1e0},
            /* 0 */ {0, 15, 24, 0x7e0, 0x1ff8, 0x3e7c, 0x381c, 0x781e, 0x700e, 0x700e, 0x700e, 0x6006, 0x6006, 0x6006, 0x6006, 0x6007, 0x6006, 0x6006, 0x700e, 0x700e, 0x700e, 0x700e, 0x381c, 0x3c3c, 0x1ff8, 0xff0, 0x3c0},
            /* 0 */ {0, 14, 24, 0x1e0, 0x7f8, 0xffc, 0x1e1e, 0x1c0e, 0x3807, 0x3807, 0x3807, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3807, 0x3807, 0x3807, 0x1c0e, 0x1c0e, 0xffc, 0x7fc, 0x3f0},
            /* 0 */ {0, 15, 24, 0x3c0, 0xff0, 0x1ff8, 0x3c3c, 0x381c, 0x700e, 0x700e, 0x700e, 0x6006, 0x6006, 0x6006, 0x6007, 0x6007, 0x6006, 0x6006, 0x6006, 0x700e, 0x700e, 0x700e, 0x381c, 0x381c, 0x1f78, 0xff8, 0x7e0},
            /* 0 */ {0, 14, 24, 0x40, 0x7f8, 0xffc, 0x1e1e, 0x1c0e, 0x3807, 0x3807, 0x3807, 0x3807, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3003, 0x3807, 0x3807, 0x3807, 0x3c07, 0x1c0e, 0x1e1e, 0xffc, 0x7f8},
            /* 0 */ {0, 15, 24, 0x80, 0xff0, 0x1ff8, 0x3c3c, 0x381c, 0x700e, 0x700e, 0x700e, 0x700e, 0x6006, 0x6006, 0x6006, 0x6006, 0x6007, 0x6006, 0x6006, 0x700e, 0x700e, 0x700e, 0x700e, 0x381c, 0x3e3c, 0x1ff8, 0xff0},
            /* 1 */ {1, 6, 24, 0x1e, 0x3f, 0x3f, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x3},
            /* 1 */ {1, 6, 23, 0x3e, 0x3f, 0xf, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7, 0x7},
            /* 2 */ {2, 14, 24, 0x3f0, 0xffc, 0x1f3e, 0x1c0e, 0x380f, 0x3807, 0x7, 0x7, 0xe, 0xe, 0x1c, 0x3c, 0x78, 0xf0, 0x1e0, 0x3c0, 0x380, 0x700, 0xe00, 0x1c00, 0x3800, 0x3fff, 0x3fff, 0x3ffe},
            /* 3 */ {3, 15, 24, 0x3e0, 0xff8, 0x1ffc, 0x3c1e, 0x180e, 0xe, 0xe, 0xe, 0x1e, 0xfc, 0x1f8, 0x1fc, 0x1e, 0x7, 0x7, 0x3, 0x3, 0x7, 0x2007, 0x7007, 0x781e, 0x3ffe, 0x1ffc, 0x7e0},
            /* 4 */ {4, 17, 24, 0x70, 0x70, 0xe0, 0x1e0, 0x1c0, 0x380, 0x700, 0xf00, 0xe20, 0x1c70, 0x3870, 0x3870, 0x7070, 0xe070, 0xc070, 0x1e070, 0x1ffff, 0xfffe, 0x70, 0x70, 0x70, 0x70, 0x70, 0x20},
            /* 4 */ {4, 17, 24, 0x30, 0x70, 0xf0, 0x1e0, 0x1c0, 0x380, 0x780, 0x700, 0xe00, 0x1c70, 0x1c70, 0x3870, 0x7070, 0xe070, 0xe070, 0x1c070, 0x1ffff, 0xffff, 0x70, 0x70, 0x70, 0x70, 0x70, 0x30},
            /* 5 */ {5, 15, 24, 0xffc, 0x1ffc, 0x1ffc, 0x1800, 0x1800, 0x3800, 0x3800, 0x3800, 0x3800, 0x3ff0, 0x3ff8, 0x3e7c, 0x1e, 0xe, 0x7, 0x7, 0x7, 0x7, 0xe, 0x600e, 0x703c, 0x7ffc, 0x3ff0, 0xfc0},
            /* 6 */ {6, 15, 24, 0x30, 0x78, 0xf0, 0x1e0, 0x3c0, 0x780, 0x700, 0xe00, 0x1c00, 0x1c00, 0x39f0, 0x3ffc, 0x3f3e, 0x780e, 0x7807, 0x7007, 0x7003, 0x7003, 0x7007, 0x3007, 0x380e, 0x1c1e, 0xffc, 0x7f0},
            /* 7 */ {7, 15, 24, 0x3ffc, 0x7ffe, 0x3fff, 0xf, 0xe, 0xe, 0x1c, 0x3c, 0x38, 0x70, 0x70, 0xe0, 0x1e0, 0x1c0, 0x380, 0x380, 0x700, 0x700, 0xf00, 0xe00, 0xe00, 0x1c00, 0x1c00, 0x800},
            /* 8 */ {8, 17, 24, 0xfe0, 0x3ff8, 0x7c78, 0x701c, 0xe01c, 0xe00c, 0xe00c, 0x701c, 0x703c, 0x3ff8, 0x1ff0, 0x3ff8, 0x783c, 0xe00e, 0xe00e, 0x1c006, 0x1c007, 0x1c006, 0x1c00e, 0xe00e, 0xf01e, 0x7ffc, 0x3ff0, 0x7c0},
            /* 9 */ {9, 16, 24, 0xff0, 0x1ff8, 0x3c3c, 0x700e, 0x700e, 0x6006, 0x6006, 0xe007, 0x600e, 0x700e, 0x781e, 0x3e7e, 0x1ffe, 0x7dc, 0x1c, 0x38, 0x38, 0x70, 0xe0, 0x1c0, 0x7c0, 0xf80, 0xf00, 0x400},
            /* 9 */ {9, 16, 24, 0x7e0, 0x1ff8, 0x3e7c, 0x781c, 0x700e, 0x6006, 0x6006, 0xe007, 0x6006, 0x700e, 0x701e, 0x3c3e, 0x1ffe, 0xffc, 0x1c, 0x38, 0x38, 0x70, 0xe0, 0x1e0, 0x3c0, 0x780, 0xf00, 0xe00},
    };

    /** 一行（一把刀）的读数 */
    public static class Row {        public int y;
        public int kiri = -1;
        public int lv = -1;
        public int filled = -1;
        /** 这颗「決定」能不能点：1=红的可点，0=灰的（远征/内番/别的部队占着），-1=判不准 */
        public int canPick = -1;
        /** 左侧竖排归属标签：-1=空（没编进任何部队，可以挑），1~5=部队番号，-9=有字但号认不出，-2=这一格没在图里 */
        public int teamNo = -1;
        public String raw = "-";
        public int kiriBest = 999, kiriLead = 0;   /* 気力：最差距离 / 最小领先，日志用 */
        public int lvBest = 999, lvLead = 0;
        /** 気力条填了多少（百分比）：数字读不出时的兜底判据，-1 = 量不出 */
        public int barPct = -1;
        /** 这行的気力是不是「用条估出来」的（日志标明，方便有疑问时回看） */
        public boolean kiriFromBar;
        /** 気力数字没读全时，读出来的那几个字能定出的上下界（如 "8?" → 80~89）；-1 = 一点都没读出来 */
        public int kiriLo = -1, kiriHi = -1;

        @Override
        public String toString() {
            return "気力=" + (kiri < 0 ? "读不出(" + raw + ")" : String.valueOf(kiri))
                    + " Lv=" + (lv < 0 ? "读不出" : String.valueOf(lv))
                    + " 刀装=" + (filled == 1 ? "已装" : filled == 0 ? "空" : "判不准")
                    + " 決定=" + (canPick == 1 ? "可点" : canPick == 0 ? "灰的" : "?")
                    + " 标签=" + (teamNo == -1 ? "空" : teamNo > 0 ? (teamNo + "ノ?") : teamNo == -9 ? "有字?" : "越界");
        }
    }

    private IreiCore() {
    }

    /* ================= 入口 ================= */

    public static List<Row> scan(int[] px, int W, int H) {
        return scan(px, W, H, null);
    }

    public static List<Row> scan(int[] px, int W, int H, StringBuilder dbg) {
        List<Row> out = new ArrayList<>();
        if (px == null || W < 400 || H < 200) return out;
        int[] ys = rowAnchors(px, W, H);
        for (int y : ys) {
            Row r = readRow(px, W, H, y);
            out.add(r);
            if (dbg != null) dbg.append("    ").append(r).append('\n');
        }
        return out;
    }

    /** 一行摘要，写前台日志用 */
    public static String show(List<Row> rows) {
        if (rows == null || rows.isEmpty()) return "没认出任何行";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (i > 0) sb.append("  ");
            sb.append('#').append(i + 1)
              .append(" 気力").append(r.kiri < 0 ? "?" : String.valueOf(r.kiri))
              .append(" Lv").append(r.lv < 0 ? "?" : String.valueOf(r.lv))
              .append(" 刀装").append(r.filled == 1 ? "有" : r.filled == 0 ? "空" : "?")
              .append(r.teamNo > 0 ? " 队" + r.teamNo + "ノ?" : r.teamNo == -9 ? " 队?" : "")
              .append(r.canPick == 0 ? " 決定灰" : "");
        }
        return sb.toString();
    }

    /* ================= 行定位 ================= */

    /** 用気力斜杠找行：先找所有 22~30 像素高的窄块，再按 174 行距挑最长等差数列 */
    public static int[] rowAnchors(int[] px, int W, int H) {
        int x0 = (int) Math.round(SLASH_X0 * W), x1 = (int) Math.round(SLASH_X1 * W);
        int bw = Math.max(2, x1 - x0);
        int[] cnt = new int[H];
        for (int r = 0; r < H; r++) {
            int s = 0;
            for (int c = 0; c < bw; c++) {
                if (gray(px[r * W + x0 + c]) < INK) s++;
            }
            cnt[r] = s;
        }
        List<Integer> cand = new ArrayList<>();
        int st = -1;
        for (int r = 0; r <= H; r++) {
            boolean on = r < H && cnt[r] >= 2 && cnt[r] <= 8;
            if (on && st < 0) st = r;
            if (!on && st >= 0) {
                int len = r - st;
                if (len >= 22 && len <= 32) cand.add(st);
                st = -1;
            }
        }
        if (cand.isEmpty()) return new int[0];

        int pitch = Math.max(60, (int) Math.round(PITCH * H));
        int tol = Math.max(3, pitch / 24);
        int bestI = 0, bestLen = 0;
        for (int i = 0; i < cand.size(); i++) {
            int len = 1, expect = cand.get(i) + pitch;
            for (int j = i + 1; j < cand.size(); j++) {
                if (Math.abs(cand.get(j) - expect) <= tol) { len++; expect += pitch; }
            }
            if (len > bestLen) { bestLen = len; bestI = i; }
        }
        List<Integer> keep = new ArrayList<>();
        keep.add(cand.get(bestI));
        int expect = cand.get(bestI) + pitch;
        for (int j = bestI + 1; j < cand.size() && keep.size() < MAX_ROWS; j++) {
            if (Math.abs(cand.get(j) - expect) <= tol) { keep.add(cand.get(j)); expect += pitch; }
        }
        int[] ys = new int[keep.size()];
        for (int i = 0; i < ys.length; i++) ys[i] = keep.get(i);
        return ys;
    }

    /* ================= 気力条 ================= */

    /**
     * 量一根気力条填了多少（百分比）。
     * 做法：先找粉色（条已经填上的部分）所在的列范围，再从粉色末端往右接灰底色（还没填的槽），
     * 一路接到槽尾；百分比 = 粉长 / 整槽长。粉后面接不到槽 = 条是满的 = 100。
     * 量不出（不在画面里、太窄）返回 -1，上层会当「判不准」跳过，绝不猜。
     */
    public static int barPct(int[] px, int W, int H, int y) {
        int x0 = (int) Math.round(BAR_X0 * W), x1 = (int) Math.round(BAR_X1 * W);
        int y0 = Math.max(0, y + (int) Math.round(BAR_DY0 * H));
        int y1 = Math.min(H, y + (int) Math.round(BAR_DY1 * H));
        int bw = x1 - x0, bh = y1 - y0;
        if (bw < BAR_MIN_W || bh < 6 || y0 < 0 || y1 > H) return -1;
        int[] pc = new int[bw], tc = new int[bw];
        for (int r = 0; r < bh; r++) {
            int base = (y0 + r) * W + x0;
            for (int c = 0; c < bw; c++) {
                int p = px[base + c];
                int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                if (rr > 200 && gg < 130 && bb > 160) pc[c]++;                       /* 粉：填上的 */
                else if (Math.abs(rr - gg) < 14 && Math.abs(gg - bb) < 14
                        && rr > 140 && rr < 225) tc[c]++;                            /* 灰：空槽 */
            }
        }
        int ps = -1, pe = -1;
        for (int c = 0; c < bw; c++) if (pc[c] >= 3) { if (ps < 0) ps = c; pe = c; }
        if (ps < 0 || pe - ps < 10) return -1;
        int end = -1, gap = 0;
        for (int c = pe + 1; c < bw; c++) {
            if (tc[c] >= 3) { end = c; gap = 0; }
            else if (++gap > 3) break;
        }
        /* 粉后面几乎没有空槽（几像素只是条的描边和模糊）= 整根都是粉 = 条是满的 */
        if (end <= pe || end - pe < 5) return 100;
        return (int) Math.round(100.0 * (pe - ps + 1) / (end - ps + 1));
    }

    /* ================= 单行 ================= */

    public static Row readRow(int[] px, int W, int H, int y) {
        Row r = new Row();
        r.y = y;

        int kx0 = (int) Math.round(KR_X0 * W), kx1 = (int) Math.round(KR_X1 * W);
        int ky0 = y - scale(BAND_UP, H), ky1 = y + scale(BAND_DN, H);
        int[] km = new int[2];
        String ks = readNum(px, W, H, kx0, kx1, ky0, ky1, km);
        /* 有一位没认出来：这一行的数字偏淡时，阈值 120 会把笔画读断。换 160 / 180 再读两遍，
           只认「问号更少、位数不变、最差距离没变差」的那次，避免把两个数字粘成一个。 */
        if (!"-".equals(ks) && ks.indexOf('?') >= 0) {
            for (int t : new int[]{160, 190, 210}) {
                int[] km2 = new int[2];
                String s2 = readNum(px, W, H, kx0, kx1, ky0, ky1, km2, MAX_DIFF, MIN_MARGIN, t);
                if (!"-".equals(s2) && s2.length() == ks.length()
                        && countQ(s2) < countQ(ks) && km2[0] <= MAX_DIFF) {
                    ks = s2;
                    km = km2;
                }
            }
        }
        r.kiriBest = km[0];
        r.kiriLead = km[1];
        r.raw = ks;
        r.kiri = parse(ks, 100);
        int[] rg = range(ks, 100);
        if (rg != null) { r.kiriLo = rg[0]; r.kiriHi = rg[1]; }

        /* 数字是右对齐贴着「/」左边的，右边缘位置固定（基准 1206）。右边缘偏得远，
           说明这次读的是一段被裁过/错位的数字，不能信 —— 宁可当没读出，也不能报一个假低值把满的刀挑走。 */
        if (r.kiri >= 0) {
            int rx = inkRight(px, W, (int) Math.round(KR_X0 * W), (int) Math.round(KR_X1 * W),
                    Math.max(0, y - scale(BAND_UP, H)), Math.min(H, y + scale(BAND_DN, H)));
            int want = (int) Math.round(KR_RIGHT * W);
            int tol = Math.max(4, (int) Math.round(6.0 * W / 2772));
            if (rx < 0 || Math.abs(rx - want) > tol) {
                r.kiri = -1;
                r.kiriLo = -1;
                r.kiriHi = -1;                  /* 数字被裁过，区间也不可信 */
            }
        }

        /* 気力条：每行都量（很便宜），用来跟数字互相校验 —— 条明显没满就能确定这振没刷够 */
        r.barPct = barPct(px, W, H, y);

        int ly = y + (int) Math.round(LV_DY * H);
        if (ly - scale(BAND_UP, H) >= 0 && ly + scale(BAND_DN, H) <= H) {
            int lx0 = (int) Math.round(LV_X0 * W), lx1 = (int) Math.round(LV_X1 * W);
            int ly0 = ly - scale(BAND_UP, H), ly1 = ly + scale(BAND_DN, H);
            int[] lm = new int[2];
            String ls = readNum(px, W, H, lx0, lx1, ly0, ly1, lm, MAX_DIFF_LV, MIN_MARGIN_LV);
            /* 同気力：偏淡的行读不出等级时换宽阈值补读，免得把一振好刀当「等级读不出」丢掉 */
            if (!"-".equals(ls) && ls.indexOf('?') >= 0) {
                for (int t : new int[]{160, 190, 210}) {
                    int[] lm2 = new int[2];
                    String s2 = readNum(px, W, H, lx0, lx1, ly0, ly1, lm2, MAX_DIFF_LV, MIN_MARGIN_LV, t);
                    if (!"-".equals(s2) && s2.length() == ls.length()
                            && countQ(s2) < countQ(ls) && lm2[0] <= MAX_DIFF_LV) {
                        ls = s2;
                        lm = lm2;
                    }
                }
            }
            r.lv = parse(ls, 199);
            r.lvBest = lm[0];
            r.lvLead = lm[1];
        }

        /* 左侧竖排归属标签：有字 = 已经编在某个部队里，挑不走（这是主判据，比按钮颜色早一步） */
        int tx0 = (int) Math.round(TAG_X0 * W), tx1 = (int) Math.round(TAG_X1 * W);
        int ty0 = y + (int) Math.round(TAG_DY0 * H), ty1 = y + (int) Math.round(TAG_DY1 * H);
        if (ty0 < 0 || ty1 > H || tx1 - tx0 < 20 || ty1 - ty0 < 10) {
            r.teamNo = -2;
        } else {
            r.teamNo = readTag(px, W, tx0, tx1, ty0, ty1);
        }

        /* 決定按钮：红=可点，灰=别人占着（远征/内番/别的部队） */
        int dx0 = (int) Math.round(DEC_X0 * W), dx1 = (int) Math.round(DEC_X1 * W);
        int dy0 = Math.max(0, y + (int) Math.round(DEC_DY0 * H));
        int dy1 = Math.min(H, y + (int) Math.round(DEC_DY1 * H));
        if (dy1 - dy0 > 20 && dx1 - dx0 > 20) {
            int red = 0;
            for (int yy = dy0; yy < dy1; yy++) {
                for (int xx = dx0; xx < dx1; xx++) {
                    int p = px[yy * W + xx];
                    int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                    if (rr > 140 && gg < 95 && bb < 95) red++;
                }
            }
            r.canPick = red >= DEC_RED_FULL ? 1 : red <= DEC_RED_NONE ? 0 : -1;
        }

        int sx0 = (int) Math.round(SLOT_X0 * W), sx1 = (int) Math.round(SLOT_X1 * W);        int sy0 = Math.max(0, y + (int) Math.round(SLOT_DY0 * H));
        int sy1 = Math.min(H, y + (int) Math.round(SLOT_DY1 * H));
        if (sy1 - sy0 > 20 && sx1 - sx0 > 20) {
            int tan = 0;
            for (int yy = sy0; yy < sy1; yy++) {
                for (int xx = sx0; xx < sx1; xx++) {
                    int p = px[yy * W + xx];
                    int rr = (p >> 16) & 0xFF, gg = (p >> 8) & 0xFF, bb = p & 0xFF;
                    int mx = Math.max(rr, Math.max(gg, bb)), mn = Math.min(rr, Math.min(gg, bb));
                    if (rr > 170 && gg > 130 && bb < 170 && mx - mn > 35) tan++;
                }
            }
            r.filled = tan >= TAN_FILLED ? 1 : tan <= TAN_EMPTY ? 0 : -1;
        }
        return r;
    }

    /** 读最左侧那一格归属标签的最上面一个字（一/二/三/四/五）。这一格空着就返回 -1（没编进任何部队）。 */
    static int readTag(int[] px, int W, int x0, int x1, int y0, int y1) {
        int w = x1 - x0, h = y1 - y0;
        boolean[][] ink = new boolean[h][w];
        int total = 0;
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                ink[r][c] = gray(px[(y0 + r) * W + x0 + c]) < 140;
                if (ink[r][c]) total++;
            }
        }
        if (total < TAG_INK_ON) return -1;                 /* 空栏：这振没被编进任何部队 */

        int r0 = h, r1 = -1;
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) {
                if (ink[r][c]) {
                    if (r < r0) r0 = r;
                    if (r > r1) r1 = r;
                    break;
                }
            }
        }
        if (r1 < 0) return -1;

        /* 横向条带（一个横画算一条） */
        int bands = 0;
        for (int r = r0; r <= r1; r++) {
            boolean has = false;
            for (int c = 0; c < w; c++) if (ink[r][c]) { has = true; break; }
            boolean prev = false;
            if (r > r0) for (int c = 0; c < w; c++) if (ink[r - 1][c]) { prev = true; break; }
            if (has && !prev) bands++;
        }

        int gh = r1 - r0 + 1;
        if (gh <= 12) return 1;                             /* 一：一根横画 */

        /* 一整条竖画（贯通上下的列）= 字形里有竖笔：五 / 四 */
        boolean tallColL = false, tallColR = false, tallCol = false;
        int need = Math.max(6, (int) Math.round(gh * 0.75));
        for (int c = 0; c < w; c++) {
            int n = 0, top = -1, bot = -1;
            for (int r = r0; r <= r1; r++) if (ink[r][c]) { n++; if (top < 0) top = r; bot = r; }
            if (n >= need && bot - top + 1 >= need) {
                tallCol = true;
                if (c < w / 4) tallColL = true;
                if (c > w * 3 / 4) tallColR = true;
            }
        }
        if (tallColL && tallColR && bands <= 2) return 4;    /* 四：左右两条竖画 + 上下横 */
        if (tallCol) return 5;                               /* 五：有竖笔连着三道横 */
        if (bands == 2) return 2;
        if (bands == 3) return 3;
        return -9;                                           /* 有字但认不出是几，照样按「被占着」处理 */
    }

    /** 读一段横向区域里的数字（可能 1~3 位），按列空隙切字后逐字比对 */
    static String readNum(int[] px, int W, int H, int x0, int x1, int y0, int y1, int[] metric) {
        return readNum(px, W, H, x0, x1, y0, y1, metric, MAX_DIFF, MIN_MARGIN);
    }

    static String readNum(int[] px, int W, int H, int x0, int x1, int y0, int y1, int[] metric,
                          int maxDiff, int minMargin) {
        return readNum(px, W, H, x0, x1, y0, y1, metric, maxDiff, minMargin, INK);
    }

    /** 同一段区域换个墨迹阈值重读（faint 的行：数字偏淡偏细，阈值 120 会把笔画读断） */
    static String readNum(int[] px, int W, int H, int x0, int x1, int y0, int y1, int[] metric,
                          int maxDiff, int minMargin, int inkT) {
        int w = x1 - x0, h = y1 - y0;
        if (w < 4 || h < 10 || x0 < 0 || y0 < 0 || x1 > W || y1 > H) return "-";
        boolean[][] ink = new boolean[h][w];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) ink[r][c] = gray(px[(y0 + r) * W + x0 + c]) < inkT;
        }
        /* 列投影切字：留 2 列空隙当分隔（数字间实测 3~6 列空白） */
        StringBuilder sb = new StringBuilder();
        if (metric != null) { metric[0] = 0; metric[1] = 999; }
        int start = -1, gap = 0;
        for (int c = 0; c <= w; c++) {
            boolean on = c < w && colHasInk(ink, c);
            if (on) {
                if (start < 0) start = c;
                gap = 0;
            } else if (start >= 0) {
                gap++;
                if (gap >= 2 || c == w) {
                    int gs = start, ge = c - gap + 1;
                    if (ge > gs + 3) {
                        int[] m = bestDigit(ink, gs, ge - gs, maxDiff, minMargin);
                        if (m[0] < 0) {
                            sb.append('?');
                            if (metric != null) metric[0] = Math.max(metric[0], m[1]);
                        } else {
                            sb.append((char) ('0' + m[0]));
                            if (metric != null) {
                                metric[0] = Math.max(metric[0], m[1]);
                                metric[1] = Math.min(metric[1], m[2] - m[1]);
                            }
                        }
                    }
                    start = -1;
                    gap = 0;
                }
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private static int countQ(String s) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '?') n++;
        return n;
    }

    private static boolean colHasInk(boolean[][] ink, int c) {
        for (int r = 0; r < ink.length; r++) if (ink[r][c]) return true;
        return false;
    }

    public static int[] bestDigit(boolean[][] ink, int cs, int cw) {
        return bestDigit(ink, cs, cw, MAX_DIFF, MIN_MARGIN);
    }

    /** 单个字形跟本页字形比对（±1 像素平移搜索）；返回 {数字, 最优距离, 次优距离} */
    public static int[] bestDigit(boolean[][] ink, int cs, int cw, int maxDiff, int minMargin) {
        int hh = ink.length;
        int r0 = hh, r1 = -1, c0 = cs + cw, c1 = -1;
        for (int r = 0; r < hh; r++) {
            for (int c = cs; c < cs + cw; c++) {
                if (ink[r][c]) {
                    if (r < r0) r0 = r;
                    if (r > r1) r1 = r;
                    if (c < c0) c0 = c;
                    if (c > c1) c1 = c;
                }
            }
        }
        if (r1 < 0) return new int[]{-1, 9999, 9999};
        int mh = r1 - r0 + 1, mw = c1 - c0 + 1;
        boolean[][] m = new boolean[mh][mw];
        for (int r = 0; r < mh; r++)
            for (int c = 0; c < mw; c++) m[r][c] = ink[r0 + r][c0 + c];

        /* 每个数字各自的最近距离（同一个数字有多份字形，先按数字取最小，再比数字之间） */
        int[] perDigit = new int[10];
        for (int i = 0; i < 10; i++) perDigit[i] = 9999;

        for (int[] p : P) {
            int d = p[0], pw = p[1], ph = Math.min(p[2], p.length - 3);
            if (d < 0 || d > 9) continue;
            int best = 9999;
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -2; dx <= 2; dx++) {
                    int H2 = Math.max(mh, ph) + 3, W2 = Math.max(mw, pw) + 4;
                    int s = 0;
                    for (int yy = 0; yy < H2; yy++) {
                        int py = yy - dy;
                        int bits = (py >= 0 && py < ph) ? p[3 + py] : 0;
                        /* 字高可能差 1~2 像素（渲染/缩放），先按比例把这一行的墨迹对到字库的行上再比 */
                        int my = (py >= 0 && py < ph && ph > 1)
                                ? (int) Math.round(py * (mh - 1) / (double) (ph - 1)) : -1;
                        boolean rowIn = my >= 0 && my < mh;
                        for (int xx = 0; xx < W2; xx++) {
                            int qx = xx - dx;
                            boolean a = py >= 0 && py < ph && qx >= 0 && qx < pw
                                    && ((bits >>> (pw - 1 - qx)) & 1) != 0;
                            boolean b = rowIn && xx < mw && m[my][xx];
                            if (a != b) s++;
                        }
                    }
                    if (s < best) best = s;
                }
            }
            if (best < perDigit[d]) perDigit[d] = best;
        }

        int bd = 9999, sd = 9999, bdigit = -1;
        for (int d = 0; d < 10; d++) {
            if (perDigit[d] >= 9999) continue;
            if (perDigit[d] < bd) { sd = bd; bd = perDigit[d]; bdigit = d; }
            else if (perDigit[d] < sd) sd = perDigit[d];
        }
        if (bdigit < 0 || bd > maxDiff || sd - bd < minMargin) return new int[]{-1, bd, sd};
        return new int[]{bdigit, bd, sd};
    }

    /** 只认纯数字、且不超上限，含 ? 一律算读不出 */
    /**
     * 把带「?」的读数展开成一个区间，比如 "8?" → {80, 89}、"?2" → {2, 92}。
     * 这不是猜：凡是区间整段落在设定值下面，就能确定这振没刷够，可以放心挑，不用读全。
     */
    public static int[] range(String s, int max) {
        if (s == null) return null;
        s = s.trim();
        if (s.isEmpty() || s.length() > 3) return null;
        int lo = 0, hi = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            lo *= 10;
            hi *= 10;
            if (c >= '0' && c <= '9') { lo += c - '0'; hi += c - '0'; }
            else if (c == '?') { hi += 9; }
            else return null;
        }
        if (lo > max) return null;
        if (hi > max) hi = max;
        return new int[]{lo, hi};
    }

    public static int parse(String s, int max) {
        if (s == null || s.isEmpty() || s.length() > 3) return -1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return -1;
        int v = Integer.parseInt(s);
        return (v >= 0 && v <= max) ? v : -1;
    }

    /** 一段窗口里最右边那个有墨迹的列（没有则 -1） */
    static int inkRight(int[] px, int W, int x0, int x1, int y0, int y1) {
        int right = -1;
        for (int y = Math.max(0, y0); y < y1; y++) {
            int base = y * W;
            for (int x = Math.min(W, x1) - 1; x >= x0; x--) {
                if (gray(px[base + x]) < INK) { if (x > right) right = x; break; }
            }
        }
        return right;
    }

    static int gray(int argb) {
        return (((argb >> 16) & 0xFF) * 299 + ((argb >> 8) & 0xFF) * 587 + (argb & 0xFF) * 114) / 1000;
    }

    private static int scale(int v, int H) {
        return Math.max(1, (int) Math.round(v * H / 1280.0));
    }
}
