package com.touken.vdtest;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

/**
 * 全局锁字号：App 内的 sp 一律按 1.0 的比例显示，不跟系统的「字体大小 / 字体加粗」走。
 *
 * 这一版界面全是按定稿像素摆的（各类目宽度、格子高度都写死），系统把字adv放大或加粗之后，
 * 文字会挤出格子、被截断，不同手机上表现差得很远。所以在这里统一锁住：
 * fontScale 固定 1，Android 12 起的 fontWeightAdjustment 归零。
 *
 * 用法：每个 Activity / Service 的 attachBaseContext 里包一层 —— super.attachBaseContext(FontFix.wrap(base));
 */
public final class FontFix {

    private FontFix() {}

    /** 给 base 套一份「字号固定」的 Configuration，其余（密度、深浅色、语言）原样保留 */
    public static Context wrap(Context base) {
        if (base == null) return null;
        try {
            Configuration c = new Configuration(base.getResources().getConfiguration());
            c.fontScale = 1f;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                c.fontWeightAdjustment = 0;   /* 系统「加粗文字」也不跟 */
            }
            return base.createConfigurationContext(c);
        } catch (Throwable t) {
            return base;
        }
    }
}
