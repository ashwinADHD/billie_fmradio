package com.billie.fmradio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Material 3 Expressive horizontal sliding FM tuner ruler with dynamic Monet accent. */
public class DialView extends View {
    public interface Listener {
        void onFrequencyChanging(int freqKhz);
        void onFrequencySelected(int freqKhz);
    }

    private static final int MIN_KHZ = 87500;
    private static final int MAX_KHZ = 108000;
    private static final int STEP_KHZ = 100;

    private int freqKhz = 102300;
    private float pxPer100Khz = 18f;
    private float lastX = 0f;
    private float dragAccum = 0f;
    private boolean dragging = false;
    private final Set<Integer> markers = new HashSet<>();
    private Listener listener;

    private final Paint tickMinor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickMid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickMajor = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bgRect = new RectF();

    public DialView(Context c) { super(c); init(c); }
    public DialView(Context c, AttributeSet a) { super(c, a); init(c); }

    private void init(Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        pxPer100Khz = 11f * d;
        tickMinor.setStrokeWidth(1.6f * d);
        tickMinor.setStrokeCap(Paint.Cap.ROUND);
        tickMid.setStrokeWidth(2.2f * d);
        tickMid.setStrokeCap(Paint.Cap.ROUND);
        tickMajor.setStrokeWidth(2.8f * d);
        tickMajor.setStrokeCap(Paint.Cap.ROUND);
        labelPaint.setTextSize(11f * d);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        needlePaint.setStrokeWidth(3.6f * d);
        needlePaint.setStrokeCap(Paint.Cap.ROUND);
        haloPaint.setStrokeWidth(12f * d);
        haloPaint.setStrokeCap(Paint.Cap.ROUND);
        applyPalette(0xFF0E1116, 0xFF7CD4FD, 0xFFA4AFBF, 0xFF5EE08D);
    }

    public void applyPalette(int wellColor, int accentColor, int mutedColor, int markerColor) {
        bgPaint.setColor(wellColor);
        tickMinor.setColor(Color.argb(65, Color.red(mutedColor), Color.green(mutedColor), Color.blue(mutedColor)));
        tickMid.setColor(Color.argb(120, Color.red(mutedColor), Color.green(mutedColor), Color.blue(mutedColor)));
        tickMajor.setColor(mutedColor);
        labelPaint.setColor(mutedColor);
        needlePaint.setColor(accentColor);
        haloPaint.setColor(Color.argb(45, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)));
        markerPaint.setColor(markerColor);
        invalidate();
    }

    public void setListener(Listener l) { this.listener = l; }

    public void setFrequency(int khz) {
        if (khz < MIN_KHZ) khz = MIN_KHZ;
        if (khz > MAX_KHZ) khz = MAX_KHZ;
        khz = ((khz + 50) / STEP_KHZ) * STEP_KHZ;
        if (khz != freqKhz) {
            freqKhz = khz;
            invalidate();
        }
    }

    public void setMarkers(Set<Integer> khzSet) {
        markers.clear();
        if (khzSet != null) markers.addAll(khzSet);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float d = getResources().getDisplayMetrics().density;
        int w = getWidth();
        int h = getHeight();
        float cx = w / 2f;

        bgRect.set(0, 0, w, h);
        canvas.drawRoundRect(bgRect, 22f * d, 22f * d, bgPaint);

        float baseLine = h - 24f * d;
        float minorTop = baseLine - 14f * d;
        float midTop = baseLine - 22f * d;
        float majorTop = baseLine - 34f * d;

        for (int f = MIN_KHZ; f <= MAX_KHZ; f += STEP_KHZ) {
            float x = cx + ((f - freqKhz) / (float) STEP_KHZ) * pxPer100Khz;
            if (x < -30f * d || x > w + 30f * d) continue;

            if (f % 1000 == 0) {
                canvas.drawLine(x, majorTop, x, baseLine, tickMajor);
                canvas.drawText(String.format(Locale.US, "%d", f / 1000), x, h - 7f * d, labelPaint);
            } else if (f % 500 == 0) {
                canvas.drawLine(x, midTop, x, baseLine, tickMid);
            } else {
                canvas.drawLine(x, minorTop, x, baseLine, tickMinor);
            }
            if (markers.contains(f)) {
                canvas.drawCircle(x, 11f * d, 3.4f * d, markerPaint);
            }
        }

        canvas.drawLine(cx, 8f * d, cx, baseLine + 2f * d, haloPaint);
        canvas.drawLine(cx, 8f * d, cx, baseLine + 2f * d, needlePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = ev.getX();
                dragAccum = 0f;
                dragging = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) return false;
                float dx = ev.getX() - lastX;
                lastX = ev.getX();
                dragAccum += dx;
                int steps = (int) (dragAccum / pxPer100Khz);
                if (steps != 0) {
                    dragAccum -= steps * pxPer100Khz;
                    int next = freqKhz - steps * STEP_KHZ;
                    if (next < MIN_KHZ) next = MIN_KHZ;
                    if (next > MAX_KHZ) next = MAX_KHZ;
                    if (next != freqKhz) {
                        freqKhz = next;
                        invalidate();
                        if (listener != null) listener.onFrequencyChanging(freqKhz);
                    }
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                if (listener != null) listener.onFrequencySelected(freqKhz);
                return true;
        }
        return super.onTouchEvent(ev);
    }
}
