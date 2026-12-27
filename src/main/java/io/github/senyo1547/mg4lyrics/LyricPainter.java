// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 CardDraw.drawMusic.
package io.github.senyo1547.mg4lyrics;

import android.graphics.Canvas;
import android.graphics.Paint;

/** Call from View.onDraw. Position and width are in pixels. */
public final class LyricPainter {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public void draw(Canvas canvas, LyricTimeline.Frame frame, float left,
                     float baseline, float available, float textSize) {
        if (frame.text.isEmpty() || available <= 0 || textSize <= 0) return;
        paint.setTextSize(textSize);
        float width = paint.measureText(frame.text);
        if (width > available) {
            paint.setTextSize(textSize * Math.max(13f / 19f, available / width));
            width = paint.measureText(frame.text);
        }
        float x = left - frame.scrollOffset(width, available);
        int saved = canvas.save();
        try {
            canvas.clipRect(left, baseline - textSize * 1.4f, left + available, baseline + textSize);
            paint.setColor(0x7AFFFFFF);
            canvas.drawText(frame.text, x, baseline, paint);
            if (frame.fraction > 0) {
                canvas.clipRect(left, baseline - textSize * 1.4f,
                        x + width * frame.fraction, baseline + textSize);
                paint.setColor(0xFFFFFFFF);
                canvas.drawText(frame.text, x, baseline, paint);
            }
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    /** The baseline argument belongs to the middle row. Missing neighbours stay blank. */
    public void drawThree(Canvas canvas, LyricTimeline.Frame frame, float left,
                          float baseline, float available, float textSize) {
        if (available <= 0 || textSize <= 0) return;
        float gap = textSize * 1.5f;
        int saved = canvas.save();
        try {
            canvas.clipRect(left, baseline - 2.6f * textSize, left + available, baseline + 2 * textSize);
            paint.setColor(0x80FFFFFF);
            paint.setTextSize(textSize * .85f);
            canvas.drawText(frame.previous, left, baseline - gap, paint);
            canvas.drawText(frame.next, left, baseline + gap, paint);
            paint.setFakeBoldText(true);
            draw(canvas, frame, left, baseline, available, textSize);
        } finally {
            paint.setFakeBoldText(false);
            canvas.restoreToCount(saved);
        }
    }
}
