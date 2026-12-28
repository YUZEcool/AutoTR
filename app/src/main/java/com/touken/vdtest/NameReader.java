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
 * 审神者名识别：只认字形，不猜字。
 *
 * 字库是随版本下发的 12 张图集（assets/ledger/name/bank*.png，每张 32x32 装 1024 个字形，
 * 字形用楷体/繁体明体渲染，因为游戏里那套是旧字形楷味的明朝体），labels.txt 按同一顺序
 * 给出每个字形对应的字；旧字形已经映射回日文新字形（樣→様、澤→沢 …）。
 *
 * 判定：每个字取相似度最高者，再给"名字常用字"加一点先验分；
 * 最高分要 ≥ MIN_SCORE 且领先第二名 ≥ MIN_MARGIN 才算读出，否则整串返回 null（页面显示「未读」）。
 * 「様」属于玩家自取的名字本身，不剥离。
 */
public class NameReader {

    private static final int TILE = 32, GRID = 32, PER_ATLAS = GRID * GRID;
    private static final float MIN_SCORE = 0.55f, MIN_MARGIN = 0.02f, PRIOR = 0.12f;

    /* 名字里常见的字（只用来在形近字之间分高低，不参与"读不出"的判定） */
    private static final String PRIOR_CHARS =
            "愛彩咲優美結花菜奈莉心陽翔大和太健康誠隆史郎介輔助之一二三四五六七八九十千万京桜梅松竹藤田中村山" +
            "川海空星月光風雨雪森林石岩島谷岡崎沢池前後小高橋渡辺部佐鈴木本吉清水火土金玉龍虎神剣刃丸平安政治国家親" +
            "子男女姫王白黒赤青紫緑黄銀銅鉄鋼春夏秋冬朝昼夜夕暁響音楽歌舞詩書画芸術武士忍侍将軍隊兵戦陣城砦門戸室堂殿宮社寺院館" +
            "扉窓庭園沼湖河江港湾岸浜砂丘峰嶺崖洞窟霧霞雷電霜露氷炎灯輝耀影闇玄妙妖魔霊魂命運縁絆契誓約望夢想思恋情意志気様";

    private static String[] labels;
    private static float[] prior;

