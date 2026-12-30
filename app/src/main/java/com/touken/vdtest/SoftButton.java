package com.touken.vdtest;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 「开始任务」这类主按钮的立体皮肤：纵向渐变 + 顶部高光淡出 + 底部加深淡入，
 * 全程用渐变叠色，不描被裁断的细边，所以左右下角不会出现楔形暗块。
 * 圆角轮廓通过 getOutline 报给系统，落影交给 View 的 translationZ。
 */
public class SoftButton extends Drawable {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float radius;
    private final int topColor, bottomColor, hiColor, loColor;
    private boolean pressed;

    public SoftButton(int base, float radiusPx) {
        this.radius = radiusPx;
        this.topColor = lighten(base, 0.10f);
        this.bottomColor = darken(base, 0.14f);
        this.hiColor = argb(0x4A, 255, 255, 255);
        this.loColor = argb(0x2E, 0, 0, 0);
    }

    private static int argb(int a, int r, int g, int b) {
        return Color.argb(a, r, g, b);
    }

    private static int lighten(int c, float k) {
        return Color.rgb(
                (int) (Color.red(c) + (255 - Color.red(c)) * k),
                (int) (Color.green(c) + (255 - Color.green(c)) * k),
                (int) (Color.blue(c) + (255 - Color.blue(c)) * k));
    }

    private static int darken(int c, float k) {
        return Color.rgb(
                (int) (Color.red(c) * (1 - k)),
                (int) (Color.green(c) * (1 - k)),
                (int) (Color.blue(c) * (1 - k)));
    }

    @Override
    protected void onBoundsChange(Rect b) {
        box.set(b);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float h = b.height();
        box.set(b);
        box.inset(0.5f, 0.5f);

        /* 一、底色：顶浅底深 */
        paint.setShader(new LinearGradient(0, box.top, 0, box.bottom,
                topColor, bottomColor, Shader.TileMode.CLAMP));
        paint.setAlpha(255);
        c.drawRoundRect(box, radius, radius, paint);

        /* 二、顶部高光：从最上沿的柔白淡到中部消失，做出上凸的亮面 */
        paint.setShader(new LinearGradient(0, box.top, 0, box.top + h * 0.46f,
                hiColor, Color.TRANSPARENT, Shader.TileMode.CLAMP));
        paint.setAlpha(255);
        c.drawRoundRect(box, radius, radius, paint);

        /* 三、底部加深：从中下部淡入到最下沿，收住下半截 */
        paint.setShader(new LinearGradient(0, box.top + h * 0.60f, 0, box.bottom,
                Color.TRANSPARENT, loColor, Shader.TileMode.CLAMP));
        paint.setAlpha(255);
        c.drawRoundRect(box, radius, radius, paint);

        /* 四、按下压暗 */
        if (pressed) {
            paint.setShader(null);
            paint.setColor(0x22000000);
            c.drawRoundRect(box, radius, radius, paint);
        }

        paint.setShader(null);
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean now = false;
        for (int s : state) if (s == android.R.attr.state_pressed) now = true;
        if (now != pressed) {
            pressed = now;
            invalidateSelf();
            return true;
        }
        return false;
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    public void getOutline(Outline o) {
        o.setRoundRect(getBounds(), radius);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        paint.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
