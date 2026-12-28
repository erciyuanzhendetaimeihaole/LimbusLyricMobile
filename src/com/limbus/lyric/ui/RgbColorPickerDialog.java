package com.limbus.lyric.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.limbus.lyric.model.LyricSettings;

/**
 * Interactive RGB + Hue/SV palette color picker dialog (zero external dependencies).
 * Supports touch-drag 2D palette, Hue bar, exact R/G/B (0-255) sliders, Hex input, and quick swatches.
 */
public class RgbColorPickerDialog {
    public interface OnColorPickedListener {
        void onColorPicked(int color);
    }

    private static final int[] QUICK_SWATCHES = new int[]{
            0xFFFFFEEF, 0xFFD8A523, 0xFFB223CB, 0xFF00FFFF,
            0xFFFF5555, 0xFFFF8833, 0xFF66EE77, 0xFFFF66B2
    };

    public static void show(Context ctx, String title, int initialColor, OnColorPickedListener listener) {
        final float dp = ctx.getResources().getDisplayMetrics().density;
        final int[] currentColor = {initialColor | 0xFF000000};
        final float[] hsv = new float[3];
        Color.colorToHSV(currentColor[0], hsv);
        final boolean[] updating = {false};

        ScrollView sv = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(16 * dp), Math.round(12 * dp), Math.round(16 * dp), Math.round(8 * dp));

        // Preview bar: Old vs New + Hex input
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        View oldSwatch = new View(ctx);
        oldSwatch.setBackground(makeSwatchBg(initialColor | 0xFF000000, dp));
        LinearLayout.LayoutParams swLp1 = new LinearLayout.LayoutParams(Math.round(36 * dp), Math.round(36 * dp));
        swLp1.setMargins(0, 0, Math.round(8 * dp), 0);
        topRow.addView(oldSwatch, swLp1);

        TextView arrow = new TextView(ctx);
        arrow.setText("→");
        arrow.setTextColor(0xFFA8A69E);
        arrow.setPadding(0, 0, Math.round(8 * dp), 0);
        topRow.addView(arrow);

        View newSwatch = new View(ctx);
        newSwatch.setBackground(makeSwatchBg(currentColor[0], dp));
        LinearLayout.LayoutParams swLp2 = new LinearLayout.LayoutParams(Math.round(48 * dp), Math.round(36 * dp));
        swLp2.setMargins(0, 0, Math.round(12 * dp), 0);
        topRow.addView(newSwatch, swLp2);

        EditText etHex = new EditText(ctx);
        etHex.setText(LyricSettings.formatHex(currentColor[0]));
        etHex.setSingleLine(true);
        etHex.setTextColor(0xFFFFFEEF);
        etHex.setTextSize(14f);
        topRow.addView(etHex, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(topRow);

        // 2D SV Palette + Hue strip
        SvPaletteView paletteView = new SvPaletteView(ctx);
        paletteView.setHsv(hsv[0], hsv[1], hsv[2]);
        LinearLayout.LayoutParams palLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(165 * dp));
        palLp.setMargins(0, Math.round(10 * dp), 0, Math.round(8 * dp));
        root.addView(paletteView, palLp);

