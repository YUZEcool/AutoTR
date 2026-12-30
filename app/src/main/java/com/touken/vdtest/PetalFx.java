package com.touken.vdtest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.Random;

/**
 * 点击特效：每次注入点击的落点上炸开一圈淡光环 + 一把散开的樱花瓣。
 *
 * 只在预览（控制台小预览 / 远程全屏页）上画，纯视觉，不参与识别、不拦触摸。
 * 坐标一律按「游戏原坐标」传进来，这里自己按 FIT_CENTER 换算到控件像素，
 * 跟 FrameView / ImageView(FIT_CENTER) 的摆放规则一致，所以花瓣落在哪个点就是哪个点。
 */
public class PetalFx extends View {

    /* ---------- 挂着的预览层：控制台小预览、全屏远程页，两块都画 ---------- */
    private static final ArrayList<PetalFx> ACTIVE = new ArrayList<>();
    private static int tapSeen = 0, noCanvas = 0;

    public static void attach(final PetalFx v) {
        if (v == null || ACTIVE.contains(v)) return;
        ACTIVE.add(v);
        /* 自检：挂上 700ms 后在这块预览正中炸一把淡花 —— 一进「任务」页就能看出这层到底画不画 */
        v.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (v.getWidth() <= 0) {
                    VdService.logS("⚠ 点击特效自检：预览层没有尺寸（" + v.getWidth() + "x" + v.getHeight() + "）");
                    return;
                }
                v.selfTest();
                VdService.logS("点击特效自检：已在预览上炸一把（" + v.getWidth() + "x" + v.getHeight()
                        + "）→ 看不到花瓣就是这层没画出来");
            }
        }, 700);
    }

    /** 自检用：在画面正中炸一小把，不依赖注入 */
    void selfTest() {
        burst((int) (getWidth() * 0.5f), (int) (getHeight() * 0.5f), getWidth(), getHeight());
    }

    public static void detach(PetalFx v) {
        ACTIVE.remove(v);
    }

    /** 注入一次点击时调这个（任意线程）：gx/gy 是游戏原坐标，gw/gh 是游戏画面宽高 */
    public static void onTap(final int gx, final int gy, final int gw, final int gh) {
        if (gw <= 0 || gh <= 0) return;
        tapSeen++;
        PetalFx[] vs = ACTIVE.toArray(new PetalFx[0]);
        int drawn = 0;
        for (final PetalFx v : vs) {
            if (v == null) continue;
            /* 只往「真的在屏幕上、而且有大小」的那块画：换页后旧预览还挂着属正常 */
            if (!v.isAttachedToWindow() || !v.isShown() || v.getWidth() <= 0) continue;
            v.post(new Runnable() {
                @Override
                public void run() {
                    v.burst(gx, gy, gw, gh);
                }
            });
            drawn++;
        }
        /* 自检日志：第一次点、以及「点了但没地方画」时写一行，方便定位花瓣为什么看不见 */
        if (tapSeen == 1) {
            VdService.logS("点击特效：第 1 次触发 @(" + gx + "," + gy + ")，"
                    + (drawn > 0 ? "已往 " + drawn + " 块预览上画" : "⚠ 没有可见的预览层"));
        } else if (drawn == 0 && noCanvas++ < 3) {
            VdService.logS("⚠ 点击特效：这次没地方画（预览层不在这页）→ 切到「任务」页或进全屏远程才看得到花瓣");
        }
    }

    /* ---------- 花瓣形状（单位大小，中心在原点，y 向下，尖头朝上） ---------- */
    private static final Path PETAL = new Path();

    static {
        PETAL.moveTo(0f, -1f);
        PETAL.cubicTo(0.62f, -0.92f, 0.98f, -0.18f, 0.46f, 0.60f);
        PETAL.quadTo(0.24f, 0.96f, 0.07f, 0.78f);
        PETAL.quadTo(0f, 0.68f, -0.07f, 0.78f);
        PETAL.quadTo(-0.24f, 0.96f, -0.46f, 0.60f);
        PETAL.cubicTo(-0.98f, -0.18f, -0.62f, -0.92f, 0f, -1f);
        PETAL.close();
    }

    /* 四档粉：从近乎白粉到偏玫的深粉，随机取，落在一起才不呆板 */
    private static final int[] COLORS = {0xFFFFE6EE, 0xFFFAC5D6, 0xFFF3A8C0, 0xFFE98DAB};

    private static final int PER_TAP = 16;     /* 一次点击炸几片 */
    private static final int MAX_PETALS = 260; /* 连着点也不会堆爆 */

    private static class Petal {
        float x, y, vx, vy;      /* 屏幕像素、像素每秒 */
        float size;              /* 半径基准，像素 */
        float rot, vrot;         /* 角度、度每秒 */
        float born, life;        /* 毫秒 */
        float phase, freq, amp;  /* 左右飘的相位/频率/幅度 */
        int color;
    }

    private static class Ring {
        float x, y, born, life, r0, r1;
    }

    private final ArrayList<Petal> petals = new ArrayList<>();
    private final ArrayList<Ring> rings = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rnd = new Random();
    private final float dp;

    public PetalFx(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClickable(false);
        setFocusable(false);
        glow.setStyle(Paint.Style.STROKE);
        glow.setStrokeWidth(2.2f * dp);
    }

    /* 特效不抢触摸：全交给下面的预览 */
    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        return false;
    }

    private void burst(int gx, int gy, int gw, int gh) {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0) return;
        float s = Math.min((float) vw / gw, (float) vh / gh);
        float ox = (vw - gw * s) / 2f, oy = (vh - gh * s) / 2f;
        float cx = ox + gx * s, cy = oy + gy * s;
        long now = System.currentTimeMillis();

        Ring r = new Ring();
        r.x = cx; r.y = cy; r.born = now; r.life = 260f;
        r.r0 = 4f * dp; r.r1 = 48f * dp;
        rings.add(r);
        if (rings.size() > 12) rings.remove(0);

        while (petals.size() + PER_TAP > MAX_PETALS && !petals.isEmpty()) petals.remove(0);

        for (int i = 0; i < PER_TAP; i++) {
            Petal p = new Petal();
            /* 散开：角度铺满一圈，但整体略偏上，看着像被弹起来的 */
            double a = (Math.PI * 2.0) * (i + rnd.nextDouble() * 0.8) / PER_TAP - Math.PI / 2.0;
            float sp = (120f + rnd.nextFloat() * 260f) * dp;
            float r0 = (4f + rnd.nextFloat() * 10f) * dp;   /* 起点先离落点一点距离，中间不糊成一坨 */
            p.x = cx + (float) Math.cos(a) * r0;
            p.y = cy + (float) Math.sin(a) * r0;
            p.vx = (float) Math.cos(a) * sp;
            p.vy = (float) Math.sin(a) * sp - 40f * dp;
            p.size = (9f + rnd.nextFloat() * 8f) * dp;
            p.rot = rnd.nextFloat() * 360f;
            p.vrot = (rnd.nextFloat() - 0.5f) * 560f;
            p.born = now + (long) (rnd.nextFloat() * 60f);
            p.life = 760f + rnd.nextFloat() * 520f;
            p.phase = rnd.nextFloat() * 6.28f;
            p.freq = 5f + rnd.nextFloat() * 5f;
            p.amp = (10f + rnd.nextFloat() * 26f) * dp;
            p.color = COLORS[rnd.nextInt(COLORS.length)];
            petals.add(p);
        }
        invalidate();
    }

    private long lastDraw = 0;

    @Override
    protected void onDraw(Canvas c) {
        long now = System.currentTimeMillis();
        float dt = lastDraw == 0 ? 0.016f : Math.min(0.05f, (now - lastDraw) / 1000f);
        lastDraw = now;

        int alive = 0;

        /* 光环：一圈淡粉描边快速扩散淡出 */
        for (Iterator<Ring> it = rings.iterator(); it.hasNext(); ) {
            Ring r = it.next();
            float t = (now - r.born) / r.life;
            if (t >= 1f) { it.remove(); continue; }
            alive++;
            float k = 1f - (1f - t) * (1f - t);          /* 先快后慢 */
            glow.setColor(withAlpha(0xFFFFC6D8, (int) (200 * (1f - t))));
            glow.setStrokeWidth((2.6f - 1.1f * t) * dp);
            c.drawCircle(r.x, r.y, r.r0 + (r.r1 - r.r0) * k, glow);
        }

        /* 花瓣：先给一股向上的冲劲，之后受重力慢慢落，边落边旋转、左右飘 */
        for (Iterator<Petal> it = petals.iterator(); it.hasNext(); ) {
            Petal p = it.next();
            float age = now - p.born;
            if (age < 0) { alive++; continue; }
            float t = age / p.life;
            if (t >= 1f) { it.remove(); continue; }
            alive++;

            float sec = age / 1000f;
            /* 阻尼 + 重力：前段飞得远，后段变成慢慢飘落 */
            float damp = (float) Math.pow(0.25f, dt * 1.4f);
            p.vx *= damp;
            p.vy = p.vy * damp + 300f * dp * dt;
            p.x += (p.vx + (float) Math.sin(p.phase + sec * p.freq) * p.amp) * dt;
            p.y += p.vy * dt;
            p.rot += p.vrot * dt;
            p.vrot *= (float) Math.pow(0.6f, dt);

            float alpha = t < 0.12f ? t / 0.12f : (t > 0.62f ? (1f - t) / 0.38f : 1f);
            alpha = Math.max(0f, Math.min(1f, alpha));
            float scale = (t < 0.10f ? 0.45f + 0.55f * (t / 0.10f) : 1f) * (1f - 0.18f * t);

            c.save();
            c.translate(p.x, p.y);
            c.rotate(p.rot);
            c.scale(p.size * scale, p.size * scale * 1.15f);

            paint.setColor(withAlpha(p.color, (int) (255 * alpha)));
            c.drawPath(PETAL, paint);
            /* 瓣心一点亮，让花瓣有厚度、不像纯色块 */
            paint.setColor(withAlpha(0xFFFFFFFF, (int) (60 * alpha)));
            c.scale(0.45f, 0.45f);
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

    /* 留一个纯色兜底常量，免得某些主题下背景全黑时看不清描边 */
    static final int FALLBACK = Color.WHITE;
}
