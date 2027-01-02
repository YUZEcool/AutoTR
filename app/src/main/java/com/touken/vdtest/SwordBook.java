package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * 刀名整串识别：把「刀劍男士一覽」行内那一串刀名，直接跟随版本下发的整套刀名模板比。
 *
 * 不走逐字 OCR —— 逐字在「藤四郎」系那批形近刀名（博多 / 骨喰 / 秋田 / 後藤 …）上会错字，
 * 而且刀名用字本来就只有两百多个、候选名只有一百多个，整串一次比对就是在这批候选里挑最像的，
 * 比逐字更稳、也省掉了切字那一步的不确定性。
 *
 * 模板 = 每个基础名按 3 种字号（26/30/34px）用 IPA 明朝体渲成 160x32 的归一化位图，
 * 打包在 assets/swordbook/name_tpl.png（开发者随版本下发，App 端只读不生成）。
 *
 * 判定：最高分要 ≥ MIN，且领先第二名 ≥ MARGIN，否则这一行算「未识别」，不猜。
 */
public class SwordBook {

    public static final int TW = 160, TH = 32;
    private static final int COLS = 16;
    private static final float MIN = 0.26f, MARGIN = 0.010f;

    /** 名字列在整屏里的横向占比（2772x1280 基准下 x 548..860） */
    private static final float X0 = 548f / 2772f, X1 = 860f / 2772f;
    /** 行高范围、以及顶部筛选行以下才算（2772x1280 基准下 25..42 高、y>250） */
    private static final float HR0 = 25f / 1280f, HR1 = 42f / 1280f, YMIN = 215f / 1280f;

    /** 顶部「所持刀劍 分子/分母」窗口（2772x1280 基准，右侧那颗计数） */
    private static final float HX0 = 1960f / 2772f, HX1 = 2170f / 2772f;
    private static final float HY0 = 20f / 1280f, HY1 = 80f / 1280f;

    /** 最近一次扫描读到的「所持刀劍」分子/分母；读不到就留 0，界面照旧显示「—/—」 */
    public static int lastHold = 0, lastCap = 0;

    /** 上一次扫描的诊断：检测到几段、每行的判定细节（日志用） */
    public static int lastSegs = 0;
    public static String lastDetail = "";
    /** 这一屏因为认不出名字 / 判成残渣而丢掉的段数，读全率靠它决定要不要重读 */
    public static int lastDropped = 0;

    /** 章模板边长（状態章按本体 bbox 归一化到 STAMP×STAMP 再比） */
    public static final int STAMP = 32;
    /** 「遠征」章模板；没有这份资源就一律按颜色判，不猜状态 */
    private static float[] stampEns, stampHvy;

    private static String[] names;      // 基础刀名（模板按这个顺序渲，每名 per 张）
    private static String[] tplName;    // 每张模板各自对应的刀名（长度 = 模板数）
    private static float[][] vec;
    /** 每张刀名模板按字数切成若干段后的单位向量（逐字比对用；照 MAA「先定位再识别」的思路，
        不再拿整串一次比 —— 整串比时一个字歪一点整串就废） */
    private static float[][][] segVec;
    private static int[] segK;
    private static volatile boolean loading;

    public static class Row {
        public int y0, y1;          // 这一行刀名文字在整屏里的上下边
        public String name;         // 读到的刀名；未识别为 null
        public float score, second; // 最高分与次高分（日志用）
        public int chars;           // 这一行墨迹估出来的字数

        /* 以下是数值区：没读到一律留 -1，界面照旧显示「—」，不填假数 */
        public String kd;                                   // 刀种（按刀名从刀帳表反查）
        public int lv = -1, rp = -1;                        // 刀剑 Lv / 乱舞 Lv
        public int hp = -1, hpMax = -1;                     // 生存 当前 / 上限
        public int ki = -1, kiMax = -1;                     // 気力 当前 / 上限
        public int[] v = {-1, -1, -1, -1, -1, -1, -1, -1};  // 生存 打撃 統率 機動 衝力 偵察 隠蔽 必殺
        public boolean[] full = new boolean[8];             // 属性格是否满格（游戏黄底）
        public String numDetail = "";                       // 数值识别明细（后台日志用）
        public int inj = -1;                                // 伤情：-1 没读到 / 0 良好 / 1 軽傷 / 2 中傷 / 3 重傷
        public int pol = -1;                                // 极化：-1 未知 / 0 初 / 1 極（靠絞り込み分两轮读出来）
        public float segScore = -9f;                        // 逐字通道最高分（后台日志用）
        public boolean bySeg;                               // 名字是不是逐字通道认出来的
    }

    public static boolean ready() { return vec != null && vec.length > 0; }

    /** 载入模板（第一次调用时读 assets，之后常驻内存） */
    public static synchronized void load(Context c) {
        if (ready() || loading) return;
        loading = true;
        try {
            names = readNames(c);
            readKinds(c);
            NumBook.load(c);
            NumBook2.load(c);
            loadStamp(c);
            int[] meta = readMeta(c);
            if (names == null || names.length == 0) return;
            Bitmap at;
            try (InputStream in = c.getAssets().open("swordbook/name_tpl.png")) {
                at = BitmapFactory.decodeStream(in);
            }
            if (at == null) return;

            List<float[]> out = new ArrayList<>();
            List<String> outName = new ArrayList<>();
            List<float[][]> outSeg = new ArrayList<>();
            List<Integer> outK = new ArrayList<>();
            int per = Math.max(1, meta[2] > 0 ? meta[2] : 3);   // 每个名字几张
            int i = 0;
            for (int n = 0; n < names.length; n++) {
                for (int k = 0; k < per; k++, i++) {
                    int ox = (i % COLS) * TW, oy = (i / COLS) * TH;
                    if (oy + TH > at.getHeight() || ox + TW > at.getWidth()) break;
                    float[] raw = tile(at, ox, oy);
                    float[] v = unit(raw.clone());
                    if (v == null) continue;
                    out.add(v);
                    outName.add(names[n]);
                    int kk = names[n].length();
                    outSeg.add(cuts(raw, kk));
                    outK.add(kk);
                }
            }
            at.recycle();
            vec = out.toArray(new float[0][]);
            tplName = outName.toArray(new String[0]);
            segVec = outSeg.toArray(new float[0][][]);
            segK = new int[outK.size()];
            for (int q = 0; q < segK.length; q++) segK[q] = outK.get(q);
        } catch (Throwable e) {
            vec = null;
        } finally {
            loading = false;
        }
    }