        HueStripView hueView = new HueStripView(ctx);
        hueView.setHue(hsv[0]);
        LinearLayout.LayoutParams hueLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(28 * dp));
        hueLp.setMargins(0, 0, 0, Math.round(10 * dp));
        root.addView(hueView, hueLp);

        // R / G / B SeekBars
        TextView tvR = makeChannelLabel(ctx, "R", Color.red(currentColor[0]), 0xFFFF7A7A);
        SeekBar sbR = makeChannelBar(ctx, Color.red(currentColor[0]));
        TextView tvG = makeChannelLabel(ctx, "G", Color.green(currentColor[0]), 0xFF7BE082);
        SeekBar sbG = makeChannelBar(ctx, Color.green(currentColor[0]));
        TextView tvB = makeChannelLabel(ctx, "B", Color.blue(currentColor[0]), 0xFF66CCFF);
        SeekBar sbB = makeChannelBar(ctx, Color.blue(currentColor[0]));

        root.addView(tvR);
        root.addView(sbR);
        root.addView(tvG);
        root.addView(sbG);
        root.addView(tvB);
        root.addView(sbB);

        Runnable syncAllFromColor = () -> {
            updating[0] = true;
            int c = currentColor[0] | 0xFF000000;
            currentColor[0] = c;
            int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
            newSwatch.setBackground(makeSwatchBg(c, dp));
            tvR.setText("R (红): " + r);
            tvG.setText("G (绿): " + g);
            tvB.setText("B (蓝): " + b);
            sbR.setProgress(r);
            sbG.setProgress(g);
            sbB.setProgress(b);
            String hex = LyricSettings.formatHex(c);
            if (!hex.equalsIgnoreCase(etHex.getText().toString().trim())) {
                etHex.setText(hex);
                etHex.setSelection(hex.length());
            }
            paletteView.setHsv(hsv[0], hsv[1], hsv[2]);
            hueView.setHue(hsv[0]);
            updating[0] = false;
        };

        paletteView.setOnSvChanged((s, v) -> {
            if (updating[0]) return;
            hsv[1] = s;
            hsv[2] = v;
            currentColor[0] = Color.HSVToColor(hsv);
            syncAllFromColor.run();
        });

        hueView.setOnHueChanged(h -> {
            if (updating[0]) return;
            hsv[0] = h;
            currentColor[0] = Color.HSVToColor(hsv);
            syncAllFromColor.run();
        });

        SeekBar.OnSeekBarChangeListener rgbListener = new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || updating[0]) return;
                currentColor[0] = Color.rgb(sbR.getProgress(), sbG.getProgress(), sbB.getProgress());
                Color.colorToHSV(currentColor[0], hsv);
                syncAllFromColor.run();
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        };
        sbR.setOnSeekBarChangeListener(rgbListener);
        sbG.setOnSeekBarChangeListener(rgbListener);
        sbB.setOnSeekBarChangeListener(rgbListener);

        etHex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (updating[0]) return;
                String txt = s.toString().trim();
                if (txt.matches("^#?[0-9a-fA-F]{6}$")) {
                    try {
                        int parsed = Color.parseColor(txt.startsWith("#") ? txt : ("#" + txt));
                        currentColor[0] = parsed | 0xFF000000;
                        Color.colorToHSV(currentColor[0], hsv);
                        syncAllFromColor.run();
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        });

        // Quick swatches row
        TextView tvQuick = new TextView(ctx);
        tvQuick.setText("快捷常用色");
        tvQuick.setTextColor(0xFFA8A69E);
        tvQuick.setTextSize(12f);
        tvQuick.setPadding(0, Math.round(8 * dp), 0, Math.round(6 * dp));
        root.addView(tvQuick);

        LinearLayout swRow = new LinearLayout(ctx);
        swRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int qc : QUICK_SWATCHES) {
            View v = new View(ctx);
            v.setBackground(makeSwatchBg(qc, dp));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Math.round(30 * dp), 1f);
            lp.setMargins(Math.round(3 * dp), 0, Math.round(3 * dp), 0);
            v.setOnClickListener(clicked -> {
                currentColor[0] = qc;
                Color.colorToHSV(qc, hsv);
                syncAllFromColor.run();
            });
            swRow.addView(v, lp);
        }
        root.addView(swRow);

        sv.addView(root);

        new AlertDialog.Builder(ctx)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("应用颜色", (d, w) -> {
                    if (listener != null) listener.onColorPicked(currentColor[0]);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static TextView makeChannelLabel(Context ctx, String ch, int val, int color) {
        TextView tv = new TextView(ctx);
        tv.setText(ch + ": " + val);
        tv.setTextColor(color);
        tv.setTextSize(12f);
        return tv;
    }

    private static SeekBar makeChannelBar(Context ctx, int val) {
        SeekBar sb = new SeekBar(ctx);
        sb.setMax(255);
        sb.setProgress(val);
        return sb;
    }

    private static GradientDrawable makeSwatchBg(int color, float dp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(6 * dp);
        d.setStroke(Math.round(1.5f * dp), 0xFF666376);
        return d;
    }

    private interface OnSvChanged {
        void onChanged(float s, float v);
    }

    private interface OnHueChanged {
        void onChanged(float h);
    }

    private static class SvPaletteView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float hue = 0f, sat = 1f, val = 1f;
        private OnSvChanged listener;

        SvPaletteView(Context ctx) {
            super(ctx);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
            cursorPaint.setStyle(Paint.Style.STROKE);
            cursorPaint.setStrokeWidth(4f);
        }

        void setHsv(float h, float s, float v) {
            this.hue = h;
            this.sat = s;
            this.val = v;
            invalidate();
        }

        void setOnSvChanged(OnSvChanged l) {
            this.listener = l;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            int pureHue = Color.HSVToColor(new float[]{hue, 1f, 1f});
            Shader satShader = new LinearGradient(0, 0, w, 0, Color.WHITE, pureHue, Shader.TileMode.CLAMP);
            Shader valShader = new LinearGradient(0, 0, 0, h, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP);
            paint.setShader(new ComposeShader(satShader, valShader, PorterDuff.Mode.MULTIPLY));
            canvas.drawRect(0, 0, w, h, paint);

            float cx = sat * w;
            float cy = (1f - val) * h;
            cursorPaint.setColor(Color.BLACK);
            canvas.drawCircle(cx, cy, 13f, cursorPaint);
            cursorPaint.setColor(Color.WHITE);
            canvas.drawCircle(cx, cy, 10f, cursorPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (getWidth() <= 0 || getHeight() <= 0) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            float s = Math.max(0f, Math.min(1f, event.getX() / getWidth()));
            float v = Math.max(0f, Math.min(1f, 1f - event.getY() / getHeight()));
            sat = s;
            val = v;
            invalidate();
            if (listener != null) listener.onChanged(s, v);
            return true;
        }
    }

    private static class HueStripView extends View {
        private static final int[] HUE_COLORS = {
                0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF,
                0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
        };
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float hue = 0f;
        private OnHueChanged listener;

        HueStripView(Context ctx) {
            super(ctx);
            cursorPaint.setStyle(Paint.Style.STROKE);
            cursorPaint.setStrokeWidth(4f);
            cursorPaint.setColor(Color.WHITE);
        }

        void setHue(float h) {
            this.hue = h;
            invalidate();
        }

        void setOnHueChanged(OnHueChanged l) {
            this.listener = l;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            paint.setShader(new LinearGradient(0, 0, w, 0, HUE_COLORS, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, paint);
            float cx = (hue / 360f) * w;
            canvas.drawRect(cx - 5f, 2f, cx + 5f, h - 2f, cursorPaint);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (getWidth() <= 0) return false;
            getParent().requestDisallowInterceptTouchEvent(true);
            float h = Math.max(0f, Math.min(360f, (event.getX() / getWidth()) * 360f));
            hue = h;
            invalidate();
            if (listener != null) listener.onChanged(h);
            return true;
        }
    }
}
