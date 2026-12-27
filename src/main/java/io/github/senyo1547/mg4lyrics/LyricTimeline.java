// SPDX-License-Identifier: Apache-2.0
// Modified from Wallcast 9.5.3 McLive and CardDraw.
package io.github.senyo1547.mg4lyrics;

import java.util.ArrayList;
import java.util.List;

/** Immutable timeline. All positions and line timestamps are in milliseconds. */
public final class LyricTimeline {
    public static final class Line {
        public final String text;
        public final long time;
        public Line(String text, long time) {
            this.text = text == null ? "" : text.trim();
            this.time = time;
        }
    }

    public static final class Frame {
        public static final Frame EMPTY = new Frame("", 0f);
        public final String previous, text, next;
        public final float fraction;

        Frame(String text, float fraction) {
            this("", text, "", fraction);
        }

        Frame(String previous, String text, String next, float fraction) {
            this.previous = previous;
            this.next = next;
            this.text = text;
            this.fraction = Math.max(0f, Math.min(1f, fraction));
        }

        public float scrollOffset(float width, float available) {
            return Math.max(0, Math.min(width - available, width * fraction - available * 0.45f));
        }
    }

    /** 歌词里的“作词/作曲/曲：/歌手：”这类信息行，不当作歌词显示。 */
    private static final java.util.regex.Pattern LRC_META = java.util.regex.Pattern.compile(
            "^(作词|作詞|作曲|编曲|編曲|曲|词|詞|歌手|演唱|专辑|專輯|制作人|监制|監製|录音|錄音|混音|母带|母帶"
          + "|吉他|贝斯|鼓|键盘|和声|合聲|出品|发行|發行|OP|SP|Lyrics?|Composer|Arranger|Producer|Mixing|Mastering)"
          + "\\s*[:：]",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    static boolean skip(String text, String title, String artist, boolean first) {
        if (text.isEmpty() || LRC_META.matcher(text).find()) return true;
        int separator = text.indexOf(" - ");
        if (!first || separator < 1) return false;
        String left = text.substring(0, separator).trim();
        return (!title.isEmpty() && (text.startsWith(title) || title.startsWith(left)))
                || (!artist.isEmpty() && text.contains(artist));
    }

    private final List<Line> lines = new ArrayList<>();

    public LyricTimeline(List<Line> input, String title, String artist) {
        for (Line line : input) {
            if (line != null && line.time >= 0 && !skip(line.text, title, artist, lines.isEmpty()))
                lines.add(line);
        }
        lines.sort((a, b) -> Long.compare(a.time, b.time));
    }

    public int size() { return lines.size(); }

    public Frame at(long positionMs) {
        int lo = 0, hi = lines.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).time <= positionMs) lo = mid + 1;
            else hi = mid;
        }
        if (lo == 0) return Frame.EMPTY;
        Line current = lines.get(lo - 1);
        long duration = lo < lines.size() ? lines.get(lo).time - current.time : 4000L;
        String before = lo > 1 ? lines.get(lo - 2).text : "";
        String after = lo < lines.size() ? lines.get(lo).text : "";
        return new Frame(before, current.text, after, (positionMs - current.time) / (float) duration);
    }
}
