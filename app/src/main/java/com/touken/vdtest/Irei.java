package com.touken.vdtest;

import android.graphics.Bitmap;

import java.util.ArrayList;
import java.util.List;

/** 「部隊員入替」页识别入口：把 Bitmap 转成像素交给 IreiCore，纯逻辑都在那边 */
public class Irei {

    public static List<IreiCore.Row> scan(Bitmap b) {
        return scan(b, null);
    }

    public static List<IreiCore.Row> scan(Bitmap b, StringBuilder dbg) {
        List<IreiCore.Row> out = new ArrayList<>();
        if (b == null || b.isRecycled()) return out;
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        return IreiCore.scan(px, W, H, dbg);
    }

    public static String show(List<IreiCore.Row> rows) {
        return IreiCore.show(rows);
    }
}
