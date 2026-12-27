// SPDX-License-Identifier: Apache-2.0
package io.github.senyo1547.mg4lyrics;

/** A short-lived detector per input. Never persist a classification across devices or tracks. */
final class BluetoothLyrics {
    private String key = "", previousTitle = "";
    private long firstChange, lastChange, duration, position;
    private int changes;
    private boolean rolling;
    private LyricTimeline.Frame frame = LyricTimeline.Frame.EMPTY;

    void reset() {
        key = previousTitle = "";
        changes = 0;
        rolling = false;
        duration = position = -1;
        frame = LyricTimeline.Frame.EMPTY;
    }

    LyricTimeline.Frame update(String title, String stable, long durationMs, long pos, long now) {
        String value = title == null ? "" : title.trim();
        String label = stable == null ? "" : stable.trim();
        if (!label.equals(key) || (durationMs > 0 && duration > 0 && Math.abs(durationMs - duration) > 3000)
                || (pos >= 0 && position > pos + 3000) || now - lastChange > 30000) reset();
        if (durationMs > 0) duration = durationMs;
        if (pos >= 0) position = pos;
        if (label.isEmpty() || value.isEmpty() || value.equals(label)
                || LyricTimeline.skip(value, label, "", true)) {
            reset();
            return frame;
        }
        key = label;
        if (!value.equals(previousTitle)) {
            if (!previousTitle.isEmpty()) {
                if (changes == 0 || now - firstChange > 10000) {
                    changes = 0;
                    firstChange = now;
                }
                if (++changes >= 2) rolling = true;
            }
            lastChange = now;
            if (rolling) {
                frame = new LyricTimeline.Frame(previousTitle, value, "", 1f);
            }
            previousTitle = value;
        }
        return frame;
    }
}
