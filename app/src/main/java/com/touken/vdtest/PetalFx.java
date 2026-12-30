package com.touken.vdtest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Random;

/**
 * 点击特效：手指点一下，就在那个点上散开一把樱花瓣，逐帧动画（每帧重算位置）。
 *
 * 花瓣不是现画的路径，而是启动时预渲染成小图（椭圆瓣身 + 底部凹口），每帧只做旋转/缩放/平移贴图，
 * 这样在任何机型上都是「一定画得出来」的画法。
 *
 * 只认手指（ACTION_DOWN 才炸），脚本注入的点击不触发；对外始终返回 false 不消费触摸，
 * 所以按钮、滚动、预览、注入都不受影响，也不参与任何识别与判断。
 */
public class PetalFx extends View {

    public static void attach(PetalFx v) { /* 兼容旧调用：每层自己看自己的触摸，不用登记 */ }

    public static void detach(PetalFx v) { }

    /* 四档粉：淡粉、樱粉、桃粉、玫粉 */
    private static final int[] COLORS = {0xFFFFF0F5, 0xFFFFD3E3, 0xFFF7A8C4, 0xFFE97FA5};
    private static final int SPR = 72;                  /* 预渲染图边长（像素） */
    private static Bitmap[] sprite;                     /* 每种颜色一张，懒加载 */

    private static final int PER_TAP = 20;
    private static final int MAX_PETALS = 300;

    private static class Petal {
        float x, y, vx, vy;
        float size, sizeK;
        float rot, vrot;
        float born, life;
        float phase, freq, amp;
        int color;
    }

    private final ArrayList<Petal> petals = new ArrayList<>();
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix m = new Matrix();
    private final Random rnd = new Random();
    private final float dp;
    private long lastDraw = 0;
    private static int frames = 0;

    public PetalFx(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
    }

    /** 手指按下：在这个点上炸一把；返回 false，这一下继续往下传给按钮/预览/滚动 */
    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
            burstAt(e.getX(), e.getY());
        }
        return false;
    }

    /** 预渲染一片花瓣：竖长的椭圆瓣身 + 底部用 CLEAR 挖出小凹口，颜色可指定 */
    private static Bitmap sprite(int color) {
        Bitmap b = Bitmap.createBitmap(SPR, SPR, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        float w = SPR, h = SPR;
        c.drawOval(new RectF(w * 0.24f, h * 0.04f, w * 0.76f, h * 0.96f), p);
        /* 瓣心浅一点，加厚度 */
        p.setColor(0x40FFFFFF);
        c.drawOval(new RectF(w * 0.34f, h * 0.18f, w * 0.66f, h * 0.62f), p);
        /* 底部凹口：擦掉一个小三角形状的椭圆，让瓣底分叉 */
        p.setColor(Color.TRANSPARENT);
        p.setXfermode(new android.graphics.PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        c.drawOval(new RectF(w * 0.42f, h * 0.82f, w * 0.58f, h * 1.06f), p);
        p.setXfermode(null);
        return b;
    }

    private static Bitmap pickSprite(int idx) {
        if (sprite == null) sprite = new Bitmap[COLORS.length];
        if (sprite[idx] == null) sprite[idx] = sprite(COLORS[idx]);
        return sprite[idx];
    }

    private void burstAt(float cx, float cy) {
        if (getWidth() <= 0 || getHeight() <= 0) {
            VdService.logS("⚠ 点击特效：这一层没有尺寸（" + getWidth() + "x" + getHeight() + "）→ 画不出花瓣");
            return;
        }
        long now = System.currentTimeMillis();
        while (petals.size() + PER_TAP > MAX_PETALS && !petals.isEmpty()) petals.remove(0);

        for (int i = 0; i < PER_TAP; i++) {
            Petal p = new Petal();
            double a = (Math.PI * 2.0) * (i + rnd.nextDouble() * 0.9) / PER_TAP - Math.PI / 2.0;
            float sp = (150f + rnd.nextFloat() * 330f) * dp;
            float r0 = (10f + rnd.nextFloat() * 18f) * dp;
            p.x = cx + (float) Math.cos(a) * r0;
            p.y = cy + (float) Math.sin(a) * r0;
            p.vx = (float) Math.cos(a) * sp;
            p.vy = (float) Math.sin(a) * sp - 60f * dp;
            p.size = (16f + rnd.nextFloat() * 12f) * dp;      /* 花的长轴半径 */
            p.sizeK = 0.62f + rnd.nextFloat() * 0.18f;        /* 宽/长 */
            p.rot = rnd.nextFloat() * 360f;
            p.vrot = (rnd.nextFloat() - 0.5f) * 420f;
            p.born = now + (long) (rnd.nextFloat() * 70f);
            p.life = 900f + rnd.nextFloat() * 520f;
            p.phase = rnd.nextFloat() * 6.28f;
            p.freq = 4f + rnd.nextFloat() * 5f;
            p.amp = (6f + rnd.nextFloat() * 18f) * dp;
            p.color = rnd.nextInt(COLORS.length);
            petals.add(p);
        }
        frames = 0;
        invalidate();
        VdService.logS("点击特效：在 (" + (int) cx + "," + (int) cy + ") 炸开 " + PER_TAP
                + " 片（画布 " + getWidth() + "x" + getHeight() + "）");
    }

    @Override
    protected void onDraw(Canvas c) {
        try {
            long now = System.currentTimeMillis();
            float dt = lastDraw == 0 ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
            lastDraw = now;

            int alive = 0, drawn = 0;
            for (Iterator<Petal> it = petals.iterator(); it.hasNext(); ) {
                Petal p = it.next();
                float age = now - p.born;
                if (age < 0) { alive++; continue; }
                float t = age / p.life;
                if (t >= 1f) { it.remove(); continue; }
                alive++;

                float sec = age / 1000f;
                float damp = (float) Math.pow(0.22f, dt * 1.3f);
                p.vx *= damp;
                p.vy = p.vy * damp + 240f * dp * dt;
                p.x += (p.vx + (float) Math.sin(p.phase + sec * p.freq) * p.amp) * dt;
                p.y += p.vy * dt;
                p.rot += p.vrot * dt;
                p.vrot *= (float) Math.pow(0.62f, dt);

                float alpha = t < 0.06f ? t / 0.06f : (t > 0.66f ? (1f - t) / 0.34f : 1f);
                alpha = Math.max(0f, Math.min(1f, alpha));
                float grow = t < 0.06f ? 0.65f + 0.35f * (t / 0.06f) : 1f;
                float rad = p.size * grow;

                Bitmap sp = pickSprite(p.color);
                float sx = rad / (SPR / 2f);
                float sy = rad * p.sizeK / (SPR / 2f);
                m.reset();
                m.postTranslate(-SPR / 2f, -SPR / 2f);   /* 图心挪到原点 */
                m.postScale(sx, sy);
                m.postRotate(p.rot);
                m.postTranslate(p.x, p.y);
                paint.setAlpha((int) (255 * alpha));
                c.drawBitmap(sp, m, paint);
                drawn++;
            }

            if (frames++ == 0 && drawn > 0) {
                VdService.logS("点击特效：首帧已画 " + drawn + " 片");
            }
            if (alive > 0) postInvalidateOnAnimation();
            else lastDraw = 0;
        } catch (Throwable e) {
            VdService.logS("⚠ 点击特效绘制出错：" + e);
            petals.clear();
        }
    }

    /** 调试/自检用：现在还有几片在飞 */
    int petalCount() {
        return petals.size();
    }
}
