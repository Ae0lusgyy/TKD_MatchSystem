package com.tkd.arena;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/** Thin blue-to-red progress bar used below the technical desk timer. */
final class TimerGaugeView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF();
    private final RectF fill = new RectF();
    private float fraction = 1f;
    private LinearGradient gradient;

    TimerGaugeView(Context context) {
        super(context);
        paint.setStyle(Paint.Style.FILL);
        setLayerType(View.LAYER_TYPE_SOFTWARE, null);
    }

    void setFraction(float value) {
        float clamped = Math.max(0f, Math.min(1f, value));
        if (Math.abs(clamped - fraction) > 0.0005f) {
            fraction = clamped;
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        gradient = new LinearGradient(0f, 0f, Math.max(1, width), 0f,
                new int[]{0xFF1C8FF4, 0xFF3DD6F5, 0xFFFF4D62},
                null, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = getHeight() / 2f;
        track.set(0f, 0f, getWidth(), getHeight());
        paint.setShader(null);
        paint.setColor(0xFF203047);
        canvas.drawRoundRect(track, radius, radius, paint);

        if (fraction <= 0f || gradient == null) {
            return;
        }
        float fillRight = Math.max(getHeight(), getWidth() * fraction);
        fill.set(0f, 0f, Math.min(getWidth(), fillRight), getHeight());
        paint.setShader(gradient);
        canvas.drawRoundRect(fill, radius, radius, paint);
    }
}
