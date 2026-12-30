package com.touken.vdtest;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 远程操作页：整屏显示虚拟屏画面，点击/滑动按同一套变换换算成虚拟屏坐标注入回去。
 * 画和点在同一个 View 里算，所以「看到的位置」和「点到的位置」永远一致。
 */
public class RemoteActivity extends Activity {

    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameView fv;
    private PetalFx petalFx;
    private TextView tvInfo;
    private VdCore core;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        core = VdService.core;
        immersive();

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        fv = new FrameView(this);
        root.addView(fv, new FrameLayout.LayoutParams(-1, -1));

        /* 点击特效层：盖在全屏画面上（下面那些信息条、按钮是后加的，仍在上层） */
        petalFx = new PetalFx(this);
        root.addView(petalFx, new FrameLayout.LayoutParams(-1, -1));
        petalFx.setElevation(dp(2));
        PetalFx.attach(petalFx);

        tvInfo = new TextView(this);
        tvInfo.setTextColor(Color.WHITE);
        tvInfo.setTextSize(11);
        tvInfo.setShadowLayer(6, 0, 0, Color.BLACK);
        tvInfo.setPadding(dp(10), dp(6), dp(10), dp(6));
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        ilp.topMargin = dp(8);
        ilp.leftMargin = dp(8);
        root.addView(tvInfo, ilp);

        /* 左下角：相机 + 退出全屏。
           原来放右下角，正好压住游戏右边的按钮（目録、出陣、右下的战斗/行军键），
           点不到、也不好点，所以整排挪到左下角（用户 2026-12-26 要求）。 */
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        int sz = dp(52);
        IconButton cam = new IconButton(this, 0);
        cam.setOnClickListener(v -> {
            if (core == null) { VdService.logS("截图失败：服务没起来"); return; }
            String name = "手动_" + new java.text.SimpleDateFormat("yyyyMMdd_HHmmss_SSS",
                    java.util.Locale.US).format(new java.util.Date()) + ".png";
            new Thread(() -> core.capture(name), "shot").start();
            android.widget.Toast.makeText(this, "已截图到 shot/", android.widget.Toast.LENGTH_SHORT).show();
        });
        IconButton exit = new IconButton(this, 1);
        exit.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(sz, sz);
        bar.addView(cam, szLp);
        LinearLayout.LayoutParams szLp2 = new LinearLayout.LayoutParams(sz, sz);
        szLp2.setMargins(dp(12), 0, 0, 0);
        bar.addView(exit, szLp2);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        blp.bottomMargin = dp(22);
        blp.leftMargin = dp(22);
        root.addView(bar, blp);

        setContentView(root);

