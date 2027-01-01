package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;

import java.util.List;

/**
 * 「刀劍男士一覽」取数：读当前这一屏的刀名。
 *
 * 这一版只做「读一屏」：截一张整屏，交给 {@link SwordBook} 认刀名，一行一把返回。
 * 进页面的自动跳转、滑动翻屏、数值读取都还没接，所以读不到行时不动游戏界面，
 * 只把结果交回去让界面如实提示，绝不乱点。
 */
public class SwordScan {

    /** 一屏至少要有这么多行才认为停在「刀劍男士一覽」上 */
    private static final int MIN_ROWS = 2;

    /** 写后台日志（运行日志里带「[刀剑]」前缀，出问题直接搜这个） */
    static void log(String s) {
        try { VdService.detail("[刀剑] " + s); } catch (Throwable ignored) { }
    }

    /** 把这次认读用的整屏存一份，出问题时直接发这张图，这边能一模一样地复现 */
    static String lastShot = "";

    private static void saveShot(Bitmap f) {
        try {
            java.io.File dir = new java.io.File(VdCore.shotDir());
            if (!dir.exists()) dir.mkdirs();
            java.io.File out = new java.io.File(dir, "sword_screen.png");
            try (java.io.FileOutputStream fo = new java.io.FileOutputStream(out)) {
                f.compress(Bitmap.CompressFormat.PNG, 100, fo);
            }
            lastShot = out.getAbsolutePath();
            log("整屏已存 " + lastShot);
        } catch (Throwable e) {
            log("存图失败 " + e);
        }
    }

    public static boolean looksLikeList(List<SwordBook.Row> rows) {
        return rows != null && rows.size() >= MIN_ROWS;
    }

    /** Two frames count as the same picture when the sampled grayscale barely moves. */
    private static boolean same(Bitmap a, Bitmap b) {
        if (a == null || b == null) return false;
        int W = a.getWidth(), H = a.getHeight();
        if (W != b.getWidth() || H != b.getHeight()) return false;
        int step = 8;
        int[] pa = new int[W], pb = new int[W];
        long sum = 0;
        int n = 0;
        for (int y = 0; y < H; y += step) {
            a.getPixels(pa, 0, W, 0, y, W, 1);
            b.getPixels(pb, 0, W, 0, y, W, 1);
            for (int x = 0; x < W; x += step) {
                int p = pa[x], q = pb[x];
                int ga = 77 * ((p >> 16) & 0xff) + 150 * ((p >> 8) & 0xff) + 29 * (p & 0xff);
                int gb = 77 * ((q >> 16) & 0xff) + 150 * ((q >> 8) & 0xff) + 29 * (q & 0xff);
                sum += Math.abs(ga - gb);
                n++;
            }
        }
        return n > 0 && sum / (double) n / 256.0 < 2.5;
    }

    /**
     * Take a frame that is not mid-scroll: compare two snapshots and retry while the list is still
     * moving. Reading a moving list anchors every row to the wrong pixels, which came out as
     * 1-digit garbage in the stat grid.
     */
    private static Bitmap still(VdCore core) {
        Bitmap f = core.snapshot();
        if (f == null) return null;
        for (int i = 0; i < 3; i++) {
            try { Thread.sleep(220); } catch (Throwable ignored) { }
            Bitmap g = core.snapshot();
            if (g == null) break;
            if (same(f, g)) { g.recycle(); return f; }
            log("画面仍在动，重截 " + (i + 1));
            f.recycle();
            f = g;
        }
        return f;
    }

    /** 读当前屏；返回 null 表示截图这一步就失败了 */
    public static List<SwordBook.Row> readScreen(Context c, VdCore core) {
        if (c == null || core == null) return null;
        long t0 = System.currentTimeMillis();
        SwordBook.load(c);
        log("模板已载入 " + SwordBook.ready());
        Bitmap f = still(core);
        if (f == null) {
            log("截屏失败：snapshot 返回 null");
            return null;
        }
        log("截屏 " + f.getWidth() + "x" + f.getHeight() + "（虚拟屏 " + core.curWidth() + "x"
                + core.curHeight() + "）");
        saveShot(f);
        List<SwordBook.Row> rows = SwordBook.scan(f);
        f.recycle();
        log("扫描耗时 " + (System.currentTimeMillis() - t0) + "ms，认到 " + rows.size() + " 行");
        log(SwordBook.lastDetail);
        return rows;
    }
}
