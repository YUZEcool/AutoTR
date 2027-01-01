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

    public static boolean looksLikeList(List<SwordBook.Row> rows) {
        return rows != null && rows.size() >= MIN_ROWS;
    }

    /** 读当前屏；返回 null 表示截图这一步就失败了 */
    public static List<SwordBook.Row> readScreen(Context c, VdCore core) {
        if (c == null || core == null) return null;
        SwordBook.load(c);
        Bitmap f = core.snapshot();
        if (f == null) return null;
        List<SwordBook.Row> rows = SwordBook.scan(f);
        f.recycle();
        return rows;
    }
}