        if (core == null) {
            tvInfo.setText("服务还没起来：先回控制台点 1 授权 / 2 建屏");
            return;
        }
        core.setPreviewDiv(2);          /* 远程页要看清按钮，用半分辨率而不是 1/3 */
        core.setPreview(f -> ui.post(() -> fv.setFrame(f)), this);
        VdService.logS("已进入远程操作页：整屏显示虚拟屏 " + core.getDisplayId()
                + "（" + core.curWidth() + "x" + core.curHeight() + "，半分辨率预览，点击/滑动换算成原坐标注入）");
        /* 进远程页时顺手自检一次：宿主没了就先重建，免得进来只看见黑屏、点哪都没反应 */
        if (!core.hostAlive()) {
            new Thread(() -> {
                VdService.logS("远程页自检：宿主进程已不在（这就是黑屏/点不动的原因）→ 整块重建");
                VdService.logS("  " + core.rebuildNow("远程页自检"));
            }, "remote-heal").start();
        }
    }

    /** 画出来的圆形按钮：0=相机 1=退出全屏 */
    class IconButton extends View {
        private final int type;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconButton(Context c, int t) { super(c); type = t; setClickable(true); }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float cx = w / 2f, cy = h / 2f, r = Math.min(w, h) / 2f - dp(1);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xB3000000);
            c.drawCircle(cx, cy, r, p);

            p.setColor(Color.WHITE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2.2f));
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);

            if (type == 1) {
                float g = r * 0.26f, L = r * 0.34f;
                for (int sx = -1; sx <= 1; sx += 2) {
                    for (int sy = -1; sy <= 1; sy += 2) {
                        c.drawLine(cx + sx * g, cy + sy * g, cx + sx * (g + L), cy + sy * g, p);
                        c.drawLine(cx + sx * g, cy + sy * g, cx + sx * g, cy + sy * (g + L), p);
                    }
                }
            } else {
                float bw = r * 0.52f, bh = r * 0.36f;
                float top = cy - bh + dp(4);
                c.drawRoundRect(cx - bw, top, cx + bw, cy + bh + dp(4), dp(5), dp(5), p);
                c.drawCircle(cx, (top + cy + bh + dp(4)) / 2f, r * 0.19f, p);
                c.drawLine(cx - r * 0.24f, top, cx - r * 0.13f, top - dp(5), p);
                c.drawLine(cx - r * 0.13f, top - dp(5), cx + r * 0.13f, top - dp(5), p);
                c.drawLine(cx + r * 0.13f, top - dp(5), cx + r * 0.24f, top, p);
            }
        }
    }

    private Button mkBtn(String t) {
        Button b = new Button(this);
        b.setText(t);
        b.setTextSize(10);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, dp(30)));
        return b;
    }

    private void immersive() {
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
        } catch (Throwable ignored) {}
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    protected void onDestroy() {
        if (petalFx != null) PetalFx.detach(petalFx);
        try {
            if (core != null) {
                core.clearPreview(this);   /* 只清自己的，不碰控制台的预览 */
                core.setPreviewDiv(3);
            }
        } catch (Throwable ignored) {}
        super.onDestroy();
    }

    private int dp(float v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    /** 自己画帧：等比铺满、居中、不拉伸；点击换算跟这里用同一组 scale/offset */
    class FrameView extends View {
        private Bitmap bmp;
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final RectF dst = new RectF();
        private float scale = 1f, ox, oy;

        private float downX, downY;
        private long downAt;
        private boolean moved;

        FrameView(Context c) { super(c); }

        void setFrame(Bitmap b) {
            if (bmp != null && bmp != b && !bmp.isRecycled()) bmp.recycle();
            bmp = b;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            c.drawColor(Color.BLACK);
            if (bmp == null || bmp.isRecycled()) return;
            int vw = getWidth(), vh = getHeight();
            float s = Math.min((float) vw / bmp.getWidth(), (float) vh / bmp.getHeight());
            float dw = bmp.getWidth() * s, dh = bmp.getHeight() * s;
            ox = (vw - dw) / 2f;
            oy = (vh - dh) / 2f;
            scale = s;
            dst.set(ox, oy, ox + dw, oy + dh);
            c.drawBitmap(bmp, null, dst, paint);
            if (core != null) {
                tvInfo.setText(String.format(java.util.Locale.US,
                        "虚拟屏 %dx%d ｜ 本页缩放 %.3f ｜ 偏移 (%.0f,%.0f)",
                        core.curWidth(), core.curHeight(), scale, ox, oy));
            }
        }

        private float[] toVirtual(float ex, float ey) {
            if (bmp == null || core == null) return null;
            float fx = (ex - ox) / scale;                       /* 帧上的像素 */
            float fy = (ey - oy) / scale;
            float kx = (float) core.curWidth() / bmp.getWidth();
            float ky = (float) core.curHeight() / bmp.getHeight();
            float vx = Math.max(0, Math.min(core.curWidth() - 1, fx * kx));
            float vy = Math.max(0, Math.min(core.curHeight() - 1, fy * ky));
            return new float[]{vx, vy};
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (bmp == null || core == null) return true;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX();
                    downY = e.getY();
                    downAt = System.currentTimeMillis();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.hypot(e.getX() - downX, e.getY() - downY) > dp(14)) moved = true;
                    return true;
                case MotionEvent.ACTION_UP: {
                    float[] a = toVirtual(downX, downY);
                    float[] b = toVirtual(e.getX(), e.getY());
                    if (a == null || b == null) return true;
                    long dt = System.currentTimeMillis() - downAt;
                    final VdCore c = core;
                    /* 注入放到后台线程：宿主掉了要先重建（几秒），首次点击还要校准（0.65 秒），
                       以前这些都挂在 UI 线程上，表现就是「一点整页卡住」 */
                    if (!moved && dt < 600) {
                        final int ax = (int) a[0], ay = (int) a[1];
                        new Thread(() -> VdService.logS("远程点击 (" + ax + "," + ay + ") → "
                                + c.tapAt(ax, ay)), "remote-tap").start();
                    } else {
                        final int dur = (int) Math.max(120, Math.min(1500, dt));
                        final int ax = (int) a[0], ay = (int) a[1];
                        final int bx2 = (int) b[0], by2 = (int) b[1];
                        new Thread(() -> VdService.logS("远程滑动 (" + ax + "," + ay + ") → ("
                                + bx2 + "," + by2 + ") " + dur + "ms → "
                                + c.swipeAt(ax, ay, bx2, by2, dur)), "remote-swipe").start();
                    }
                    return true;
                }
            }
            return true;
        }
    }
}