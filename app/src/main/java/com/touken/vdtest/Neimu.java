package com.touken.vdtest;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.AbsoluteSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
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
    private static LinearLayout swCard;   /* 刀剑页那张卡：搜索时只重填它 */
    private static LinearLayout pageRowView;   /* 页级那一行：状况页整行收起，刷新挪进内番卡右上 */
    private static LinearLayout filterBtn;     /* 刀剑页搜索框右边那颗筛选小按钮 */
    private static android.app.Dialog filterDlg;   /* 当前弹着的筛选选择框，点「完成」只认它 */
    private static FunnelView funnelIcon;      /* 漏斗图标：自绘，颜色跟主题走 */

    private static int cur = 0;      /* 停在刀剑页：这页刚按定稿做完 */
    private static String q = "";    /* 物品页搜索词 */
    private static boolean busy;     /* 这一轮读取还没回来 */

    /* ---------------- 刀剑页筛选（只影响这一页怎么显示，不动采集到的数据） ----------------
       三类各自独立：刀种可多选（点几个都算），极化、状态各自单选（点第二次取消）。
       空集合 / -1 都表示这一类「不限制」。 */
    private static final java.util.LinkedHashSet<String> fKd = new java.util.LinkedHashSet<>();
    private static int fPol = -1;    /* -1 全部 / 0 初 / 1 極 */
    private static int fInj = -1;    /* -1 全部 / 0 良好 / 1 軽傷 / 2 中傷 / 3 重傷 / 4 遠征 */
    private static final String[] F_KD = {"短刀", "脇差", "打刀", "太刀", "大太刀",
            "薙刀", "槍", "弓", "銃", "剣"};


    /* ==============================  页面  ============================== */

    public static View page(Activity a) {
        act = a;
        scale = a.getResources().getDisplayMetrics().widthPixels / 1440f;
        Ledger.adopt(a);
        Ledger.afterScan = Neimu::repaint;
        swLoad();          /* 覆盖安装 / 重开 App 后，先显示上次采集到的刀剑榜 */

        root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(sx(30), sx(18), sx(30), sx(18));

        LinearLayout headCard = new LinearLayout(a);
        headCard.setOrientation(LinearLayout.VERTICAL);
        headCard.setBackground(round(Theme.card, sx(18)));
        headCard.setPadding(sx(54), sx(20), sx(54), sx(20));
        headCard.addView(Ledger.header(a, Neimu::refreshAll, Neimu::repaint, Neimu::resetAsk));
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

    /* ---------------- 页首「重置」：只清这四页采集到的数据 ---------------- */

    /** 重置前问一句：这是清数据的动作，点错了要重新采一遍 */
    private static void resetAsk() {
        if (act == null) return;
        new android.app.AlertDialog.Builder(act)
                .setTitle("重置本丸内務")
                .setMessage("清空已采集到的数据，四页都回到「未采集」：\n"
                        + "· 物品页：審神者、資源 / 貨幣 / 札 / 補給\n"
                        + "· 状况页：内番 / 锻刀 / 远征 / 手入、各部队状态\n"
                        + "· 刀剑页：已采集的刀名与数值（连本机缓存一起清）\n"
                        + "· 刀装（还没接识别，现在本来就是空的）\n\n"
                        + "任务配置、左列排列顺序、到点提醒都不受影响。")
                .setNegativeButton("取消", null)
                .setPositiveButton("重置", (d, w) -> resetDo())
                .show();
    }

    /** 只清 lg.*（物品页那套台账）与 rt.*（状况页那套实时状态）；rt.rem.* 是提醒开关，留着 */
    private static void resetDo() {
        if (act == null) return;
        android.content.SharedPreferences s = sp();
        android.content.SharedPreferences.Editor ed = s.edit();
        for (String k : s.getAll().keySet()) {
            if (k == null) continue;
            if (k.startsWith("rt.rem.")) continue;
            if (k.startsWith("lg.") || k.startsWith("rt.") || k.startsWith("sw.")) ed.remove(k);
        }
        ed.apply();

        Ledger.resetMemory();
        swForget();               /* 刀剑页落盘也一起清，不然重开又冒出来 */
        busy = false;
        stLives.clear();          /* 在办条上挂着的倒计时行一并撤掉 */
        barNbAt = 0;
        stLastTs = 0;
        stWaitAt = 0;
        VdService.logS("本丸内務：已重置（四页采集数据清空，配置与提醒未动）");
        toast("已重置，点「刷新」重新采集");
        repaint();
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
        int tsMax = textMax("\u70b9\u68c0 00:00") + dpLs(4);

        /* 搜索框不用占满：宽度按「刀剑页要让出筛选按钮 / 别的页不用让」统一算，
           剩下的宽度留给中间的空白，刷新和点检照旧贴右边 */
        int searchW = searchWidthFor(cur);

        searchHolder = new LinearLayout(a);
        searchHolder.setOrientation(LinearLayout.VERTICAL);
        r.addView(searchHolder, new LinearLayout.LayoutParams(searchW, ROW_H));

        /* 筛选按钮：漏斗图标 + 淡底小方框，紧贴搜索框右侧（8dp 空档走 margin，
           收起时连空档一起消失）。只有刀剑页用得上，别的页在 paintFilterBtn 里藏起来。 */
        filterBtn = new LinearLayout(a);
        filterBtn.setOrientation(LinearLayout.HORIZONTAL);
        filterBtn.setGravity(Gravity.CENTER);
        funnelIcon = new FunnelView(a);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dpLs(15), dpLs(15));
        ilp.gravity = Gravity.CENTER;
        filterBtn.addView(funnelIcon, ilp);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ROW_H, ROW_H);
        flp.leftMargin = dpLs(8);
        r.addView(filterBtn, flp);
        Ledger.press(filterBtn, Neimu::openFilter);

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

    /* ---------------- 刀剑页：筛选按钮 + 弹出的选择框 ---------------- */

    /** 漏斗图标：系统字库里没有这个字形，自己画一个描边漏斗，颜色跟主题走 */
    private static final class FunnelView extends View {
        private final android.graphics.Paint p =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();

        FunnelView(Activity a) {
            super(a);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            p.setStrokeWidth(dpLs(1.6f));
            p.setColor(Theme.primaryD);
        }

        void setIconColor(int c) {
            if (p.getColor() != c) {
                p.setColor(c);
                invalidate();
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float s = Math.min(getWidth(), getHeight()) * 0.62f / 2f;   /* 图标占方框六成 */
            path.reset();
            path.moveTo(cx - s * 0.92f, cy - s * 0.86f);
            path.lineTo(cx + s * 0.92f, cy - s * 0.86f);
            path.lineTo(cx + s * 0.14f, cy + s * 0.06f);
            path.lineTo(cx + s * 0.14f, cy + s * 0.88f);
            path.lineTo(cx - s * 0.14f, cy + s * 0.88f);
            path.lineTo(cx - s * 0.14f, cy + s * 0.06f);
            path.close();
            cv.drawPath(path, p);
        }
    }


    /** 三类里有一类不动就算「不限制」，全都空着才是「没有筛选」 */
    private static boolean filterOn() {
        return !fKd.isEmpty() || fPol >= 0 || fInj >= 0;
    }

    /** 一把刀过不过当前筛选。没读到的字段（刀种空、极化 -1、伤情 -1）只在对应项不限制时才放行 */
    private static boolean swMatch(Sw s) {
        if (!fKd.isEmpty()) {
            String k = s.kd == null ? "" : s.kd.trim();
            if (k.isEmpty()) return false;
            boolean hit = false;
            for (String f : fKd) {
                /* 存的是完整刀种名；「大太刀」和「太刀」靠整串比对区分，不会互相命中 */
                if (k.equals(f) || k.startsWith(f.substring(0, 1))) { hit = true; break; }
            }
            if (!hit) return false;
        }
        if (fPol >= 0 && s.pol != fPol) return false;
        if (fInj >= 0 && s.injK != fInj) return false;
        return true;
    }

    /** 页级行里那颗按钮：只有刀剑页露出来，筛选生效时换成实心主色 */
    private static void paintFilterBtn() {
        if (filterBtn == null || act == null || searchHolder == null) return;
        filterBtn.setVisibility(cur == 0 ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams slp = (LinearLayout.LayoutParams) searchHolder.getLayoutParams();
        int want = searchWidthFor(cur);
        if (slp != null && slp.width != want) {
            slp.width = want;
            searchHolder.setLayoutParams(slp);
        }
        filterBtn.setEnabled(!busy);
        filterBtn.setAlpha(busy ? 0.45f : 1f);
        boolean on = filterOn();
        filterBtn.setBackground(round(on ? Theme.primary : Theme.soft2, dpLs(9),
                Math.max(1, dpLs(1)), Theme.line));
        if (funnelIcon != null) funnelIcon.setIconColor(on ? Theme.onPrimary : Theme.primaryD);
    }

    /** 12sp 那档字量一段文字有多宽：页级行里几件东西的宽度都按它定 */
    private static int textMax(String s) {
        android.text.TextPaint tp = new android.text.TextPaint();
        tp.setTextSize(spToPx(12));
        tp.setTypeface(Typeface.DEFAULT);
        return (int) Math.ceil(tp.measureText(s));
    }

    /** 搜索框该多宽：刀剑页要给右边的筛选按钮让位 */
    private static int searchWidthFor(int tab) {
        if (act == null) return dpLs(132);
        int avail = act.getResources().getDisplayMetrics().widthPixels - 2 * sx(30) - 2 * sx(6);
        int rfMax = textMax(Ledger.BUSY_TEXT) + dpLs(24);
        int tsMax = textMax("\u70b9\u68c0 00:00") + dpLs(4);
        int filtSpace = tab == 0 ? dpLs(24) + dpLs(8) : 0;
        int w = Math.max(dpLs(110),
                Math.min(dpLs(150), avail - rfMax - tsMax - dpLs(14) - filtSpace));
        if (tab == 0) w = Math.max(dpLs(100), Math.min(dpLs(132), w));
        return w;
    }

    /** 点漏斗：底部弹出一张选择框，分刀种 / 极化 / 状态三类，选完点「完成」收起 */
    private static void openFilter() {
        if (act == null) return;
        /* 采集中整册在翻、行还在往列表里加，这时候筛出来的东西没有意义，直接拦下来 */
        if (busy) {
            toast("正在采集，等这一轮采完再筛");
            return;
        }
        final android.app.Dialog d = new android.app.Dialog(act,
                android.R.style.Theme_Translucent_NoTitleBar);
        /* 选择框贴着那颗漏斗按钮的下沿展开：太靠底就离按钮太远，看着像两块不相干的东西 */
        int padTop = dpLs(96);
        if (filterBtn != null) {
            try {
                int[] b = new int[2];
                filterBtn.getLocationOnScreen(b);
                int[] w0 = new int[2];
                android.view.View decor = act.getWindow() == null ? null
                        : act.getWindow().getDecorView();
                if (decor != null) decor.getLocationOnScreen(w0);
                padTop = Math.max(dpLs(40), b[1] + filterBtn.getHeight() + dpLs(8) - w0[1]);
            } catch (Throwable ignored) { }
        }
        LinearLayout wrap = new LinearLayout(act);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.TOP);
        wrap.setPadding(dpLs(14), padTop, dpLs(14), dpLs(18));

        final LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(round(Theme.card, dpLs(14), Math.max(1, dpLs(1)), Theme.line));
        box.setPadding(dpLs(16), dpLs(14), dpLs(16), dpLs(12));
        fillFilterBox(box);
        wrap.addView(box, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        d.setContentView(wrap, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        d.setCanceledOnTouchOutside(true);
        android.view.Window win = d.getWindow();
        if (win != null) {
            win.setGravity(Gravity.TOP);
            win.setBackgroundDrawable(new ColorDrawable(0x00000000));
            android.view.WindowManager.LayoutParams wl = win.getAttributes();
            wl.dimAmount = 0.35f;
            win.setAttributes(wl);
        }
        d.setOnDismissListener(dd -> filterDlg = null);
        filterDlg = d;
        d.show();
    }

    /** 选择框内容每次点选都整块重画：选中状态、当前命中数都跟着变 */
    private static void fillFilterBox(final LinearLayout box) {
        box.removeAllViews();

        /* 顶行：左边标题，最右边那颗「全選択」图标 —— 点一下把所有勾撤掉，回到全部 */
        LinearLayout head = new LinearLayout(act);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(act);
        t.setText("絞り込み");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.title);
        t.setIncludeFontPadding(false);
        head.addView(t);
        View hp = new View(act);
        head.addView(hp, new LinearLayout.LayoutParams(0, 1, 1f));

        LinearLayout allBtn = new LinearLayout(act);
        allBtn.setOrientation(LinearLayout.HORIZONTAL);
        allBtn.setGravity(Gravity.CENTER);
        allBtn.setBackground(round(Theme.soft, dpLs(9), Math.max(1, dpLs(1)), Theme.line));
        LinearLayout.LayoutParams alip = new LinearLayout.LayoutParams(dpLs(16), dpLs(16));
        alip.gravity = Gravity.CENTER;
        allBtn.addView(new ResetView(act), alip);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(dpLs(26), dpLs(26));
        ablp.leftMargin = dpLs(6);
        head.addView(allBtn, ablp);
        Ledger.press(allBtn, () -> {
            fKd.clear();
            fPol = -1;
            fInj = -1;
            refreshFilter(box);
        });
        box.addView(head);

        /* 刀种：游戏里那一排刀种全列出来，一个都不选就等于是全部；可多选，点一下开再点一下关 */
        box.addView(groupLabel("刀种（不选＝全部）"));
        box.addView(hscroll(kdRow(new String[]{"短刀", "脇差", "打刀", "太刀", "大太刀"}, false, box)));
        box.addView(hscroll(kdRow(new String[]{"薙刀", "槍", "弓", "銃", "剣"}, false, box)));

        /* 极化：就「初」「極」两颗，互斥；再点一次取消，回到全部 */
        box.addView(groupLabel("極・初"));
        LinearLayout pol = new LinearLayout(act);
        pol.setOrientation(LinearLayout.HORIZONTAL);
        pol.setGravity(Gravity.CENTER_VERTICAL);
        pol.addView(fChip("初", fPol == 0, () -> { fPol = fPol == 0 ? -1 : 0; refreshFilter(box); }), chipLp(0));
        pol.addView(fChip("極", fPol == 1, () -> { fPol = fPol == 1 ? -1 : 1; refreshFilter(box); }), chipLp(6));
        box.addView(hscroll(pol));

        /* 底部：完成 */
        TextView done = new TextView(act);
        done.setText("完成");
        done.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        done.setTextColor(Theme.primaryD);
        done.setGravity(Gravity.CENTER);
        done.setIncludeFontPadding(false);
        done.setPadding(0, dpLs(8), 0, dpLs(8));
        done.setBackground(round(Theme.soft, dpLs(9), Math.max(1, dpLs(1)), Theme.line));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dlp.topMargin = dpLs(14);
        box.addView(done, dlp);
        Ledger.press(done, () -> {
            if (filterDlg != null) filterDlg.dismiss();
        });
    }

    /** 点一下 chip 之后的统一收尾：重画选择框、重填列表、更新命中数和按钮配色 */
    private static void refreshFilter(LinearLayout box) {
        fillFilterBox(box);
        fillSwordCard();
        paintCount();
        paintFilterBtn();
    }

    /** 「全選択」图标：一个顺时针的回头箭头，点一下把选择框里的勾全撤了 */
    private static final class ResetView extends View {
        private final android.graphics.Paint p =
                new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF r = new android.graphics.RectF();
        private final android.graphics.Path tip = new android.graphics.Path();

        ResetView(Activity a) {
            super(a);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeWidth(dpLs(1.6f));
            p.setColor(Theme.sub);
        }

        @Override
        protected void onDraw(android.graphics.Canvas cv) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            float rad = Math.min(getWidth(), getHeight()) * 0.30f;
            r.set(cx - rad, cy - rad, cx + rad, cy + rad);
            cv.drawArc(r, -50f, 280f, false, p);
            /* 箭头画在弧的起点 (-50°) 上，指向切线方向 */
            double a = Math.toRadians(-50);
            float ax = cx + rad * (float) Math.cos(a), ay = cy + rad * (float) Math.sin(a);
            float w = rad * 0.55f;
            tip.reset();
            tip.moveTo(ax - w * 0.15f, ay - w * 0.55f);
            tip.lineTo(ax + w * 0.85f, ay - w * 0.10f);
            tip.lineTo(ax - w * 0.15f, ay + w * 0.40f);
            cv.drawPath(tip, p);
        }
    }

    /** 刀种一行：每个字点一下开 / 关（一个都不选就等于是全部） */
    private static LinearLayout kdRow(String[] kds, boolean withAll, final LinearLayout box) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (final String k : kds) {
            row.addView(fChip(k, fKd.contains(k), () -> {
                if (!fKd.remove(k)) fKd.add(k);
                refreshFilter(box);
            }), chipLp(row.getChildCount() == 0 ? 0 : 6));
        }
        return row;
    }

    /** 一颗可选小方块：选中是实心主色，未选中是淡底细描边 */
    private static TextView fChip(String label, boolean on, Runnable onClick) {
        TextView c = new TextView(act);
        c.setText(label);
        c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        c.setIncludeFontPadding(false);
        c.setSingleLine(true);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dpLs(11), dpLs(6), dpLs(11), dpLs(6));
        c.setTextColor(on ? Theme.onPrimary : Theme.text);
        c.setBackground(round(on ? Theme.primary : Theme.soft, dpLs(9),
                Math.max(1, dpLs(1)), on ? Theme.primary : Theme.line));
        if (onClick != null) Ledger.press(c, onClick);
        return c;
    }

    private static LinearLayout.LayoutParams chipLp(int leftDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dpLs(leftDp);
        return p;
    }

    /** 类别标题：刀种 / 极化 / 状态 */
    private static TextView groupLabel(String s) {
        TextView t = new TextView(act);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        t.setTextColor(Theme.sub);
        t.setIncludeFontPadding(false);
        t.setPadding(0, dpLs(12), 0, dpLs(6));
        return t;
    }

    /** 一行 chip 套横向滚动：窄屏放不下就左右滑，绝不被裁掉 */
    private static android.widget.HorizontalScrollView hscroll(View row) {
        android.widget.HorizontalScrollView h = new android.widget.HorizontalScrollView(act);
        h.setHorizontalScrollBarEnabled(false);
        h.setOverScrollMode(View.OVER_SCROLL_NEVER);
        h.addView(row);
        return h;
    }

    /* ---------------- 内容区：四页各自一块 ---------------- */

    private static void paintPage() {
        if (content == null) return;
        content.removeAllViews();
        listBox = null;
        swCard = null;
        countView = null;
        searchHolder.removeAllViews();
        /* 只有内容是列表的三页要搜索框；状况是四张在办卡，没必要搜 */
        boolean needSearch = cur != 2;
        searchHolder.setVisibility(needSearch ? View.VISIBLE : View.GONE);
        if (needSearch) searchHolder.addView(buildSearch(hintOf(cur)));
        /* 筛选只服务刀剑页：别的页那颗连空档一起收起，搜索框回到原来的宽度 */
        paintFilterBtn();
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
        if (cur == 0) {
            String key = q.trim();
            java.util.List<Sw> src = SW_DEMO ? java.util.Arrays.asList(DEMO_SW) : swList;
            if (!SW_DEMO && src.isEmpty()) {
                countView.setText("共 —");
                return;
            }
            int hit = 0;
            for (Sw s : src) if ((key.isEmpty() || s.nm.contains(key)) && swMatch(s)) hit++;
            boolean pure = key.isEmpty() && !filterOn();
            if (pure) {
                /* 读到的把数和游戏里持有的对不上时，直接把两个数摆出来，别只报一个「共 N 振」 */
                countView.setText(swHold > 0 && hit != swHold
                        ? ("已读 " + hit + " / " + swHold) : ("共 " + hit + " 振"));
            } else countView.setText("命中 " + hit + " / " + src.size());
            return;
        }
        if (cur != 3) {
            /* 刀装还没接识别：先只给单位，不编数字 */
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
                } else if (cur == 0) {
                    fillSwordCard();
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

    /* ==================== 刀剑页：照搬游戏「刀劍男士一覽」的版式 ==================== */
    /*
     * 一格一把刀：左边刀名（带「極」小标），接着刀种单字圆标、Lv、気力、伤情，
     * 下一行是 8 项属性的方格表 —— 表头照游戏原色（绿/朱红/天蓝/橙/黄绿/品红/紫/钢蓝），
     * 数值格 满 = 米黄底、未满 = 白底，数字一律不加粗不改色。
     * 各列宽度全部写死，字数变多变少都从同一个起点排，不左右摆。
     *
     * 换算：设计稿按 1080 宽画，1 CSS px = 1/3 dp（360dp 基准屏）。
     * 真机比 360dp 宽时（411dp 等）所有尺寸、字号都要等比放大 ——
     * 字号得折回 sp，不能照 360dp 的值写死，否则字被压小、Lv 和気力会挤出格子。
     */

    /** 演示数据开关：默认关 —— 刀剑还没抓取，页面上不摆假数字 */
    private static final boolean SW_DEMO = false;

    /** 表头 8 项：気力不进格子，单独挂在名字那一行 */
    private static final String[] SW_HEAD = {"生存", "打撃", "統率", "機動", "衝力", "偵察", "隠蔽", "必殺"};
    private static final int[] SW_IDX = {0, 2, 3, 4, 5, 6, 7, 8};   /* 0 生存 1 気力 2~8 属性 */

    /** 游戏原版表头色 */
    private static final int[] SW_HC_L = {0xFF38A666, 0xFFE64E31, 0xFF64BAE6, 0xFFEFA30E,
                                         0xFF82B955, 0xFFDE6C93, 0xFF8A73BF, 0xFF678FB1};

    /** 章位上的文字：0~3 是伤情，4 是「遠征」这类占同一位置的状態章 */
    private static final String[] INJ_TXT = {"良好", "軽傷", "中傷", "重傷", "遠征"};

    /** 一把刀的一行数据 */
    private static final class Sw {
        String nm = "", kd = "", kyo = "", inj = "";
        int injK;                 /* 0 良好 / 1 軽傷 / 2 中傷 / 3 重傷 */
        int lv;
        int rp;                  /* 乱舞 Lv（0 = 还没读到） */
        int pol = -1;            /* 极化：-1 未知 / 0 初 / 1 極 */
        int[] v = new int[9];     /* 生存 気力 打 統 機 衝 偵 隠 必 */
        int mxLife, mxKi;
        boolean[] full = new boolean[9];
    }

    private static Sw sw(String nm, String kd, String kyo, int lv,
                         int injK, int[] v, int mxLife, int mxKi, int... fullIdx) {
        Sw s = new Sw();
        s.nm = nm; s.kd = kd; s.kyo = kyo; s.lv = lv; s.injK = injK;
        s.inj = new String[]{"良好", "軽傷", "中傷", "重傷"}[Math.max(0, Math.min(3, injK))];
        s.v = v; s.mxLife = mxLife; s.mxKi = mxKi;
        for (int i : fullIdx) if (i >= 0 && i < 9) s.full[i] = true;
        return s;
    }

    /** 演示用的一屏样张（只有 SW_DEMO 打开时才出现） */
    private static final Sw[] DEMO_SW = {
            sw("博多藤四郎", "短", "", 199, 0,
                    new int[]{68, 97, 99, 88, 159, 49, 113, 112, 51}, 68, 100,
                    0, 2, 3, 4, 5, 7, 8),
            sw("白山吉光", "剣", "", 199, 0,
                    new int[]{109, 57, 115, 158, 64, 75, 79, 76, 63}, 109, 100,
                    0, 3),
            sw("五虎退", "短", "", 199, 1,
                    new int[]{66, 94, 100, 89, 156, 52, 107, 120, 52}, 66, 100,
                    0, 2, 4, 5),
            sw("乱藤四郎", "短", "", 199, 2,
                    new int[]{55, 100, 100, 90, 152, 52, 108, 105, 60}, 69, 100,
                    1),
            sw("江雪左文字", "太", "極", 199, 3,
                    new int[]{40, 88, 96, 132, 118, 70, 88, 94, 58}, 120, 100,
                    3, 7),
    };

    /** 刀剑页当前持有的榜：每次刷新按读到的行重填（同名按顺序各占一行） */
    private static final java.util.List<Sw> swList = new java.util.ArrayList<>();
    private static int swHold = 0, swCap = 0;   /* 所持刀劍 分子/分母 */

    /* ---------------- 刀剑页数据落盘 ----------------
       抓一次要跑游戏界面，覆盖安装 / 重启 App 后内存就空了，用户还得再跑一遍。
       所以每次读完把这一屏存进设置里（跟物品页 lg.*、状况页 rt.* 同一份 vd_pref），
       四页数据都在同一个地方，覆盖安装都不丢；「重置」会把 sw.* 一起清掉。 */

    private static final String SW_ROWS = "sw.rows", SW_AT = "sw.at",
            SW_HOLD = "sw.hold", SW_CAP = "sw.cap";
    private static boolean swLoaded = false;
    private static long swAt = 0L;             /* 上次采集时间（毫秒） */

    /** 把当前榜写成一行一把刀（tab 分隔），存进设置 */
    private static synchronized void swSave() {
        if (act == null) return;
        StringBuilder out = new StringBuilder();
        for (Sw s : swList) {
            out.append(s.nm).append('\t').append(s.kd).append('\t').append(s.kyo)
                    .append('\t').append(s.injK).append('\t').append(s.lv)
                    .append('\t').append(s.rp).append('\t').append(s.mxLife)
                    .append('\t').append(s.mxKi);
            for (int i = 0; i < 9; i++) out.append('\t').append(s.v[i]);
            for (int i = 0; i < 9; i++) out.append('\t').append(s.full[i] ? 1 : 0);
            out.append('\t').append(s.pol);          /* 第 27 列：极化，老档没有这列照样能读回 */
            out.append('\n');
        }
        swAt = System.currentTimeMillis();
        try {
            sp().edit().putString(SW_ROWS, out.toString()).putLong(SW_AT, swAt)
                    .putInt(SW_HOLD, swHold).putInt(SW_CAP, swCap).apply();
        } catch (Throwable e) {
            try { VdService.detail("[刀剑] 存盘失败 " + e); } catch (Throwable ignored) { }
        }
    }

    /** 打开本丸内務时读回上次采集的榜；没有存档就保持空的（仍然显示「未采集」） */
    private static synchronized void swLoad() {
        if (swLoaded || act == null) return;
        swLoaded = true;
        try {
            String body = sp().getString(SW_ROWS, "");
            if (body == null || body.isEmpty()) return;
            swAt = sp().getLong(SW_AT, 0L);
            swHold = sp().getInt(SW_HOLD, 0);
            swCap = sp().getInt(SW_CAP, 0);
            java.util.List<Sw> read = new java.util.ArrayList<>();
            for (String line : body.split("\n")) {
                if (line.isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 26) continue;
                Sw s = new Sw();
                s.nm = p[0];
                s.kd = p[1];
                s.kyo = p[2];
                s.injK = Integer.parseInt(p[3]);
                s.inj = INJ_TXT[s.injK >= 0 && s.injK < INJ_TXT.length ? s.injK : 4];
                s.lv = Integer.parseInt(p[4]);
                s.rp = Integer.parseInt(p[5]);
                s.mxLife = Integer.parseInt(p[6]);
                s.mxKi = Integer.parseInt(p[7]);
                for (int i = 0; i < 9; i++) s.v[i] = Integer.parseInt(p[8 + i]);
                for (int i = 0; i < 9; i++) s.full[i] = "1".equals(p[17 + i]);
                if (p.length > 26) {
                    try { s.pol = Integer.parseInt(p[26]); } catch (Throwable ignored) { s.pol = -1; }
                }
                read.add(s);
            }
            swList.clear();
            swList.addAll(read);
            try {
                VdService.detail("[刀剑] 读回上次采集 " + read.size() + " 把 时间 " + swAt);
            } catch (Throwable ignored) { }
        } catch (Throwable e) {
            try { VdService.detail("[刀剑] 读档失败 " + e); } catch (Throwable ignored) { }
        }
    }

    /** 重置时连存档一起清，不然重开 App 又冒出来 */
    private static void swForget() {
        swList.clear();
        swHold = 0;
        swCap = 0;
        swAt = 0L;
        swLoaded = true;
        if (act == null) return;
        try {
            sp().edit().remove(SW_ROWS).remove(SW_AT).remove(SW_HOLD).remove(SW_CAP).apply();
        } catch (Throwable ignored) { }
    }

    /** 认出来的一行 → 卡片数据；没读到的项一律 -1，界面照旧显示「—」不填假数 */
    private static Sw swOf(SwordBook.Row r) {
        Sw s = new Sw();
        s.nm = r.name == null ? "未识别" : r.name;
        s.injK = r.inj;                                                  /* -1 没读到就当占位 — */
        s.inj = INJ_TXT[r.inj >= 0 && r.inj < INJ_TXT.length ? r.inj : 4];
        s.lv = r.lv;
        s.rp = r.rp;
        s.pol = r.pol;
        s.kyo = r.pol == 1 ? "極" : "";                    /* 極标：名字后面那枚小 chip，初 就留空 */
        s.kd = r.kd == null ? "" : r.kd;
        java.util.Arrays.fill(s.v, -1);
        s.v[0] = r.v[0];                                    /* 生存：属性格第一格 */
        s.v[1] = r.ki;                                      /* 気力：左侧小字那行 */
        for (int i = 1; i < 8; i++) s.v[i + 1] = r.v[i];     /* 打撃 … 必殺 */
        s.mxLife = r.hpMax;
        s.mxKi = r.kiMax;
        s.full[0] = r.full[0];
        s.full[1] = r.ki >= 0 && r.kiMax > 0 && r.ki >= r.kiMax;
        for (int i = 1; i < 8; i++) s.full[i + 1] = r.full[i];
        return s;
    }

    /** 设计稿 1080 宽 → 当前屏的 px */
    private static int swW(float css) {
        if (act == null) return Math.round(css);
        return Math.round(css * act.getResources().getDisplayMetrics().widthPixels / 1080f);
    }

    /** 设计稿 1080 宽上的字号 → 当前屏的 sp */
    private static float swSp(float css) {
        if (act == null) return css / 3f;
        android.util.DisplayMetrics dm = act.getResources().getDisplayMetrics();
        return css * dm.widthPixels / 1080f / dm.density;
    }

    private static void paintSword() {
        swCard = new LinearLayout(act);
        swCard.setOrientation(LinearLayout.VERTICAL);
        swCard.setBackground(round(Theme.card, swW(26), Math.max(1, swW(2)), Theme.line));
        swCard.setPadding(swW(30), swW(14), swW(30), swW(16));
        content.addView(swCard);
        fillSwordCard();
    }

    /** 只重填卡片内部：搜索框敲字时用它，切页时整张卡重建 */
    private static void fillSwordCard() {
        if (swCard == null) return;
        swCard.removeAllViews();
        LinearLayout card = swCard;

        /* 标题行：刀劍男士一覽 + 所持刀劍 现有/上限 */
        LinearLayout h = new LinearLayout(act);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(0, swW(6), 0, swW(8));

        TextView t = new TextView(act);
        t.setText("刀劍男士一覽");
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(42));
        t.setTypeface(null, Typeface.BOLD);
        t.setTextColor(Theme.title);
        t.setIncludeFontPadding(false);
        h.addView(t);

        TextView cnt = new TextView(act);
        cnt.setText(SW_DEMO ? "所持刀劍 380/380" : holdText());
        cnt.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(31));
        cnt.setTextColor(Theme.sub);
        cnt.setIncludeFontPadding(false);
        try { cnt.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = swW(16);
        h.addView(cnt, clp);
        card.addView(h);

        if (!SW_DEMO && swList.isEmpty()) {
            /* 还没抓取：只摆一句说明，不拿样张冒充真值 */
            TextView tip = new TextView(act);
            tip.setText("还没抓取 —— 停在游戏「刀劍男士一覽」那一页，点这一页的「刷新」，"
                    + "这里就按刀名一行一把列出来。");
            tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(31));
            tip.setTextColor(Theme.disabled);
            tip.setLineSpacing(0, 1.45f);
            tip.setPadding(0, swW(28), 0, swW(20));
            card.addView(tip);
            paintCount();
            return;
        }

        String key = q == null ? "" : q.trim();
        int shown = 0;
        java.util.List<Sw> src = SW_DEMO ? java.util.Arrays.asList(DEMO_SW) : swList;
        for (Sw s : src) {
            if (key.length() > 0 && !s.nm.contains(key)) continue;
            if (!swMatch(s)) continue;
            card.addView(swItem(s, shown == 0));
            shown++;
        }
        if (shown == 0) card.addView(placeholder("无匹配"));
        paintCount();
    }

    /** 头顶那行「所持刀劍 a/b」：读不到 a/b 就退成「已读 N 振」，别让人以为本丸只有这么几把 */
    private static String holdText() {
        if (swHold > 0 || swCap > 0) return "所持刀劍 " + swHold + "/" + swCap;
        if (!swList.isEmpty()) return "已读 " + swList.size() + " 振";
        return "所持刀劍 —/—";
    }

    /** 一把刀：主行 + 属性方格表 */
    private static View swItem(Sw s, boolean first) {
        LinearLayout it = new LinearLayout(act);
        it.setOrientation(LinearLayout.VERTICAL);
        it.setPadding(0, swW(16), 0, swW(16));

        if (!first) {
            View line = new View(act);
            line.setBackgroundColor(Theme.line);
            it.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, swW(2))));
        }

        /* ---- 主行：刀种 / 刀名 / Lv / 乱舞 / 気力 / 伤情，全部定宽 ---- */
        LinearLayout l1 = new LinearLayout(act);
        l1.setOrientation(LinearLayout.HORIZONTAL);
        l1.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams l1p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        l1p.topMargin = first ? swW(14) : swW(6);
        it.addView(l1, l1p);

        /* 刀种：行首单字圆标（短 / 脇 / 打 / 太 / 大 / 槍 / 薙 / 弓 / 拳），放在刀名前面 */
        TextView kd = new TextView(act);
        /* 刀种只打一个字，跟游戏一览左边那个竖排字一致：短 / 脇 / 打 / 太 / 大 / 槍 / 薙 / 弓 */
        kd.setText(s.kd.isEmpty() ? "\u2014" : s.kd.substring(0, 1));
        kd.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(30));
        /* 读到刀种：实心主色底 + 底色上的字；没读到（占位「—」）仍走淡底，别把占位伪装成数据 */
        boolean hasKd = !s.kd.isEmpty();
        kd.setTextColor(hasKd ? Theme.onPrimary : Theme.sub);
        kd.setGravity(Gravity.CENTER);
        kd.setSingleLine(true);
        kd.setIncludeFontPadding(false);
        kd.setBackground(round(hasKd ? Theme.primary : Theme.soft, swW(34)));
        LinearLayout.LayoutParams kdlp = new LinearLayout.LayoutParams(swW(64), swW(64));
        kdlp.rightMargin = swW(12);
        l1.addView(kd, kdlp);

        /* 刀名：定宽，名字再长也不挤后面几列；「極」跟在名字后面 */
        LinearLayout nmBox = new LinearLayout(act);
        nmBox.setOrientation(LinearLayout.HORIZONTAL);
        nmBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView nm = new TextView(act);
        nm.setText(s.nm);
        nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(40));
        nm.setTextColor(Theme.text);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nm.setIncludeFontPadding(false);
        /* 名字占满这一格剩余宽度，长名往后收成省略号，也不会把「極」挤出去 */
        nmBox.addView(nm, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (s.kyo != null && s.kyo.length() > 0) {
            TextView k = new TextView(act);
            k.setText(s.kyo);
            k.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(27));
            k.setTextColor(Theme.primaryD);
            k.setIncludeFontPadding(false);
            k.setSingleLine(true);
            k.setGravity(Gravity.CENTER);
            k.setBackground(round(Theme.soft2, swW(8)));
            k.setPadding(swW(8), swW(2), swW(8), swW(2));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            klp.leftMargin = swW(10);
            nmBox.addView(k, klp);
        }
        LinearLayout.LayoutParams nmlp = new LinearLayout.LayoutParams(swW(436),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nmlp.rightMargin = swW(10);
        l1.addView(nmBox, nmlp);

        /* Lv：「Lv」和数字各自定宽，199 / 99 都停在同一处 */
        LinearLayout lvBox = new LinearLayout(act);
        lvBox.setOrientation(LinearLayout.HORIZONTAL);
        lvBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView lvT = new TextView(act);
        lvT.setText("Lv");
        lvT.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(34));
        lvT.setTextColor(Theme.sub);
        lvT.setIncludeFontPadding(false);
        lvT.setSingleLine(true);
        lvBox.addView(lvT, new LinearLayout.LayoutParams(swW(40),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView lvN = new TextView(act);
        lvN.setText(s.lv > 0 ? String.valueOf(s.lv) : "\u2014");
        lvN.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(36));
        lvN.setTextColor(Theme.sub);
        lvN.setGravity(Gravity.END);
        lvN.setIncludeFontPadding(false);
        lvN.setSingleLine(true);
        try { lvN.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        lvBox.addView(lvN, new LinearLayout.LayoutParams(swW(62),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams lvlp = new LinearLayout.LayoutParams(swW(102),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lvlp.rightMargin = swW(10);
        l1.addView(lvBox, lvlp);

        /* 乱舞：「乱」+ 数字，紧跟在刀剑 Lv 后面 */
        LinearLayout rpBox = new LinearLayout(act);
        rpBox.setOrientation(LinearLayout.HORIZONTAL);
        rpBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView rpT = new TextView(act);
        rpT.setText("乱");
        rpT.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(28));
        rpT.setTextColor(Theme.sub);
        rpT.setIncludeFontPadding(false);
        rpT.setSingleLine(true);
        rpBox.addView(rpT, new LinearLayout.LayoutParams(swW(32),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView rpN = new TextView(act);
        rpN.setText(s.rp > 0 ? String.valueOf(s.rp) : "\u2014");
        rpN.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(32));
        rpN.setTextColor(Theme.text);
        rpN.setGravity(Gravity.END);
        rpN.setIncludeFontPadding(false);
        rpN.setSingleLine(true);
        try { rpN.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        rpBox.addView(rpN, new LinearLayout.LayoutParams(swW(46),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams rplp = new LinearLayout.LayoutParams(swW(78),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rplp.rightMargin = swW(10);
        l1.addView(rpBox, rplp);


        View gap = new View(act);
        l1.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));

        /* 気力：满 100/100 用主色加粗，其余照常 */
        LinearLayout kiBox = new LinearLayout(act);
        kiBox.setOrientation(LinearLayout.HORIZONTAL);
        kiBox.setGravity(Gravity.CENTER_VERTICAL);
        TextView kiT = new TextView(act);
        kiT.setText("気");
        kiT.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(28));
        kiT.setTextColor(Theme.sub);
        kiT.setIncludeFontPadding(false);
        kiT.setSingleLine(true);
        kiBox.addView(kiT, new LinearLayout.LayoutParams(swW(34),
                LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView kiN = new TextView(act);
        /* 気力上限固定就是 100，分母不占地方只打当前值；万一遇到别的上限才把分母带出来 */
        boolean kiFlat = s.mxKi == 100;
        kiN.setText(s.v[1] < 0 ? "\u2014"
                : (kiFlat ? String.valueOf(s.v[1]) : s.v[1] + "/" + s.mxKi));
        kiN.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(32));
        boolean kiOn = s.v[1] >= s.mxKi;
        kiN.setTextColor(kiOn ? Theme.primaryD : Theme.text);
        kiN.setTypeface(null, kiOn ? Typeface.BOLD : Typeface.NORMAL);
        kiN.setGravity(Gravity.END);
        kiN.setIncludeFontPadding(false);
        kiN.setSingleLine(true);
        try { kiN.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
        kiBox.addView(kiN, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams kilp = new LinearLayout.LayoutParams(swW(108),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        kilp.rightMargin = swW(12);
        l1.addView(kiBox, kilp);

        /* 伤情：定宽、左对齐 —— 良好 / 軽傷 / 中傷 / 重傷 都从同一处起，不左右跳 */
        TextView inj = new TextView(act);
        inj.setText(s.inj);
        inj.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(37));
        inj.setIncludeFontPadding(false);
        inj.setSingleLine(true);
        inj.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        switch (s.injK) {
            case -1:
                inj.setTextColor(Theme.disabled);
                break;
            case 0:
                inj.setTextColor(Theme.disabled);
                break;
            case 1:
                inj.setTextColor(Theme.text);
                break;
            case 2:
                inj.setTextColor(Theme.primaryD);
                break;
            case 4:
                inj.setTextColor(Theme.sub);
                break;
            default:
                inj.setTextColor(Theme.primaryD);
                inj.setTypeface(null, Typeface.BOLD);
        }
        l1.addView(inj, new LinearLayout.LayoutParams(swW(118),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        /* ---- 属性方格表：表头彩色块 + 数值格 ---- */
        LinearLayout g = new LinearLayout(act);
        g.setOrientation(LinearLayout.HORIZONTAL);
        g.setBackground(round(0x00000000, swW(14), Math.max(1, swW(2)), Theme.line));
        try { g.setClipToOutline(true); } catch (Throwable ignored) {}
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, swW(100));
        glp.topMargin = swW(14);
        it.addView(g, glp);

        int fill = Theme.dark ? 0xFF6B5A24 : 0xFFF8E8B2;
        int unfill = Theme.dark ? 0xFF221D1F : 0xFFFFFFFF;
        int numC = Theme.dark ? 0xFFF1EAEC : 0xFF262319;

        for (int j = 0; j < SW_HEAD.length; j++) {
            int idx = SW_IDX[j];
            boolean isLife = idx == 0;
            boolean on = s.full[idx];

            FrameLayout cell = new FrameLayout(act);
            LinearLayout col = new LinearLayout(act);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView hd = new TextView(act);
            hd.setText(SW_HEAD[j]);
            hd.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(28));
            hd.setTextColor(0xFFFFFFFF);
            hd.setGravity(Gravity.CENTER);
            hd.setSingleLine(true);
            hd.setIncludeFontPadding(false);
            hd.setBackgroundColor(swHc(j));
            col.addView(hd, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, swW(48)));

            FrameLayout vb = new FrameLayout(act);
            vb.setBackgroundColor(on ? fill : unfill);
            TextView num = new TextView(act);
            num.setTextColor(numC);
            num.setGravity(Gravity.CENTER);
            num.setIncludeFontPadding(false);
            num.setSingleLine(true);
            num.setTextSize(TypedValue.COMPLEX_UNIT_SP, swSp(38));
            if (s.v[idx] < 0) {
                num.setText("\u2014");
            } else if (isLife) {
                String cur = String.valueOf(s.v[0]);
                String mx = "/" + s.mxLife;
                SpannableString sp = new SpannableString(cur + mx);
                sp.setSpan(new AbsoluteSizeSpan((int) swSp(24), true), cur.length(),
                        cur.length() + mx.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                num.setText(sp);
            } else {
                num.setText(String.valueOf(s.v[idx]));
            }
            try { num.setFontFeatureSettings("tnum"); } catch (Throwable ignored) {}
            vb.addView(num, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER));
            col.addView(vb, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, swW(52)));

            cell.addView(col, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, swW(100)));

            if (j > 0) {
                View v = new View(act);
                v.setBackgroundColor(Theme.line);
                FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(
                        Math.max(1, swW(2)), swW(100));
                vlp.gravity = Gravity.START | Gravity.TOP;
                cell.addView(v, vlp);
            }

            g.addView(cell, new LinearLayout.LayoutParams(0, swW(100), isLife ? 1.4f : 1f));
        }

        return it;
    }

    /** 表头色：浅色用游戏原色，深色整体压暗，免得在黑底上刺眼 */
    private static int swHc(int i) {
        int c = SW_HC_L[Math.max(0, Math.min(SW_HC_L.length - 1, i))];
        if (!Theme.dark) return c;
        int r = (int) (((c >> 16) & 0xFF) * 0.60f);
        int gg = (int) (((c >> 8) & 0xFF) * 0.60f);
        int b = (int) ((c & 0xFF) * 0.60f);
        return 0xFF000000 | (r << 16) | (gg << 8) | b;
    }

    private static void paintEquip() {
        content.addView(placeholder("刀装：全部刀装一列列出，每行标总数和「装 N · 未装 M」。\n还没接识别，先摆位置。"));
    }

    /* ==================== 状况页：读「实时状态」那套存盘，按定稿摆 ==================== */

    private static final java.util.List<StLive> stLives = new java.util.ArrayList<>();
    private static android.os.Handler stTick;
    private static long stLastTs = -1, barNbAt = 0, stWaitAt = 0;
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
                if (ts > 0 && ts != stLastTs) {
                    stLastTs = ts;
                    busy = false;
                    stWaitAt = 0;
                    paintPage();
                } else if (stWaitAt > 0 && now - stWaitAt > 90000) {
                    /* 读不到（没在本丸、面板没开）也别让按钮一直挂着「采集中…」 */
                    busy = false;
                    stWaitAt = 0;
                    paintPageRow();
                }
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
        card.setPadding(dpLs(10), dpLs(5), dpLs(10), dpLs(5));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dpLs(1);   /* 贴住上面那条刷新行，跟刀剑页的间距取同一档 */
        card.setLayoutParams(clp);

        LinearLayout one = new LinearLayout(act);
        one.setOrientation(LinearLayout.HORIZONTAL);
        one.setGravity(Gravity.CENTER_VERTICAL);
        one.setPadding(0, dpLs(4), 0, dpLs(4));
        one.setMinimumHeight(dpLs(36));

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
        em.setVisibility(View.GONE);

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
            if (eta.length() > 0) {
                em.setText(eta + " 归还");
                em.setVisibility(View.VISIBLE);
            }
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
        r.setPadding(0, dpLs(4), 0, dpLs(4));
        r.setMinimumHeight(dpLs(36));   /* 预留两行：倒计时 + 预计，行高不随内容变 */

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
        em.setVisibility(View.GONE);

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
            String eta0 = Realtime.etaText(base, v);
            if (eta0.length() > 0) { em.setText(eta0); em.setVisibility(View.VISIBLE); }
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
            /* 还没采过：四格清成破折号（早先这里写成了自调用，会一直往下递归） */
            for (TextView tv : barVals) if (tv != null) tv.setText("\u2014");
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
        if (pageRowView != null) pageRowView.setVisibility(View.VISIBLE);
        if (tsView == null) return;
        String ts = Ledger.tsLatest(act);
        tsView.setText(ts.isEmpty() ? "点检 —" : "点检 " + ts);
        rfBtn.setText(busy ? Ledger.BUSY_TEXT : "刷新");
        rfBtn.setAlpha(busy ? 0.5f : 1f);
        paintFilterBtn();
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
            stLastTs = sp().getLong(Realtime.K_TS, 0L);
            stWaitAt = System.currentTimeMillis();
            busy = true;
            paintPageRow();
            Realtime.manualRefresh(act, core);
            return;
        }
        if (cur == 0) {
            /* 刀剑页：自己开絞り込み分「極」「初」两轮，各翻一遍整册，读完合并。
               这一套要点游戏里的按钮、要往下翻页，任务跑着的时候不能动，直接拦下来。 */
            if (Pilot.running) {
                toast("任务正在跑，先停下任务再刷新（刷新会把游戏带去一览页）");
                return;
            }
            VdCore core = MainActivity.INSTANCE == null ? null : MainActivity.INSTANCE.rtCore();
            if (core == null) {
                toast("服务还没连上，稍等再试");
                return;
            }
            busy = true;
            paintPageRow();
            final VdCore fc = core;
            new Thread(() -> {
                java.util.List<SwordBook.Row> rows = null;
                String err = null;
                try {
                    rows = SwordScan.readAllPolar(act, fc, (screens, got) -> {
                        if (act == null) return;
                        act.runOnUiThread(() -> {
                            if (rfBtn != null && busy) rfBtn.setText("采集中·" + got);
                        });
                    });
                } catch (Throwable e) {
                    err = String.valueOf(e);
                }
                final java.util.List<SwordBook.Row> frows = rows;
                final String ferr = err;
                if (act == null) return;
                act.runOnUiThread(() -> {
                    busy = false;
                    if (frows == null || frows.isEmpty()) {
                        paintPageRow();
                        toast("没读到行，刷新失败" + (ferr == null ? "" : "：" + ferr) + "（先开「刀劍男士一覽」再点）");
                        return;
                    }
                    swList.clear();
                    for (SwordBook.Row r : frows) swList.add(swOf(r));
                    swHold = SwordBook.lastHold;      /* 顶部「所持刀劍 a/b」，读不到留 0 显示 —/— */
                    swCap = SwordBook.lastCap;
                    repaint();
                    new Thread(Neimu::swSave, "sword-save").start();   /* 落盘，覆盖安装不丢 */
                    int ky = 0;
                    for (SwordBook.Row r : frows) if (r.pol == 1) ky++;
                    toast("读到 " + frows.size() + " 把（極 " + ky + " / 初 " + (frows.size() - ky) + "）");
                });
            }, "sword-book").start();
            return;
        }
        if (cur != 3) {
            toast("这一页还没接识别，先用物品页或页首那颗刷新");
            return;
        }
        /* 物品页自己的那颗：只读物品页的数据（資源 / 貨幣 / 札 / 補給 / 所持道具），
           不碰審神者名和 Lv —— 那两项留给页首那颗全局刷新 */
        if (busy) return;
        busy = true;
        paintPageRow();
        Ledger.afterScan = () -> {
            busy = false;
            repaint();
        };
        Ledger.refreshItemsOnly(act);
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
