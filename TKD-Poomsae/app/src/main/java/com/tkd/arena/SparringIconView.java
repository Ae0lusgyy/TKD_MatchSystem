package com.tkd.arena;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Small white line icons for sparring scoring breakdown: fist (+1), trunk (+2), spin (+4). */
final class SparringIconView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int type;

    SparringIconView(Context context, int type) {
        super(context);
        this.type = type;
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(dp(1.8f));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float s = Math.min(w, h) / 24f;
        canvas.save();
        canvas.scale(s, s);
        if (type == 1) {
            // Fist icon (+1)
            RectF palm = new RectF(5f, 8f, 19f, 20f);
            canvas.drawRoundRect(palm, 4f, 4f, paint);
            canvas.drawLine(8f, 8f, 8f, 13f, paint);
            canvas.drawLine(12f, 8f, 12f, 13f, paint);
            canvas.drawLine(16f, 8f, 16f, 13f, paint);
            canvas.drawArc(new RectF(2.5f, 11f, 9f, 18f), 90f, 150f, false, paint);
        } else if (type == 2) {
            // Trunk/chest guard icon (+2)
            Path body = new Path();
            body.moveTo(4f, 7f);
            body.lineTo(8.5f, 5f);
            body.lineTo(15.5f, 5f);
            body.lineTo(20f, 7f);
            body.lineTo(21f, 14f);
            body.lineTo(17f, 15f);
            body.lineTo(16f, 20f);
            body.lineTo(8f, 20f);
            body.lineTo(7f, 15f);
            body.lineTo(3f, 14f);
            body.close();
            canvas.drawPath(body, paint);
            canvas.drawLine(12f, 7f, 12f, 18f, paint);
        } else {
            // Spin/rotation icon (+4)
            RectF oval = new RectF(4f, 4f, 20f, 20f);
            canvas.drawArc(oval, -52f, 292f, false, paint);
            Path arrow = new Path();
            arrow.moveTo(18.5f, 3f);
            arrow.lineTo(20.8f, 9.2f);
            arrow.lineTo(14.4f, 8.3f);
            canvas.drawPath(arrow, paint);
            canvas.drawCircle(12f, 12f, 2.2f, paint);
        }
        canvas.restore();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