    /** 识别整屏，按自上而下顺序返回每一行；画面不像一览（读不到行）就返回空表 */
    public static List<Row> scan(Bitmap f) {
        List<Row> res = new ArrayList<>();
        if (!ready() || f == null) return res;
        int W = f.getWidth(), H = f.getHeight();
        if (W < 200 || H < 100) return res;

        int x0 = (int) (W * X0), x1 = (int) (W * X1);
        if (x1 <= x0) return res;
        int w = x1 - x0;

        /* 一次性把名字列那块转成灰度，后面按行裁 */
        float[] gray = new float[w * H];
        int[] px = new int[w];
        for (int y = 0; y < H; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                gray[y * w + x] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff)
                        + 0.114f * (p & 0xff);
            }
        }

        /* 行检测：名字列上「有墨」的行连成段，段高落在 25..42px（按屏高折算）里才算一行 */
        int hMin = Math.max(6, (int) (H * HR0)), hMax = (int) (H * HR1);
        int yMin = (int) (H * YMIN);
        int need = Math.max(4, w / 40);
        List<int[]> segs = new ArrayList<>();
        int s = -1, last = -1;
        for (int y = 0; y < H; y++) {
            int dark = 0;
            for (int x = 0; x < w; x++) if (gray[y * w + x] < 110f) dark++;
            boolean has = dark > need;
            if (has) {
                if (s < 0) s = y;
                last = y;
            } else if (s >= 0) {
                int len = last - s + 1;
                if (len >= hMin && len <= hMax && s > yMin) segs.add(new int[]{s, last});
                s = -1;
            }
        }
        if (s >= 0 && last - s + 1 >= hMin && last - s + 1 <= hMax && s > yMin) segs.add(new int[]{s, last});

        readHold(f);
        int dropped = 0;
        lastSegs = segs.size();
        lastSegTops = new int[segs.size()];
        for (int i = 0; i < segs.size(); i++) lastSegTops[i] = segs.get(i)[0];
        StringBuilder det = new StringBuilder();
        /* 行距过滤：真行之间固定隔一行高（约 174px），紧贴着上一行的段是表格残渣，直接跳过 */
        int minGap = (int) (H * 120f / 1280f);
        int lastY = -1;
        String lastUnnamed = "";
        for (int[] sg : segs) {
            boolean near = lastY >= 0 && sg[0] - lastY < minGap;
            Row r = oneRow(gray, w, H, x0, sg[0] - 6, sg[1] + 8);
            if (r != null) {
                fillNums(f, sg[0], r);
                /* The name strip sometimes lands on a stray ink block a few tens of pixels off the
                   real row. Every numeric window is anchored to that segment top, so the whole row
                   comes out as 1-digit garbage. When the first pass looks broken, search a small
                   vertical offset and retake the row from the corrected anchor. */
                if (suspect(r)) {
                    int off = bestOff(f, sg[0], H);
                    if (off != 0) {
                        int s0 = sg[0] + off;
                        Row r2 = oneRow(gray, w, H, x0, s0 - 6, sg[1] + off + 8);
                        Row cand = (r2 != null) ? r2 : r;
                        fillNums(f, s0, cand);
                        if (!suspect(cand)) r = cand;
                        else fillNums(f, sg[0], r);
                        det.append(" 校正").append(off);
                    }
                }
                if (r.name == null) {
                    /* 名字认不出也要留这一行：整行丢掉的话整册数量永远凑不齐（380 只能读到 200 出头）。
                       界面把它显示成「未识别」，等字库补上再认；只有和上一行数值完全一样才当重复丢掉。 */
                    String sig0 = r.numDetail == null ? "" : r.numDetail;
                    if (sig0.equals(lastUnnamed)) {
                        dropped++;
                        det.append(" | y").append(sg[0]).append("-").append(sg[1])
                                .append(" 未识别且与上一行重复，丢弃");
                        lastY = sg[0];
                        continue;
                    }
                    lastUnnamed = sig0;
                    r.kd = "";
                    lastY = sg[0];
                    res.add(r);
                    det.append(" | y").append(sg[0]).append("-").append(sg[1])
                            .append(" 未识别（保留占位）").append(" 值[").append(r.numDetail).append("]");
                    continue;
                }
                if (near && !res.isEmpty()) {
                    Row up = res.get(res.size() - 1);
                    if (r.name.equals(up.name) && r.numDetail.equals(up.numDetail)) {
                        dropped++;
                        det.append(" | y").append(sg[0]).append("-").append(sg[1])
                                .append(" 行距过近且与上一行重复，丢弃");
                        lastY = sg[0];
                        continue;
                    }
                }
                if (near) det.append(" | y").append(sg[0]).append("-").append(sg[1]).append(" 行距过近但内容不同，保留");
                boolean bad = badRow(r);
                if (bad && r.name == null) {
                    dropped++;
                    det.append(" | y").append(sg[0]).append("-").append(sg[1])
                            .append(" 数值不合理且名字未识别，丢弃 值[").append(r.numDetail).append(']');
                    lastY = sg[0];
                    continue;
                }
                if (bad) {
                    det.append(" | y").append(sg[0]).append("-").append(sg[1]).append(" 属性过半是个位数，数值作废");
                    clearNums(r);
                } else {
                    /* 个别格子读成个位数就废掉那一格，其余保留 */
                    for (int i = 0; i < 8; i++) if (r.v[i] >= 0 && r.v[i] <= 9) r.v[i] = -1;
                }
                r.kd = kindOf(r.name);
                lastY = sg[0];
                res.add(r);
                det.append(" | y").append(sg[0]).append("-").append(sg[1])
                        .append(" 字").append(r.chars)
                        .append(" 分").append(fmt(r.score)).append("/").append(fmt(r.second))
                        .append(" → ").append(r.name == null ? "未识别" : r.name)
                        .append(r.bySeg ? "（逐字通道）" : "")
                        .append(" 值[").append(r.numDetail).append("]");
            } else {
                det.append(" | y").append(sg[0]).append("-").append(sg[1]).append(" 太窄/无墨，跳过");
            }
        }
        lastDropped = dropped;
        lastDetail = "屏 " + W + "x" + H + "  名字列 x" + x0 + "~" + x1
                + "  段数 " + segs.size() + det;
        return res;
    }

    /** 读一行：裁名字带 → 墨迹框 → 缩成 160x32 → 跟全部模板比 */
    private static Row oneRow(float[] gray, int w, int H, int xOff, int y0, int y1) {
        if (y0 < 0) y0 = 0;
        if (y1 >= H) y1 = H - 1;
        int h = y1 - y0 + 1;
        if (h < 8 || w < 20) return null;

        float min = 255f, max = 0f;
        for (int y = y0; y <= y1; y++) {
            for (int x = 0; x < w; x++) {
                float g = gray[y * w + x];
                if (g < min) min = g;
                if (g > max) max = g;
            }
        }
        if (max - min < 25f) return null;
        float th = min + (max - min) * 0.45f;

        int ix0 = w, ix1 = -1, iy0 = h, iy1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (gray[(y0 + y) * w + x] < th) {
                    if (x < ix0) ix0 = x;
                    if (x > ix1) ix1 = x;
                    if (y < iy0) iy0 = y;
                    if (y > iy1) iy1 = y;
                }
            }
        }
        if (ix1 <= ix0 || iy1 <= iy0) return null;
        int bw = ix1 - ix0 + 1, bh = iy1 - iy0 + 1;
        /* 底部被屏边切一半的那一行不读（字只有上半截，读出来必错），留到下一屏 */
        if (bh < H * 0.018f) return null;

        /* 双线性把墨迹框拉成 TW×TH，笔画取亮（跟模板同向） */
        float[] q = new float[TW * TH];
        for (int gy = 0; gy < TH; gy++) {
            float sy = iy0 + (gy + 0.5f) * bh / TH - 0.5f;
            int ay = (int) Math.floor(sy);
            float dy = sy - ay;
            int y_a = clamp(ay, 0, h - 1), y_b = clamp(ay + 1, 0, h - 1);
            for (int gx = 0; gx < TW; gx++) {
                float sx = ix0 + (gx + 0.5f) * bw / TW - 0.5f;
                int axx = (int) Math.floor(sx);
                float dx = sx - axx;
                int x_a = clamp(axx, 0, w - 1), x_b = clamp(axx + 1, 0, w - 1);
                float g00 = gray[(y0 + y_a) * w + x_a], g10 = gray[(y0 + y_a) * w + x_b];
                float g01 = gray[(y0 + y_b) * w + x_a], g11 = gray[(y0 + y_b) * w + x_b];
                float g = (g00 * (1 - dx) + g10 * dx) * (1 - dy) + (g01 * (1 - dx) + g11 * dx) * dy;
                q[gy * TW + gx] = 255f - g;
            }
        }
        float[] qv = unit(q);
        if (qv == null) return null;

        Row r = new Row();
        r.y0 = y0; r.y1 = y1;
        r.chars = Math.max(1, Math.min(9, Math.round(bw / (float) bh)));

        /* 按「名字」归并打分：同一个刀名的几种字号只算一个候选，避免自己压自己 */
        float[] top = new float[2];
        int bi = match(qv, top);
        r.score = top[0];
        r.second = top[1];
        r.name = (bi >= 0 && top[0] >= MIN && top[0] - top[1] >= MARGIN) ? names[bi] : null;

        /* 逐字通道：整串没认出来、或认得太勉强时，按这一行的字数切段再比一次。
           要求它比整串分高出 0.04 以上、且自己也有把握（>=0.55）、且领先次高足够多，才改用它。 */
        float[] top2 = new float[2];
        int bi2 = matchSeg(q, r.chars, top2);
        r.segScore = top2[0];
        if (bi2 >= 0 && top2[0] >= 0.55f && top2[0] - top2[1] >= MARGIN
                && top2[0] >= top[0] + 0.04f) {
            r.name = names[bi2];
            r.score = top2[0];
            r.second = top2[1];
            r.bySeg = true;
        }
        return r;
    }

    /* ===== 数值区：坐标一律按 2772x1280 基准写比例，跟名字列同一套换算 ===== */

    /** 属性表 9 条竖线（2772x1280 基准），相邻两条之间就是一格 */
    private static final float[] AX = {1179f, 1276f, 1374f, 1472f, 1569f, 1667f, 1765f, 1863f, 1961f};
    /** 伤情章窗口（相对名字段顶，2772x1280 基准下 x845..945、y -107..-21） */
    private static final float IX0 = 845f / 2772f, IX1 = 945f / 2772f;
    private static final float IY0 = -107f / 1280f, IY1 = -21f / 1280f;

    /** 属性数值带相对名字段顶的上下偏移 */
    private static final float AT0 = -32f, AT1 = 45f;
    /** 左侧四行小字（刀剑 Lv / 乱舞 Lv / 生存 / 気力）的 x 窗口与 y 偏移：右界都取数字右侧空白前 */
    private static final float LX0 = 1032f, LX1 = 1160f;
    private static final float[] SX = {1090f, 1110f, 1032f, 1032f};
    /* 四条小字相对「名字段顶」的位置（真机实测：Lv 在段顶下方 107~83px，乱舞 69~45，生存 31~5，気力 +8~+33）。
       窗口高约 30px、行距 38px，上下各留 3px，既不会读到邻行的半个字，也不会把自己切掉一截。 */
    private static final float[] SY0 = {-110f, -72f, -34f, 5f};
    private static final float[] SY1 = {-76f, -38f, 0f, 39f};

    /** 一行里把 Lv / 乱舞 / 生存 / 気力 与八格属性全读掉，读不到的留 -1 */
    /**
     一条小字读不到就自己上下试几像素。kind：0=Lv(1..199) 1=乱舞(1..10) 2=生存(a/b,b<=300) 3=气力(a/b,b<=100)。
     带值域校验，所以试的时候不会把上一行/下一行的数字认成熟。
     */
    private static String numTyped(Bitmap f, int seg0, int H, float bx0, float bx1, float by0, float by1, int kind) {
        int[] dys = {0, -8, 8, -16, 16, -24, 24, -33, 33};
        for (int d : dys) {
            String s = numAt(f, seg0 + d, H, bx0, bx1, by0, by1);
            if (okVal(s, kind)) return s;
        }
        return null;
    }

    private static boolean okVal(String s, int kind) {
        if (s == null) return false;
        if (kind == 0 || kind == 1) {
            int v = val(s);
            return kind == 0 ? (v >= 1 && v <= 199) : (v >= 1 && v <= 10);
        }
        int[] a = pair(s);
        int cap = kind == 2 ? 300 : 100;
        return a[0] >= 0 && a[1] >= a[0] && a[1] >= 12 && a[1] <= cap;
    }

    /** 拿「生存 当前/上限」这格搜纵向偏移：读得到、a<=b、b 在 12..300 之间就算找准了 */
    private static int bestDy(Bitmap f, int seg0, int H) {
        int[] cand = {0, -3, 3, -6, 6, -9, 9, -12, 12, -15, 15};
        for (int dy : cand) {
            if (okVal(numAt(f, seg0 + dy, H, SX[2], LX1, SY0[2], SY1[2]), 2)) return dy;
            if (okVal(numAt(f, seg0 + dy, H, SX[3], LX1, SY0[3], SY1[3]), 3)) return dy;
            if (okVal(numAt(f, seg0 + dy, H, SX[1], LX1, SY0[1], SY1[1]), 1)) return dy;
        }
        return 0;
    }

    private static void fillNums(Bitmap f, int seg0, Row r) {
        if (!NumBook2.ready()) { r.numDetail = "数字模板没载入"; return; }
        int W = f.getWidth(), H = f.getHeight();
        seg0 += bestDy(f, seg0, H);
        /* 四条小字各自单独微调：整行锚点是对的，但这一条自己的位置可能差几像素，
           以前一条读空就一直是「—」（极化刀 Lv 一直读不出来就是这个原因）。 */
        String lv = numTyped(f, seg0, H, SX[0], LX1, SY0[0], SY1[0], 0);
        String rp = numTyped(f, seg0, H, SX[1], LX1, SY0[1], SY1[1], 1);
        String hp = numTyped(f, seg0, H, SX[2], LX1, SY0[2], SY1[2], 2);
        String ki = numTyped(f, seg0, H, SX[3], LX1, SY0[3], SY1[3], 3);
        r.lv = val(lv);
        r.rp = val(rp);
        int[] a = pair(hp);
        r.hp = a[0]; r.hpMax = a[1];
        int[] b = pair(ki);
        r.ki = b[0]; r.kiMax = b[1];

        StringBuilder sb = new StringBuilder();
        sb.append("Lv").append(nz(lv)).append(" 乱").append(nz(rp))
                .append(" 生").append(nz(hp)).append(" 気").append(nz(ki));
        int inset = (int) Math.round(W * 6f / 2772f);
        int gy0 = seg0 + (int) Math.round(AT0 * H / 1280f);
        int gy1 = seg0 + (int) Math.round(AT1 * H / 1280f);
        for (int i = 0; i < 8; i++) {
            int gx0 = (int) Math.round(W * AX[i] / 2772f) + inset;
            int gx1 = (int) Math.round(W * AX[i + 1] / 2772f) - inset;
            String s = NumBook2.cell(f, gx0, gy0, gx1, gy1);
            if (val(s) < 0) {
                /* 单格读不到：这一格自己再上下试几像素（整行锚点是对的，但格子边界可能差一两像素） */
                for (int d : new int[]{-4, 4, -7, 7}) {
                    String s2 = NumBook2.cell(f, gx0, gy0 + d, gx1, gy1 + d);
                    if (val(s2) >= 0) { s = s2; break; }
                }
            }
            r.v[i] = val(s);
            /* 满格黄底暂不打标：游戏数值栏本身就是统一米黄底、个别格才是白的，靠底色判满会错标 */
            sb.append(' ').append(nz(s));
        }
        int rawInj = readInj(f, seg0);
        r.inj = injFix(r, rawInj);
        sb.append(" 傷").append(r.inj < 0 ? "-" : "" + r.inj)
          .append(r.inj == rawInj ? "" : "(生" + r.hp + "/" + r.hpMax + "纠" + rawInj + ")");
        /* 遠征隊可以带着軽傷/中傷出门，生存不是一定满，后台记下来备查 */
        if (r.inj == 4 && r.hp > 0 && r.hpMax > 0 && r.hp < r.hpMax)
            sb.append("(遠征带伤").append(r.hp).append("/").append(r.hpMax).append(")");
        r.numDetail = sb.toString();
    }

    /**
     * 用生存数值给伤情章兜底。章偶尔会认错——最典型的就是满血 60/60 却判成「重傷」，
     * 那会让刷图任务一辈子不敢出陣。游戏里伤情档位是按生存比例硬定的（WIKIWIKI 战斗页）：
     * 90% 以上无章、65%~90% 軽傷、31%~65% 中傷、31% 未満 重傷；满血必是良好。
     * 拿这条规则和章结果对一遍，差两档以上以数值为准，差一档内取重的，遠征章保留。
     */
    private static int injFix(Row r, int raw) {
        if (raw == 4) return 4;                  /* 遠征是状態章，数值永远满，只能靠章认 */
        if (r.hpMax < 10 || r.hp <= 0 || r.hp > r.hpMax) return raw;   /* 数值没读全就信章 */
        if (r.hp == r.hpMax) {
            if (raw == 3) return 4;              /* 满血却盖着红章 → 只能是遠征，血满不会是重傷 */
            return 0;                            /* 其余满血只有良好这一种可能 */
        }
        float ratio = r.hp / (float) r.hpMax;
        int byHp;
        if (ratio >= 0.90f) byHp = 0;            /* 90% 以上：无章区（かすり傷） */
        else if (ratio >= 0.65f) byHp = 1;       /* 65%~90%：軽傷 */
        else if (ratio >= 0.31f) byHp = 2;       /* 31%~65%：中傷 */
        else byHp = 3;                            /* 31% 未満：重傷 */
        if (raw < 0) return byHp;
        if (Math.abs(raw - byHp) >= 2) return byHp;   /* 差两档以上说明章认错了 */
        return Math.max(raw, byHp);                    /* 差一档内取重的，安全优先 */
    }

    /**
     * 伤情：游戏在名字卡右上角盖一枚章，黄=軽傷、橙=中傷、红=重傷，没有章就是良好。
     * 章的位置跟着名字段走，所以窗口取相对名字段顶的固定偏移。占比不够清楚就当没读到，不猜。
     */
    private static int readInj(Bitmap f, int seg0) {
        int W = f.getWidth(), H = f.getHeight();
        int x0 = Math.round(W * IX0), x1 = Math.round(W * IX1);
        int y0 = seg0 + Math.round(H * IY0), y1 = seg0 + Math.round(H * IY1);
        if (x1 - x0 < 8 || y1 - y0 < 8 || y0 < 0 || y1 > H) return -1;
        int w = x1 - x0;
        int[] px = new int[w];
        int yel = 0, ora = 0, red = 0, blu = 0, all = 0;
        for (int y = y0; y < y1; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                if (r > 200 && g > 160 && b < 130) yel++;
                else if (r > 195 && g >= 110 && g <= 160 && b < 120) ora++;
                else if (r > 175 && g < 110 && b < 110) red++;
                else if (b > 150 && r < 140) blu++;
                all++;
            }
        }
        if (all <= 0) return -1;
        float thr = all * 0.30f;
        if (yel > thr) return 1;                       /* 黄：軽傷 */
        if (ora > thr) return 2;                       /* 橙：中傷 */
        /* 蓝：修行中。修行归来数值就是满的，直接当良好，不占伤情那几档 */
        if (blu > all * 0.10f) return 0;
        if (red > thr) {                               /* 红章有两种：遠征（状態）和重傷 */
            float[] q = stampVec(f, x0, x1, y0, y1, 3);
            if (q != null) {
                float de = stampEns == null ? -1 : dot(q, stampEns);
                float dh = stampHvy == null ? -1 : dot(q, stampHvy);
                if (de >= 0.65f && de > dh) return 4;  /* 遠征：状態，不是伤情 */
                if (dh >= 0.65f && dh >= de) return 3; /* 重傷 */
            }
            return 3;                                  /* 认不出就按重傷，安全优先 */
        }
        return 0;
    }

    /** 章本体：按章色 mask 求 bbox，再双线性缩成 STAMP×STAMP 灰度单位向量 */
    private static float[] stampVec(Bitmap f, int x0, int x1, int y0, int y1, int kind) {
        int w = x1 - x0, h = y1 - y0;
        if (w < 8 || h < 8) return null;
        int[] px = new int[w];
        int[][] gray = new int[h][w];
        int my0 = h, my1 = -1, mx0 = w, mx1 = -1;
        for (int y = 0; y < h; y++) {
            f.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                boolean on = kind == 1 ? (r > 200 && g > 160 && b < 130)
                        : kind == 2 ? (r > 195 && g >= 110 && g <= 160 && b < 120)
                        : (r > 175 && g < 110 && b < 110);
                if (on) {
                    if (y < my0) my0 = y;
                    if (y > my1) my1 = y;
                    if (x < mx0) mx0 = x;
                    if (x > mx1) mx1 = x;
                }
                gray[y][x] = (77 * r + 150 * g + 29 * b) >> 8;
            }
        }
        if (my1 < 0 || mx1 < 0) return null;
        int bw = mx1 - mx0 + 1, bh = my1 - my0 + 1;
        if (bw < 8 || bh < 8) return null;
        float[] q = new float[STAMP * STAMP];
        for (int gy = 0; gy < STAMP; gy++) {
            float sy = my0 + (gy + 0.5f) * bh / STAMP - 0.5f;
            int ay = (int) Math.floor(sy);
            float dy = sy - ay;
            int ya = clamp(ay, 0, h - 1), yb = clamp(ay + 1, 0, h - 1);
            for (int gx = 0; gx < STAMP; gx++) {
                float sx = mx0 + (gx + 0.5f) * bw / STAMP - 0.5f;
                int ax = (int) Math.floor(sx);
                float dx = sx - ax;
                int xa = clamp(ax, 0, w - 1), xb = clamp(ax + 1, 0, w - 1);
                float v00 = gray[ya][xa], v10 = gray[ya][xb];
                float v01 = gray[yb][xa], v11 = gray[yb][xb];
                q[gy * STAMP + gx] = (v00 * (1 - dx) + v10 * dx) * (1 - dy)
                        + (v01 * (1 - dx) + v11 * dx) * dy;
            }
        }
        return unit(q);
    }

    private static float dot(float[] a, float[] b) {
        float s = 0;
        for (int i = 0; i < a.length && i < b.length; i++) s += a[i] * b[i];
        return s;
    }

    /** 两枚红章模板：遠征 / 重傷，都是开发者随版本下发的 32×32 灰度小图，没带就跳过 */
    private static void loadStamp(Context c) {
        stampEns = loadStamp(c, "swordbook/stamp_ens.png");
        stampHvy = loadStamp(c, "swordbook/stamp_hvy.png");
    }

    private static float[] loadStamp(Context c, String path) {
        try (InputStream in = c.getAssets().open(path)) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) return null;
            if (b.getWidth() != STAMP || b.getHeight() != STAMP) { b.recycle(); return null; }
            float[] v = new float[STAMP * STAMP];
            int[] row = new int[STAMP];
            for (int y = 0; y < STAMP; y++) {
                b.getPixels(row, 0, STAMP, 0, y, STAMP, 1);
                for (int x = 0; x < STAMP; x++) {
                    int p = row[x];
                    v[y * STAMP + x] = (77 * ((p >> 16) & 0xff) + 150 * ((p >> 8) & 0xff)
                            + 29 * (p & 0xff)) >> 8;
                }
            }
            b.recycle();
            return unit(v);
        } catch (Throwable ignored) { return null; }
    }

    /**
     只看属性那八格（生存 打撃 統率 機動 衝力 偵察 隠蔽 必殺）：刀剑不可能八项大半是个位数，
     出现这种情况就说明属性行的锚点歪了、切字切碎了，这一行数值一律不认。
     等级 / 乱舞 / 气力不参与判断——乱舞本来就是 1..10 的个位数，不能拿个位数去否它。
     */
    private static boolean badRow(Row r) {
        int got = 0, small = 0;
        for (int i = 0; i < 8; i++) {
            if (r.v[i] >= 0) { got++; if (r.v[i] <= 9) small++; }
        }
        /* 过半是个位数才算整行读错；只是有几格没读到，不该把整行数值全废掉，
           那样卡片上会全变成「—」（508 那轮就是这样）。 */
        return small >= 5;
    }

    /** 数值判成不可信时清空，界面照旧显示「—」，绝不显示假数 */
    private static void clearNums(Row r) {
        r.lv = r.rp = r.hp = r.hpMax = r.ki = r.kiMax = r.inj = -1;
        for (int i = 0; i < 8; i++) { r.v[i] = -1; r.full[i] = false; }
        r.numDetail = "数值不合理已作废";
    }

    private static boolean suspect(Row r) {
        int good = 0;
        for (int i = 0; i < 8; i++) if (r.v[i] >= 10) good++;
        return good < 5 || r.lv < 0 || r.rp < 0 || r.name == null;
    }

    /** Score how well the stat grid reads with its top anchored at s0 (higher = better alignment). */
    private static int offScore(Bitmap f, int s0, int H) {
        int W = f.getWidth();
        int gy0 = s0 + (int) Math.round(AT0 * H / 1280f);
        int gy1 = s0 + (int) Math.round(AT1 * H / 1280f);
        int inset = (int) Math.round(W * 6f / 2772f);
        int score = 0;
        for (int i = 0; i <= 6; i += 2) {
            int gx0 = (int) Math.round(W * AX[i] / 2772f) + inset;
            int gx1 = (int) Math.round(W * AX[i + 1] / 2772f) - inset;
            int v = val(NumBook2.cell(f, gx0, gy0, gx1, gy1));
            score += v >= 100 ? 3 : (v >= 10 ? 2 : (v >= 0 ? 1 : 0));
        }
        return score;
    }

    /** Best vertical offset for a broken row within +-64px; 0 means the original anchor was fine. */
    private static int bestOff(Bitmap f, int seg0, int H) {
        int base = offScore(f, seg0, H);
        int best = 0, bestScore = base;
        for (int off = -64; off <= 64; off += 16) {
            if (off == 0) continue;
            int s = offScore(f, seg0 + off, H);
            if (s > bestScore) { bestScore = s; best = off; }
        }
        return bestScore > base ? best : 0;
    }

    private static String numAt(Bitmap f, int seg0, int H, float bx0, float bx1, float by0, float by1) {        int W = f.getWidth();
        int x0 = Math.round(W * bx0 / 2772f), x1 = Math.round(W * bx1 / 2772f);
        int y0 = seg0 + Math.round(H * by0 / 1280f), y1 = seg0 + Math.round(H * by1 / 1280f);
        return NumBook2.tail(f, x0, y0, x1, y1);
    }

    /** 游戏里「已填满」那格是黄底、未满白底：数格内偏黄像素占多大比例，不看单点 */
    private static boolean yellow(Bitmap f, int x0, int x1, int y0, int y1) {
        int w = x1 - x0, h = y1 - y0;
        if (w < 12 || h < 12) return false;
        int W = f.getWidth(), H = f.getHeight();
        int[] px = new int[w];
        int hit = 0, all = 0;
        for (int y = y0 + h / 6; y < y1 - h / 6 && y < H; y++) {
            if (y < 0) continue;
            f.getPixels(px, 0, w, x0, y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                int r = (p >> 16) & 0xff, g = (p >> 8) & 0xff, b = p & 0xff;
                if (r > 195 && g > 165 && b < 215 && r - b > 25) hit++;
                all++;
            }
        }
        return all > 0 && hit > all * 0.45f;
    }

    /** 数字串转整数，读不到 / 位数离谱一律 -1 */
    private static int val(String s) {
        if (s == null) return -1;
        StringBuilder d = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') d.append(c);
        }
        if (d.length() == 0 || d.length() > 4) return -1;
        try {
            return Integer.parseInt(d.toString());
        } catch (Throwable t) {
            return -1;
        }
    }

    /** 「68/68」拆成 当前 / 上限 */
    private static int[] pair(String s) {
        if (s == null) return new int[]{-1, -1};
        int p = s.indexOf('/');
        if (p < 0) return new int[]{val(s), -1};
        return new int[]{val(s.substring(0, p)), val(s.substring(p + 1))};
    }

    private static String nz(String s) { return s == null ? "-" : s; }

    /** 刀名 → 刀种（刀帳表第 3 列） */
    private static final java.util.HashMap<String, String> KIND = new java.util.HashMap<>();

    private static void readKinds(Context c) {
        if (!KIND.isEmpty()) return;
        try (InputStream in = c.getAssets().open("swordbook/list.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] p = line.split("\t");
                if (p.length < 3) continue;
                String nm = p[1].replace("・極", "").replace(" ", "");
                if (!nm.isEmpty() && !KIND.containsKey(nm)) KIND.put(nm, p[2]);
            }
        } catch (Throwable ignored) {
        }
    }

    /** 读顶部「所持刀劍 a/b」：只有 b>0 且 a<=b 才认，读歪了一律当没读到 */
    /**
     * 读一览右侧那条滚动条：返回 0~1 的进度（0=在列表最顶、1=到底），读不到返回 -1。
     * 轨道是深灰竖条（灰度 ~115），滑块是浅灰（~243、且不带米色偏色，整体是中性的），
     * 两者的色差很稳定，比按行的 y 位置推算进度可靠得多 —— 行距固定时位移是有歧义的。
     */
    public static float scrollP(Bitmap f) {
        if (f == null) return -1f;
        int W = f.getWidth(), H = f.getHeight();
        /* 先在这一竖条里找出「深色行最多」的那一列当轨道中心：卡片的右边框、列表的白边
           也是中性浅色，只有轨道是深灰，按列计数就能把它单独拎出来，不怕整体左右偏几像素。 */
        int sx0 = Math.round(W * 0.87f), sx1 = Math.round(W * 0.93f);
        int y0 = Math.round(H * 0.17f), y1 = Math.round(H * 0.965f);
        int sw = sx1 - sx0;
        if (sw < 8 || y1 - y0 < H * 0.5f) return -1f;
        int[] cnt = new int[sw];
        int[] px = new int[sw];
        for (int y = y0; y <= y1; y++) {
            f.getPixels(px, 0, sw, sx0, y, sw, 1);
            for (int i = 0; i < sw; i++) {
                int c = px[i];
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                if (g < 175 && Math.abs(r - b) < 8) cnt[i]++;
            }
        }
        /* 轨道是 16px 宽的一整条，卡片右边框只有 1~2px —— 按「最宽的连续深色列段」取中心，
           单像素的边框线就被自然排掉了。 */
        int minN = Math.round((y1 - y0) * 0.4f);
        int bestI = -1, bestW = 0, run = -1;
        for (int i = 0; i <= sw; i++) {
            boolean on = i < sw && cnt[i] >= minN;
            if (on) {
                if (run < 0) run = i;
            } else if (run >= 0) {
                int wRun = i - run;
                if (wRun > bestW) { bestW = wRun; bestI = run + wRun / 2; }
                run = -1;
            }
        }
        if (bestI < 0 || bestW < Math.max(6, Math.round(W * 0.002f))) return -1f;
        int cx = sx0 + bestI;
        int x0 = cx - 4, x1 = cx + 4;
        int w = x1 - x0;
        int tTop = -1, tBot = -1;
        for (int y = y0; y <= y1; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            boolean dark = false;
            for (int i = 0; i < w; i++) {
                int c = px[i];
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                if (g < 175 && Math.abs(r - b) < 8) { dark = true; break; }
            }
            if (dark) {
                if (tTop < 0) tTop = y;
                tBot = y;
            }
        }
        if (tTop < 0 || tBot - tTop < H * 0.4f) return -1f;
        /* 轨道里的浅灰段就是滑块（顶部时贴顶、到底时贴底） */
        int hTop = -1, hBot = -1;
        for (int y = tTop; y <= tBot; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            boolean light = false;
            for (int i = 0; i < w; i++) {
                int c = px[i];
                int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                if (g > 180 && g < 252 && Math.abs(r - b) < 8) { light = true; break; }
            }
            if (light) {
                if (hTop < 0) hTop = y;
                hBot = y;
            }
        }
        if (hTop < 0 || hBot - hTop < 20) return -1f;
        float span = tBot - tTop - (hBot - hTop);
        if (span < 8f) return -1f;
        float p = (hTop - tTop) / span;
        if (p < 0f) p = 0f;
        if (p > 1f) p = 1f;
        lastScrollP = p;
        return p;
    }

    /** 最近一次读到的滚动条进度（0~1，-1 表示没读到） */
    public static float lastScrollP = -1f;

    /** 读顶部「所持刀劍 a/b」；顺带当「现在是不是站在一览页」的判据（读到 a>0 就是） */
    public static void readHold(Bitmap f) {
        lastHold = 0;
        lastCap = 0;
        if (!NumBook2.ready()) return;
        int W = f.getWidth(), H = f.getHeight();
        String s = NumBook2.tail(f, Math.round(W * HX0), Math.round(H * HY0),
                Math.round(W * HX1), Math.round(H * HY1));
        if (s == null) return;
        int p = s.indexOf('/');
        if (p < 0) return;
        String sa = s.substring(0, p);
        int a = val(sa), b = val(s.substring(p + 1));
        /* 标签边框偶尔混进窗口，被当成「1」读成 11380/380 —— 前面那几位是噪声，按后缀裁掉 */
        while (a > b && b >= 0 && sa.length() > 1) {
            sa = sa.substring(1);
            a = val(sa);
        }
        if (b > 0 && a >= 0 && a <= b) {
            lastHold = a;
            lastCap = b;
        }
    }

    /** 只做灰度行检测、不做 OCR，返回名字段顶的行位置；给「列表停没停」当判据 */
    public static int[] segTops(Bitmap f) {
        if (f == null) return new int[0];
        int W = f.getWidth(), H = f.getHeight();
        int x0 = (int) (W * X0), x1 = (int) (W * X1);
        if (x1 <= x0) return new int[0];
        int w = x1 - x0;
        int hMin = Math.max(6, (int) (H * HR0)), hMax = (int) (H * HR1);
        int yMin = (int) (H * YMIN);
        int need = Math.max(4, w / 40);
        int[] px = new int[w];
        java.util.List<Integer> tops = new java.util.ArrayList<>();
        int s = -1, last = -1;
        for (int y = 0; y < H; y++) {
            f.getPixels(px, 0, w, x0, y, w, 1);
            int dark = 0;
            for (int x = 0; x < w; x++) {
                int p = px[x];
                int g = (77 * ((p >> 16) & 0xff) + 150 * ((p >> 8) & 0xff) + 29 * (p & 0xff)) >> 8;
                if (g < 110) dark++;
            }
            if (dark > need) {
                if (s < 0) s = y;
                last = y;
            } else if (s >= 0) {
                int len = last - s + 1;
                if (len >= hMin && len <= hMax && s > yMin) tops.add(s);
                s = -1;
            }
        }
        if (s >= 0 && last - s + 1 >= hMin && last - s + 1 <= hMax && s > yMin) tops.add(s);
        int[] out = new int[tops.size()];
        for (int i = 0; i < out.length; i++) out[i] = tops.get(i);
        return out;
    }

    /** 上一屏读到的段顶，scanAll 用它判「滑动到底没」 */
    public static int[] lastSegTops = new int[0];

    private static String kindOf(String name) {
        if (name == null) return null;
        return KIND.get(name);
    }

    /** 把一张 160x32 的灰度块按字数 k 横切成 k 段，每段各自归一化 */
    private static float[][] cuts(float[] raw, int k) {
        if (k < 1 || k > 8) return null;
        int w = TW / k;
        if (w < 8) return null;
        float[][] out = new float[k][];
        for (int i = 0; i < k; i++) {
            int x0 = i * w, x1 = (i == k - 1) ? TW : x0 + w;
            int ww = x1 - x0;
            float[] v = new float[ww * TH];
            for (int y = 0; y < TH; y++) {
                for (int x = x0; x < x1; x++) v[y * ww + (x - x0)] = raw[y * TW + x];
            }
            float[] u = unit(v);
            if (u == null) return null;
            out[i] = u;
        }
        return out;
    }

    /**
     逐字比对：把这一行按字数 k 切段，跟模板同样切段后逐段算相似度取平均。
     整串比是「一个字歪整串废」，逐字比只废那一个字，剩下的还能救回来。
     */
    private static int matchSeg(float[] raw, int k, float[] out) {
        if (segVec == null || k < 1 || k > 8) return -1;
        float[][] qs = cuts(raw, k);
        if (qs == null) return -1;
        int m = names.length;
        float[] bestPer = new float[m];
        java.util.Arrays.fill(bestPer, -9f);
        for (int i = 0; i < vec.length && i < segVec.length; i++) {
            if (segK == null || segK[i] != k || segVec[i] == null) continue;
            float sum = 0;
            float[][] ts = segVec[i];
            for (int j = 0; j < k; j++) {
                float[] t = ts[j], q = qs[j];
                if (t == null || t.length != q.length) { sum = -9f; break; }
                float dot = 0;
                for (int z = 0; z < t.length; z++) dot += t[z] * q[z];
                sum += dot;
            }
            if (sum < -8f) continue;
            float sc = sum / k;
            int ni = nameIndex(i);
            if (sc > bestPer[ni]) bestPer[ni] = sc;
        }
        int bi = 0;
        float b1 = -9f, b2 = -9f;
        for (int i = 0; i < m; i++) {
            float v = bestPer[i];
            if (v > b1) { b2 = b1; b1 = v; bi = i; }
            else if (v > b2) { b2 = v; }
        }
        out[0] = b1;
        out[1] = b2;
        return b1 > -8f ? bi : -1;
    }

    /** 跟全部模板比一遍，按名字归并后返回最高分的名字下标，out[0]=最高分 out[1]=次高（不同名字） */
    private static int match(float[] qv, float[] out) {
        int m = names.length;
        float[] bestPer = new float[m];
        java.util.Arrays.fill(bestPer, -9f);
        for (int i = 0; i < vec.length; i++) {
            float[] t = vec[i];
            float dot = 0;
            for (int k = 0; k < qv.length; k++) dot += t[k] * qv[k];
            int ni = nameIndex(i);
            if (dot > bestPer[ni]) bestPer[ni] = dot;
        }
        int bi = 0;
        float b1 = -9f, b2 = -9f;
        for (int i = 0; i < m; i++) {
            float v = bestPer[i];
            if (v > b1) {
                b2 = b1; b1 = v; bi = i;
            } else if (v > b2) {
                b2 = v;
            }
        }
        out[0] = b1;
        out[1] = b2;
        return b1 > -8f ? bi : -1;
    }

    /** 模板下标 → 刀名下标的对应关系（每个名字连着 per 张模板） */
    private static int per = 3;
    private static int nameIndex(int tplIndex) { return tplIndex / per; }

    private static String fmt(float v) { return String.format(java.util.Locale.US, "%.3f", v); }

    private static int clamp(int v, int a, int b) { return v < a ? a : (v > b ? b : v); }

    private static float[] tile(Bitmap at, int ox, int oy) {
        float[] v = new float[TW * TH];
        int[] row = new int[TW];
        for (int y = 0; y < TH; y++) {
            at.getPixels(row, 0, TW, ox, oy + y, TW, 1);
            for (int x = 0; x < TW; x++) {
                int p = row[x];
                v[y * TW + x] = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff)
                        + 0.114f * (p & 0xff);
            }
        }
        return v;
    }

    private static float[] unit(float[] v) {
        float m = 0;
        for (float z : v) m += z;
        m /= v.length;
        float nrm = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] -= m;
            nrm += v[i] * v[i];
        }
        nrm = (float) Math.sqrt(nrm);
        if (nrm < 1e-3f) return null;
        for (int i = 0; i < v.length; i++) v[i] /= nrm;
        return v;
    }

    /** 刀帳一覽里的基础刀名（去掉「・極」并去重），模板就是按这个顺序渲的 */
    private static String[] readNames(Context c) {
        List<String> out = new ArrayList<>();
        try (InputStream in = c.getAssets().open("swordbook/list.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty()) continue;
                String[] p = line.split("\t");
                String nm = (p.length > 1 ? p[1] : p[0]).replace("・極", "").replace(" ", "");
                if (!nm.isEmpty() && !out.contains(nm)) out.add(nm);
            }
        } catch (Throwable e) {
            return null;
        }
        return out.toArray(new String[0]);
    }

    /** 读模板元信息：0=宽 1=高 2=每个名字几张 3=总数 */
    private static int[] readMeta(Context c) {
        int[] meta = new int[]{TW, TH, 3, 0};
        try (InputStream in = c.getAssets().open("swordbook/name_tpl.json");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            String s = sb.toString();
            meta[2] = num(s, "\"sizes\"", 3, true);
            meta[3] = num(s, "\"count\"", 0, false);
        } catch (Throwable ignored) {
        }
        per = Math.max(1, meta[2]);
        return meta;
    }

    /** 从 json 文本里抓个数字：isArray=true 抓数组长度 */
    private static int num(String s, String key, int def, boolean isArray) {
        int i = s.indexOf(key);
        if (i < 0) return def;
        int a = s.indexOf(isArray ? '[' : ':', i);
        if (a < 0) return def;
        if (isArray) {
            int b = s.indexOf(']', a);
            if (b < 0) return def;
            int commas = 0;
            for (int k = a; k < b; k++) if (s.charAt(k) == ',') commas++;
            return commas + 1;
        }
        int b = a;
        while (b < s.length() && !Character.isDigit(s.charAt(b))) b++;
        int e = b;
        while (e < s.length() && Character.isDigit(s.charAt(e))) e++;
        try {
            return Integer.parseInt(s.substring(b, e));
        } catch (Throwable t) {
            return def;
        }
    }
}
