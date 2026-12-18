package com.lohs.hotspot.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** 深色渐变 + 两处柔光，作为整体背景。 */
public class BackdropView extends View {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Shader background;
    private Shader glowTop;
    private Shader glowBottom;
    private Shader vignette;

    public BackdropView(Context context) {
        super(context);
    }

    public BackdropView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        background = new LinearGradient(0, 0, 0, h,
                new int[]{0xFF08131C, 0xFF0A1C26, 0xFF060D14},
                new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP);
        glowTop = new RadialGradient(w * 0.86f, h * 0.10f, Math.max(w, h) * 0.55f,
                new int[]{0x332DD4BF, 0x1122D3EE, 0x00000000},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        glowBottom = new RadialGradient(w * 0.08f, h * 0.78f, Math.max(w, h) * 0.62f,
                new int[]{0x2A22D3EE, 0x0D3B82F6, 0x00000000},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        vignette = new RadialGradient(w * 0.5f, h * 0.32f, Math.max(w, h) * 0.95f,
                new int[]{0x00000000, 0x00000000, 0x66000000},
                new float[]{0f, 0.62f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w == 0 || h == 0) return;

        paint.setShader(background);
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(glowTop);
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(glowBottom);
        canvas.drawRect(0, 0, w, h, paint);

        paint.setShader(vignette);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);
    }
}