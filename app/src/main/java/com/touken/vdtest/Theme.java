package com.touken.vdtest;

import android.content.Context;
import android.content.res.Configuration;

import java.util.HashMap;
import java.util.Map;

/**
 * 界面色板：只负责“界面颜色”，跟跑图流程、取色判定没有任何关系。
 *
 * 三档：0 跟随系统 / 1 浅色 / 2 深色。
 * 界面代码里原本写死的浅色值，统一由 {@link #c(int)} 换成当前主题对应的颜色：
 * 浅色下原样返回（跟现在一模一样），深色下按下面的映射表换。
 */
public final class Theme {

    public static final int FOLLOW = 0;
    public static final int LIGHT = 1;
    public static final int DARK = 2;

    public static final String KEY = "theme_mode";

    /** 当前是否深色（跟随系统时由系统 uiMode 决定） */
    static boolean dark = false;
    /** 用户选的那一档 */
    static int mode = FOLLOW;

    /* ---- 语义色板（界面各处都从这些引用取色） ---- */
    public static int bg, card, soft, soft2, line, title, text, sub, disabled;
    public static int primary, primaryD, onPrimary, track, ok, bad, warn, idle;

    private Theme() {}

    /** 启动或系统深浅变化时调一次：读参数 + 读系统 uiMode，然后决定用哪套色 */
    public static void load(Context ctx) {
        if (ctx == null) return;
        mode = ctx.getSharedPreferences(MainActivity.PREF, Context.MODE_PRIVATE)
                .getInt(KEY, FOLLOW);
        if (mode != LIGHT && mode != DARK) mode = FOLLOW;
        boolean sysDark = (ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        dark = (mode == DARK) || (mode == FOLLOW && sysDark);
        if (dark) {
            bg = 0xFF161314;
            card = 0xFF211C1E;
            soft = 0xFF2B2326;      /* 淡色底（未选中的小胶囊、选中行） */
            soft2 = 0xFF3A2A31;     /* 粉色更重一点的淡底 */
            line = 0xFF3A3336;
            title = 0xFFF2ECEE;
            text = 0xFFD9D0D4;
            sub = 0xFFA2969B;
            disabled = 0xFF776D71;
            primary = 0xFFD98CA1;
            primaryD = 0xFFE8A6B6;
            onPrimary = 0xFF2A1D21;  /* 主色实心上的字：深色下改深字，不然对比度不够 */
            track = 0xFF332C2E;
            ok = 0xFF7ED6A2;
            bad = 0xFFF2A0A0;
            warn = 0xFFE8C07A;
            idle = 0xFF6E6468;
        } else {
            bg = 0xFFF7F4F5;
            card = 0xFFFFFFFF;
            soft = 0xFFFBEEF2;
            soft2 = 0xFFF4E1E8;
            line = 0xFFEDE7E9;
            title = 0xFF3A3A3E;
            text = 0xFF4A4648;
            sub = 0xFF9A8F92;
            disabled = 0xFFBCAEB4;
            primary = 0xFFC9788E;
            primaryD = 0xFFB04A63;
            onPrimary = 0xFFFFFFFF;
            track = 0xFFF1ECEE;
            ok = 0xFF3E9B5F;
            bad = 0xFFC0392B;
            warn = 0xFFD08A2A;
            idle = 0xFFA8A2A6;
        }
    }

    /** 段选控件等直接用这几个 */
    public static int onPrimary() { return onPrimary; }

    /** 色板里的实用工具：把浅色写死值换成深色；浅色下原样返回 */
    private static final Map<Integer, Integer> M = new HashMap<>();
    private static final int PASS = 0x01000000;   /* 不在表里的颜色：浅色/深色都不动 */

    static {
        /* 面：底色 / 卡片 / 淡底 / 描边 */
        M.put(0xFFFFFFFF, 0xFF211C1E);
        M.put(0xFFF7F4F5, 0xFF161314);
        M.put(0xFFFBEEF2, 0xFF2B2326);
        M.put(0xFFFDF3F6, 0xFF2B2326);
        M.put(0xFFFDF1F3, 0xFF2B2326);
        M.put(0xFFFBF7F8, 0xFF2B2326);
        M.put(0xFFF6F2F3, 0xFF2B2326);
        M.put(0xFFF4F0F2, 0xFF2B2326);
        M.put(0xFFF2EEEF, 0xFF2B2326);
        M.put(0xFFF0E6EA, 0xFF2B2326);
        M.put(0xFFECECEC, 0xFF2B2326);
        M.put(0xFFF4E1E8, 0xFF3A2A31);
        M.put(0xFFF7E3E9, 0xFF3A2A31);
        M.put(0xFFF7D6DE, 0xFF3A2A31);
        M.put(0xFFF1ECEE, 0xFF332C2E);
        M.put(0xFFEDE7E9, 0xFF3A3336);
        M.put(0xFFE7E1E3, 0xFF3A3336);
        M.put(0xFFEFE3E7, 0xFF3E3438);
        M.put(0xFFE3DCDE, 0xFF3E3438);
        M.put(0xFFD8C8CE, 0xFF4A3B41);
        M.put(0xFFCFC4C8, 0xFF4A3B41);

        /* 字：按原来的层次整体提亮，标题最亮、正文次之、说明更暗 */
        M.put(0xFF27272A, 0xFFF2ECEE);
        M.put(0xFF3A3A3E, 0xFFF2ECEE);
        M.put(0xFF3A373B, 0xFFEFE7EA);
        M.put(0xFF4A4648, 0xFFD9D0D4);
        M.put(0xFF4A4548, 0xFFD9D0D4);
        M.put(0xFF484448, 0xFFD9D0D4);
        M.put(0xFF5C565A, 0xFFCFC6CA);
        M.put(0xFF686266, 0xFFB3A8AD);
        M.put(0xFF787276, 0xFFA2969B);
        M.put(0xFF8A8189, 0xFFA79CA1);
        M.put(0xFF8C8690, 0xFFA79CA1);
        M.put(0xFF9A9A9A, 0xFFA79CA1);
        M.put(0xFF9C969A, 0xFFA79CA1);
        M.put(0xFF9A8F92, 0xFFA2969B);
        M.put(0xFFBCAEB4, 0xFF776D71);
        M.put(0xFFA8A2A6, 0xFF6E6468);

        /* 主色系 */
        M.put(0xFFC9788E, 0xFFD98CA1);
        M.put(0xFFB04A63, 0xFFE8A6B6);
        M.put(0xFFB24854, 0xFFE8A6B6);
        M.put(0xFFB0505C, 0xFFE8A6B6);
        M.put(0xFF8A5566, 0xFFD6A3B0);
        M.put(0xFF8A6E76, 0xFFC7AFB6);

        /* 状态色 */
        M.put(0xFF3E9B5F, 0xFF7ED6A2);
        M.put(0xFFC0392B, 0xFFF2A0A0);
        M.put(0xFFD08A2A, 0xFFE8C07A);
    }

    /**
     * 界面用色统一走这里：浅色原样返回，深色按表换。
     * 带透明度的颜色（弹窗遮罩、预览上的黑底胶囊等）两边都不动。
     */
    public static int c(int argb) {
        if (!dark) return argb;
        int a = (argb >>> 24) & 0xFF;
        if (a != 0xFF) return argb;
        Integer v = M.get(argb);
        return v == null ? argb : v;
    }
}
