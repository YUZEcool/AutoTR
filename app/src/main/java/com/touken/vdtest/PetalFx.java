package com.touken.vdtest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Random;

/**
 * 点击特效：手指点一下，就在那个点上散开一把樱花瓣，逐帧动画（每帧重算位置，跟屏幕刷新同步）。
 *
 * 只认手指（ACTION_DOWN 就炸一把），脚本注入的点击不触发；对外始终不消费触摸（onTouchEvent 返回 false），
 * 所以按钮、滚动、预览、注入都不受影响，也不参与任何识别与判断。
 */
public class PetalFx extends View {

    public static void attach(PetalFx v) { /* 兼容旧调用：每层自己看自己的触摸，不用登记 */ }

    public static void detach(PetalFx v) { }

    private static final Path PETAL = new Path();

    static {
        /* 单位大小的樱花花瓣：尖头朝上、底部一个小凹口 */
        PETAL.moveTo(0f, -1f);
        PETAL.cubicTo(0.66f, -0.94f, 1.02f, -0.16f, 0.48f, 0.62f);
        PETAL.quadTo(0.26f, 0.98f, 0.08f, 0.80f);
        PETAL.quadTo(0f, 0.70f, -0.08f, 0.80f);
        PETAL.quadTo(-0.26f, 0.98f, -0.48f, 0.62f);
        PETAL.cubicTo(-1.02f, -0.16f, -0.66f, -0.94f, 0f, -1f);
        PETAL.close();
    }

    /* 四档粉：淡粉、樱粉、桃粉、玫粉，混着落才不呆板 */
    private static final int[] COLORS = {0xFFFFF0F5, 0xFFFFD3E3, 0xFFF7A8C4, 0xFFE97FA5};

    private static final int PER_TAP = 20;      /* 一次点击炸几片 */
    private static final int MAX_PETALS = 300;  /* 连着点也不会堆爆 */

    private static class Petal {
        float x, y, vx, vy;
        float size, sizeK;        /* 长轴半径基准（像素）、长宽比 */
        float rot, vrot;
        float born, life;
        float phase, freq, amp;
        int color;
    }

    private final ArrayList<Petal> petals = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private final float dp;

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

    private void burstAt(float cx, float cy) {
        if (getWidth() <= 0 || getHeight() <= 0) return;
        long now = System.currentTimeMillis();

        while (petals.size() + PER_TAP > MAX_PETALS && !petals.isEmpty()) petals.remove(0);

        for (int i = 0; i < PER_TAP; i++) {
            Petal p = new Petal();
            /* 角度铺满一圈，整体略偏上，像被手指弹起来 */
            double a = (Math.PI * 2.0) * (i + rnd.nextDouble() * 0.9) / PER_TAP - Math.PI / 2.0;
            float sp = (150f + rnd.nextFloat() * 330f) * dp;
            float r0 = (10f + rnd.nextFloat() * 18f) * dp;     /* 起点就散开，第一帧就看得出是花瓣 */
            p.x = cx + (float) Math.cos(a) * r0;
            p.y = cy + (float) Math.sin(a) * r0;
            p.vx = (float) Math.cos(a) * sp;
            p.vy = (float) Math.sin(a) * sp - 60f * dp;
            p.size = (15f + rnd.nextFloat() * 10f) * dp;        /* 15~25dp，一把就看得出来 */
            p.sizeK = 0.72f + rnd.nextFloat() * 0.16f;
            p.rot = rnd.nextFloat() * 360f;
            p.vrot = (rnd.nextFloat() - 0.5f) * 420f;
            p.born = now + (long) (rnd.nextFloat() * 70f);
            p.life = 900f + rnd.nextFloat() * 520f;
            p.phase = rnd.nextFloat() * 6.28f;
            p.freq = 4f + rnd.nextFloat() * 5f;
            p.amp = (6f + rnd.nextFloat() * 18f) * dp;
            p.color = COLORS[rnd.nextInt(COLORS.length)];
            petals.add(p);
        }
        invalidate();
    }

    private long lastDraw = 0;

    @Override
    protected void onDraw(Canvas c) {
        long now = System.currentTimeMillis();
        /* 按帧间隔推进（跟屏幕刷新同步）：手指停下来也一直在动，不是一张静态图 */
        float dt = lastDraw == 0 ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
        lastDraw = now;

        int alive = 0;
        for (Iterator<Petal> it = petals.iterator(); it.hasNext(); ) {
            Petal p = it.next();
            float age = now - p.born;
            if (age < 0) { alive++; continue; }
            float t = age / p.life;
            if (t >= 1f) { it.remove(); continue; }
            alive++;

            float sec = age / 1000f;
            /* 阻尼 + 重力：先前段飞出去，后段像落花一样慢慢飘下 */
            float damp = (float) Math.pow(0.22f, dt * 1.3f);
            p.vx *= damp;
            p.vy = p.vy * damp + 240f * dp * dt;
            p.x += (p.vx + (float) Math.sin(p.phase + sec * p.freq) * p.amp) * dt;
            p.y += p.vy * dt;
            p.rot += p.vrot * dt;
            p.vrot *= (float) Math.pow(0.62f, dt);

            /* 出手就有、后段慢慢淡掉：不再一开始几乎透明，让人以为没出花 */
            float alpha = t < 0.06f ? t / 0.06f : (t > 0.66f ? (1f - t) / 0.34f : 1f);
            alpha = Math.max(0f, Math.min(1f, alpha));
            float scale = (t < 0.06f ? 0.6f + 0.4f * (t / 0.06f) : 1f) * (1f - 0.12f * t);

            c.save();
            c.translate(p.x, p.y);
            c.rotate(p.rot);
            c.scale(p.size * scale, p.size * scale * p.sizeK);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(p.color, (int) (255 * alpha)));
            c.drawPath(PETAL, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(0.07f);
            paint.setColor(withAlpha(0xFFFFFFFF, (int) (110 * alpha)));
            c.drawPath(PETAL, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(0xFFFFFFFF, (int) (70 * alpha)));
            c.scale(0.35f, 0.35f);
            c.drawPath(PETAL, paint);
            c.restore();
        }

        if (alive > 0) postInvalidateOnAnimation();
        else lastDraw = 0;
    }

    private static int withAlpha(int color, int a) {
        a = Math.max(0, Math.min(255, a));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    /** 调试/自检用：现在还有几片在飞 */
    int petalCount() {
        return petals.size();
    }
}
