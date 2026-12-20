package com.example.compass;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Шкала компаса.
 *
 * Стрелка всегда смотрит вверх (на верх телефона), а шкала с делениями и сторонами света
 * поворачивается навстречу движению: если повернуться на восток, север уедет влево.
 * Буквы на шкале остаются прямыми, поэтому их удобно читать.
 */
public class CompassView extends View {

    /** 24 деления по 15°, каждое третье (45°) — длинное. */
    private static final int TICK_COUNT = 24;
    private static final float TICK_STEP_DEGREES = 360f / TICK_COUNT;

    /** Буквы сторон света используют размер «тело» (16sp), чтобы на экране осталось 3 размера текста. */
    private static final float LETTERS_TEXT_SIZE_SP = 16f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path needlePath = new Path();

    private final float density;
    private final float lettersTextSizePx;
    private final int colorAccent;
    private final int colorInk;
    private final int colorGray;
    private final int colorWhite;
    private final String[] cardinalLabels;
    private final Typeface lettersTypeface;

    /** Направление верхнего края телефона в градусах: 0° — север, 90° — восток. */
    private float azimuth;

    public CompassView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        lettersTextSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, LETTERS_TEXT_SIZE_SP, getResources().getDisplayMetrics());
        colorAccent = context.getColor(R.color.accent);
        colorInk = context.getColor(R.color.ink);
        colorGray = context.getColor(R.color.gray);
        colorWhite = context.getColor(R.color.white);
        cardinalLabels = context.getResources().getStringArray(R.array.cardinal_points);
        lettersTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    /**
     * Задаёт направление, куда смотрит верх телефона.
     *
     * @param azimuth угол в градусах (0..360), 0° — север
     */
    public void setAzimuth(float azimuth) {
        this.azimuth = ((azimuth % 360f) + 360f) % 360f;
        invalidate();
    }

    private float dp(float value) {
        return value * density;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);

        float width = getWidth();
        float height = getHeight();
        // 24dp по краям: сверху остаётся место для неподвижного указателя.
        float radius = Math.min(width, height) / 2f - dp(24f);
        if (radius <= dp(48f)) {
            return;
        }

        float centerX = width / 2f;
        float centerY = height / 2f + dp(8f);

        drawRing(canvas, centerX, centerY, radius);
        drawTicks(canvas, centerX, centerY, radius);
        drawCardinalLabels(canvas, centerX, centerY, radius);
        drawNeedle(canvas, centerX, centerY, radius);
        drawTopMarker(canvas, centerX, centerY, radius);
    }

    /** Внешнее кольцо шкалы. */
    private void drawRing(Canvas canvas, float cx, float cy, float radius) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.BUTT);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(colorInk);
        canvas.drawCircle(cx, cy, radius, paint);
    }

    /** Деления шкалы: каждые 15°, длинные — каждые 45°. */
    private void drawTicks(Canvas canvas, float cx, float cy, float radius) {
        paint.setStyle(Paint.Style.STROKE);

        for (int i = 0; i < TICK_COUNT; i++) {
            boolean major = (i % 3 == 0);
            float tickLength = dp(major ? 12f : 6f);

            paint.setStrokeWidth(dp(major ? 2f : 1f));
            paint.setColor(major ? colorInk : colorGray);
            paint.setStrokeCap(major ? Paint.Cap.BUTT : Paint.Cap.ROUND);

            // Север (0°) при азимуте 90° (восток) уходит влево: угол = 0 - 90 = -90°.
            double radians = Math.toRadians(i * TICK_STEP_DEGREES - azimuth);
            float sin = (float) Math.sin(radians);
            float cos = (float) Math.cos(radians);

            float outer = radius - dp(1f);
            float inner = radius - tickLength;
            canvas.drawLine(
                    cx + outer * sin, cy - outer * cos,
                    cx + inner * sin, cy - inner * cos,
                    paint);
        }
    }

    /** Буквы С, В, Ю, З. Север выделен акцентным цветом. */
    private void drawCardinalLabels(Canvas canvas, float cx, float cy, float radius) {
        float labelRadius = radius - dp(40f);
        if (labelRadius <= 0f) {
            return;
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(lettersTypeface);
        paint.setTextSize(lettersTextSizePx);

        Paint.FontMetrics metrics = paint.getFontMetrics();
        float baselineOffset = -(metrics.ascent + metrics.descent) / 2f;

        for (int i = 0; i < cardinalLabels.length; i++) {
            float dialAngle = i * 90f - azimuth;
            double radians = Math.toRadians(dialAngle);
            float x = cx + labelRadius * (float) Math.sin(radians);
            float y = cy - labelRadius * (float) Math.cos(radians);

            paint.setColor(i == 0 ? colorAccent : colorInk);

            // Холст не поворачиваем: буква рисуется в точке (x, y) и всегда остаётся прямой.
            canvas.drawText(cardinalLabels[i], x, y + baselineOffset, paint);
        }
    }

    /** Стрелка: северная половина акцентная, южная — чёрная. Всегда направлена вверх. */
    private void drawNeedle(Canvas canvas, float cx, float cy, float radius) {
        float labelRadius = radius - dp(40f);
        float length = Math.min(radius * 0.48f, labelRadius - dp(16f));
        if (length <= 0f) {
            return;
        }
        float halfWidth = dp(6f);

        paint.setStyle(Paint.Style.FILL);

        // Южная половина
        needlePath.reset();
        needlePath.moveTo(cx, cy);
        needlePath.lineTo(cx - halfWidth, cy);
        needlePath.lineTo(cx, cy + length * 0.82f);
        needlePath.lineTo(cx + halfWidth, cy);
        needlePath.close();
        paint.setColor(colorInk);
        canvas.drawPath(needlePath, paint);

        // Северная половина
        needlePath.reset();
        needlePath.moveTo(cx, cy - length);
        needlePath.lineTo(cx - halfWidth, cy);
        needlePath.lineTo(cx + halfWidth, cy);
        needlePath.close();
        paint.setColor(colorAccent);
        canvas.drawPath(needlePath, paint);

        // Ось стрелки
        paint.setColor(colorInk);
        canvas.drawCircle(cx, cy, dp(5f), paint);
        paint.setColor(colorWhite);
        canvas.drawCircle(cx, cy, dp(2.5f), paint);
    }

    /** Неподвижный указатель сверху: показывает, куда сейчас направлен верх телефона. */
    private void drawTopMarker(Canvas canvas, float cx, float cy, float radius) {
        float tipY = cy - radius - dp(4f);
        float baseY = tipY - dp(12f);
        float halfWidth = dp(6f);

        needlePath.reset();
        needlePath.moveTo(cx, tipY);
        needlePath.lineTo(cx - halfWidth, baseY);
        needlePath.lineTo(cx + halfWidth, baseY);
        needlePath.close();

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorAccent);
        canvas.drawPath(needlePath, paint);
    }
}