    private static void loadLabels(Context c) {
        if (labels != null) return;
        List<String> ls = new ArrayList<>();
        try (InputStream in = c.getAssets().open("ledger/name/labels.txt");
             BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (!line.isEmpty()) ls.add(line.substring(0, 1));
            }
        } catch (Throwable e) {
            ls.clear();
        }
        labels = ls.toArray(new String[0]);
        prior = new float[labels.length];
        for (int i = 0; i < labels.length; i++) {
            prior[i] = PRIOR_CHARS.contains(labels[i]) ? PRIOR : 0f;
        }
    }

    /** 返回读出的名字；任何一步不可信就返回 null */
    public static String read(Context c, Bitmap frame) {
        loadLabels(c);
        if (frame == null || labels == null || labels.length == 0) return null;

        /* ① 取顶栏名字那一块（按 2772x1280 的比例裁，换分辨率也不跑偏） */
        int W = frame.getWidth(), H = frame.getHeight();
        int x0 = (int) (W * 0.1035), x1 = (int) (W * 0.174);
        int y0 = (int) (H * 0.008), y1 = (int) (H * 0.0445);
        int w = x1 - x0, h = y1 - y0;
        if (w < 10 || h < 8) return null;

        float[] gray = new float[w * h];
        int[] px = new int[w];
        float minG = 255f, maxG = 0f;
        for (int y = 0; y < h; y++) {
            frame.getPixels(px, 0, w, x0, y0 + y, w, 1);
            for (int x = 0; x < w; x++) {
                int p = px[x];
                float g = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff) + 0.114f * (p & 0xff);
                gray[y * w + x] = g;
                if (g < minG) minG = g;
                if (g > maxG) maxG = g;
            }
        }
        if (maxG - minG < 25f) return null;
        float th = minG + (maxG - minG) * 0.45f;

        /* ② 墨迹框 */
        int ix0 = w, ix1 = -1, iy0 = h, iy1 = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (gray[y * w + x] < th) {
                    if (x < ix0) ix0 = x;
                    if (x > ix1) ix1 = x;
                    if (y < iy0) iy0 = y;
                    if (y > iy1) iy1 = y;
                }
            }
        }
        if (ix1 <= ix0 || iy1 <= iy0) return null;
        int bw = ix1 - ix0 + 1, bh = iy1 - iy0 + 1;
        if (bh < 12) return null;

        /* ③ 按字宽≈字高分格（中文/日文名字基本都是方块字） */
        int n = (int) Math.round(bw / (double) bh);
        if (n < 1) n = 1;
        if (n > 8) n = 8;
        float pitch = bw / (float) n;

        List<float[]> cells = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int cx0 = ix0 + (int) Math.floor(i * pitch);
            int cx1 = ix0 + (int) Math.round((i + 1) * pitch) - 1;
            if (cx1 > ix1) cx1 = ix1;
            float[] cell = shrink(gray, w, cx0, cx1, iy0, iy1, th);
            if (cell == null) return null;
            cells.add(cell);
        }

        /* ④ 逐字比形状 */
        StringBuilder sb = new StringBuilder();
        for (float[] cell : cells) {
            String ch = best(c, cell);
            if (ch == null) return null;
            sb.append(ch);
        }
        return sb.toString().isEmpty() ? null : sb.toString();
    }

    /** 把一格墨迹裁紧并缩到 32x32，做成零均值单位向量 */
    private static float[] shrink(float[] gray, int w, int cx0, int cx1, int y0, int y1, float th) {
        int tx0 = cx1, tx1 = -1, ty0 = y1, ty1 = -1;
        for (int y = y0; y <= y1; y++) {
            for (int x = cx0; x <= cx1; x++) {
                if (gray[y * w + x] < th) {
                    if (x < tx0) tx0 = x;
                    if (x > tx1) tx1 = x;
                    if (y < ty0) ty0 = y;
                    if (y > ty1) ty1 = y;
                }
            }
        }
        if (tx1 <= tx0 || ty1 <= ty0) return null;
        int tw = tx1 - tx0 + 1, thh = ty1 - ty0 + 1;
        float[] v = new float[TILE * TILE];
        for (int gy = 0; gy < TILE; gy++) {
            float sy = ty0 + (gy + 0.5f) * thh / TILE - 0.5f;
            for (int gx = 0; gx < TILE; gx++) {
                float sx = tx0 + (gx + 0.5f) * tw / TILE - 0.5f;
                /* 双线性取样（跟字库缩放的插值方式尽量一致，别用最近邻，笔画会抖） */
                int fx = (int) Math.floor(sx), fy = (int) Math.floor(sy);
                float dx = sx - fx, dy = sy - fy;
                int ax = Math.max(cx0, Math.min(cx1, fx)), bx2 = Math.max(cx0, Math.min(cx1, fx + 1));
                int ay = Math.max(y0, Math.min(y1, fy)), by2 = Math.max(y0, Math.min(y1, fy + 1));
                float g00 = gray[ay * w + ax], g10 = gray[ay * w + bx2];
                float g01 = gray[by2 * w + ax], g11 = gray[by2 * w + bx2];
                float g = (g00 * (1 - dx) + g10 * dx) * (1 - dy) + (g01 * (1 - dx) + g11 * dx) * dy;
                v[gy * TILE + gx] = 255f - g;
            }
        }
        return unit(v);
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

    /** 在整套图集里找最像的字；不够像或领先不够多就当读不出 */
    private static String best(Context c, float[] q) {
        float bestS = -9f, secondS = -9f;
        String bestC = null, secondC = null;
        int index = 0;
        for (int a = 0; index < labels.length; a++) {
            Bitmap bmp;
            try (InputStream in = c.getAssets().open("ledger/name/bank" + a + ".png")) {
                bmp = BitmapFactory.decodeStream(in);
            } catch (Throwable e) {
                return null;
            }
            if (bmp == null) return null;
            int tiles = Math.min(PER_ATLAS, labels.length - index);
            int[] row = new int[TILE];
            float[] t = new float[TILE * TILE];
            for (int k = 0; k < tiles; k++, index++) {
                int ox = (k % GRID) * TILE, oy = (k / GRID) * TILE;
                float m = 0;
                for (int y = 0; y < TILE; y++) {
                    bmp.getPixels(row, 0, TILE, ox, oy + y, TILE, 1);
                    for (int x = 0; x < TILE; x++) {
                        int p = row[x];
                        float g = 0.299f * ((p >> 16) & 0xff) + 0.587f * ((p >> 8) & 0xff) + 0.114f * (p & 0xff);
                        t[y * TILE + x] = g;
                        m += g;
                    }
                }
                m /= t.length;
                float nrm = 0, dot = 0;
                for (int i = 0; i < t.length; i++) {
                    t[i] -= m;
                    nrm += t[i] * t[i];
                    dot += t[i] * q[i];
                }
                nrm = (float) Math.sqrt(nrm);
                if (nrm < 1e-3f) continue;
                float s = dot / nrm + prior[index];
                String ch = labels[index];
                if (s > bestS) {
                    if (!ch.equals(bestC)) { secondS = bestS; secondC = bestC; }
                    bestS = s;
                    bestC = ch;
                } else if (s > secondS && !ch.equals(bestC)) {
                    secondS = s;
                    secondC = ch;
                }
            }
            bmp.recycle();
        }
        if (bestC == null) return null;
        if (bestS < MIN_SCORE) return null;
        if (secondC != null && bestS - secondS < MIN_MARGIN) return null;
        return bestC;
    }
}
