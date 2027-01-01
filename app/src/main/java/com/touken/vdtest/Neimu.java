package com.touken.vdtest;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 本丸内務：把本丸里要经常看的四份东西收在同一页 —— 刀剑 / 刀装 / 状况 / 物品。
 *
 * 页首沿用台账那排（審神者 + 名字 + Lv + 眼睛 + 全局刷新），不自拟大标题；
 * 下面一条「在办」四格（内番 / 锻刀 / 远征 / 手入），点某一格只展开那一类的明细；
 * 再下面四颗胶囊切页，每页页级那一行只有「点检时间 + 刷新」，刷的是这一页。
 *
 * 现在只有「物品」接了台账那套识别（資源 / 貨幣 / 札 / 補給），其余三页是占位：
 * 位置和结构按定稿摆好，内容等后面逐页谈完再补。
 */
public class Neimu {

    private static final String[] TABS = {"刀剑", "刀装", "状况", "物品"};
    private static final String[] LIVE = {"内番", "锻刀", "远征", "手入"};

    /** 在办四格的第二行：内番只显示一个归还时间，其余显示占用格数 n/总数。
        现在还是占位值，等锻刀 / 远征 / 手入 的状态识别接上，由那边填这里。 */
        /* 内番三组同进同出只有一个归还时间，直接给时间（还没接识别先占位 00:00） */
    private static final String[] LIVE_VAL = {"00:00", "0/4", "0/5", "0/4"};

    private static Activity act;
    private static float scale = 1f;

    private static LinearLayout root, barBox, tabRow, content, listBox, searchHolder;
    private static final TextView[] barVals = new TextView[4];
    private static final TextView[] tabViews = new TextView[4];
    private static TextView tsView, rfBtn, countView;
    private static LinearLayout pageRowView;   /* 页级那一行：状况页整行收起，刷新挪进内番卡右上 */

    private static int cur = 3;      /* 暂时停在物品页：现在只有它有真数据 */
    private static String q = "";    /* 物品页搜索词 */
    private static boolean busy;     /* 这一轮读取还没回来 */


    /* ==============================  页面  ============================== */

    public static View page(Activity a) {
        act = a;
        scale = a.getResources().getDisplayMetrics().widthPixels / 1440f;
        Ledger.adopt(a);
        Ledger.afterScan = Neimu::repaint;

        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(sx(30), sx(18), sx(30), sx(18));

        LinearLayout headCard = new LinearLayout(a);
        headCard.setOrientation(LinearLayout.VERTICAL);
        headCard.setBackground(round(Theme.card, sx(18)));
        headCard.setPadding(sx(54), sx(20), sx(54), sx(20));
        headCard.addView(Ledger.header(a, Neimu::refreshAll, Neimu::repaint));
        root.addView(headCard);

        barBox = buildBar(a);
        root.addView(barBox);

        tabRow = buildTabs(a);
        root.addView(tabRow);

        pageRowView = buildPageRow(a);
        root.addView(pageRowView);

        /* 上面几块固定不动，只有这块内容自己滚 */
        ScrollView sv = new ScrollView(a);
        sv.setFillViewport(false);
        sv.setClipToPadding(false);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        content = new LinearLayout(a);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, sx(20));
        sv.addView(content);
        root.addView(sv);

