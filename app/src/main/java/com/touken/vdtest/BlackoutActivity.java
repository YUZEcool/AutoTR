package com.touken.vdtest;

import android.app.Activity;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

/**
 * 熄屏挂机遮罩页：用一个真正的全屏 Activity 盖住整块屏幕。
 * 用 Activity 而不是悬浮窗，是因为状态栏、导航栏、手势条这些系统窗口永远压在
 * TYPE_APPLICATION_OVERLAY 之上——悬浮窗方案必然留下上下两条亮边。
 */
public class BlackoutActivity extends Activity {

    /** 字号锁死：系统把字体调大 / 调粗时，这页里的字一律按原大小排，避免版式被挤坏 */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(FontFix.wrap(base));
    }


    private VdService.BlackoutView view;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        VdService s = VdService.INSTANCE;
        if (s == null) {
            VdService.logS("熄屏挂机：服务不在，遮罩页直接退出");
            finish();
            return;
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0xFF000000));
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = 0.01f;
        getWindow().setAttributes(lp);
        goFullscreen();
        view = s.new BlackoutView(this);
        setContentView(view);
        s.blackoutPageOpened(this);
        VdService.logS("熄屏挂机：全屏遮罩页已打开（状态栏/导航栏/手势条全部隐藏）");
    }

    /** 真正吃掉上下两条系统栏：布局铺到全屏 + 隐藏系统栏 + 上滑也不出来 */
    private void goFullscreen() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                getWindow().setDecorFitsSystemWindows(false);
                WindowInsetsController c = getWindow().getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                }
            } else {
                getWindow().getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            }
        } catch (Throwable t) {
            VdService.logS("熄屏挂机：沉浸模式设置失败 " + t);
        }
    }

    /* ===== 亮一下看看：点屏幕空白处，临时提亮显示时钟与日志，几秒后自动回到全黑 ===== */

    private final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
    private float curBright = 0.01f;

    private final Runnable dimBack = new Runnable() {
        @Override
        public void run() {
            fadeTo(0.01f, 450);
            VdService.logS("熄屏挂机：查看结束，亮度自动回到 1%");
        }
    };

    private void fadeTo(float target, int dur) {
        android.animation.ValueAnimator va = android.animation.ValueAnimator.ofFloat(curBright, target);
        va.setDuration(dur);
        va.addUpdateListener(a -> applyBrightness((float) a.getAnimatedValue()));
        va.start();
    }

    private void applyBrightness(float b) {
        curBright = b;
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = b;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    /** 点空白处亮起来，4 秒后自动变暗 */
    void peekInfo() {
        h.removeCallbacks(dimBack);
        fadeTo(0.62f, 160);
        h.postDelayed(dimBack, 4000);
        VdService.logS("熄屏挂机：点按空白处，临时提亮查看时间与日志（4 秒后自动回到全黑）");
    }

    /** 滑动解锁时把亮度交还系统 */
    void releaseBrightness() {
        h.removeCallbacks(dimBack);
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = -1f;
            getWindow().setAttributes(lp);
        } catch (Throwable ignored) {}
    }

    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (has) goFullscreen();   /* 被系统栏顶出来后重新收起 */
    }

    @Override
    public void onBackPressed() {
        VdService.logS("熄屏挂机：返回键无效，只能滑动解锁");
    }

    @Override
    protected void onDestroy() {
        try { if (view != null) view.stopTick(); } catch (Throwable ignored) {}
        VdService s = VdService.INSTANCE;
        if (s != null) s.blackoutPageClosed(this);
        super.onDestroy();
    }
}
