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
 * 「开始任务」这类主按钮的立体皮肤：纵向渐变 + 顶部高光细边 + 底部更深一档的收边。
 * 只做朴素的光影层次，不加花纹、不描粗边；按下时整体压暗一点。
 * 圆角轮廓通过 getOutline 报给系统，落影交给 View 的 translationZ。
 */
public class SoftButton extends Drawable {

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private final float radius;
    private final int topColor, bottomColor, hiColor, loColor;
    private boolean pressed;

    public SoftButton(int base, float radiusPx) {
        this.radius = radiusPx;
        this.topColor = lighten(base, 0.10f);
        this.bottomColor = darken(base, 0.14f);
        this.hiColor = argb(0x40, lighten(base, 0.55f));
        this.loColor = argb(0x55, darken(base, 0.30f));
        line.setStyle(Paint.Style.STROKE);
    }

    private static int argb(int a, int rgb) {
        return Color.argb(a, Color.red(rgb), Color.green(rgb), Color.blue(rgb));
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
        fill.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                topColor, bottomColor, Shader.TileMode.CLAMP));
    }

    @Override
    public void draw(Canvas c) {
        float w = getBounds().width(), h = getBounds().height();
        int save = c.save();
        float inset = line.getStrokeWidth() / 2f;
        box.set(getBounds());
        box.inset(inset, inset);

        fill.setAlpha(255);
        c.drawRoundRect(box, radius, radius, fill);
        if (pressed) {
            fill.setShader(null);
            fill.setColor(0x1F000000);
            c.drawRoundRect(box, radius, radius, fill);
        }

        line.setStrokeWidth(1f);
        /* 顶部高光：只在上半截画，做出上凸的亮边 */
        line.setColor(hiColor);
        c.clipRect(0, 0, w, h * 0.42f);
        c.drawRoundRect(box, radius, radius, line);
        c.restoreToCount(save);

        save = c.save();
        /* 底部收边：只在下半截画，收住轮廓 */
        line.setColor(loColor);
        c.clipRect(0, h * 0.55f, w, h);
        c.drawRoundRect(box, radius, radius, line);
        c.restoreToCount(save);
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
        fill.setAlpha(alpha);
        line.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        fill.setColorFilter(cf);
        line.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
