package com.limbus.lyric.engine;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Typeface;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class FadingLine {
    public final List<String> lines;
    public float x;
    public float y;
    public final float angle;
    public final int textColor;
    public final int strokeColor;
    public final float strokeWidth;
    public final String lineMode;
    public final float spacing;
    public final int shakeIntensity;
    public final int fadeSpeed;
    public final float riseSpeed;
    public final boolean glow;
    public final int glowColor;
    public final float glowSize;
    public final int glowAlpha;
    public final Matrix perspMatrix;
    public final float textSizePx;
    public final Typeface typeface;

    public int alpha = 255;
    public boolean lingering = false;
    private static final int LINGER_TARGET_ALPHA = 190;
    private final float[] shakeX;
    private final float[] shakeY;

    public FadingLine(List<String> lines, float textSizePx, Typeface typeface,
                      float x, float y, float angle,
                      int textColor, int strokeColor, float strokeWidth,
                      String lineMode, float spacing, int shakeIntensity,
                      int fadeSpeed, float riseSpeed,
                      boolean glow, int glowColor, float glowSize, int glowAlpha,
                      Matrix perspMatrix) {
        this.lines = new ArrayList<>(lines);
        this.textSizePx = textSizePx;
        this.typeface = typeface;
        this.x = x;
        this.y = y;
        this.angle = angle;
        this.textColor = textColor;
        this.strokeColor = strokeColor;
        this.strokeWidth = strokeWidth;
        this.lineMode = lineMode;
        this.spacing = spacing;
        this.shakeIntensity = shakeIntensity;
        this.fadeSpeed = fadeSpeed;
        this.riseSpeed = riseSpeed;
        this.glow = glow;
        this.glowColor = glowColor;
        this.glowSize = glowSize;
        this.glowAlpha = glowAlpha;
        this.perspMatrix = perspMatrix != null ? new Matrix(perspMatrix) : null;

        int total = 0;
        for (String l : this.lines) total += l.length();
        this.shakeX = new float[total];
        this.shakeY = new float[total];
    }

    public void release() {
        this.lingering = false;
    }

    public boolean update(Random rng) {
        if (lingering) {
            if (alpha > LINGER_TARGET_ALPHA) {
                alpha = Math.max(LINGER_TARGET_ALPHA, alpha - 8);
            }
        } else {
            alpha = Math.max(0, alpha - Math.max(1, fadeSpeed));
            y -= riseSpeed;
        }
        if (shakeIntensity > 0) {
            for (int i = 0; i < shakeX.length; i++) {
                float tx = rng.nextInt(shakeIntensity * 2 + 1) - shakeIntensity;
                float ty = rng.nextInt(shakeIntensity * 2 + 1) - shakeIntensity;
                shakeX[i] += (tx - shakeX[i]) * 0.3f;
                shakeY[i] += (ty - shakeY[i]) * 0.3f;
            }
        }
        return lingering || alpha > 0;
    }

    public void draw(Canvas canvas, Paint fillPaint, Paint strokePaint, Paint glowPaint, float globalOpacity) {
        if (alpha <= 0) return;
        int effAlpha = Math.round(alpha * globalOpacity);
        if (effAlpha <= 0) return;

        canvas.save();
        if (perspMatrix != null && !perspMatrix.isIdentity()) {
            canvas.concat(perspMatrix);
        }
        canvas.translate(x, y);

        fillPaint.setTextSize(textSizePx);
        fillPaint.setTypeface(typeface);
        strokePaint.setTextSize(textSizePx);
        strokePaint.setTypeface(typeface);
        glowPaint.setTextSize(textSizePx);
        glowPaint.setTypeface(typeface);

        Paint.FontMetrics fm = fillPaint.getFontMetrics();
        float th = fm.descent - fm.ascent;
        float lineSpacing = th * 0.3f;
        double rad = Math.toRadians(angle);
        float cosA = (float) Math.cos(rad);
        float sinA = (float) Math.sin(rad);

        int shadowC = withAlpha(strokeColor, effAlpha);
        int textC = withAlpha(textColor, effAlpha);
        int glowC = withAlpha(glowColor, Math.round(effAlpha * glowAlpha / 255f));

        int sIdx = 0;
        for (int li = 0; li < lines.size(); li++) {
            String lineText = lines.get(li);
            float lineY = li * (th + lineSpacing);
            float cursor = 0f;
            for (int ci = 0; ci < lineText.length(); ci++) {
                String ch = String.valueOf(lineText.charAt(ci));
                float sx = sIdx < shakeX.length ? shakeX[sIdx] : 0f;
                float sy = sIdx < shakeY.length ? shakeY[sIdx] : 0f;
                sIdx++;

                float cw = fillPaint.measureText(ch);
                float ox = cursor * cosA + sx;
                float oy = cursor * sinA + lineY + sy;

                if (glow) {
                    glowPaint.setColor(glowC);
                    glowPaint.setStrokeWidth(glowSize);
                    canvas.drawText(ch, ox, oy, glowPaint);
                }

                if ("chinese".equals(lineMode)) {
                    fillPaint.setColor(shadowC);
                    canvas.drawText(ch, ox + 3f, oy + 3f, fillPaint);
                    fillPaint.setColor(textC);
                    canvas.drawText(ch, ox, oy, fillPaint);
                } else {
                    int fillFadeAlpha = Math.max(0, effAlpha - Math.round(100 * globalOpacity));
                    strokePaint.setColor(shadowC);
                    strokePaint.setStrokeWidth(strokeWidth * 2f);
                    canvas.drawText(ch, ox, oy, strokePaint);
                    fillPaint.setColor(withAlpha(textColor, fillFadeAlpha));
                    canvas.drawText(ch, ox, oy, fillPaint);
                }
                cursor += cw + spacing;
            }
        }
        canvas.restore();
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }
}