        repaint();
        return root;
    }

    /* ---------------- 在办条：一格一类，点开只看这一类 ---------------- */

    private static LinearLayout buildBar(Activity a) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setBackground(round(Theme.card, sx(30)));
        bar.setPadding(sx(8), sx(18), sx(8), sx(18));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = sx(14);
        bar.setLayoutParams(blp);

        for (int i = 0; i < 4; i++) {
            if (i > 0) {
                View line = new View(a);
                line.setBackgroundColor(Theme.line);
                LinearLayout.LayoutParams lpp = new LinearLayout.LayoutParams(Math.max(1, sx(2)), sx(58));
                lpp.topMargin = sx(12);
                bar.addView(line, lpp);
            }
            LinearLayout cell = new LinearLayout(a);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(0, sx(4), 0, sx(4));

            TextView em = new TextView(a);
            em.setText(LIVE[i]);
            em.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            em.setTextColor(Theme.sub);
            em.setGravity(Gravity.CENTER);
            em.setIncludeFontPadding(false);
            cell.addView(em);

            TextView b = new TextView(a);
            b.setText(LIVE_VAL[i]);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
            b.setTextColor(Theme.primaryD);
            b.setTypeface(null, Typeface.BOLD);
            b.setGravity(Gravity.CENTER);
            b.setIncludeFontPadding(false);
            b.setPadding(0, sx(8), 0, 0);
            try { b.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
            cell.addView(b);
            barVals[i] = b;

            final int idx = i;
            Ledger.press(cell, () -> showLive(idx));
            bar.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return bar;
    }

    /** 点某一格：浮一张这一类的小卡在胶囊下面，不盖住胶囊，也不把页面往下推 */
    private static void showLive(int idx) {
        if (act == null) return;
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(Theme.card, sx(22)));
        card.setPadding(sx(40), sx(24), sx(40), sx(26));

        TextView h = new TextView(act);
        h.setText(LIVE[idx]);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        h.setTextColor(Theme.title);
        h.setTypeface(null, Typeface.BOLD);
        card.addView(h);

        TextView body = new TextView(act);
        body.setText(bodyOf(idx));
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        body.setTextColor(Theme.sub);
        body.setLineSpacing(0, 1.35f);
        body.setPadding(0, sx(14), 0, 0);
        card.addView(body);

        int w = root != null && root.getWidth() > 0 ? root.getWidth()
                : act.getResources().getDisplayMetrics().widthPixels - sx(60);
        final PopupWindow pw = new PopupWindow(card, w, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        pw.setBackgroundDrawable(new ColorDrawable(0x00000000));
        pw.setOutsideTouchable(true);
        pw.setFocusable(true);
        try {
            pw.showAsDropDown(tabRow, 0, sx(10));
        } catch (Throwable t) {
            Ledger.log("在办浮层弹不出来：" + t);
        }
    }

    private static String bodyOf(int idx) {
        switch (idx) {
            case 0:  return "内番：三组一起出去、一起回来，只有一个归还时间。\n还没接识别，暂时没有明细。";
            case 1:  return "锻刀：4 个格子各自独立倒计时。\n还没接识别，暂时没有明细。";
            case 2:  return "远征：5 支部队各去各的，各有一条归还时间。\n还没接识别，暂时没有明细。";
            default: return "手入：4 个格子各自独立倒计时。\n还没接识别，暂时没有明细。";
        }
    }

    /* ---------------- 四颗胶囊 ---------------- */

    private static LinearLayout buildTabs(Activity a) {
        LinearLayout row = new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = sx(22);
        row.setLayoutParams(rlp);

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = new TextView(a);
            t.setText(TABS[i]);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, sx(14), 0, sx(14));
            t.setTextColor(Theme.sub);
            t.setBackground(round(Theme.soft, sx(40)));
            Ledger.press(t, () -> {
                if (cur == idx) return;
                cur = idx;
                if (cur != 3) q = "";
                paintTabs();
                paintPage();
            });
            tabViews[i] = t;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.leftMargin = sx(14);
            row.addView(t, lp);
        }
        return row;
    }

    private static void paintTabs() {
        for (int i = 0; i < 4; i++) {
            boolean on = i == cur;
            tabViews[i].setTextColor(on ? Theme.onPrimary() : Theme.sub);
            tabViews[i].setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            tabViews[i].setBackground(round(on ? Theme.primary : Theme.soft, sx(40)));
        }
    }

    /* ---------------- 页级一行：左总数（有的话）+ 点检 + 刷新 ---------------- */

    private static LinearLayout buildPageRow(Activity a) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(sx(6), sx(16), sx(6), sx(16));

        /* 搜索框、刷新、点检三件同高同中线，谁也不许上下错位 */
        final int ROW_H = dpLs(24);

        /* 刷新按钮照页首那颗的造型，宽度跟着字走（刷新 / 采集中… 自动变），和页首那颗是同一个控件，
           但给搜索框预留的是其中最大的那一档 —— 按钮变宽只吃中间那段空隙。 */
        rfBtn = Ledger.refreshButton(a, Neimu::refreshPage);

        /* 点检在最右，宽度按「点检 00:00」量死，字再多也不会被裁掉尾巴 */
        tsView = new TextView(a);
        tsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tsView.setTextColor(Theme.sub);
        tsView.setSingleLine(true);
        tsView.setIncludeFontPadding(false);
        tsView.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        try { tsView.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}

        /* 用同一套字量一遍：按钮最宽的是「采集中…」，点检最宽的是「点检 00:00」 */
        android.text.TextPaint tp = new android.text.TextPaint();
        tp.setTextSize(spToPx(12));
        tp.setTypeface(Typeface.DEFAULT);
        int rfMax = (int) Math.ceil(tp.measureText(Ledger.BUSY_TEXT)) + dpLs(24);
        int tsMax = (int) Math.ceil(tp.measureText("\u70b9\u68c0 00:00")) + dpLs(4);

        int avail = a.getResources().getDisplayMetrics().widthPixels - 2 * sx(30) - 2 * sx(6);
        /* 搜索框不用占满：搜物品最多也就几个字，给到 150dp 就够，
           剩下的宽度留给中间的空白，刷新和点检照旧贴右边 */
        int searchW = Math.max(dpLs(110),
                Math.min(dpLs(150), avail - rfMax - tsMax - dpLs(14)));

        searchHolder = new LinearLayout(a);
        searchHolder.setOrientation(LinearLayout.VERTICAL);
        r.addView(searchHolder, new LinearLayout.LayoutParams(searchW, ROW_H));

        View sp = new View(a);
        r.addView(sp, new LinearLayout.LayoutParams(0, 1, 1f));

        r.addView(rfBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, ROW_H));

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(tsMax, ROW_H);
        tlp.leftMargin = dpLs(12);
        r.addView(tsView, tlp);

        return r;
    }

    private static float spToPx(float sp) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp,
                act.getResources().getDisplayMetrics());
    }

    /* ---------------- 内容区：四页各自一块 ---------------- */

    private static void paintPage() {
        if (content == null) return;
        content.removeAllViews();
        listBox = null;
        countView = null;
        searchHolder.removeAllViews();
        /* 只有内容是列表的三页要搜索框；状况是四张在办卡，没必要搜 */
        boolean needSearch = cur != 2;
        searchHolder.setVisibility(needSearch ? View.VISIBLE : View.GONE);
        if (needSearch) searchHolder.addView(buildSearch(hintOf(cur)));
        switch (cur) {
            case 0: paintSword(); break;
            case 1: paintEquip(); break;
            case 2: paintStatus(); break;
            default: paintItems(); break;
        }
        paintCount();
        paintPageRow();
    }

    private static String hintOf(int tab) {
        if (tab == 0) return "搜刀剑名";
        if (tab == 1) return "搜刀装名";
        return "搜物品名";
    }

    private static void paintItems() {
        listBox = new LinearLayout(act);
        listBox.setOrientation(LinearLayout.VERTICAL);
        content.addView(listBox);
        fillItems();
    }

    private static void fillItems() {
        if (listBox == null) return;
        int n = Ledger.populateItems(act, listBox, q);
        if (n == 0) {
            TextView t = new TextView(act);
            t.setText("无匹配");
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t.setTextColor(Theme.disabled);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, sx(40), 0, sx(40));
            listBox.addView(t);
        }
        paintCount();
    }

    private static void paintCount() {
        if (countView == null) return;
        String unit = cur == 3 ? " 项" : (cur == 0 ? " 振" : " 个");
        if (cur != 3) {
            /* 刀剑 / 刀装还没接识别：先只给单位，不编数字 */
            countView.setText(q.trim().isEmpty() ? "共 —" + unit : "命中 —");
            return;
        }
        int all = Ledger.countItems("");
        countView.setText(q.trim().isEmpty()
                ? ("共 " + all + " 项")
                : ("命中 " + Ledger.countItems(q) + " / " + all));
    }

    /** 搜索框：左放大镜、中间输入、右边总数或命中数 */
    private static LinearLayout buildSearch(String hint) {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(round(Theme.card, sx(40), Math.max(1, sx(2)), Theme.line));
        box.setPadding(sx(16), 0, sx(16), 0);
        box.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));

        TextView mag = new TextView(act);
        mag.setText("\u2315");
        mag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        mag.setIncludeFontPadding(false);
        mag.setGravity(Gravity.CENTER_VERTICAL);
        mag.setTextColor(Theme.primaryD);
        mag.setPadding(0, 0, sx(10), 0);
        box.addView(mag);

        EditText e = new EditText(act);
        e.setHint(hint);
        e.setText(q);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        e.setIncludeFontPadding(false);
        e.setMinHeight(0);
        e.setMinimumHeight(0);
        e.setSingleLine(true);
        e.setGravity(Gravity.CENTER_VERTICAL);
        e.setTextColor(Theme.text);
        e.setHintTextColor(Theme.sub);
        e.setBackground(null);
        e.setSingleLine(true);
        e.setPadding(0, 0, 0, 0);
        e.setIncludeFontPadding(false);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        e.setOnEditorActionListener((v, actionId, ev) -> {
            hideKeyboard(v);
            return true;
        });
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a2) { }
            public void onTextChanged(CharSequence s, int st, int b, int c) { }
            public void afterTextChanged(Editable s) {
                q = s == null ? "" : s.toString();
                if (cur == 3 && listBox != null) {
                    listBox.removeAllViews();
                    fillItems();
                }
            }
        });
        box.addView(e, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));

        countView = new TextView(act);
        countView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        countView.setTextColor(Theme.sub);
        countView.setSingleLine(true);
        countView.setPadding(sx(14), 0, 0, 0);
        box.addView(countView);
        return box;
    }

    private static void paintSword() {
        content.addView(placeholder("刀剑：按刀名一列排开 —— 多少振、在哪、気力、伤情。\n还没接识别，先摆位置。"));
    }

    private static void paintEquip() {
        content.addView(placeholder("刀装：全部刀装一列列出，每行标总数和「装 N · 未装 M」。\n还没接识别，先摆位置。"));
    }

    /* ==================== 状况页：读「实时状态」那套存盘，按定稿摆 ==================== */

    private static final java.util.List<StLive> stLives = new java.util.ArrayList<>();
    private static android.os.Handler stTick;
    private static long stLastTs = -1, barNbAt = 0;
    private static TextView barNb;

    /** 一条正在走的状况行：到点就把状态词换成完成类、时间清成破折号 */
    private static final class StLive {
        TextView st, tm, eta;
        long at;
        String done;
    }

    private static final Runnable stRun = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            for (StLive l : stLives) {
                if (l.at <= 0) continue;
                if (now >= l.at) {
                    l.at = 0;
                    if (l.st != null) { l.st.setText(l.done); l.st.setTextColor(Theme.primaryD); }
                    if (l.tm != null) { l.tm.setText("\u2014"); l.tm.setTextColor(Theme.sub); }
                    if (l.eta != null) l.eta.setText("");
                } else if (l.tm != null) {
                    l.tm.setText(shortT(l.at - now));
                }
            }
            if (barNb != null && barNbAt > 0) {
                if (now >= barNbAt) { barNbAt = 0; barNb.setText("\u2014"); }
                else barNb.setText(shortT(barNbAt - now));
            }
            boolean live = stTick != null && stLives.size() > 0;
            if (live) stTick.postDelayed(stRun, 500);
            /* 别处（实时状态页、任务流程）刚读完 → 这一页跟着换，不用再手点 */
            if (act != null && cur == 2) {
                long ts = sp().getLong(Realtime.K_TS, 0L);
                if (ts > 0 && ts != stLastTs) { stLastTs = ts; paintPage(); }
            }
        }
    };

    private static android.content.SharedPreferences sp() {
        return act.getSharedPreferences(MainActivity.PREF, android.content.Context.MODE_PRIVATE);
    }

    private static void paintStatus() {
        stLives.clear();
        barNb = null;
        barNbAt = 0;
        long base = sp().getLong(Realtime.K_TS, 0L);
        String nb = sp().getString(Realtime.K_NAIBAN, "");

        content.addView(naibanCard(base, nb));
        content.addView(statusCard("远征", base, Realtime.K_TEAM, 5, 0,
                "遠征中", "已帰還", "部隊", "待機中"));
        content.addView(statusCard("锻刀", base, Realtime.K_FORGE, 4, 10,
                "鍛刀中", "鍛刀完成", "鍛錬所", "未使用"));
        content.addView(statusCard("手入", base, Realtime.K_HEAL, 4, 5,
                "手入中", "手入完成", "手入部屋", "未使用"));

        fillBar();
        if (stTick == null) stTick = new android.os.Handler(android.os.Looper.getMainLooper());
        stTick.removeCallbacks(stRun);
        stTick.postDelayed(stRun, 500);
    }

    /** 内番：一条轻卡，右上角放「点检时间 + 刷新」，右列叠剩余倒计时与「预计 HH:mm 归来」 */
    private static LinearLayout naibanCard(long base, String nb) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(Theme.card, dpLs(9)));
        card.setPadding(dpLs(10), dpLs(4), dpLs(10), dpLs(5));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dpLs(9);
        card.setLayoutParams(clp);

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView stamp = new TextView(act);
        stamp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        stamp.setTextColor(Theme.sub);
        stamp.setIncludeFontPadding(false);
        stamp.setText(base > 0 ? "点检 " + new java.text.SimpleDateFormat("MM-dd HH:mm",
                java.util.Locale.US).format(new java.util.Date(base)) : "点检 未采集");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tlp.rightMargin = dpLs(8);
        top.addView(stamp, tlp);

        TextView rf = Ledger.refreshButton(act, Neimu::refreshPage);
        top.addView(rf, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dpLs(24)));
        card.addView(top);

        LinearLayout one = new LinearLayout(act);
        one.setOrientation(LinearLayout.HORIZONTAL);
        one.setGravity(Gravity.CENTER_VERTICAL);
        one.setPadding(0, dpLs(2), 0, dpLs(4));

        TextView t = new TextView(act);
        t.setText("内番");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setTextColor(Theme.title);
        t.setTypeface(null, Typeface.BOLD);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        one.addView(t, new LinearLayout.LayoutParams(dpLs(80),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView st = new TextView(act);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        st.setSingleLine(true);
        st.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dpLs(53),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dpLs(7);
        one.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));
        one.addView(st, slp);

        TextView b = new TextView(act);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(null, Typeface.BOLD);
        b.setGravity(Gravity.END);
        b.setIncludeFontPadding(false);
        try { b.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}

        TextView em = new TextView(act);
        em.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        em.setTextColor(Theme.sub);
        em.setGravity(Gravity.END);
        em.setIncludeFontPadding(false);

        LinearLayout rt = new LinearLayout(act);
        rt.setOrientation(LinearLayout.VERTICAL);
        rt.setGravity(Gravity.END);
        rt.addView(b);
        rt.addView(em);
        one.addView(rt, new LinearLayout.LayoutParams(dpLs(77),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        card.addView(one);

        boolean ok = nb != null && nb.length() == 8;
        long alt = ok ? Realtime.fireAt(base, nb) : -1;
        long z = sp().getLong(Realtime.K_Z[9], 0L);
        long at = (ok && z > 0 && Math.abs(z - alt) < 5000) ? z : alt;
        boolean over = at > 0 && at <= System.currentTimeMillis();
        if (base <= 0) {
            st.setText("未采集");
            st.setTextColor(Theme.disabled);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else if (ok && !over) {
            st.setText("内番中");
            st.setTextColor(Theme.text);
            b.setText(shortT(at - System.currentTimeMillis()));
            b.setTextColor(Theme.primaryD);
            String eta = Realtime.etaText(base, nb);
            em.setText(eta.length() > 0 ? eta + " 归还" : "");
            StLive l = new StLive();
            l.st = st; l.tm = b; l.eta = em; l.at = at; l.done = "内番完成";
            stLives.add(l);
        } else if (ok && over) {
            st.setText("内番完成");
            st.setTextColor(Theme.primaryD);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else if (nb != null && nb.length() > 0) {
            st.setText(nb);
            st.setTextColor(Theme.sub);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else {
            st.setText("未识别");
            st.setTextColor(Theme.disabled);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        }
        return card;
    }

    /** 一块：标题 + n 行「原生行名 / 状态词 / 时间叠预计」，块内不写占用数（汇总条已有） */
    private static LinearLayout statusCard(String title, long base, String[] keys, int n, int zOff,
                                           String running, String done, String prefix, String idle) {
        LinearLayout card = new LinearLayout(act);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(round(Theme.card, dpLs(9)));
        card.setPadding(dpLs(10), dpLs(4), dpLs(10), dpLs(5));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dpLs(9);
        card.setLayoutParams(clp);

        TextView h = new TextView(act);
        h.setText(title);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.setTextColor(Theme.title);
        h.setTypeface(null, Typeface.BOLD);
        h.setIncludeFontPadding(false);
        h.setPadding(0, dpLs(3), 0, dpLs(2));
        card.addView(h);

        for (int i = 0; i < n; i++) {
            View ln = new View(act);
            ln.setBackgroundColor(Theme.line);
            card.addView(ln, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dpLs(0.34f))));
            card.addView(stRow(prefix + cnNum(i), sp().getString(keys[i], ""), base,
                    sp().getLong(Realtime.K_Z[zOff + i], 0L), running, done, idle));
        }
        return card;
    }

    /** 一行：行名（游戏原生叫法）/ 状态词（定宽左对齐）/ 右侧叠倒计时与「预计 HH:mm」 */
    private static LinearLayout stRow(String name, String v, long base, long z,
                                      String running, String done, String idle) {
        LinearLayout r = new LinearLayout(act);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, dpLs(6), 0, dpLs(6));

        TextView nm = new TextView(act);
        nm.setText(name);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        nm.setTextColor(Theme.sub);
        nm.setSingleLine(true);
        nm.setIncludeFontPadding(false);
        r.addView(nm, new LinearLayout.LayoutParams(dpLs(80),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        r.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        TextView st = new TextView(act);
        st.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        st.setSingleLine(true);
        st.setIncludeFontPadding(false);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dpLs(53),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dpLs(7);
        r.addView(st, slp);

        TextView b = new TextView(act);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(null, Typeface.BOLD);
        b.setGravity(Gravity.END);
        b.setIncludeFontPadding(false);
        try { b.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}

        TextView em = new TextView(act);
        em.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        em.setTextColor(Theme.sub);
        em.setGravity(Gravity.END);
        em.setIncludeFontPadding(false);

        LinearLayout rt = new LinearLayout(act);
        rt.setOrientation(LinearLayout.VERTICAL);
        rt.setGravity(Gravity.END);
        rt.addView(b);
        rt.addView(em);
        r.addView(rt, new LinearLayout.LayoutParams(dpLs(77),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        boolean ok = v != null && v.length() == 8;
        long alt = ok ? Realtime.fireAt(base, v) : -1;
        long at = (ok && z > 0 && Math.abs(z - alt) < 5000) ? z : alt;
        boolean over = at > 0 && at <= System.currentTimeMillis();
        if (base <= 0) {
            st.setText("未采集");
            st.setTextColor(Theme.disabled);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else if (ok && !over) {
            st.setText(running);
            st.setTextColor(Theme.text);
            b.setText(shortT(at - System.currentTimeMillis()));
            b.setTextColor(Theme.primaryD);
            em.setText(Realtime.etaText(base, v));
            StLive l = new StLive();
            l.st = st; l.tm = b; l.eta = em; l.at = at; l.done = done;
            stLives.add(l);
        } else if (ok && over) {
            st.setText(done);
            st.setTextColor(Theme.primaryD);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else if (v != null && v.length() > 0) {
            st.setText(v);
            st.setTextColor("完成".equals(v) ? Theme.primaryD : Theme.sub);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        } else {
            st.setText("未识别");
            st.setTextColor(Theme.disabled);
            b.setText("\u2014");
            b.setTextColor(Theme.sub);
        }
        return r;
    }

    /** 汇总条：内番走倒计时，其余三个写占用格数 n/总数 */
    private static void fillBar() {
        if (act == null) return;
        android.content.SharedPreferences s = sp();
        long base = s.getLong(Realtime.K_TS, 0L);
        if (base <= 0) {
            fillBar();
            barNb = null;
            barNbAt = 0;
            return;
        }
        String nb = s.getString(Realtime.K_NAIBAN, "");
        boolean nbOk = nb != null && nb.length() == 8;
        long z = s.getLong(Realtime.K_Z[9], 0L);
        long alt = nbOk ? Realtime.fireAt(base, nb) : -1;
        long at = (nbOk && z > 0 && Math.abs(z - alt) < 5000) ? z : alt;
        barNb = barVals[0];
        barNbAt = at > System.currentTimeMillis() ? at : 0;
        if (barNb != null) barNb.setText(barNbAt > 0
                ? shortT(barNbAt - System.currentTimeMillis()) : "\u2014");
        if (barVals[1] != null)
            barVals[1].setText(used(s, Realtime.K_FORGE, 4, "未使用") + "/4");
        if (barVals[2] != null)
            barVals[2].setText(used(s, Realtime.K_TEAM, 5, "待機中") + "/5");
        if (barVals[3] != null)
            barVals[3].setText(used(s, Realtime.K_HEAL, 4, "未使用") + "/4");
    }

    private static int used(android.content.SharedPreferences s, String[] keys, int n, String idleWord) {
        int c = 0;
        for (int i = 0; i < n; i++) {
            String v = s.getString(keys[i], "");
            if (v != null && v.length() > 0 && !idleWord.equals(v)) c++;
        }
        return c;
    }

    /** 剩余毫秒 → 一小时内 m:ss，超过一小时 h:mm:ss（远征常见几十小时） */
    private static String shortT(long ms) {
        long s2 = Math.max(0, (ms + 999) / 1000);
        long h = s2 / 3600, m = (s2 % 3600) / 60, ss = s2 % 60;
        if (h > 0) return String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, ss);
        return String.format(java.util.Locale.US, "%d:%02d", m, ss);
    }

    private static String cnNum(int i) {
        String[] a = {"一", "二", "三", "四", "五"};
        return a[Math.max(0, Math.min(4, i))];
    }

    private static View placeholder(String text) {
        TextView t = new TextView(act);
        t.setText(text);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTextColor(Theme.sub);
        t.setLineSpacing(0, 1.4f);
        t.setBackground(round(Theme.soft, sx(18)));
        t.setPadding(sx(30), sx(22), sx(30), sx(22));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = sx(16);
        t.setLayoutParams(lp);
        return t;
    }

    /* ---------------- 页级一行按当前页填 ---------------- */

    private static void paintPageRow() {
        if (pageRowView != null) pageRowView.setVisibility(cur == 2 ? View.GONE : View.VISIBLE);
        if (tsView == null) return;
        String ts = Ledger.tsLatest(act);
        tsView.setText(ts.isEmpty() ? "点检 —" : "点检 " + ts);
        rfBtn.setText(busy ? Ledger.BUSY_TEXT : "刷新");
        rfBtn.setAlpha(busy ? 0.5f : 1f);
    }

    /* ---------------- 刷新 ---------------- */

    /** 页首那颗：一次通读全部（走台账那套扫描），读完这页也重填 */
    private static void refreshAll() {
        if (busy) return;
        busy = true;
        paintPageRow();
        Ledger.afterScan = () -> {
            busy = false;
            repaint();
        };
        Ledger.refresh(act);
    }

    /** 每页那颗：现在只有物品页有识别，其余页还没接，如实提示 */
    private static void refreshPage() {
        if (busy) return;
        if (cur == 2) {
            /* 状况页：走实时状态那一套（回本丸 → 点状況 → 读 14 项 → 收面板），读完这里自动换 */
            VdCore core = MainActivity.INSTANCE == null ? null : MainActivity.INSTANCE.rtCore();
            if (core == null) {
                toast("服务还没连上，稍等再试");
                return;
            }
            Realtime.manualRefresh(act, core);
            return;
        }
        if (cur != 3) {
            toast("这一页还没接识别，先用物品页或页首那颗刷新");
            return;
        }
        refreshAll();
    }

    /** 整页重画：扫描结束、切页、切主题都走这里 */
    private static void repaint() {
        if (root == null) return;
        busy = false;
        paintTabs();
        paintPage();
        fillBar();
        paintPageRow();
    }

    /* ---------------- 小工具 ---------------- */

    private static int sx(float px1440) {
        return (int) Math.round(px1440 * scale);
    }

    private static int dpLs(float d) {
        return act == null ? Math.round(d * 3f)
                : Math.round(d * act.getResources().getDisplayMetrics().density);
    }

    private static int dpColor(int light) {
        return Theme.c(light);
    }

    private static GradientDrawable round(int color, int radius) {
        return round(color, radius, 0, 0);
    }

    private static GradientDrawable round(int color, int radius, int stroke, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radius);
        if (stroke > 0) g.setStroke(stroke, strokeColor);
        return g;
    }

    /** 收起软键盘：按下「搜索」就收，别一直挂在屏幕上 */
    private static void hideKeyboard(View v) {
        try {
            android.view.inputmethod.InputMethodManager im = (android.view.inputmethod.InputMethodManager)
                    act.getSystemService(Activity.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
            v.clearFocus();
        } catch (Throwable ignored) {}
    }

    private static void toast(String s) {
        try { Toast.makeText(act, s, Toast.LENGTH_SHORT).show(); } catch (Throwable ignored) {}
    }
}
