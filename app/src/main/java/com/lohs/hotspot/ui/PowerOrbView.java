package com.lohs.hotspot.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 核心开关球：
 *  - IDLE：静态光环
 *  - STARTING：旋转弧线
 *  - RUNNING：扩散脉冲波纹
 *  - ERROR：红色静态光环
 */
public class PowerOrbView extends View {

    public static final int MODE_IDLE = 0;
    public static final int MODE_STARTING = 1;
    public static final int MODE_RUNNING = 2;
    public static final int MODE_ERROR = 3;

    private static final int COLOR_IDLE = 0xFF2DD4BF;
    private static final int COLOR_STARTING = 0xFF22D3EE;
    private static final int COLOR_RUNNING = 0xFF34D399;
    private static final int COLOR_ERROR = 0xFFF87171;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arcRect = new RectF();

    private int mode = MODE_IDLE;
    private float pulse = 0f;
    private float sweep = 0f;
    private ValueAnimator pulseAnimator;
    private ValueAnimator sweepAnimator;

    public PowerOrbView(Context context) {
        super(context);
        init();
    }

    public PowerOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setClickable(true);
        setFocusable(true);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    public void setMode(int newMode) {
        if (mode == newMode) return;
        mode = newMode;
        if (mode == MODE_IDLE || mode == MODE_ERROR) {
            pulse = 0f;
            sweep = 0f;
        }
        updateAnimators();
        invalidate();
    }

    private void updateAnimators() {
        if (mode == MODE_STARTING) {
            stopAnimator(pulseAnimator);
            if (sweepAnimator == null) {
                sweepAnimator = ValueAnimator.ofFloat(0f, 360f);
                sweepAnimator.setDuration(1100);
                sweepAnimator.setRepeatCount(ValueAnimator.INFINITE);
                sweepAnimator.setInterpolator(new LinearInterpolator());
                sweepAnimator.addUpdateListener(a -> {
                    sweep = (float) a.getAnimatedValue();
                    invalidate();
                });
            }
            if (!sweepAnimator.isStarted()) {
                sweepAnimator.start();
            }
        } else {
            stopAnimator(sweepAnimator);
            sweep = 0f;
        }

        if (mode == MODE_RUNNING) {
            if (pulseAnimator == null) {
                pulseAnimator = ValueAnimator.ofFloat(0f, 1f);
                pulseAnimator.setDuration(2400);
                pulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
                pulseAnimator.setInterpolator(new LinearInterpolator());
                pulseAnimator.addUpdateListener(a -> {
                    pulse = (float) a.getAnimatedValue();
                    invalidate();
                });
            }
            if (!pulseAnimator.isStarted()) {
                pulseAnimator.start();
            }
        } else {
            stopAnimator(pulseAnimator);
            pulse = 0f;
        }
    }

    private static void stopAnimator(ValueAnimator animator) {
        if (animator != null && animator.isStarted()) {
            animator.cancel();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateAnimators();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator(pulseAnimator);
        stopAnimator(sweepAnimator);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        float defaultSize = dp(232);
        int w = resolveSize((int) defaultSize, widthMeasureSpec);
        int h = resolveSize((int) defaultSize, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        float cx = w / 2f;
        float cy = h / 2f;
        float R = Math.min(w, h) / 2f;

        if (isPressed()) {
            canvas.save();
            canvas.scale(0.965f, 0.965f, cx, cy);
        }

        int accent = accentColor();
        boolean running = mode == MODE_RUNNING;

        // 外围细环
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(withAlpha(accent, 34));
        canvas.drawCircle(cx, cy, R * 0.94f, paint);
        paint.setColor(withAlpha(accent, 18));
        canvas.drawCircle(cx, cy, R * 0.83f, paint);

        // 中央柔光
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy, R,
                new int[]{withAlpha(accent, running ? 74 : (mode == MODE_IDLE ? 36 : 54)),
                        withAlpha(accent, 0)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, R, paint);
        paint.setShader(null);

        // RUNNING：向外扩散的脉冲波
        if (running) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            for (int i = 0; i < 3; i++) {
                float phase = (pulse + i / 3f) % 1f;
                float radius = R * (0.50f + 0.42f * phase);
                paint.setColor(withAlpha(accent, (int) (96 * (1f - phase))));
                canvas.drawCircle(cx, cy, radius, paint);
            }
        }

        // STARTING：旋转弧
        if (mode == MODE_STARTING) {
            arcRect.set(cx - R * 0.94f, cy - R * 0.94f, cx + R * 0.94f, cy + R * 0.94f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(dp(3f));
            paint.setColor(withAlpha(accent, 50));
            canvas.drawArc(arcRect, 0f, 360f, false, paint);
            paint.setColor(accent);
            canvas.drawArc(arcRect, sweep, 86f, false, paint);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        // 中央圆盘
        float discR = R * 0.46f;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new RadialGradient(cx, cy - discR * 0.25f, discR * 1.25f,
                new int[]{0xFF1A3A4B, 0xFF0A1722},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, discR, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(withAlpha(accent, 155));
        canvas.drawCircle(cx, cy, discR, paint);

        // Wi-Fi 图标
        float baseY = cy + R * 0.105f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(4.4f));
        int iconColor;
        if (mode == MODE_ERROR) {
            iconColor = 0xFFFCA5A5;
        } else if (running) {
            iconColor = 0xFFFFFFFF;
        } else {
            iconColor = withAlpha(accent, 215);
        }
        paint.setColor(iconColor);

        float[] radii = {R * 0.115f, R * 0.235f, R * 0.355f};
        for (float rad : radii) {
            arcRect.set(cx - rad, baseY - rad, cx + rad, baseY + rad);
            canvas.drawArc(arcRect, -135f, 90f, false, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, baseY + R * 0.015f, R * 0.042f, paint);

        if (isPressed()) {
            canvas.restore();
        }
    }

    private int accentColor() {
        switch (mode) {
            case MODE_STARTING:
                return COLOR_STARTING;
            case MODE_RUNNING:
                return COLOR_RUNNING;
            case MODE_ERROR:
                return COLOR_ERROR;
            case MODE_IDLE:
            default:
                return COLOR_IDLE;
        }
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}